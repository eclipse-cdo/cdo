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

import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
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
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;

import org.eclipse.net4j.util.lifecycle.Lifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URLDecoder;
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
  public static final String API_VERSION = "1.0.0";

  public static final String API_ROOT = "/api/cdo/v1";

  private static final Pattern REPOSITORY_NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}");

  private static final JsonFactory JSON_FACTORY = createJsonFactory();

  private final IRepositoryProvider repositoryProvider;

  private final CDORestConfiguration configuration;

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
  protected void doDeactivate() throws Exception
  {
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

    String alias = decodePathSegment(segments[2]);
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

    if (segments.length < 4)
    {
      throw new CDORestException(404, "not-found", "The requested REST endpoint does not exist.");
    }

    String resourceRoute = decodePathSegment(segments[3]);
    String branchName = query.get("branch");
    Long timeStamp = parseLong(query.get("timestamp"), "timestamp", 400);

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
        RevisionGraphReader reader = new RevisionGraphReader(context, parseGraphOptions(query));
        reader.writeResource(response, resourcePath == null ? "" : resourcePath);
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
      CDOID id = parseID(decodePathSegment(segments[4]));

      try (RepositoryRequestContext context = openRequestContext(repository, alias, branchName, timeStamp, userID, permissionManager))
      {
        new RevisionGraphReader(context, parseGraphOptions(query)).writeObject(response, id);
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
        new RevisionGraphWriter(context).commit(request.getBody(), response);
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
    JsonGenerator json = createGenerator(response.getOutputStream());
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
    writeNullableBoolean(json, "historicalRead", hasAuditingRepository());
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
    finish(json);
  }

  private void writeCapabilities(CDORestResponse response) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");
    JsonGenerator json = createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("version", API_VERSION);
    json.writeBooleanField("graphRead", true);
    json.writeBooleanField("graphWrite", true);
    json.writeBooleanField("branches", true);
    writeNullableBoolean(json, "historicalRead", hasAuditingRepository());
    json.writeBooleanField("repositoryEnumeration", supportsRepositoryEnumeration());
    json.writeBooleanField("resourceNamespace", true);
    json.writeBooleanField("resourceCreation", true);
    json.writeBooleanField("containedSubgraphDeletion", true);
    json.writeBooleanField("schemaRegistry", false);
    json.writeBooleanField("serverSentEvents", false);
    json.writeBooleanField("authentication", true);
    json.writeBooleanField("authorization", true);
    json.writeStringField("authenticationScope", "repository");
    json.writeObjectFieldStart("limits");
    json.writeNumberField("maxRequestBytes", configuration.getMaxRequestBytes());
    json.writeNumberField("maxOperations", configuration.getMaxOperations());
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
    json.writeEndObject();
    json.writeEndObject();
    finish(json);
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
    JsonGenerator json = createGenerator(response.getOutputStream());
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
    finish(json);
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
    JsonGenerator json = createGenerator(output);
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
    finish(json);
    return output.toByteArray();
  }

  private Boolean hasAuditingRepository()
  {
    try
    {
      for (String name : repositoryProvider.getRepositoryNames())
      {
        IRepository repository = repositoryProvider.getRepository(name);
        if (repository != null && repository.isSupportingAudits())
        {
          return Boolean.TRUE;
        }
      }

      return Boolean.FALSE;
    }
    catch (UnsupportedOperationException ex)
    {
      return null;
    }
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
      String name = decode(separator < 0 ? item : item.substring(0, separator));
      String encodedValue = separator < 0 ? "" : item.substring(separator + 1);
      String value = "path".equals(name) ? encodedValue.replace("+", "%2B") : decode(encodedValue);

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

  private static void writeNullableBoolean(JsonGenerator json, String field, Boolean value) throws IOException
  {
    if (value == null)
    {
      json.writeNullField(field);
    }
    else
    {
      json.writeBooleanField(field, value.booleanValue());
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

  private static CDOID parseID(String id)
  {
    try
    {
      CDOID cdoID = CDOIDUtil.read(id);
      if (cdoID == null || CDOIDUtil.isNull(cdoID))
      {
        throw new IllegalArgumentException();
      }

      return cdoID;
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(400, "invalid-object-id", "The object ID is not a valid opaque CDO Object ID.");
    }
  }

  private static Long parseLong(String value, String name, int status)
  {
    if (value == null)
    {
      return null;
    }

    try
    {
      long result = Long.parseLong(value);
      if (result < 0)
      {
        throw new NumberFormatException();
      }

      return Long.valueOf(result);
    }
    catch (NumberFormatException ex)
    {
      throw new CDORestException(status, "invalid-parameter", "The " + name + " parameter must be an integer.");
    }
  }

  private static String decode(String value)
  {
    try
    {
      return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
    }
    catch (Exception ex)
    {
      throw new CDORestException(400, "invalid-query", "The query string contains invalid percent encoding.");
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

  private static JsonFactory createJsonFactory()
  {
    JsonFactory factory = new JsonFactory();
    factory.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
    return factory;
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

  static String decodePathSegment(String value)
  {
    try
    {
      return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name());
    }
    catch (Exception ex)
    {
      throw new CDORestException(400, "invalid-path-encoding", "A path segment contains invalid percent encoding.");
    }
  }

  static JsonGenerator createGenerator(OutputStream output) throws IOException
  {
    return JSON_FACTORY.createGenerator(output);
  }

  static void finish(JsonGenerator json) throws IOException
  {
    try
    {
      json.flush();
    }
    finally
    {
      json.close();
    }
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
    JsonGenerator json = createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("type", "https://eclipse.dev/cdo/problems/" + code);
    json.writeStringField("title", title(code));
    json.writeNumberField("status", status);
    json.writeStringField("detail", detail);
    json.writeStringField("code", code);
    json.writeEndObject();
    finish(json);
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
