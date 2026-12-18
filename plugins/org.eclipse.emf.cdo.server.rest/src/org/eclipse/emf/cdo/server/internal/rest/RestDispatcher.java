/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.server.internal.rest;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchDoesNotExistException;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchTag;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IRepositoryProvider;
import org.eclipse.emf.cdo.server.internal.rest.bundle.OM;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;

import org.eclipse.net4j.util.lifecycle.Lifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;

/**
 * Routes the versioned REST surface and translates known failures into RFC 9457 Problem Details. It is kept
 * independent of Servlet and Jetty classes so customer-owned transports can call the same service directly.
 *
 * @author Eike Stepper
 */
public final class RestDispatcher extends Lifecycle
{
  /**
   * The REST contract version, which is independent of CDO bundle and product versions.
   */
  public static final String API_VERSION = RestUtil.API_VERSION;

  public static final String API_ROOT = "/api/cdo/v1";

  private static final Pattern REPOSITORY_NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}");

  private static final int MAX_HISTORY_LIMIT = 1000;

  private final IRepositoryProvider repositoryProvider;

  private final CDORestConfiguration configuration;

  private LobService lobService;

  private final Map<InternalRepository, ContextSlot> repositoryContexts = new IdentityHashMap<>();

  private final Map<String, InternalRepository> aliasRepositories = new LinkedHashMap<>();

  private long aliasGeneration;

  /**
   * Creates a dispatcher for one repository provider and effective service configuration. The configuration is copied
   * so changes to the caller's instance cannot affect concurrent request processing. The provider is consulted for
   * each request so it may represent a fixed, aliased, or dynamically managed repository set.
   *
   * @param repositoryProvider REST-visible repository lookup names
   * @param configuration the configuration to copy for every request
   * @throws NullPointerException if the provider or configuration is {@code null}
   */
  public RestDispatcher(IRepositoryProvider repositoryProvider, CDORestConfiguration configuration)
  {
    this.repositoryProvider = Objects.requireNonNull(repositoryProvider, "repositoryProvider"); //$NON-NLS-1$
    this.configuration = new CDORestConfiguration(Objects.requireNonNull(configuration, "configuration")); //$NON-NLS-1$
  }

  /**
   * Returns the provider used for repository lookup and optional repository enumeration.
   *
   * @return the configured repository provider
   */
  public IRepositoryProvider getRepositoryProvider()
  {
    return repositoryProvider;
  }

  /**
   * Routes one request and writes either the endpoint representation or a safe REST problem.
   *
   * @param request the normalized request relative to the HTTP mount point
   * @param response the transport response adapter
   * @throws IOException if a request body or response stream fails
   */
  public void service(CDORestRequest request, CDORestResponse response) throws IOException
  {
    if (!isActive())
    {
      throw new CDORestException(503, "service-unavailable", "The REST service is not active."); //$NON-NLS-1$
    }

    String path = normalizePath(request.getPath());
    Map<String, String> query = parseQuery(request.getQueryString());

    if ("/".equals(path) || "/.well-known/cdo-rest".equals(path))
    {
      requireMethod(request, "GET");
      validateQuery(query);
      writeDiscovery(response);
      return;
    }

    if (path.startsWith("/api/cdo/v") && !API_ROOT.equals(path) && !path.startsWith(API_ROOT + "/"))
    {
      throw new CDORestException(406, "unsupported-version", "The requested CDO REST API version is not supported.");
    }

    if ((API_ROOT + "/openapi.json").equals(path))
    {
      requireMethod(request, "GET");
      validateQuery(query);
      writeOpenAPI(response);
      return;
    }

    if (!path.equals(API_ROOT) && !path.startsWith(API_ROOT + "/"))
    {
      throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
    }

    String route = path.substring(API_ROOT.length());
    if (route.isEmpty() || "/capabilities".equals(route))
    {
      requireMethod(request, "GET");
      validateQuery(query);
      writeCapabilities(response);
      return;
    }

    if ("/repositories".equals(route))
    {
      requireMethod(request, "GET");
      validateQuery(query);
      writeRepositories(response);
      return;
    }

    if (route.startsWith("/repositories/"))
    {
      serviceRepository(request, response, route, query);
      return;
    }

    throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
  }

  @Override
  protected void doActivate() throws Exception
  {
    lobService = new LobService(configuration);
    lobService.activate();
    super.doActivate();
  }

  @Override
  protected void doDeactivate() throws Exception
  {
    LobService service = lobService;
    lobService = null;

    if (service != null)
    {
      service.close();
    }

    ArrayList<ContextSlot> contexts;

    synchronized (repositoryContexts)
    {
      contexts = new ArrayList<>(repositoryContexts.values());
      repositoryContexts.clear();
      aliasRepositories.clear();
      ++aliasGeneration;
    }

    for (ContextSlot context : contexts)
    {
      context.close();
    }

    super.doDeactivate();
  }

  private void serviceRepository(CDORestRequest request, CDORestResponse response, String route, Map<String, String> query) throws IOException
  {
    String[] segments = route.split("/", 7);
    if (segments.length < 3 || segments[2].isEmpty())
    {
      throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
    }

    String alias = RestUtil.decodePathSegment(segments[2]);
    if (!REPOSITORY_NAME.matcher(alias).matches())
    {
      throw new CDORestException(400, "invalid-repository-name", "The repository lookup name is not a valid REST route segment.");
    }

    IRepository repository = repositoryProvider.getRepository(alias);
    if (repository == null)
    {
      forgetAlias(alias);
      throw new CDORestException(404, "unknown-repository", "The requested repository does not exist.");
    }

    String userID = authenticateRepositoryRequest(request, repository, alias);
    IPermissionManager permissionManager = validateUserID(repository, userID);

    if (segments.length == 3)
    {
      requireMethod(request, "GET");
      validateQuery(query);

      if (!LifecycleUtil.isActive(repository))
      {
        throw repositoryUnavailable();
      }

      boolean restAuthenticatorConfigured = getAuthenticator(alias) != null;
      RepositoryService.writeInformation(response, alias, repository, restAuthenticatorConfigured,
          restAuthenticatorConfigured || isRepositoryProtected(repository));
      return;
    }

    if (segments.length < 4)
    {
      throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
    }

    String resourceRoute = RestUtil.decodePathSegment(segments[3]);
    String branchName = query.get("branch");
    Long timeStamp = RestUtil.parseLong(query.get("timestamp"), "timestamp", 400);

    if ("merges".equals(resourceRoute) && segments.length == 4)
    {
      boolean applying = false;

      boolean resolving = "POST".equals(request.getMethod());
      if (resolving)
      {
        requireJSON(request);
        validateQuery(query, "sourceBranch", "sourceTimestamp", "targetBranch", "targetTimestamp", "baseMode", "baseBranch", "baseTimestamp",
            "sourceBaseBranch", "sourceBaseTimestamp", "targetBaseBranch", "targetBaseTimestamp", "apply"); //$NON-NLS-1$

        if (request.getBody() == null)
        {
          throw new CDORestException(400, "invalid-merge-resolution", "A JSON resolution body is required."); //$NON-NLS-1$
        }

        String applyValue = query.get("apply"); //$NON-NLS-1$
        if (applyValue != null && !"true".equalsIgnoreCase(applyValue)) //$NON-NLS-1$
        {
          throw new CDORestException(400, "invalid-merge-application", "The apply query parameter accepts only true when present."); //$NON-NLS-1$
        }

        applying = applyValue != null;
      }
      else
      {
        requireMethod(request, "GET");
        validateQuery(query, "sourceBranch", "sourceTimestamp", "targetBranch", "targetTimestamp", "baseMode", "baseBranch", "baseTimestamp",
            "sourceBaseBranch", "sourceBaseTimestamp", "targetBaseBranch", "targetBaseTimestamp");
      }

      if (!LifecycleUtil.isActive(repository))
      {
        throw repositoryUnavailable();
      }

      InternalRepository internalRepository = (InternalRepository)repository;
      if (!internalRepository.isSupportingAudits())
      {
        throw new CDORestException(501, "auditing-not-supported", "Stable repository merge calculation requires repository auditing support."); //$NON-NLS-1$
      }

      if (!internalRepository.isSupportingBranches())
      {
        throw new CDORestException(501, "branching-not-supported", "Native repository merges require branching support."); //$NON-NLS-1$
      }

      String targetBranchName = requiredQuery(query, "targetBranch");
      String sourceBranchName = requiredQuery(query, "sourceBranch");
      Long targetTimeStamp = parseOptionalComparisonTimeStamp(query.get("targetTimestamp"), "targetTimestamp"); //$NON-NLS-1$
      Long sourceTimeStamp = resolving ? parseOptionalComparisonTimeStamp(query.get("sourceTimestamp"), "sourceTimestamp") : null; //$NON-NLS-1$

      if (resolving && (targetTimeStamp == null || sourceTimeStamp == null))
      {
        throw new CDORestException(400, "missing-merge-coordinate", "Resolution requests must include concrete source and target coordinates."); //$NON-NLS-1$
      }

      String baseMode = query.getOrDefault("baseMode", "common"); //$NON-NLS-1$ //$NON-NLS-2$
      if (!"common".equals(baseMode) && !"auto".equals(baseMode) && !"asymmetric".equals(baseMode)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      {
        throw new CDORestException(400, "invalid-merge-base-mode", "baseMode must be common, auto, or asymmetric."); //$NON-NLS-1$
      }

      boolean hasCommonBase = query.containsKey("baseBranch") || query.containsKey("baseTimestamp"); //$NON-NLS-1$
      boolean hasTargetBase = query.containsKey("targetBaseBranch") || query.containsKey("targetBaseTimestamp"); //$NON-NLS-1$
      boolean hasSourceBase = query.containsKey("sourceBaseBranch") || query.containsKey("sourceBaseTimestamp"); //$NON-NLS-1$
      if ("common".equals(baseMode) && (hasTargetBase || hasSourceBase) //$NON-NLS-1$
          || "asymmetric".equals(baseMode) && hasCommonBase //$NON-NLS-1$
          || "auto".equals(baseMode) && (hasCommonBase || hasTargetBase || hasSourceBase)) //$NON-NLS-1$
      {
        throw new CDORestException(400, "invalid-merge-base", "Supply only the base coordinates supported by the selected baseMode."); //$NON-NLS-1$
      }

      try (RepositoryRequestContext context = openCalculationRequestContext(repository, alias, targetBranchName, applying ? null : targetTimeStamp, userID,
          permissionManager))
      {
        CDOBranchPoint target = context.getBranchPoint();
        CDOBranchPoint source = resolveComparisonPoint(internalRepository, sourceBranchName, query.get("sourceTimestamp"), "sourceTimestamp"); //$NON-NLS-1$
        CDOBranchPoint selectedTargetBase = null;
        CDOBranchPoint selectedSourceBase = null;

        if ("common".equals(baseMode)) //$NON-NLS-1$
        {
          String baseBranchName = query.get("baseBranch"); //$NON-NLS-1$
          String baseTimestamp = query.get("baseTimestamp"); //$NON-NLS-1$
          if (baseBranchName == null != (baseTimestamp == null))
          {
            throw new CDORestException(400, "missing-merge-coordinate", "An explicit common base requires both baseBranch and baseTimestamp."); //$NON-NLS-1$
          }

          selectedTargetBase = baseBranchName == null ? CDOBranchUtil.getAncestor(target, source)
              : resolveExplicitCommonMergeBase(internalRepository, baseBranchName, baseTimestamp);
          selectedSourceBase = selectedTargetBase;

          if (!CDOBranchUtil.isContainedBy(selectedTargetBase, target) || !CDOBranchUtil.isContainedBy(selectedSourceBase, source))
          {
            throw new CDORestException(409, "stale-merge-base", "The supplied common merge base is not contained by both selected branch points."); //$NON-NLS-1$
          }
        }
        else if ("asymmetric".equals(baseMode)) //$NON-NLS-1$
        {
          selectedTargetBase = resolveExplicitMergeBase(internalRepository, requiredQuery(query, "targetBaseBranch"), //$NON-NLS-1$
              requiredQuery(query, "targetBaseTimestamp"), "targetBaseTimestamp"); //$NON-NLS-1$
          selectedSourceBase = resolveExplicitMergeBase(internalRepository, requiredQuery(query, "sourceBaseBranch"), //$NON-NLS-1$
              requiredQuery(query, "sourceBaseTimestamp"), "sourceBaseTimestamp"); //$NON-NLS-1$
        }

        if (applying && (targetTimeStamp == null || target.getTimeStamp() != targetTimeStamp.longValue()
            || !target.equals(RepositoryRequestContext.currentHead(internalRepository, target.getBranch()))))
        {
          throw new CDORestException(409, "stale-merge-target", "Complete merge application must target the current branch head."); //$NON-NLS-1$
        }

        GraphWriterService graphWriter = applying ? new GraphWriterService(context, lobService) : null;
        MergeService.writeMerge(response, context, target, source, selectedTargetBase, selectedSourceBase, baseMode, applying, graphWriter,
            resolving ? request.getBody() : null);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("changesets".equals(resourceRoute) && segments.length == 4)
    {
      requireMethod(request, "GET");
      validateQuery(query, "originBranch", "originTimestamp", "destinationBranch", "destinationTimestamp");

      if (!LifecycleUtil.isActive(repository))
      {
        throw repositoryUnavailable();
      }

      InternalRepository internalRepository = (InternalRepository)repository;
      if (!internalRepository.isSupportingAudits())
      {
        throw new CDORestException(501, "auditing-not-supported", "Stable repository change-set comparisons require repository auditing support."); //$NON-NLS-1$
      }

      String originBranchName = requiredQuery(query, "originBranch");
      String destinationBranchName = requiredQuery(query, "destinationBranch");
      Long originTimeStamp = parseOptionalComparisonTimeStamp(query.get("originTimestamp"), "originTimestamp"); //$NON-NLS-1$

      try (RepositoryRequestContext context = openCalculationRequestContext(repository, alias, originBranchName, originTimeStamp, userID, permissionManager))
      {
        CDOBranchPoint origin = context.getBranchPoint();
        CDOBranchPoint destination = resolveComparisonPoint(internalRepository, destinationBranchName, query.get("destinationTimestamp"),
            "destinationTimestamp"); //$NON-NLS-1$
        if (!origin.getBranch().equals(destination.getBranch()) && !internalRepository.isSupportingBranches())
        {
          throw new CDORestException(501, "branching-not-supported", "This repository does not support comparisons across branches."); //$NON-NLS-1$
        }

        ChangeSetService.writeChangeSet(response, context, origin, destination);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("schema".equals(resourceRoute))
    {
      requireMethod(request, "GET");

      if (!LifecycleUtil.isActive(repository))
      {
        throw repositoryUnavailable();
      }

      if (segments.length == 5 && "packages".equals(RestUtil.decodePathSegment(segments[4])))
      {
        validateQuery(query, "nsURI");
        SchemaService.writePackages(response, repository, query.get("nsURI"));
        return;
      }

      if (segments.length == 5 && "ecore".equals(RestUtil.decodePathSegment(segments[4])))
      {
        validateQuery(query, "nsURI");

        if (query.get("nsURI") == null || query.get("nsURI").isEmpty())
        {
          throw new CDORestException(400, "missing-namespace-uri", "An nsURI query parameter is required to retrieve an Ecore definition.");
        }

        SchemaService.writeEcore(response, repository, query.get("nsURI"));
        return;
      }

      throw new CDORestException(404, "not-found", "The requested schema endpoint does not exist.");
    }

    if ("queries".equals(resourceRoute) && segments.length == 5)
    {
      requireMethod(request, "POST");
      validateQuery(query, "branch", "timestamp", "graph", "depth", "referenceDepth", "collectionLimit", "offset", "metadata", "features");

      if (!LifecycleUtil.isActive(repository))
      {
        throw repositoryUnavailable();
      }

      String language = RestUtil.decodePathSegment(segments[4]);
      boolean includeGraph = parseOptionalBoolean(query.get("graph"), "graph", false);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager))
      {
        QueryService.execute(request, response, context, language, parseGraphOptions(query), includeGraph);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("resources".equals(resourceRoute))
    {
      requireMethod(request, "GET");
      validateQuery(query, "branch", "timestamp", "path", "depth", "referenceDepth", "collectionLimit", "offset", "metadata", "features");
      String resourcePath = query.get("path");

      if (segments.length > 4)
      {
        if (resourcePath != null)
        {
          throw new CDORestException(400, "invalid-resource-path", "Specify the resource path either in the URL or in the path query parameter, not both.");
        }

        resourcePath = segments[4];

        for (int i = 5; i < segments.length; i++)
        {
          resourcePath += "/" + segments[i];
        }
      }

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager))
      {
        GraphReaderService reader = new GraphReaderService(context, parseGraphOptions(query));
        reader.writeResource(response, resourcePath == null ? "" : resourcePath);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("lobs".equals(resourceRoute) && segments.length == 5)
    {
      requireMethod(request, "POST");
      validateQuery(query);

      String kind = RestUtil.decodePathSegment(segments[4]);
      boolean binary = "blob".equals(kind);
      if (!binary && !"clob".equals(kind)) //$NON-NLS-1$
      {
        throw new CDORestException(404, "not-found", "The requested large-object upload endpoint does not exist."); //$NON-NLS-1$
      }

      String contentType = request.getContentType();
      boolean validContentType = binary ? contentType != null && contentType.toLowerCase(Locale.ROOT).matches("application/octet-stream\\s*(;.*)?") //$NON-NLS-1$
          : contentType != null && contentType.toLowerCase(Locale.ROOT).matches("text/plain\\s*;\\s*charset=utf-8"); //$NON-NLS-1$
      if (!validContentType)
      {
        throw new CDORestException(415, "unsupported-media-type", binary ? "BLOB uploads require application/octet-stream." //$NON-NLS-1$
            : "CLOB uploads require text/plain; charset=utf-8."); //$NON-NLS-1$
      }

      if (request.getBody() == null)
      {
        throw new CDORestException(400, "missing-upload-body", "A large-object upload requires a request body."); //$NON-NLS-1$
      }

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        CDOLob<?> lob = lobService.upload(context.getRepository(), context.getSession().getUserID(), binary, request.getBody());
        response.setStatus(201);
        response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
        JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
        JsonUtil.writeJSONValue(json, JsonUtil.lobValue(lob));
        JsonUtil.finish(json);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("objects".equals(resourceRoute) && segments.length == 7 && "lobs".equals(RestUtil.decodePathSegment(segments[5]))) //$NON-NLS-1$
    {
      requireMethod(request, "GET"); //$NON-NLS-1$
      validateQuery(query, "branch", "timestamp", "version", "index"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$

      if (timeStamp != null && query.containsKey("version")) //$NON-NLS-1$
      {
        throw new CDORestException(400, "lob-revision-conflict", "Specify either a timestamp or an exact revision version."); //$NON-NLS-1$
      }

      CDOID id = RestUtil.parseID(RestUtil.decodePathSegment(segments[4]));
      Integer version = query.containsKey("version") ? Integer.valueOf(parseBoundedInt(query.get("version"), "version", -1, 1, Integer.MAX_VALUE)) : null; //$NON-NLS-1$
      Integer index = query.containsKey("index") ? Integer.valueOf(parseBoundedInt(query.get("index"), "index", -1, 0, Integer.MAX_VALUE)) : null; //$NON-NLS-1$

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager))
      {
        InternalCDORevision revision = version == null ? context.getRevision(id)
            : ObjectRevisionService.getRevision(context, id, branchName, version.intValue());
        if (revision == null)
        {
          throw new CDORestException(404, "unknown-object", "The requested object does not exist at the selected branch point."); //$NON-NLS-1$
        }

        LobService.writeDownload(response, context, revision, RestUtil.decodePathSegment(segments[6]), index, version != null);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("objects".equals(resourceRoute) && segments.length == 6 && "compare".equals(RestUtil.decodePathSegment(segments[5])))
    {
      requireMethod(request, "GET");
      validateQuery(query, "originBranch", "originVersion", "destinationBranch", "destinationVersion");

      if (timeStamp != null)
      {
        throw new CDORestException(400, "comparison-context-conflict", "A revision comparison must identify both revisions by branch and version.");
      }

      CDOID id = RestUtil.parseID(RestUtil.decodePathSegment(segments[4]));
      String originBranch = requiredQuery(query, "originBranch");
      String destinationBranch = requiredQuery(query, "destinationBranch");
      int originVersion = parseBoundedInt(query.get("originVersion"), "originVersion", -1, 1, Integer.MAX_VALUE);
      int destinationVersion = parseBoundedInt(query.get("destinationVersion"), "destinationVersion", -1, 1, Integer.MAX_VALUE);
      InternalCDORevision origin;
      InternalCDORevision destination;
      CDOBranchPoint originContext;
      CDOBranchPoint destinationContext;
      RestWorkBudget workBudget = new RestWorkBudget(configuration.getMaxProcessingWork());

      try (RepositoryRequestContext context = openRequestContext(repository, alias, originBranch, null, userID, permissionManager, workBudget))
      {
        origin = ObjectRevisionService.getRevision(context, id, originBranch, originVersion);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      try (RepositoryRequestContext context = openRequestContext(repository, alias, destinationBranch, null, userID, permissionManager, workBudget))
      {
        destination = ObjectRevisionService.getRevision(context, id, destinationBranch, destinationVersion);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      originContext = origin.getBranch().getPoint(origin.getTimeStamp());
      destinationContext = destination.getBranch().getPoint(destination.getTimeStamp());

      try (RepositoryRequestContext context = openRequestContext(repository, alias, originContext.getBranch().getPathName(),
          Long.valueOf(originContext.getTimeStamp()), userID, permissionManager, workBudget))
      {
        ObjectComparisonService.writeComparison(response, context, origin, destination, destinationContext);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("objects".equals(resourceRoute) && segments.length == 6 && "revisions".equals(RestUtil.decodePathSegment(segments[5])))
    {
      requireMethod(request, "GET");
      validateQuery(query, "branch", "cursor", "limit");
      CDOID id = RestUtil.parseID(RestUtil.decodePathSegment(segments[4]));
      int maxLimit = configuration.getMaxCollectionLimit() == CDORestConfiguration.UNLIMITED ? MAX_HISTORY_LIMIT
          : Math.min(MAX_HISTORY_LIMIT, configuration.getMaxCollectionLimit());
      int defaultLimit = configuration.getDefaultCollectionLimit() == CDORestConfiguration.UNLIMITED ? Math.min(100, maxLimit)
          : Math.min(configuration.getDefaultCollectionLimit(), maxLimit);
      int limit = parseBoundedInt(query.get("limit"), "limit", defaultLimit, 1, maxLimit);
      String cursor = query.get("cursor");

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        ObjectRevisionService.writeHistory(response, context, id, branchName, cursor, limit);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("objects".equals(resourceRoute) && segments.length == 7 && "revisions".equals(RestUtil.decodePathSegment(segments[5])))
    {
      requireMethod(request, "GET");
      validateQuery(query, "branch", "depth", "referenceDepth", "collectionLimit", "offset", "metadata", "features");

      if (timeStamp != null)
      {
        throw new CDORestException(400, "revision-snapshot-conflict",
            "A specifically selected object revision cannot also specify a repository snapshot timestamp.");
      }

      CDOID id = RestUtil.parseID(RestUtil.decodePathSegment(segments[4]));
      int version = parseBoundedInt(RestUtil.decodePathSegment(segments[6]), "version", -1, 1, Integer.MAX_VALUE);
      InternalCDORevision revision;

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        revision = ObjectRevisionService.getRevision(context, id, branchName, version);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      try (RepositoryRequestContext context = openRequestContext(repository, alias, revision.getBranch().getPathName(), revision.getTimeStamp(), userID,
          permissionManager))
      {
        new GraphReaderService(context, parseGraphOptions(query)).writeRevision(response, revision);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("objects".equals(resourceRoute) && segments.length == 5)
    {
      requireMethod(request, "GET");
      validateQuery(query, "branch", "timestamp", "depth", "referenceDepth", "collectionLimit", "offset", "metadata", "features");
      CDOID id = RestUtil.parseID(RestUtil.decodePathSegment(segments[4]));

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager))
      {
        new GraphReaderService(context, parseGraphOptions(query)).writeObject(response, id);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("branches".equals(resourceRoute) && segments.length == 4 && "GET".equals(request.getMethod()))
    {
      validateQuery(query, "fromID", "limit");
      int maxLimit = configuration.getMaxCollectionLimit() == CDORestConfiguration.UNLIMITED ? MAX_HISTORY_LIMIT
          : Math.min(MAX_HISTORY_LIMIT, configuration.getMaxCollectionLimit());
      int defaultLimit = configuration.getDefaultCollectionLimit() == CDORestConfiguration.UNLIMITED ? Math.min(100, maxLimit)
          : Math.min(configuration.getDefaultCollectionLimit(), maxLimit);
      int fromID = parseBoundedInt(query.get("fromID"), "fromID", 0, 0, Integer.MAX_VALUE);
      int limit = parseBoundedInt(query.get("limit"), "limit", defaultLimit, 1, maxLimit);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        BranchService.writeBranches(response, context.getRepository(), fromID, limit);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("branches".equals(resourceRoute) && segments.length == 4 && "POST".equals(request.getMethod()))
    {
      requireJSON(request);
      RestUtil.requireOperationAuthorization(repository, userID);
      Map<String, Object> input = readSimpleObject(request, "name", "baseBranch", "baseTimestamp");
      String name = RestUtil.requiredString(input, "name");
      String baseBranchName = RestUtil.requiredString(input, "baseBranch");
      long baseTimestamp = RestUtil.requiredNumber(input, "baseTimestamp");

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        CDOBranch created = BranchService.createBranch(context.getRepository(), name, baseBranchName, baseTimestamp);
        BranchService.writeBranch(response, created, context.getRepository(), 201);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      catch (CDOBranchDoesNotExistException ex)
      {
        throw new CDORestException(404, "unknown-branch", "The requested branch does not exist.");
      }
      catch (RuntimeException ex)
      {
        throw RestUtil.mapAdminOperationFailure(ex);
      }

      return;
    }

    if ("branches".equals(resourceRoute) && segments.length == 6)
    {
      validateQuery(query);
      String lookup = RestUtil.decodePathSegment(segments[4]);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        CDOBranch branch;

        if ("by-id".equals(lookup))
        {
          int branchID = parseBoundedInt(RestUtil.decodePathSegment(segments[5]), "branchID", -1, 0, Integer.MAX_VALUE);
          branch = BranchService.findBranch(context.getRepository(), Integer.valueOf(branchID), null);
        }
        else if ("by-path".equals(lookup))
        {
          branch = BranchService.findBranch(context.getRepository(), null, RestUtil.decodePathSegment(segments[5]));
        }
        else
        {
          throw new CDORestException(404, "not-found", "The requested branch endpoint does not exist.");
        }

        BranchService.requireLiveBranch(branch);

        if ("GET".equals(request.getMethod()))
        {
          BranchService.writeBranch(response, branch, context.getRepository(), 200);
        }
        else if ("PATCH".equals(request.getMethod()))
        {
          RestUtil.requireOperationAuthorization(repository, userID);
          requireJSON(request);
          Map<String, Object> input = readSimpleObject(request, "name");
          BranchService.renameBranch(branch, RestUtil.requiredString(input, "name"));
          BranchService.writeBranch(response, branch, context.getRepository(), 200);
        }
        else if ("DELETE".equals(request.getMethod()))
        {
          RestUtil.requireOperationAuthorization(repository, userID);
          BranchService.deleteBranch(branch);
          response.setStatus(204);
        }
        else
        {
          throw new CDORestException(405, "method-not-allowed", "The requested branch endpoint does not support this method.");
        }
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      catch (CDOBranchDoesNotExistException ex)
      {
        throw new CDORestException(404, "unknown-branch", "The requested branch does not exist.");
      }
      catch (RuntimeException ex)
      {
        throw RestUtil.mapAdminOperationFailure(ex);
      }

      return;
    }

    if ("tags".equals(resourceRoute) && segments.length == 4 && "GET".equals(request.getMethod()))
    {
      validateQuery(query, "branch", "offset", "limit");
      int maxLimit = configuration.getMaxCollectionLimit() == CDORestConfiguration.UNLIMITED ? MAX_HISTORY_LIMIT
          : Math.min(MAX_HISTORY_LIMIT, configuration.getMaxCollectionLimit());
      int defaultLimit = configuration.getDefaultCollectionLimit() == CDORestConfiguration.UNLIMITED ? Math.min(100, maxLimit)
          : Math.min(configuration.getDefaultCollectionLimit(), maxLimit);
      int offset = parseBoundedInt(query.get("offset"), "offset", 0, 0, configuration.getMaxCollectionOffset());
      int limit = parseBoundedInt(query.get("limit"), "limit", defaultLimit, 1, maxLimit);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        TagService.writeTags(response, context.getBranch(), offset, limit);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      catch (RuntimeException ex)
      {
        throw RestUtil.mapAdminOperationFailure(ex);
      }

      return;
    }

    if ("tags".equals(resourceRoute) && segments.length == 4 && "POST".equals(request.getMethod()))
    {
      requireJSON(request);
      RestUtil.requireOperationAuthorization(repository, userID);
      Map<String, Object> input = readSimpleObject(request, "name", "branch", "timestamp");
      String name = RestUtil.requiredString(input, "name");
      String tagBranchName = RestUtil.requiredString(input, "branch");
      long tagTimestamp = RestUtil.requiredNumber(input, "timestamp");

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        TagService.createTag(response, context.getRepository(), name, tagBranchName, tagTimestamp);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      catch (RuntimeException ex)
      {
        throw RestUtil.mapAdminOperationFailure(ex);
      }

      return;
    }

    if ("tags".equals(resourceRoute) && segments.length == 5)
    {
      validateQuery(query);
      String tagName = RestUtil.decodePathSegment(segments[4]);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, null, null, userID, permissionManager))
      {
        CDOBranchTag tag = TagService.getTag(context.getRepository(), tagName);

        if ("GET".equals(request.getMethod()))
        {
          TagService.writeTag(response, tag, 200);
        }
        else if ("PATCH".equals(request.getMethod()))
        {
          RestUtil.requireOperationAuthorization(repository, userID);
          requireJSON(request);
          Map<String, Object> input = readSimpleObject(request, "name", "branch", "timestamp");
          TagService.updateTag(context.getRepository(), tag, input);
          TagService.writeTag(response, tag, 200);
        }
        else if ("DELETE".equals(request.getMethod()))
        {
          RestUtil.requireOperationAuthorization(repository, userID);
          TagService.deleteTag(tag);
          response.setStatus(204);
        }
        else
        {
          throw new CDORestException(405, "method-not-allowed", "The requested tag endpoint does not support this method.");
        }
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      catch (RuntimeException ex)
      {
        throw RestUtil.mapAdminOperationFailure(ex);
      }

      return;
    }

    if ("commits".equals(resourceRoute) && segments.length == 4 && "GET".equals(request.getMethod()))
    {
      validateQuery(query, "branch", "from", "before", "limit");
      Long from = RestUtil.parseLong(query.get("from"), "from", 400);
      Long before = RestUtil.parseLong(query.get("before"), "before", 400);
      int maxLimit = configuration.getMaxCollectionLimit() == CDORestConfiguration.UNLIMITED ? MAX_HISTORY_LIMIT
          : Math.min(MAX_HISTORY_LIMIT, configuration.getMaxCollectionLimit());
      int defaultLimit = configuration.getDefaultCollectionLimit() == CDORestConfiguration.UNLIMITED ? Math.min(100, maxLimit)
          : Math.min(configuration.getDefaultCollectionLimit(), maxLimit);
      int limit = parseBoundedInt(query.get("limit"), "limit", defaultLimit, 1, maxLimit);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        CommitInfoService.writeHistory(response, context.getRepository(), branchName, from, before, limit);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
      return;
    }

    if ("commits".equals(resourceRoute) && segments.length == 5 && "GET".equals(request.getMethod()))
    {
      validateQuery(query);
      long commitTime = RestUtil.parseLong(RestUtil.decodePathSegment(segments[4]), "commitTime", 400);

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        CommitInfoService.writeCommit(response, context.getRepository(), commitTime);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("commits".equals(resourceRoute) && segments.length == 4)
    {
      requireMethod(request, "POST");
      validateQuery(query, "branch");
      requireJSON(request);

      if (timeStamp != null)
      {
        throw new CDORestException(400, "historical-write", "Commit requests cannot include a historical timestamp.");
      }

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, null, userID, permissionManager))
      {
        new GraphWriterService(context, lobService).commit(request.getBody(), response);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }

      return;
    }

    if ("commits".equals(resourceRoute))
    {
      throw new CDORestException(405, "method-not-allowed", "The commits endpoint accepts POST requests only.");
    }

    throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
  }

  private String authenticateRepositoryRequest(CDORestRequest request, IRepository repository, String alias)
  {
    CDORestAuthenticator authenticator = getAuthenticator(alias);
    if (authenticator == null)
    {
      if (isRepositoryProtected(repository))
      {
        throw repositoryAccessDenied();
      }

      return null;
    }

    String userID;

    try
    {
      userID = authenticator.authenticate(request, repository);
    }
    catch (CDORestAuthenticationException ex)
    {
      String challenge = ex.getChallenge();
      if (challenge == null)
      {
        challenge = getChallenge(authenticator);
      }

      throw new CDORestAuthenticationException("Valid credentials are required.", challenge); //$NON-NLS-1$
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(500, "authentication-failed", "The configured authenticator could not process the request."); //$NON-NLS-1$
    }

    if (userID == null || userID.isEmpty() || IRepository.SYSTEM_USER_ID.equals(userID))
    {
      throw new CDORestAuthenticationException("Valid credentials are required.", getChallenge(authenticator)); //$NON-NLS-1$
    }

    return userID;
  }

  private IPermissionManager validateUserID(IRepository repository, String userID)
  {
    if (userID == null || !(repository instanceof InternalRepository))
    {
      return null;
    }

    InternalSessionManager sessionManager = ((InternalRepository)repository).getSessionManager();
    IPermissionManager permissionManager = sessionManager == null ? null : sessionManager.getPermissionManager();
    if (permissionManager != null)
    {
      try
      {
        permissionManager.validateUserID(userID);
      }
      catch (SecurityException ex)
      {
        throw repositoryAccessDenied();
      }
    }

    return permissionManager;
  }

  private CDORestAuthenticator getAuthenticator(String alias)
  {
    return repositoryProvider instanceof CDORestRepositoryProvider ? ((CDORestRepositoryProvider)repositoryProvider).getAuthenticator(alias) : null;
  }

  private long getUserIDRetentionTimeout(String alias)
  {
    return repositoryProvider instanceof CDORestRepositoryProvider ? ((CDORestRepositoryProvider)repositoryProvider).getUserIDRetentionTimeout(alias) : -1;
  }

  private RepositoryRequestContext openRequestContext(IRepository repository, String alias, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager)
  {
    RepositoryContext.Lease lease = acquireRepositoryContext(repository, alias);
    return RepositoryRequestContext.open(lease, branchName, timeStamp, userID, permissionManager, configuration);
  }

  private RepositoryRequestContext openCalculationRequestContext(IRepository repository, String alias, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager)
  {
    return openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager, new RestWorkBudget(configuration.getMaxProcessingWork()));
  }

  private RepositoryRequestContext openRequestContext(IRepository repository, String alias, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager, RestWorkBudget workBudget)
  {
    RepositoryContext.Lease lease = acquireRepositoryContext(repository, alias);
    return RepositoryRequestContext.open(lease, branchName, timeStamp, userID, permissionManager, configuration, workBudget);
  }

  private RepositoryContext.Lease acquireRepositoryContext(IRepository repository, String alias)
  {
    if (!(repository instanceof InternalRepository))
    {
      forgetAlias(alias);
      throw new CDORestException(501, "unsupported-repository", "This repository does not expose the native CDO server services required by REST.");
    }

    InternalRepository internalRepository = (InternalRepository)repository;
    if (!isActive())
    {
      throw new CDORestException(503, "service-unavailable", "The REST service is not active."); //$NON-NLS-1$
    }

    ContextSlot slot;
    ContextSlot unreferencedContext = null;
    boolean createContext = false;

    synchronized (repositoryContexts)
    {
      if (!isActive())
      {
        throw new CDORestException(503, "service-unavailable", "The REST service is not active."); //$NON-NLS-1$
      }

      ++aliasGeneration;

      InternalRepository previousRepository = aliasRepositories.put(alias, internalRepository);
      if (previousRepository != null && previousRepository != internalRepository)
      {
        unreferencedContext = removeContextIfUnreferenced(previousRepository);
      }

      slot = repositoryContexts.get(internalRepository);
      if (slot == null)
      {
        slot = new ContextSlot();
        repositoryContexts.put(internalRepository, slot);
        createContext = true;
      }
    }

    if (unreferencedContext != null)
    {
      unreferencedContext.close();
    }

    if (createContext)
    {
      createRepositoryContext(internalRepository, slot, getUserIDRetentionTimeout(alias));
    }

    try
    {
      return slot.await().acquire();
    }
    catch (RuntimeException ex)
    {
      discardUnavailableContext(internalRepository, slot);
      throw repositoryUnavailable();
    }
  }

  private void forgetAlias(String alias)
  {
    if (!isActive())
    {
      return;
    }

    ContextSlot unreferencedContext = null;

    synchronized (repositoryContexts)
    {
      if (!isActive())
      {
        return;
      }

      ++aliasGeneration;
      InternalRepository previousRepository = aliasRepositories.remove(alias);
      if (previousRepository != null)
      {
        unreferencedContext = removeContextIfUnreferenced(previousRepository);
      }
    }

    if (unreferencedContext != null)
    {
      unreferencedContext.close();
    }
  }

  private ContextSlot removeContextIfUnreferenced(InternalRepository repository)
  {
    if (isAliased(repository))
    {
      return null;
    }

    return repositoryContexts.remove(repository);
  }

  private void createRepositoryContext(InternalRepository repository, ContextSlot slot, long userIDRetentionTimeout)
  {
    RepositoryContext context;

    try
    {
      context = new RepositoryContext(repository, this::repositoryDeactivated, userIDRetentionTimeout);
    }
    catch (RuntimeException | Error ex)
    {
      boolean repositoryActive = LifecycleUtil.isActive(repository);

      synchronized (repositoryContexts)
      {
        if (repositoryContexts.remove(repository, slot))
        {
          if (!repositoryActive)
          {
            removeAliases(repository);
          }

          ++aliasGeneration;
        }
      }

      slot.fail(ex);

      if (ex instanceof Error)
      {
        throw (Error)ex;
      }

      throw repositoryUnavailable();
    }

    boolean published;

    synchronized (repositoryContexts)
    {
      published = isActive() && repositoryContexts.get(repository) == slot && slot.publish(context);
      if (!published)
      {
        repositoryContexts.remove(repository, slot);
      }
    }

    if (!published)
    {
      context.close();
      slot.fail(repositoryUnavailable());
      throw repositoryUnavailable();
    }
  }

  private void discardUnavailableContext(InternalRepository repository, ContextSlot slot)
  {
    boolean repositoryActive = LifecycleUtil.isActive(repository);
    boolean removed;

    synchronized (repositoryContexts)
    {
      removed = repositoryContexts.remove(repository, slot);
      if (removed)
      {
        if (!repositoryActive)
        {
          removeAliases(repository);
        }

        ++aliasGeneration;
      }
    }

    if (removed)
    {
      slot.close();
    }
  }

  private void reconcileAliases(Map<String, IRepository> repositories, long expectedGeneration)
  {
    ArrayList<ContextSlot> unreferencedContexts = new ArrayList<>();

    synchronized (repositoryContexts)
    {
      if (!isActive() || aliasGeneration != expectedGeneration)
      {
        return;
      }

      aliasRepositories.clear();

      for (Map.Entry<String, IRepository> entry : repositories.entrySet())
      {
        if (entry.getValue() instanceof InternalRepository)
        {
          aliasRepositories.put(entry.getKey(), (InternalRepository)entry.getValue());
        }
      }

      ++aliasGeneration;

      for (Iterator<Map.Entry<InternalRepository, ContextSlot>> it = repositoryContexts.entrySet().iterator(); it.hasNext();)
      {
        Map.Entry<InternalRepository, ContextSlot> entry = it.next();
        InternalRepository repository = entry.getKey();
        ContextSlot context = entry.getValue();

        if (!isAliased(repository))
        {
          it.remove();
          unreferencedContexts.add(context);
        }
      }
    }

    for (ContextSlot context : unreferencedContexts)
    {
      context.close();
    }
  }

  private boolean isAliased(InternalRepository repository)
  {
    for (InternalRepository aliasedRepository : aliasRepositories.values())
    {
      if (aliasedRepository == repository)
      {
        return true;
      }
    }

    return false;
  }

  private void repositoryDeactivated(RepositoryContext context)
  {
    ContextSlot removedContext = null;

    synchronized (repositoryContexts)
    {
      InternalRepository repository = context.getRepository();
      ContextSlot slot = repositoryContexts.get(repository);
      if (slot != null && slot.matches(context))
      {
        repositoryContexts.remove(repository, slot);
        removeAliases(repository);
        ++aliasGeneration;
        removedContext = slot;
      }
    }

    if (removedContext != null)
    {
      removedContext.close();
    }

    if (lobService != null)
    {
      lobService.removeRepository(context.getRepository().getUUID());
    }
  }

  private void removeAliases(InternalRepository repository)
  {
    for (Iterator<Map.Entry<String, InternalRepository>> it = aliasRepositories.entrySet().iterator(); it.hasNext();)
    {
      if (it.next().getValue() == repository)
      {
        it.remove();
      }
    }
  }

  private long getAliasGeneration()
  {
    synchronized (repositoryContexts)
    {
      return aliasGeneration;
    }
  }

  private CDORestException repositoryUnavailable()
  {
    return new CDORestException(503, "repository-unavailable", "The repository is unavailable or is shutting down."); //$NON-NLS-1$
  }

  private void writeDiscovery(CDORestResponse response) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("name", "Eclipse CDO REST API");
    json.writeStringField("preferredVersion", API_VERSION);
    json.writeArrayFieldStart("versions");
    json.writeStartObject();
    json.writeStringField("version", API_VERSION);
    json.writeStringField("path", API_ROOT);
    json.writeStringField("compatibility", "Within major version 1, minor releases add optional fields and capabilities; clients must ignore unknown fields.");
    json.writeEndObject();
    json.writeEndArray();
    json.writeObjectFieldStart("capabilities");
    json.writeBooleanField("graphRead", true);
    json.writeBooleanField("graphWrite", true);
    json.writeBooleanField("branchSelection", true);
    writeHistoricalReadCapability(json);
    json.writeBooleanField("schemaRegistry", true);
    json.writeBooleanField("largeObjectReferences", true);
    json.writeBooleanField("largeObjectTransfers", true);
    json.writeObjectFieldStart("queries");
    json.writeBooleanField("resources", true);
    json.writeBooleanField("instances", true);
    json.writeBooleanField("xrefs", true);
    json.writeEndObject();
    json.writeBooleanField("repositoryEnumeration", supportsRepositoryEnumeration());
    json.writeBooleanField("openAPI", true);
    json.writeStringField("effectiveLimits", API_ROOT + "/capabilities");
    json.writeBooleanField("authentication", true);
    json.writeBooleanField("authorization", true);
    json.writeStringField("authenticationScope", "repository");
    json.writeBooleanField("notifications", false);
    json.writeArrayFieldStart("writeOperations");
    json.writeString("create");
    json.writeString("set");
    json.writeString("unset");
    json.writeString("add");
    json.writeString("remove");
    json.writeString("move");
    json.writeString("detach");
    json.writeEndArray();
    json.writeBooleanField("resourceCreation", true);
    json.writeBooleanField("containedSubgraphDeletion", true);
    json.writeEndObject();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private void writeCapabilities(CDORestResponse response) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("version", API_VERSION);
    json.writeBooleanField("graphRead", true);
    json.writeBooleanField("graphWrite", true);
    json.writeBooleanField("branches", true);
    writeHistoricalReadCapability(json);
    json.writeBooleanField("schemaRegistry", true);
    json.writeBooleanField("largeObjectReferences", true);
    json.writeBooleanField("largeObjectTransfers", false);
    json.writeBooleanField("repositoryEnumeration", supportsRepositoryEnumeration());
    json.writeBooleanField("resourceNamespace", true);
    json.writeBooleanField("resourceCreation", true);
    json.writeBooleanField("containedSubgraphDeletion", true);
    json.writeBooleanField("serverSentEvents", false);
    json.writeBooleanField("authentication", true);
    json.writeBooleanField("authorization", true);
    json.writeStringField("authenticationScope", "repository");
    json.writeObjectFieldStart("limits");
    json.writeNumberField("maxRequestBytes", configuration.getMaxRequestBytes());
    json.writeNumberField("maxOperations", configuration.getMaxOperations());
    json.writeNumberField("maxAffectedObjects", configuration.getMaxAffectedObjects());
    json.writeNumberField("maxProcessingWork", configuration.getMaxProcessingWork());
    json.writeNumberField("maxCalculationResponseBytes", configuration.getMaxCalculationResponseBytes());
    json.writeNumberField("maxJsonDepth", configuration.getMaxJsonDepth());
    json.writeNumberField("maxPathLength", configuration.getMaxPathLength());
    json.writeNumberField("maxQueryLength", configuration.getMaxQueryLength());
    json.writeNumberField("maxQueryParameters", configuration.getMaxQueryParameters());
    json.writeNumberField("maxContainmentDepth", configuration.getMaxContainmentDepth());
    json.writeNumberField("maxReferenceDepth", configuration.getMaxReferenceDepth());
    json.writeNumberField("defaultCollectionLimit", configuration.getDefaultCollectionLimit());
    json.writeNumberField("maxCollectionLimit", configuration.getMaxCollectionLimit());
    json.writeNumberField("maxCollectionOffset", configuration.getMaxCollectionOffset());
    json.writeNumberField("maxGraphObjects", configuration.getMaxGraphObjects());
    json.writeNumberField("maxGraphValues", configuration.getMaxGraphValues());
    json.writeNumberField("maxLobUploadBytes", configuration.getMaxLobUploadBytes());
    json.writeNumberField("maxStagedLobBytes", configuration.getMaxStagedLobBytes());
    json.writeNumberField("maxLobStorageBytes", configuration.getMaxLobStorageBytes());
    json.writeNumberField("lobStagingTimeoutMillis", configuration.getLobStagingTimeoutMillis());
    json.writeNumberField("maxQueryCandidates", configuration.getMaxQueryCandidates());
    json.writeNumberField("maxQueryResults", configuration.getMaxQueryResults());
    json.writeNumberField("queryTimeoutMillis", configuration.getQueryTimeoutMillis());
    json.writeEndObject();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private void writeRepositories(CDORestResponse response) throws IOException
  {
    long aliasSnapshot = getAliasGeneration();
    Set<String> names;

    try
    {
      names = repositoryProvider.getRepositoryNames();
    }
    catch (UnsupportedOperationException ex)
    {
      throw new CDORestException(501, "repository-enumeration-unsupported", "This repository provider does not support repository name enumeration.");
    }

    Map<String, IRepository> repositories = new LinkedHashMap<>();

    for (String name : names)
    {
      if (!REPOSITORY_NAME.matcher(name).matches())
      {
        throw new CDORestException(500, "invalid-repository-provider", "The repository provider enumerated a name that is not a valid REST route segment.");
      }

      IRepository repository = repositoryProvider.getRepository(name);
      if (repository != null)
      {
        repositories.put(name, repository);
      }
    }

    reconcileAliases(repositories, aliasSnapshot);

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeArrayFieldStart("repositories");

    for (Map.Entry<String, IRepository> entry : repositories.entrySet())
    {
      json.writeStartObject();
      json.writeStringField("name", entry.getKey());
      IRepository repository = entry.getValue();
      json.writeStringField("repository", repository.getName());
      json.writeBooleanField("auditing", repository.isSupportingAudits());
      json.writeBooleanField("branching", repository.isSupportingBranches());
      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private Map<String, Object> readSimpleObject(CDORestRequest request, String... allowedFields)
  {
    Set<String> allowed = Set.of(allowedFields);
    Map<String, Object> values = new LinkedHashMap<>();
    int maxRequestBytes = configuration.getMaxRequestBytes();

    try (JsonParser parser = JsonUtil.createParser(new LimitedInputStream(request.getBody(), maxRequestBytes)))
    {
      if (parser.nextToken() != JsonToken.START_OBJECT)
      {
        throw new CDORestException(400, "invalid-json", "The request body must be a JSON object.");
      }

      JsonToken token;

      while ((token = parser.nextToken()) != JsonToken.END_OBJECT)
      {
        if (token != JsonToken.FIELD_NAME)
        {
          throw new CDORestException(400, "invalid-json", "The request body contains an invalid field.");
        }

        String field = parser.currentName();
        if (!allowed.contains(field) || values.containsKey(field))
        {
          throw new CDORestException(400, "invalid-json-field", "The request body contains an unsupported or duplicate field.");
        }

        token = parser.nextToken();
        if (token == JsonToken.VALUE_STRING)
        {
          values.put(field, parser.getText());
        }
        else if (token == JsonToken.VALUE_NUMBER_INT)
        {
          values.put(field, Long.valueOf(parser.getLongValue()));
        }
        else
        {
          throw new CDORestException(400, "invalid-json", "The request body fields must contain strings or integer numbers.");
        }
      }

      if (parser.nextToken() != null)
      {
        throw new CDORestException(400, "invalid-json", "The request body contains data after the JSON object.");
      }
    }
    catch (RequestTooLargeException ex)
    {
      throw new CDORestException(413, "request-too-large", "The request body exceeds the configured request-size limit.");
    }
    catch (CDORestException ex)
    {
      throw ex;
    }
    catch (IOException | RuntimeException ex)
    {
      throw new CDORestException(400, "invalid-json", "The request body is not a valid JSON object.");
    }

    return values;
  }

  private void writeOpenAPI(CDORestResponse response) throws IOException
  {
    InputStream openAPI;

    try
    {
      openAPI = OM.BUNDLE.getInputStream("META-INF/openapi.json"); //$NON-NLS-1$
    }
    catch (IOException ex)
    {
      throw new CDORestException(500, "openapi-unavailable", "The bundled OpenAPI specification could not be loaded.");
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/vnd.oai.openapi+json;version=3.1; charset=utf-8");

    try (InputStream input = openAPI)
    {
      byte[] document = input.readAllBytes();
      byte[] authentication = createRepositoryAuthenticationDescription();
      int rootEnd = document.length - 1;

      while (rootEnd >= 0 && Character.isWhitespace(document[rootEnd]))
      {
        --rootEnd;
      }

      if (rootEnd < 0 || document[rootEnd] != '}')
      {
        throw new IOException("The bundled OpenAPI document is not a JSON object"); //$NON-NLS-1$
      }

      OutputStream output = response.getOutputStream();
      output.write(document, 0, rootEnd);
      output.write(",\n  \"x-cdo-repository-authentication\": ".getBytes(StandardCharsets.UTF_8)); //$NON-NLS-1$
      output.write(authentication);
      output.write('\n');
      output.write(document, rootEnd, document.length - rootEnd);

      response.getOutputStream().flush();
    }
  }

  private byte[] createRepositoryAuthenticationDescription() throws IOException
  {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    JsonGenerator json = JsonUtil.createGenerator(output);
    json.writeStartObject();

    Set<String> names;

    try
    {
      names = repositoryProvider.getRepositoryNames();
    }
    catch (RuntimeException ex)
    {
      names = Collections.emptySet();
    }

    for (String alias : names)
    {
      if (!REPOSITORY_NAME.matcher(alias).matches())
      {
        continue;
      }

      IRepository repository;

      try
      {
        repository = repositoryProvider.getRepository(alias);
      }
      catch (RuntimeException ex)
      {
        continue;
      }

      if (repository == null)
      {
        continue;
      }

      CDORestAuthenticator authenticator = getAuthenticator(alias);
      boolean permissionManagerInstalled = isRepositoryProtected(repository);

      json.writeObjectFieldStart(alias);
      json.writeBooleanField("authenticationConfigured", authenticator != null); //$NON-NLS-1$
      json.writeBooleanField("repositoryProtected", permissionManagerInstalled); //$NON-NLS-1$
      json.writeBooleanField("authenticationRequired", authenticator != null || permissionManagerInstalled); //$NON-NLS-1$

      if (authenticator != null)
      {
        try
        {
          String schemeName = authenticator.getOpenAPISecuritySchemeName();
          if (schemeName != null && !schemeName.isEmpty())
          {
            json.writeStringField("securitySchemeName", schemeName); //$NON-NLS-1$
          }

          Map<String, Object> securityScheme = authenticator.getOpenAPISecurityScheme();
          if (securityScheme != null)
          {
            writeOpenAPISecurityScheme(json, securityScheme);
          }
        }
        catch (RuntimeException ex)
        {
          // Custom authenticator metadata must not make the public OpenAPI endpoint unavailable.
        }
      }

      json.writeEndObject();
    }

    json.writeEndObject();
    JsonUtil.finish(json);
    return output.toByteArray();
  }

  private boolean supportsRepositoryEnumeration()
  {
    try
    {
      repositoryProvider.getRepositoryNames();
      return true;
    }
    catch (UnsupportedOperationException ex)
    {
      return false;
    }
  }

  private void writeHistoricalReadCapability(JsonGenerator json) throws IOException
  {
    Set<String> names;
    try
    {
      names = repositoryProvider.getRepositoryNames();
    }
    catch (UnsupportedOperationException ex)
    {
      json.writeNullField("historicalRead");
      return;
    }

    boolean supported = false;

    for (String name : names)
    {
      IRepository repository = repositoryProvider.getRepository(name);
      if (repository != null && repository.isSupportingAudits())
      {
        supported = true;
      }
    }

    json.writeBooleanField("historicalRead", supported);
  }

  private String normalizePath(String path)
  {
    if (path.isEmpty())
    {
      return "/";
    }

    if (path.charAt(0) != '/')
    {
      throw new CDORestException(400, "invalid-path", "The request path must begin with a slash.");
    }

    int maxPathLength = configuration.getMaxPathLength();
    if (maxPathLength != CDORestConfiguration.UNLIMITED && path.length() > maxPathLength)
    {
      throw new CDORestException(414, "path-too-long", "The request path exceeds the maximum supported length.");
    }

    return path;
  }

  private Map<String, String> parseQuery(String queryString)
  {
    if (queryString == null || queryString.isEmpty())
    {
      return Collections.emptyMap();
    }

    int maxQueryLength = configuration.getMaxQueryLength();
    if (maxQueryLength != CDORestConfiguration.UNLIMITED && queryString.length() > maxQueryLength)
    {
      throw new CDORestException(413, "query-too-large", "The request query exceeds the maximum supported length.");
    }

    Map<String, String> result = new LinkedHashMap<>();
    String[] items = queryString.split("&", -1);

    int maxQueryParameters = configuration.getMaxQueryParameters();
    if (maxQueryParameters != CDORestConfiguration.UNLIMITED && items.length > maxQueryParameters)
    {
      throw new CDORestException(400, "too-many-parameters", "The request contains too many query parameters.");
    }

    for (String item : items)
    {
      int separator = item.indexOf('=');
      String name = RestUtil.decodeQueryComponent(separator < 0 ? item : item.substring(0, separator));
      String encodedValue = separator < 0 ? "" : item.substring(separator + 1);
      String value = "path".equals(name) ? encodedValue.replace("+", "%2B") : RestUtil.decodeQueryComponent(encodedValue);

      if (name.isEmpty() || result.putIfAbsent(name, value) != null)
      {
        throw new CDORestException(400, "invalid-query", "Query parameter names must be non-empty and unique.");
      }
    }

    return result;
  }

  private GraphOptions parseGraphOptions(Map<String, String> query)
  {
    int maxContainmentDepth = configuration.getMaxContainmentDepth();
    int defaultContainmentDepth = maxContainmentDepth == CDORestConfiguration.UNLIMITED ? 1 : Math.min(1, maxContainmentDepth);
    int containmentDepth = parseBoundedInt(query.get("depth"), "depth", defaultContainmentDepth, 0, maxContainmentDepth);
    int referenceDepth = parseBoundedInt(query.get("referenceDepth"), "referenceDepth", 0, 0, configuration.getMaxReferenceDepth());
    int collectionLimit = parseBoundedInt(query.get("collectionLimit"), "collectionLimit", configuration.getDefaultCollectionLimit(), 1,
        configuration.getMaxCollectionLimit());
    int collectionOffset = parseBoundedInt(query.get("offset"), "offset", 0, 0, configuration.getMaxCollectionOffset());
    String metadata = query.getOrDefault("metadata", "version");
    String features = query.get("features");
    return GraphOptions.create(containmentDepth, referenceDepth, collectionLimit, collectionOffset, metadata, features);
  }

  private static String getChallenge(CDORestAuthenticator authenticator)
  {
    try
    {
      return authenticator.getChallenge();
    }
    catch (RuntimeException ex)
    {
      return null;
    }
  }

  private static CDORestException repositoryAccessDenied()
  {
    return new CDORestException(403, "repository-access-denied", "The authenticated identity is not authorized for this repository."); //$NON-NLS-1$
  }

  private static boolean isRepositoryProtected(IRepository repository)
  {
    if (!(repository instanceof InternalRepository))
    {
      return false;
    }

    InternalSessionManager sessionManager = ((InternalRepository)repository).getSessionManager();
    return sessionManager != null && sessionManager.getPermissionManager() != null;
  }

  private static void writeOpenAPISecurityScheme(JsonGenerator json, Map<String, Object> securityScheme) throws IOException
  {
    Set<String> supportedFields = Set.of("type", "description", "name", "in", "scheme", "bearerFormat", "flows", "openIdConnectUrl", "mutualTLS"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$ //$NON-NLS-7$ //$NON-NLS-8$ //$NON-NLS-9$
    json.writeObjectFieldStart("securityScheme"); //$NON-NLS-1$

    for (Map.Entry<String, Object> entry : securityScheme.entrySet())
    {
      if (supportedFields.contains(entry.getKey()))
      {
        writeJsonValue(json, entry.getKey(), entry.getValue());
      }
    }

    json.writeEndObject();
  }

  private static void writeJsonValue(JsonGenerator json, String fieldName, Object value) throws IOException
  {
    if (!isSupportedJsonValue(value, 0, new IdentityHashMap<>()))
    {
      return;
    }

    json.writeFieldName(fieldName);
    writeJsonValue(json, value);
  }

  private static void writeJsonValue(JsonGenerator json, Object value) throws IOException
  {
    if (!isSupportedJsonValue(value, 0, new IdentityHashMap<>()))
    {
      json.writeNull();
      return;
    }

    if (value == null)
    {
      json.writeNull();
    }
    else if (value instanceof String)
    {
      json.writeString((String)value);
    }
    else if (value instanceof Byte || value instanceof Short || value instanceof Integer)
    {
      json.writeNumber(((Number)value).intValue());
    }
    else if (value instanceof Long)
    {
      json.writeNumber(((Long)value).longValue());
    }
    else if (value instanceof BigInteger)
    {
      json.writeNumber((BigInteger)value);
    }
    else if (value instanceof BigDecimal)
    {
      json.writeNumber((BigDecimal)value);
    }
    else if (value instanceof Float || value instanceof Double)
    {
      double number = ((Number)value).doubleValue();
      if (Double.isFinite(number))
      {
        json.writeNumber(number);
      }
      else
      {
        json.writeNull();
      }
    }
    else if (value instanceof Boolean)
    {
      json.writeBoolean(((Boolean)value).booleanValue());
    }
    else if (value instanceof Map<?, ?>)
    {
      json.writeStartObject();

      for (Map.Entry<?, ?> entry : ((Map<?, ?>)value).entrySet())
      {
        if (entry.getKey() instanceof String)
        {
          writeJsonValue(json, (String)entry.getKey(), entry.getValue());
        }
      }

      json.writeEndObject();
    }
    else if (value instanceof Iterable<?>)
    {
      json.writeStartArray();
      for (Object element : (Iterable<?>)value)
      {
        writeJsonValue(json, element);
      }

      json.writeEndArray();
    }
  }

  private static boolean isSupportedJsonValue(Object value, int depth, IdentityHashMap<Object, Boolean> ancestors)
  {
    if (depth > 32)
    {
      return false;
    }

    if (value == null //
        || value instanceof String //
        || value instanceof Byte //
        || value instanceof Short //
        || value instanceof Integer //
        || value instanceof Long //
        || value instanceof BigInteger //
        || value instanceof BigDecimal //
        || value instanceof Boolean)
    {
      return true;
    }

    if (value instanceof Float || value instanceof Double)
    {
      return Double.isFinite(((Number)value).doubleValue());
    }

    if (!(value instanceof Map<?, ?>) && !(value instanceof Iterable<?>))
    {
      return false;
    }

    if (ancestors.put(value, Boolean.TRUE) != null)
    {
      return false;
    }

    try
    {
      if (value instanceof Map<?, ?>)
      {
        for (Map.Entry<?, ?> entry : ((Map<?, ?>)value).entrySet())
        {
          if (!(entry.getKey() instanceof String) || !isSupportedJsonValue(entry.getValue(), depth + 1, ancestors))
          {
            return false;
          }
        }

        return true;
      }

      for (Object element : (Iterable<?>)value)
      {
        if (!isSupportedJsonValue(element, depth + 1, ancestors))
        {
          return false;
        }
      }

      return true;
    }
    finally
    {
      ancestors.remove(value);
    }
  }

  private static void requireMethod(CDORestRequest request, String method)
  {
    if (!method.equals(request.getMethod()))
    {
      throw new CDORestException(405, "method-not-allowed", "This endpoint does not support the requested HTTP method.");
    }
  }

  private static void requireJSON(CDORestRequest request)
  {
    String contentType = request.getContentType();
    String mediaType = contentType == null ? "" : contentType.split(";", 2)[0].trim();
    if (!"application/json".equals(mediaType.toLowerCase(Locale.ROOT)))
    {
      throw new CDORestException(415, "unsupported-media-type", "Modification requests must use application/json.");
    }

    if (request.getBody() == null)
    {
      throw new CDORestException(400, "missing-body", "The modification request body is required.");
    }
  }

  private static void validateQuery(Map<String, String> query, String... allowed)
  {
    for (String name : query.keySet())
    {
      boolean found = false;

      for (String candidate : allowed)
      {
        if (candidate.equals(name))
        {
          found = true;
          break;
        }
      }

      if (!found)
      {
        throw new CDORestException(400, "unknown-parameter", "The query parameter '" + name + "' is not supported by this endpoint.");
      }
    }
  }

  private static int parseBoundedInt(String value, String name, int defaultValue, int minimum, int maximum)
  {
    if (value == null)
    {
      return defaultValue;
    }

    try
    {
      int result = Integer.parseInt(value);
      if (result < minimum || maximum != CDORestConfiguration.UNLIMITED && result > maximum)
      {
        throw new NumberFormatException();
      }

      return result;
    }
    catch (NumberFormatException ex)
    {
      String upperBound = maximum == CDORestConfiguration.UNLIMITED ? "unlimited" : Integer.toString(maximum);
      throw new CDORestException(400, "invalid-parameter", "The " + name + " parameter must be between " + minimum + " and " + upperBound + ".");
    }
  }

  private static boolean parseOptionalBoolean(String value, String name, boolean defaultValue)
  {
    if (value == null)
    {
      return defaultValue;
    }

    if ("true".equalsIgnoreCase(value)) //$NON-NLS-1$
    {
      return true;
    }

    if ("false".equalsIgnoreCase(value)) //$NON-NLS-1$
    {
      return false;
    }

    throw new CDORestException(400, "invalid-" + name, "The " + name + " query parameter must be true or false."); //$NON-NLS-1$
  }

  private static String requiredQuery(Map<String, String> query, String name)
  {
    String value = query.get(name);
    if (value == null || value.isEmpty())
    {
      throw new CDORestException(400, "missing-query-parameter", "The '" + name + "' query parameter must be a non-empty string."); //$NON-NLS-1$ //$NON-NLS-2$
    }

    return value;
  }

  private static CDOBranchPoint resolveComparisonPoint(InternalRepository repository, String branchName, String timeStampValue, String parameterName)
  {
    CDOBranch branch;

    try
    {
      branch = repository.getBranchManager().getBranch(branchName);
    }
    catch (CDOBranchDoesNotExistException ex)
    {
      branch = null;
    }

    if (branch == null)
    {
      throw new CDORestException(404, "unknown-branch", "A selected change-set branch does not exist."); //$NON-NLS-1$
    }

    CDOBranchPoint head = RepositoryRequestContext.currentHead(repository, branch);
    long headTimeStamp = head.getTimeStamp();
    long timeStamp = headTimeStamp;
    if (timeStampValue != null)
    {
      if (timeStampValue.isEmpty())
      {
        throw new CDORestException(400, "invalid-timestamp", "A branch-point timestamp must be HEAD or a non-negative integer."); //$NON-NLS-1$
      }

      if (!"HEAD".equalsIgnoreCase(timeStampValue)) //$NON-NLS-1$
      {
        Long parsed = RestUtil.parseLong(timeStampValue, parameterName, 400);
        timeStamp = parsed.longValue();
      }
    }

    if (timeStamp < 0 || timeStamp > headTimeStamp)
    {
      throw new CDORestException(400, "invalid-branch-point", "A selected timestamp must lie between the branch base and its current head."); //$NON-NLS-1$
    }

    return branch.getPoint(timeStamp);
  }

  private static CDOBranchPoint resolveExplicitCommonMergeBase(InternalRepository repository, String branchName, String timeStampValue)
  {
    return resolveExplicitMergeBase(repository, branchName, timeStampValue, "baseTimestamp"); //$NON-NLS-1$
  }

  private static CDOBranchPoint resolveExplicitMergeBase(InternalRepository repository, String branchName, String timeStampValue, String parameterName)
  {
    if (timeStampValue == null || timeStampValue.isEmpty() || "HEAD".equalsIgnoreCase(timeStampValue)) //$NON-NLS-1$
    {
      throw new CDORestException(400, "missing-merge-coordinate", "An explicit merge base requires a concrete timestamp."); //$NON-NLS-1$
    }

    return resolveComparisonPoint(repository, branchName, timeStampValue, parameterName);
  }

  private static Long parseOptionalComparisonTimeStamp(String value, String parameterName)
  {
    if (value == null || "HEAD".equalsIgnoreCase(value)) //$NON-NLS-1$
    {
      return null;
    }

    if (value.isEmpty())
    {
      throw new CDORestException(400, "invalid-timestamp", "A branch-point timestamp must be HEAD or a non-negative integer."); //$NON-NLS-1$
    }

    Long parsed = RestUtil.parseLong(value, parameterName, 400);
    if (parsed.longValue() < 0)
    {
      throw new CDORestException(400, "invalid-timestamp", "A branch-point timestamp must not be negative."); //$NON-NLS-1$
    }

    return parsed;
  }

  private static String title(String code)
  {
    if ("unknown-repository".equals(code) || "unknown-branch".equals(code) || "unknown-object".equals(code) || "unknown-resource".equals(code))
    {
      return "Resource not found";
    }

    if ("conflict".equals(code) || "stale-revision".equals(code))
    {
      return "Conflict";
    }

    if ("internal-error".equals(code))
    {
      return "Internal Server Error";
    }

    return "Request cannot be processed";
  }

  /**
   * Writes an RFC 9457 Problem Details representation without disclosing an implementation stack trace.
   *
   * @param response the transport response adapter
   * @param status the HTTP status code
   * @param code the stable machine-readable problem code
   * @param detail the safe client-visible description
   * @throws IOException if the problem document cannot be streamed
   */
  public static void writeProblem(CDORestResponse response, int status, String code, String detail) throws IOException
  {
    response.setStatus(status);
    response.setHeader("Content-Type", "application/problem+json; charset=utf-8");
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("type", "https://eclipse.dev/cdo/problems/" + code);
    json.writeStringField("title", title(code));
    json.writeNumberField("status", status);
    json.writeStringField("detail", detail);
    json.writeStringField("code", code);
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Counts bytes as a request body is parsed without taking ownership of the HTTP stream.
   *
   * @author Eike Stepper
   */
  private static final class LimitedInputStream extends InputStream
  {
    private final InputStream delegate;

    private final int limit;

    private int count;

    public LimitedInputStream(InputStream delegate, int limit)
    {
      this.delegate = Objects.requireNonNull(delegate, "delegate"); //$NON-NLS-1$
      this.limit = limit;
    }

    @Override
    public int read() throws IOException
    {
      if (limit != CDORestConfiguration.UNLIMITED && count >= limit)
      {
        int extra = delegate.read();
        if (extra != -1)
        {
          throw new RequestTooLargeException();
        }

        return -1;
      }

      int value = delegate.read();
      if (value != -1)
      {
        ++count;
      }

      return value;
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException
    {
      if (length == 0)
      {
        return 0;
      }

      if (limit == CDORestConfiguration.UNLIMITED)
      {
        return delegate.read(bytes, offset, length);
      }

      int remaining = limit - count;
      if (remaining <= 0)
      {
        return read() == -1 ? -1 : 1;
      }

      int read = delegate.read(bytes, offset, Math.min(length, remaining));
      if (read > 0)
      {
        count += read;
      }

      return read;
    }

    @Override
    public void close()
    {
      // The HTTP transport owns the request stream.
    }
  }

  /**
   * Signals that a small JSON request exceeded its configured byte limit.
   *
   * @author Eike Stepper
   */
  private static final class RequestTooLargeException extends IOException
  {
    private static final long serialVersionUID = 1L;
  }

  /**
   * Coordinates one context creation without holding the dispatcher map monitor while a repository session is opened.
   *
   * @author Eike Stepper
   */
  private static final class ContextSlot
  {
    private final CompletableFuture<RepositoryContext> completion = new CompletableFuture<>();

    public ContextSlot()
    {
    }

    public boolean publish(RepositoryContext context)
    {
      return completion.complete(context);
    }

    public boolean matches(RepositoryContext context)
    {
      return !completion.isCompletedExceptionally() && completion.getNow(null) == context;
    }

    public void fail(Throwable failure)
    {
      completion.completeExceptionally(failure);
    }

    public RepositoryContext await()
    {
      try
      {
        return completion.join();
      }
      catch (CompletionException ex)
      {
        Throwable cause = ex.getCause();
        if (cause instanceof RuntimeException)
        {
          throw (RuntimeException)cause;
        }

        if (cause instanceof Error)
        {
          throw (Error)cause;
        }

        throw new IllegalStateException("The REST repository context could not be created", cause); //$NON-NLS-1$
      }
    }

    public void close()
    {
      completion.completeExceptionally(new IllegalStateException("The REST repository context is no longer available")); //$NON-NLS-1$
      completion.thenAccept(RepositoryContext::close);
    }
  }
}
