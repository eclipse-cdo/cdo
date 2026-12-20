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

import org.eclipse.emf.cdo.common.CDOCommonRepository.IDGenerationLocation;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDGenerator;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.common.lob.CDOLobUtil;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.protocol.CDOProtocolConstants;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config.LookupMode;
import org.eclipse.emf.cdo.common.util.CDODuplicateResourceException;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.id.InternalCDOIDObject;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageUnit;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.server.ConcurrentResourceNamespaceChangeException;
import org.eclipse.emf.cdo.spi.server.InternalCommitContext;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalTransaction;

import org.eclipse.net4j.util.HexUtil;
import org.eclipse.net4j.util.om.monitor.Monitor;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Applies a bounded modification batch to copied revisions and submits the resulting new revisions, deltas, and
 * detachments through the repository's regular commit context. Canonical cached revisions are only read; every changed
 * existing revision is copied before mutation.
 *
 * @author Eike Stepper
 */
public final class GraphWriterService
{
  private final RepositoryRequestContext context;

  private final InternalRepository repository;

  private final JsonFactory jsonFactory;

  private final LobService lobService;

  private final Map<String, CDOID> temporaryIDs = new LinkedHashMap<>();

  private final Map<String, CDOID> resourcePathIDs = new LinkedHashMap<>();

  private final Map<CDOID, InternalCDORevision> newObjects = CDOIDUtil.createMap();

  private final Set<CDOID> attachedNewObjects = new HashSet<>();

  private final Map<CDOID, InternalCDORevision> changedObjects = CDOIDUtil.createMap();

  private final Map<CDOID, InternalCDORevision> originalObjects = CDOIDUtil.createMap();

  // Non-audited lookups always return the current head, so retain the exact revisions that satisfied preconditions.
  private final Map<CDOID, InternalCDORevision> validatedRevisions = CDOIDUtil.createMap();

  private final List<CDOID> detachedObjects = new ArrayList<>();

  private final Map<CDOID, EClass> detachedTypes = CDOIDUtil.createMap();

  private final List<CDOBranchVersion> detachedVersions = new ArrayList<>();

  private final Set<CDOID> detachedIDs = new HashSet<>();

  private final List<CDOLob<?>> stagedLobs = new ArrayList<>();

  private LobService.StageLease stagedLobLease;

  private final Map<CDOID, Set<EStructuralFeature>> touchedFeatures = CDOIDUtil.createMap();

  private int nextTemporaryID = 1;

  private boolean resourceNamespaceChanged;

  /**
   * Creates a graph writer for one established repository request context.
   *
   * @param context the repository, branch, and revision context
   */
  public GraphWriterService(RepositoryRequestContext context, LobService lobService)
  {
    this.context = context;
    this.lobService = lobService;
    repository = context.getRepository();
    int maxJsonDepth = context.getConfiguration().getMaxJsonDepth();
    int parserDepth = maxJsonDepth == CDORestConfiguration.UNLIMITED ? Integer.MAX_VALUE : maxJsonDepth;
    int maxRequestBytes = context.getConfiguration().getMaxRequestBytes();
    int parserLength = maxRequestBytes == CDORestConfiguration.UNLIMITED ? Integer.MAX_VALUE : maxRequestBytes;
    StreamReadConstraints constraints = StreamReadConstraints.builder().maxNestingDepth(parserDepth).maxStringLength(parserLength).maxNumberLength(parserLength)
        .build();
    jsonFactory = JsonFactory.builder().streamReadConstraints(constraints).build();
  }

  /**
   * Parses a bounded graph operation document and commits its native changes.
   *
   * @param input the request JSON stream
   * @param response the response to write
   * @throws IOException if request parsing or response serialization fails
   */
  public void commit(InputStream input, CDORestResponse response) throws IOException
  {
    commit(input, response, null, null);
  }

  /**
   * Commits a fully calculated merge while recording its exact native source and target branch points.
   *
   * @param input the executable merge document
   * @param response the response receiving commit results
   * @param mergeSource the exact merge source branch point to record
   * @param expectedTarget the selected target branch point that must still match this writer's context
   * @throws IOException if reading the document or writing the response fails
   */
  public void commitAuthoritativeMerge(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget)
      throws IOException
  {
    commitAuthoritativeMerge(input, response, mergeSource, expectedTarget, null);
  }

  /**
   * Commits a fully calculated merge with native source metadata and an optional caller comment.
   *
   * @param input the executable merge document
   * @param response the response receiving commit results
   * @param mergeSource the exact merge source branch point to record
   * @param expectedTarget the selected target branch point used by this writer
   * @param comment the optional commit comment
   * @throws IOException if reading the document or writing the response fails
   */
  public void commitAuthoritativeMerge(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment)
      throws IOException
  {
    commitAuthoritativeMerge(input, response, mergeSource, expectedTarget, comment, null, null, null, null, null);
  }

  /**
   * Commits a native merge and writes its complete API 1.1 application result.
   *
   * @param input the executable merge document
   * @param response the response receiving the application result
   * @param mergeSource the selected source branch point
   * @param expectedTarget the selected target branch point
   * @param comment the optional commit comment
   * @param baseMode the selected native base mode
   * @param base the common ancestor branch point
   * @param targetBase the effective target-side base
   * @param sourceBase the effective source-side base
   * @param resultBase the native merge result base
   * @throws IOException if reading the document or writing the response fails
   */
  public void commitAuthoritativeMerge(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment,
      String baseMode, CDOBranchPoint base, CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase) throws IOException
  {
    if (mergeSource == null || expectedTarget == null || !expectedTarget.getBranch().equals(context.getBranch()))
    {
      throw new IllegalArgumentException("An authoritative merge requires source and target points on the selected branches."); //$NON-NLS-1$
    }

    commit(input, response, mergeSource, expectedTarget, comment, baseMode, base, targetBase, sourceBase, resultBase);
  }

  private void commit(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget) throws IOException
  {
    commit(input, response, mergeSource, expectedTarget, null);
  }

  private void commit(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment) throws IOException
  {
    commit(input, response, mergeSource, expectedTarget, comment, null, null, null, null, null);
  }

  private void commit(InputStream input, CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment, String baseMode,
      CDOBranchPoint base, CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase) throws IOException
  {
    try (LobService.StageLease stageLease = lobService.retainStage(repository, context.getSession().getUserID()))
    {
      stagedLobLease = stageLease;
      Map<String, Object> document = readDocument(input);

      try
      {
        trackStagedLobs(document);

        Object operationValue = document.get("operations");
        if (!(operationValue instanceof List<?>))
        {
          throw new CDORestException(400, "invalid-batch", "A commit request must contain an operations array.");
        }

        List<?> operations = (List<?>)operationValue;

        int size = operations.size();
        int maxOperations = context.getConfiguration().getMaxOperations();
        if (size < 1 || maxOperations != CDORestConfiguration.UNLIMITED && size > maxOperations)
        {
          String limit = maxOperations == CDORestConfiguration.UNLIMITED ? "at least one" : "between 1 and " + maxOperations;
          throw new CDORestException(400, "invalid-batch", "A commit batch must contain " + limit + " operations.");
        }

        captureResourcePaths(operations, document.get("expectedVersions"));
        validateExpectedVersions(document.get("expectedVersions"));

        // Reserve IDs up front for forward references, while applying attachments and edits in request order.
        reserveNewObjects(operations);

        for (Object operation : operations)
        {
          Map<String, Object> values = requireObject(operation, "operation");

          String name = requiredString(values, "op");
          if ("create".equals(name))
          {
            create(values);
          }
          else
          {
            apply(values, name);
          }
        }

        commitChanges(response, mergeSource, expectedTarget, comment, baseMode, base, targetBase, sourceBase, resultBase);
      }
      finally
      {
        lobService.consume(stagedLobLease, stagedLobs);
        stagedLobLease = null;
      }
    }
  }

  private void trackStagedLobs(Object value)
  {
    if (value instanceof Map<?, ?>)
    {
      Map<?, ?> object = (Map<?, ?>)value;

      Object lobValue = object.get("$lob"); //$NON-NLS-1$
      if (lobValue instanceof Map<?, ?>)
      {
        Map<?, ?> metadata = (Map<?, ?>)lobValue;
        Object kindValue = metadata.get("kind"); //$NON-NLS-1$
        Object idValue = metadata.get("id"); //$NON-NLS-1$
        Object sizeValue = metadata.get("size"); //$NON-NLS-1$

        if (kindValue instanceof String && idValue instanceof String && ("blob".equals(kindValue) || "clob".equals(kindValue))) //$NON-NLS-1$ //$NON-NLS-2$
        {
          try
          {
            byte[] id = HexUtil.hexToBytes((String)idValue);
            longInteger(sizeValue, "size"); //$NON-NLS-1$

            CDOLob<?> staged = lobService.findStaged(stagedLobLease, (String)kindValue, id);
            if (staged != null)
            {
              stagedLobs.add(staged);
            }
          }
          catch (RuntimeException ex)
          {
            // Invalid references are handled by normal operation validation; no staged value can be identified.
          }
        }
      }

      for (Object child : object.values())
      {
        trackStagedLobs(child);
      }

      return;
    }

    if (value instanceof List<?>)
    {
      for (Object child : (List<?>)value)
      {
        trackStagedLobs(child);
      }
    }
  }

  private void captureResourcePaths(List<?> operations, Object expectedVersions)
  {
    Set<String> paths = new LinkedHashSet<>();

    for (Object operation : operations)
    {
      if (operation instanceof Map<?, ?>)
      {
        Map<?, ?> values = (Map<?, ?>)operation;

        collectPathIdentifier(values.get("object"), paths);
        collectPathIdentifier(values.get("container"), paths);
        collectPathIdentifier(values.get("resource"), paths);
        collectReferencePaths(values.get("value"), paths);
      }
    }

    if (expectedVersions instanceof Map<?, ?>)
    {
      for (Object key : ((Map<?, ?>)expectedVersions).keySet())
      {
        if (key instanceof String && ((String)key).startsWith("/"))
        {
          paths.add((String)key);
        }
      }
    }

    for (String path : paths)
    {
      InternalCDORevision revision = context.resolveResourcePath(path);
      if (revision == null)
      {
        throw new CDORestException(404, "unknown-resource", "A resource path in the batch does not exist in the pre-batch namespace.");
      }

      resourcePathIDs.put(path, revision.getID());
    }
  }

  private void collectPathIdentifier(Object value, Set<String> paths)
  {
    if (value instanceof String && ((String)value).startsWith("/"))
    {
      paths.add((String)value);
    }
  }

  private void collectReferencePaths(Object value, Set<String> paths)
  {
    if (value instanceof Map<?, ?>)
    {
      Map<?, ?> reference = (Map<?, ?>)value;

      if (reference.size() == 1 && reference.get("$ref") instanceof String)
      {
        collectPathIdentifier(reference.get("$ref"), paths);
      }
    }
    else if (value instanceof List<?>)
    {
      for (Object item : (List<?>)value)
      {
        if (item instanceof Map<?, ?>)
        {
          collectReferencePaths(item, paths);
        }
      }
    }
  }

  private Map<String, Object> readDocument(InputStream input) throws IOException
  {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    byte[] chunk = new byte[8192];
    long total = 0;
    int maxRequestBytes = context.getConfiguration().getMaxRequestBytes();
    int count;

    while (true)
    {
      int readLength = chunk.length;
      if (maxRequestBytes != CDORestConfiguration.UNLIMITED)
      {
        long remaining = maxRequestBytes - total;
        readLength = (int)Math.min(chunk.length, remaining + 1);
      }

      count = input.read(chunk, 0, readLength);
      if (count == -1)
      {
        break;
      }

      total += count;

      if (maxRequestBytes != CDORestConfiguration.UNLIMITED && total > maxRequestBytes)
      {
        throw new CDORestException(413, "request-too-large", "The commit request exceeds the configured request-size limit.");
      }

      buffer.write(chunk, 0, count);
    }

    if (total == 0)
    {
      throw new CDORestException(400, "invalid-json", "The commit request body is empty.");
    }

    try (JsonParser parser = jsonFactory.createParser(buffer.toByteArray()))
    {
      if (parser.nextToken() != JsonToken.START_OBJECT)
      {
        throw new CDORestException(400, "invalid-json", "The commit request must be a JSON object.");
      }

      Map<String, Object> result = new LinkedHashMap<>();

      while (parser.nextToken() != JsonToken.END_OBJECT)
      {
        if (parser.currentToken() != JsonToken.FIELD_NAME)
        {
          throw new CDORestException(400, "invalid-json", "The commit request contains an invalid JSON object.");
        }

        String name = parser.currentName();
        if (result.containsKey(name))
        {
          throw new CDORestException(400, "invalid-json", "The commit request contains a duplicate top-level field.");
        }

        JsonToken valueToken = parser.nextToken();

        if ("operations".equals(name) || "expectedVersions".equals(name))
        {
          int arrayLimit = "operations".equals(name) ? context.getConfiguration().getMaxOperations() : CDORestConfiguration.UNLIMITED;
          result.put(name, readJsonValue(parser, valueToken, arrayLimit));
        }
        else
        {
          throw new CDORestException(400, "invalid-batch", "The commit request contains an unsupported top-level field.");
        }
      }

      if (parser.nextToken() != null)
      {
        throw new CDORestException(400, "invalid-json", "The commit request contains trailing JSON data.");
      }

      return result;
    }
    catch (CDORestException ex)
    {
      throw ex;
    }
    catch (IOException ex)
    {
      throw new CDORestException(400, "invalid-json", "The commit request is not valid JSON.");
    }
  }

  private Object readJsonValue(JsonParser parser, JsonToken token, int arrayLimit) throws IOException
  {
    if (token == JsonToken.START_OBJECT)
    {
      Map<String, Object> result = new LinkedHashMap<>();

      while (parser.nextToken() != JsonToken.END_OBJECT)
      {
        if (parser.currentToken() != JsonToken.FIELD_NAME)
        {
          throw new CDORestException(400, "invalid-json", "The commit request contains an invalid JSON object.");
        }

        String name = parser.currentName();
        if (result.containsKey(name))
        {
          throw new CDORestException(400, "invalid-json", "The commit request contains a duplicate JSON field.");
        }

        result.put(name, readJsonValue(parser, parser.nextToken(), CDORestConfiguration.UNLIMITED));
      }

      return result;
    }

    if (token == JsonToken.START_ARRAY)
    {
      List<Object> result = new ArrayList<>();

      while (parser.nextToken() != JsonToken.END_ARRAY)
      {
        if (arrayLimit != CDORestConfiguration.UNLIMITED && result.size() >= arrayLimit)
        {
          throw new CDORestException(400, "invalid-batch", "A commit batch exceeds the configured operation limit.");
        }

        result.add(readJsonValue(parser, parser.currentToken(), CDORestConfiguration.UNLIMITED));
      }

      return result;
    }

    if (token == JsonToken.VALUE_STRING)
    {
      return parser.getText();
    }

    if (token == JsonToken.VALUE_NUMBER_INT)
    {
      return parser.getBigIntegerValue();
    }

    if (token == JsonToken.VALUE_NUMBER_FLOAT)
    {
      return parser.getDecimalValue();
    }

    if (token == JsonToken.VALUE_TRUE)
    {
      return Boolean.TRUE;
    }

    if (token == JsonToken.VALUE_FALSE)
    {
      return Boolean.FALSE;
    }

    if (token == JsonToken.VALUE_NULL)
    {
      return null;
    }

    throw new CDORestException(400, "invalid-json", "The commit request contains an unsupported JSON token.");
  }

  private void validateExpectedVersions(Object expectedVersions)
  {
    if (expectedVersions == null)
    {
      return;
    }

    Map<String, Object> versions = requireObject(expectedVersions, "expectedVersions");

    for (Map.Entry<String, Object> entry : versions.entrySet())
    {
      if (entry.getKey().startsWith("tmp:"))
      {
        throw new CDORestException(400, "invalid-version-precondition", "Version preconditions can identify only existing persistent objects.");
      }

      CDOID id = resolveID(entry.getKey());
      ensureNotDetached(id);

      InternalCDORevision revision = validatedRevisions.get(id);
      if (revision == null)
      {
        revision = context.getRevision(id);
        if (revision != null)
        {
          revision = revision.copy();
          validatedRevisions.put(id, revision);
        }
      }

      if (revision == null)
      {
        throw new CDORestException(404, "unknown-object", "An object named by expectedVersions does not exist.");
      }

      CDOBranchVersion expected = parseExpectedVersion(entry.getValue());
      if (revision.getVersion() != expected.getVersion() || revision.getBranch().getID() != expected.getBranch().getID())
      {
        throw new CDORestException(409, "stale-revision", "An object revision no longer matches its expected branch and version.");
      }
    }
  }

  private CDOBranchVersion parseExpectedVersion(Object value)
  {
    CDOBranch branch = context.getBranch();
    Object versionValue = value;

    if (value instanceof Map<?, ?>)
    {
      Map<?, ?> version = (Map<?, ?>)value;

      if (version.size() != 2 //
          || !version.containsKey("branch") //
          || !version.containsKey("version") //$NON-NLS-1$
          || !(version.get("branch") instanceof String) //
          || ((String)version.get("branch")).isEmpty()) //$NON-NLS-1$
      {
        throw new CDORestException(400, "invalid-version-precondition",
            "Expected revision objects must contain only a non-empty branch and an integer version.");
      }

      String branchName = (String)version.get("branch"); //$NON-NLS-1$
      branch = context.getRepository().getBranchManager().getBranch(branchName);
      if (branch == null)
      {
        throw new CDORestException(404, "unknown-branch", "A branch named by expectedVersions does not exist.");
      }

      versionValue = version.get("version"); //$NON-NLS-1$
    }

    if (!(versionValue instanceof BigInteger))
    {
      throw new CDORestException(400, "invalid-version-precondition", "Expected revision versions must be JSON integers.");
    }

    int versionNumber;

    try
    {
      versionNumber = ((BigInteger)versionValue).intValueExact();
    }
    catch (ArithmeticException ex)
    {
      throw new CDORestException(400, "invalid-version-precondition", "Expected revision versions must be whole numbers in range.");
    }

    if (versionNumber < 0)
    {
      throw new CDORestException(400, "invalid-version-precondition", "Expected revision versions must not be negative.");
    }

    return branch.getVersion(versionNumber);
  }

  private void reserveNewObjects(List<?> operations)
  {
    for (Object operation : operations)
    {
      Map<String, Object> values = requireObject(operation, "operation");

      String operationName = requiredString(values, "op");
      if (!"create".equals(operationName))
      {
        continue;
      }

      requireOnly(values, "op", "id", "type", "resource", "container", "feature", "identitySource");

      boolean hasResource = values.containsKey("resource");
      boolean hasContainer = values.containsKey("container");
      boolean hasFeature = values.containsKey("feature");
      if (hasContainer != hasFeature || hasResource && hasContainer)
      {
        throw new CDORestException(400, "invalid-operation", "A create operation must use either resource or container and feature.");
      }

      Map<String, Object> type = requireObject(values.get("type"), "type");
      requireOnly(type, "package", "name");

      String packageURI = requiredString(type, "package");
      String className = requiredString(type, "name");

      EPackage ePackage = repository.getPackageRegistry().getEPackage(packageURI);
      if (ePackage == null)
      {
        Object registeredPackage = EPackage.Registry.INSTANCE.get(packageURI);
        ePackage = registeredPackage instanceof EPackage ? (EPackage)registeredPackage : null;
      }

      if (ePackage == null && EresourcePackage.eNS_URI.equals(packageURI))
      {
        ePackage = EresourcePackage.eINSTANCE;
      }

      EClassifier classifier = ePackage == null ? null : ePackage.getEClassifier(className);
      EClass eClass = classifier instanceof EClass ? (EClass)classifier : null;
      if (eClass == null || eClass.isAbstract() || eClass.isInterface())
      {
        throw new CDORestException(422, "unknown-type", "The requested object type is not a concrete package type registered in this repository.");
      }

      String key = requiredString(values, "id");
      InternalCDORevision revision;

      if (values.containsKey("identitySource"))
      {
        CDOID id;

        try
        {
          id = CDOIDUtil.read(key);
        }
        catch (RuntimeException ex)
        {
          throw new CDORestException(422, "invalid-persistent-id", "An integrated object must name an existing persistent CDO object ID.");
        }

        if (!(id instanceof InternalCDOIDObject) //
            || id.isNull() //
            || id.isTemporary() //
            || id.isExternal() || !repository.getObjectIDTypes().contains(((InternalCDOIDObject)id).getSubType()))
        {
          throw new CDORestException(422, "invalid-persistent-id", "An integrated object must use a supported, permanent repository object ID.");
        }

        if (newObjects.containsKey(id))
        {
          throw new CDORestException(422, "duplicate-object-id", "A persistent object ID may be integrated only once per commit.");
        }

        Map<String, Object> source = requireObject(values.get("identitySource"), "identitySource");
        requireOnly(source, "branch", "timestamp", "version");
        String sourceBranchName = requiredString(source, "branch");
        long sourceTimeStamp = longInteger(source.get("timestamp"), "identitySource.timestamp");
        long sourceVersionValue = longInteger(source.get("version"), "identitySource.version");

        if (sourceVersionValue < 1 || sourceVersionValue > Integer.MAX_VALUE)
        {
          throw new CDORestException(400, "invalid-identity-source", "The source revision version must be a positive integer.");
        }

        int sourceVersion = (int)sourceVersionValue;
        CDOBranch sourceBranch = repository.getBranchManager().getBranch(sourceBranchName);

        if (sourceBranch == null || sourceTimeStamp < sourceBranch.getBase().getTimeStamp())
        {
          throw new CDORestException(422, "invalid-identity-source", "The identity source must identify an available branch point in this repository.");
        }

        CDOBranchPoint sourcePoint = sourceBranch.getPoint(sourceTimeStamp);
        InternalCDORevision sourceRevision = context.getRevision(id, sourcePoint);

        if (sourceRevision == null //
            || sourceRevision instanceof DetachedCDORevision //
            || sourceRevision.getVersion() != sourceVersion //
            || sourceRevision.getTimeStamp() != sourceTimeStamp)
        {
          throw new CDORestException(409, "identity-source-changed", "The identified persistent revision is not present at the declared source branch point.");
        }

        if (!sourceRevision.getEClass().getEPackage().getNsURI().equals(packageURI) || !sourceRevision.getEClass().getName().equals(className))
        {
          throw new CDORestException(422, "identity-classifier-mismatch", "The declared type does not match the authorized source revision classifier.");
        }

        if (!context.getPermission(sourceRevision, sourcePoint).isReadable())
        {
          throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read the declared persistent identity source.");
        }

        InternalCDORevision targetRevision = context.getRevision(id);
        if (targetRevision != null && !(targetRevision instanceof DetachedCDORevision))
        {
          throw new CDORestException(409, "identity-collision", "The persistent identity already has a live revision in the target branch.");
        }

        if (targetRevision instanceof DetachedCDORevision && !targetRevision.getEClass().equals(sourceRevision.getEClass()))
        {
          throw new CDORestException(409, "identity-classifier-mismatch", "A detached target identity cannot be reintroduced with a different classifier.");
        }

        revision = sourceRevision.copy();
        validateIntegratedCollections(revision);
        revision.setBranchPoint(context.getBranchPoint());
        revision.setVersion(targetRevision == null ? 0 : targetRevision.getVersion());
        revision.setRevised(CDORevision.UNSPECIFIED_DATE);
        newObjects.put(id, revision);
      }
      else
      {
        if (!key.startsWith("tmp:") || key.length() == 4 || temporaryIDs.containsKey(key))
        {
          throw new CDORestException(422, "invalid-temporary-id", "Ordinary created objects must use unique IDs beginning with 'tmp:'.");
        }

        CDOID tempID = CDOIDUtil.createTempObject(nextTemporaryID++);
        temporaryIDs.put(key, tempID);
        revision = (InternalCDORevision)repository.getRevisionManager().getFactory().createRevision(eClass);
        revision.setID(tempID);
        revision.setBranchPoint(context.getBranchPoint());
        newObjects.put(tempID, revision);
      }

      resourceNamespaceChanged |= revision.isResourceNode();
    }
  }

  private void validateIntegratedCollections(InternalCDORevision revision)
  {
    int maxCollectionSize = context.getConfiguration().getMaxCollectionLimit();
    if (maxCollectionSize == CDORestConfiguration.UNLIMITED)
    {
      maxCollectionSize = 10000;
    }

    for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
    {
      if (!feature.isMany())
      {
        continue;
      }

      int size = revision.size(feature);
      if (size > maxCollectionSize)
      {
        throw new CDORestException(413, "collection-limit", "An integrated source revision exceeds the configured collection limit.");
      }

      if (size > 0)
      {
        repository.ensureChunk(revision, feature, 0, size);
      }
    }
  }

  private void create(Map<String, Object> operation)
  {
    boolean hasResource = operation.containsKey("resource");
    boolean hasContainer = operation.containsKey("container");
    if (!hasResource && !hasContainer)
    {
      return;
    }

    String parentField = hasResource ? "resource" : "container";
    InternalCDORevision parent = mutableRevision(resolveID(asString(operation.get(parentField), parentField)));
    if (hasResource && !parent.isResource())
    {
      throw new CDORestException(422, "invalid-resource", "New objects can only use a CDO resource as their resource.");
    }

    String featureName = hasResource ? "contents" : requiredString(operation, "feature");
    EStructuralFeature containment = parent.getEClass().getEStructuralFeature(featureName);
    if (!(containment instanceof EReference) || !((EReference)containment).isContainment())
    {
      throw new CDORestException(422, "invalid-container", "A created object must be attached through a containment reference.");
    }

    InternalCDORevision revision = newObjects.get(resolveID(requiredString(operation, "id")));

    if (containment.isMany())
    {
      addReference(parent, containment, revision.getID(), currentSize(parent, containment));
    }
    else
    {
      EReference reference = (EReference)containment;

      Object current = parent.getValue(reference);
      CDOID oldID = current instanceof CDOID && !CDOIDUtil.isNull((CDOID)current) ? (CDOID)current : null;

      markFeature(parent, reference);
      changeReference(parent, reference, oldID, revision.getID());
      parent.setValue(reference, revision.getID());
    }
  }

  private void apply(Map<String, Object> operation, String name)
  {
    switch (name)
    {
    case "set":
      requireOnly(operation, "op", "object", "feature", "value");
      if (!operation.containsKey("value"))
      {
        throw new CDORestException(400, "invalid-operation", "A set operation requires a value field.");
      }

      set(operation);
      break;

    case "unset":
      requireOnly(operation, "op", "object", "feature");
      unset(operation);
      break;

    case "add":
      requireOnly(operation, "op", "object", "feature", "value", "index");
      if (!operation.containsKey("value"))
      {
        throw new CDORestException(400, "invalid-operation", "An add operation requires a value field.");
      }

      add(operation);
      break;

    case "remove":
      requireOnly(operation, "op", "object", "feature", "value", "index");
      if (operation.containsKey("index") == operation.containsKey("value"))
      {
        throw new CDORestException(400, "invalid-operation", "A remove operation requires exactly one of index or value.");
      }

      remove(operation);
      break;

    case "move":
      requireOnly(operation, "op", "object", "feature", "from", "to");
      move(operation);
      break;

    case "detach":
      requireOnly(operation, "op", "object");
      detach(operation);
      break;

    default:
      throw new CDORestException(422, "unknown-operation", "The commit batch contains an unsupported operation.");
    }
  }

  private void set(Map<String, Object> operation)
  {
    InternalCDORevision revision = targetRevision(operation);
    EStructuralFeature feature = feature(revision, operation);
    if (feature.isMany())
    {
      Object values = operation.get("value");
      if (!(values instanceof List<?>))
      {
        throw new CDORestException(422, "invalid-value", "Setting a many-valued feature requires a JSON array.");
      }

      clearFeature(revision, feature);

      List<?> newValues = (List<?>)values;
      if (newValues.isEmpty() && feature.isUnsettable())
      {
        // Creating the list records SET for an explicitly empty unsettable feature.
        revision.getOrCreateList(feature);
      }

      for (Object value : newValues)
      {
        addValue(revision, feature, value, currentSize(revision, feature));
      }
    }
    else
    {
      Object value = operation.get("value");

      if (feature instanceof EReference)
      {
        CDOID id = value == null ? null : referenceID(value);
        Object oldValue = revision.getValue(feature);
        CDOID oldID = oldValue instanceof CDOID && !CDOIDUtil.isNull((CDOID)oldValue) ? (CDOID)oldValue : null;
        changeReference(revision, (EReference)feature, oldID, id);
        revision.setValue(feature, value == null && feature.isUnsettable() ? CDORevisionData.NIL : id);
      }
      else
      {
        Object converted = convertAttribute(revision, (EAttribute)feature, value);

        if (revision.isResourceNode() && "name".equals(feature.getName()))
        {
          if (revision.getID().equals(repository.getRootResourceID()))
          {
            throw new CDORestException(422, "invalid-resource-name", "The repository root resource cannot be renamed.");
          }

          validateResourceNodeName(converted);
        }

        revision.setValue(feature, converted == null && feature.isUnsettable() ? CDORevisionData.NIL : converted);
      }
    }
  }

  private void unset(Map<String, Object> operation)
  {
    InternalCDORevision revision = targetRevision(operation);
    EStructuralFeature feature = feature(revision, operation);
    if (revision.isResourceNode() && "name".equals(feature.getName()))
    {
      throw new CDORestException(422, "invalid-resource-name", "A resource or folder name cannot be unset.");
    }

    if (feature instanceof EReference)
    {
      clearFeature(revision, feature);
      if (feature.isMany())
      {
        revision.unset(feature);
      }
    }
    else
    {
      revision.unset(feature);
    }
  }

  private void add(Map<String, Object> operation)
  {
    InternalCDORevision revision = targetRevision(operation);
    EStructuralFeature feature = feature(revision, operation);
    if (!feature.isMany())
    {
      throw new CDORestException(422, "invalid-operation", "The add operation requires a many-valued feature.");
    }

    Object indexValue = operation.get("index");
    int index = indexValue == null ? currentSize(revision, feature) : integer(indexValue, "index");
    addValue(revision, feature, operation.get("value"), index);
  }

  private void remove(Map<String, Object> operation)
  {
    InternalCDORevision revision = targetRevision(operation);
    EStructuralFeature feature = feature(revision, operation);
    if (!feature.isMany())
    {
      throw new CDORestException(422, "invalid-operation", "The remove operation requires a many-valued feature.");
    }

    List<Object> values = values(revision, feature);
    Object indexValue = operation.get("index");
    int index;

    if (indexValue != null)
    {
      index = integer(indexValue, "index");
    }
    else if (operation.containsKey("value"))
    {
      Object expected = feature instanceof EReference //
          ? referenceID(operation.get("value")) //
          : convertAttribute(revision, (EAttribute)feature, operation.get("value"));

      index = values.indexOf(expected);
      if (index < 0)
      {
        throw new CDORestException(422, "value-not-found", "The requested collection value does not exist.");
      }
    }
    else
    {
      throw new CDORestException(400, "invalid-operation", "The remove operation requires either index or value.");
    }

    if (index < 0 || index >= values.size())
    {
      throw new CDORestException(422, "invalid-operation", "The requested collection removal is outside the feature bounds.");
    }

    Object oldValue = values.get(index);

    if (feature instanceof EReference)
    {
      changeReference(revision, (EReference)feature, (CDOID)oldValue, null);
    }

    revision.remove(feature, index);
  }

  private void move(Map<String, Object> operation)
  {
    InternalCDORevision revision = targetRevision(operation);
    EStructuralFeature feature = feature(revision, operation);
    if (!feature.isMany() || !feature.isOrdered())
    {
      throw new CDORestException(422, "invalid-operation", "The move operation requires an ordered many-valued feature.");
    }

    int from = integer(operation.get("from"), "from");
    int to = integer(operation.get("to"), "to");
    int size = values(revision, feature).size();
    if (from < 0 || from >= size || to < 0 || to >= size)
    {
      throw new CDORestException(422, "invalid-operation", "The requested collection move is outside the feature bounds.");
    }

    revision.move(feature, to, from);
  }

  private void detach(Map<String, Object> operation)
  {
    CDOID id = resolveID(requiredString(operation, "object"));
    ensureNotDetached(id);

    if (id.equals(repository.getRootResourceID()))
    {
      throw new CDORestException(422, "invalid-detach", "The repository root resource cannot be detached.");
    }

    InternalCDORevision revision = mutableRevision(id);
    detachSubgraph(revision);
  }

  private void addValue(InternalCDORevision revision, EStructuralFeature feature, Object rawValue, int index)
  {
    List<Object> existingValues = values(revision, feature);

    int size = existingValues.size();
    if (index < 0 || index > size)
    {
      throw new CDORestException(422, "invalid-operation", "The requested collection insertion violates its bounds.");
    }

    Object value;
    if (feature instanceof EReference)
    {
      CDOID id = referenceID(rawValue);
      ensureReferenceType((EReference)feature, id);

      if (feature.isUnique() && existingValues.contains(id))
      {
        return;
      }
      value = id;
    }
    else
    {
      value = convertAttribute(revision, (EAttribute)feature, rawValue);

      if (feature.isUnique() && existingValues.contains(value))
      {
        return;
      }
    }

    if (feature.getUpperBound() != -1 && size >= feature.getUpperBound())
    {
      throw new CDORestException(422, "invalid-operation", "The requested collection insertion violates its bounds.");
    }

    if (feature instanceof EReference)
    {
      changeReference(revision, (EReference)feature, null, (CDOID)value);
    }

    revision.add(feature, index, value);
  }

  private void addReference(InternalCDORevision revision, EStructuralFeature feature, CDOID id, int index)
  {
    if (!(feature instanceof EReference))
    {
      throw new CDORestException(422, "invalid-resource", "The CDO resource contents feature is not a reference.");
    }

    List<Object> existingValues = values(revision, feature);
    int size = existingValues.size();
    if (index < 0 || index > size)
    {
      throw new CDORestException(422, "multiplicity-violation", "The resource contents feature cannot accept another object.");
    }

    EReference reference = (EReference)feature;
    ensureReferenceType(reference, id);

    if (reference.isUnique() && existingValues.contains(id))
    {
      return;
    }

    if (feature.getUpperBound() != -1 && size >= feature.getUpperBound())
    {
      throw new CDORestException(422, "multiplicity-violation", "The resource contents feature cannot accept another object.");
    }

    markFeature(revision, feature);
    changeReference(revision, reference, null, id);
    revision.add(feature, index, id);
  }

  private void clearFeature(InternalCDORevision revision, EStructuralFeature feature)
  {
    if (!feature.isMany())
    {
      Object oldValue = revision.getValue(feature);

      if (feature instanceof EReference && oldValue instanceof CDOID)
      {
        changeReference(revision, (EReference)feature, (CDOID)oldValue, null);
      }

      revision.unset(feature);
      return;
    }

    List<Object> values = values(revision, feature);

    for (int i = values.size() - 1; i >= 0; i--)
    {
      Object value = values.get(i);

      if (feature instanceof EReference && value instanceof CDOID)
      {
        changeReference(revision, (EReference)feature, (CDOID)value, null);
      }

      revision.remove(feature, i);
    }

  }

  private void changeReference(InternalCDORevision source, EReference reference, CDOID oldID, CDOID newID)
  {
    EReference opposite = reference.getEOpposite();

    if ((oldID instanceof CDOIDExternal || newID instanceof CDOIDExternal) && reference.isContainment())
    {
      throw new CDORestException(422, "unsupported-external-reference", "External references cannot be used for containment.");
    }

    if (opposite != null //
        && (!opposite.isChangeable() //
            || opposite.isDerived() //
            || !CDOModelUtil.getClassInfo(opposite.getEContainingClass()).isPersistent(opposite) //
            || opposite.isVolatile()))
    {
      throw new CDORestException(422, "unsupported-opposite", "The reference has an opposite feature that cannot be maintained through CDO revisions.");
    }

    if (oldID != null && CDOIDUtil.isNull(oldID))
    {
      oldID = null;
    }

    if (newID != null && CDOIDUtil.isNull(newID))
    {
      newID = null;
    }

    if (Objects.equals(oldID, newID))
    {
      return;
    }

    if (oldID != null)
    {
      if (oldID instanceof CDOIDExternal)
      {
        // External targets have no revision in this repository to update.
      }
      else if (reference.isContainment())
      {
        InternalCDORevision oldChild = mutableRevision(oldID);
        clearContainer(oldChild);
      }

      if (opposite != null && !(oldID instanceof CDOIDExternal))
      {
        updateOpposite(mutableRevision(oldID), opposite, source.getID(), false);

        if (opposite.isContainment())
        {
          clearContainer(source);
        }
      }
    }

    if (newID != null)
    {
      ensureReferenceType(reference, newID);

      if (reference.isContainment())
      {
        moveIntoContainer(mutableRevision(newID), source, reference);
      }

      if (opposite != null && !(newID instanceof CDOIDExternal))
      {
        if (opposite.isContainment())
        {
          moveIntoContainer(source, mutableRevision(newID), opposite);
        }

        updateOpposite(mutableRevision(newID), opposite, source.getID(), true);
      }
    }
  }

  private void updateOpposite(InternalCDORevision target, EReference opposite, CDOID sourceID, boolean add)
  {
    if (opposite.isMany())
    {
      markFeature(target, opposite);

      List<Object> values = values(target, opposite);
      int index = values.indexOf(sourceID);

      if (add && index < 0)
      {
        if (opposite.getUpperBound() != -1 && values.size() >= opposite.getUpperBound())
        {
          throw new CDORestException(422, "multiplicity-violation", "The opposite reference would exceed its upper bound.");
        }

        target.add(opposite, values.size(), sourceID);
      }
      else if (!add && index >= 0)
      {
        target.remove(opposite, index);
      }
    }
    else
    {
      markFeature(target, opposite);
      Object current = target.data().getValue(opposite);
      CDOID currentID = current instanceof CDOID && !CDOIDUtil.isNull((CDOID)current) ? (CDOID)current : null;

      if (add)
      {
        if (currentID != null && !currentID.equals(sourceID))
        {
          EReference sourceReference = opposite.getEOpposite();
          InternalCDORevision displacedSource = mutableRevision(currentID);
          removeOppositeValue(displacedSource, sourceReference, target.getID());
          changeReference(displacedSource, sourceReference, target.getID(), null);
        }

        target.setValue(opposite, sourceID);
      }
      else if (sourceID.equals(currentID))
      {
        target.setValue(opposite, null);
      }
    }
  }

  private void moveIntoContainer(InternalCDORevision child, InternalCDORevision parent, EReference containment)
  {
    resourceNamespaceChanged |= child.isResourceNode() || parent.isResourceNode();

    if (newObjects.containsKey(child.getID()))
    {
      attachedNewObjects.add(child.getID());
    }

    Object oldContainer = child.data().getContainerID();
    CDOID oldResource = child.data().getResourceID();

    boolean hasContainer = oldContainer instanceof CDOID && !CDOIDUtil.isNull((CDOID)oldContainer);
    boolean alreadyContained = hasContainer && oldContainer.equals(parent.getID())
        && CDORevisionData.calculateContainingReference(child.data().getContainerFeatureID(), child.getEClass(), parent.getEClass()) == containment;
    boolean alreadyInResource = parent.isResource() && !hasContainer && Objects.equals(oldResource, parent.getID());

    if (!alreadyContained && !alreadyInResource && (hasContainer || oldResource != null && !CDOIDUtil.isNull(oldResource)))
    {
      removeFromContainer(child);
    }

    if (!parent.isResource())
    {
      ensureAcyclicContainment(child, parent);
    }

    if (parent.isResource())
    {
      child.setResourceID(parent.getID());
      child.setContainerID(null);
      child.setContainerFeatureID(0);
    }
    else
    {
      child.setContainerID(parent.getID());
      child.setResourceID(null);
      child.setContainingReference(containment);
    }

    CDOID oldMembershipID = child.isResource() ? child.getID() : oldResource;
    CDOID newMembershipID = child.isResource() ? child.getID() : child.data().getResourceID();
    resourceNamespaceChanged |= !sameResourceID(oldMembershipID, newMembershipID);
  }

  private void clearContainer(InternalCDORevision child)
  {
    child.setContainerID(null);
    child.setContainerFeatureID(0);
    child.setResourceID(null);
  }

  private void removeFromContainer(InternalCDORevision child)
  {
    resourceNamespaceChanged |= child.isResourceNode();

    Object containerID = child.data().getContainerID();
    if (containerID instanceof CDOID && !CDOIDUtil.isNull((CDOID)containerID))
    {
      InternalCDORevision parent = mutableRevision((CDOID)containerID);
      EReference containingReference = CDORevisionData.calculateContainingReference(child.data().getContainerFeatureID(), child.getEClass(),
          parent.getEClass());
      if (containingReference != null)
      {
        markFeature(parent, containingReference);

        if (containingReference.isMany())
        {
          List<Object> values = values(parent, containingReference);
          int index = values.indexOf(child.getID());
          if (index >= 0)
          {
            parent.remove(containingReference, index);
          }
        }
        else
        {
          parent.setValue(containingReference, null);
        }

        EReference opposite = containingReference.getEOpposite();
        if (opposite != null)
        {
          removeOppositeValue(child, opposite, parent.getID());
        }
      }
    }
    else if (!CDOIDUtil.isNull(child.data().getResourceID()))
    {
      InternalCDORevision resource = mutableRevision(child.data().getResourceID());

      EStructuralFeature contents = resource.getEClass().getEStructuralFeature("contents");
      if (contents != null && contents.isMany())
      {
        markFeature(resource, contents);

        List<Object> values = values(resource, contents);
        int index = values.indexOf(child.getID());
        if (index >= 0)
        {
          resource.remove(contents, index);
        }
      }
    }

    clearContainer(child);
  }

  private void removeOppositeValue(InternalCDORevision revision, EReference opposite, CDOID value)
  {
    if (opposite.isMany())
    {
      List<Object> values = values(revision, opposite);
      int index = values.indexOf(value);
      if (index >= 0)
      {
        markFeature(revision, opposite);
        revision.remove(opposite, index);
      }
    }
    else
    {
      Object current = revision.getValue(opposite);
      if (value.equals(current))
      {
        markFeature(revision, opposite);
        revision.setValue(opposite, null);
      }
    }
  }

  private void ensureReferenceType(EReference feature, CDOID targetID)
  {
    if (targetID instanceof CDOIDExternal)
    {
      if (feature.isContainment())
      {
        throw new CDORestException(422, "unsupported-external-reference", "External references cannot be used for containment.");
      }

      return;
    }

    if (detachedIDs.contains(targetID))
    {
      throw new CDORestException(422, "invalid-reference", "A detached object cannot be used as a reference target in this batch.");
    }

    InternalCDORevision target = resolveRevision(targetID);
    if (target == null || feature.getEReferenceType() != EcorePackage.eINSTANCE.getEObject() && !feature.getEReferenceType().isSuperTypeOf(target.getEClass()))
    {
      throw new CDORestException(422, "invalid-reference", "A reference target does not exist or has an incompatible type.");
    }
  }

  private InternalCDORevision targetRevision(Map<String, Object> operation)
  {
    return mutableRevision(resolveID(requiredString(operation, "object")));
  }

  private InternalCDORevision mutableRevision(CDOID id)
  {
    ensureNotDetached(id);

    InternalCDORevision revision = newObjects.get(id);
    if (revision != null)
    {
      return revision;
    }

    revision = changedObjects.get(id);
    if (revision != null)
    {
      return revision;
    }

    InternalCDORevision original = validatedRevisions.get(id);
    if (original == null)
    {
      original = context.getRevision(id);
    }

    if (original == null)
    {
      throw new CDORestException(404, "unknown-object", "A commit operation names an object that does not exist.");
    }

    InternalCDORevision copy = original.copy();
    originalObjects.put(id, original);
    changedObjects.put(id, copy);
    return copy;
  }

  private InternalCDORevision resolveRevision(CDOID id)
  {
    if (detachedIDs.contains(id))
    {
      return null;
    }

    InternalCDORevision revision = newObjects.get(id);
    if (revision != null)
    {
      return revision;
    }

    revision = changedObjects.get(id);
    if (revision != null)
    {
      return revision;
    }

    revision = validatedRevisions.get(id);
    return revision == null ? context.getRevision(id) : revision;
  }

  private EStructuralFeature feature(InternalCDORevision revision, Map<String, Object> operation)
  {
    String name = requiredString(operation, "feature");
    EStructuralFeature feature = revision.getEClass().getEStructuralFeature(name);
    if (feature == null)
    {
      throw new CDORestException(422, "unknown-feature", "The requested feature does not exist on the object's type.");
    }

    if (!feature.isChangeable() || feature.isDerived() || !CDOModelUtil.getClassInfo(revision.getEClass()).isPersistent(feature) || feature.isVolatile())
    {
      throw new CDORestException(422, "immutable-feature", "The requested feature cannot be modified through CDO revisions.");
    }

    markFeature(revision, feature);
    resourceNamespaceChanged |= revision.isResourceNode();
    return feature;
  }

  private Object convertAttribute(InternalCDORevision target, EAttribute feature, Object value)
  {
    if (value == null)
    {
      return null;
    }

    EDataType dataType = feature.getEAttributeType();
    if (dataType.getInstanceClass() == CDOBlob.class || dataType.getInstanceClass() == CDOClob.class)
    {
      Map<String, Object> lobReference = requireObject(value, "large-object reference"); //$NON-NLS-1$
      if (lobReference.size() != 1 || !lobReference.containsKey("$lob")) //$NON-NLS-1$
      {
        throw new CDORestException(422, "invalid-lob-reference", "A large-object value must contain exactly one $lob object."); //$NON-NLS-1$
      }

      Map<String, Object> metadata = requireObject(lobReference.get("$lob"), "large-object metadata"); //$NON-NLS-1$
      requireOnly(metadata, "kind", "id", "size", "source"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
      String kind = requiredString(metadata, "kind"); //$NON-NLS-1$
      String expectedKind = dataType.getInstanceClass() == CDOBlob.class ? "blob" : "clob"; //$NON-NLS-1$
      if (!expectedKind.equals(kind))
      {
        throw new CDORestException(422, "invalid-lob-kind", "The large-object kind does not match the feature type."); //$NON-NLS-1$
      }

      byte[] id;
      try
      {
        id = HexUtil.hexToBytes(requiredString(metadata, "id")); //$NON-NLS-1$
      }
      catch (RuntimeException ex)
      {
        throw new CDORestException(422, "invalid-lob-id", "The large-object identifier is not valid hexadecimal."); //$NON-NLS-1$
      }

      long size = longInteger(metadata.get("size"), "size"); //$NON-NLS-1$
      if (id.length == 0 || size < 0)
      {
        throw new CDORestException(422, "invalid-lob-metadata", "The large-object identifier and size must be valid."); //$NON-NLS-1$
      }

      CDOLob<?> staged = lobService.findStaged(stagedLobLease, kind, id, size);
      CDOLob<?> lob = staged;
      if (lob == null)
      {
        authorizeLobSource(metadata, kind, id, size);
        List<byte[]> existing = new ArrayList<>();
        existing.add(id);
        repository.queryLobs(existing);
        if (existing.isEmpty())
        {
          throw new CDORestException(422, "lob-content-unavailable", "The referenced LOB must be uploaded or authorized by a readable source revision."); //$NON-NLS-1$
        }

        lob = "blob".equals(kind) ? CDOLobUtil.createBlob(id, size) : CDOLobUtil.createClob(id, size); //$NON-NLS-1$
      }
      else
      {
        stagedLobs.add(staged);
      }

      return lob;
    }

    if (dataType instanceof EEnum)
    {
      if (!(value instanceof String))
      {
        throw new CDORestException(422, "invalid-value", "Enumeration attributes require a literal string.");
      }

      EEnumLiteral literal = ((EEnum)dataType).getEEnumLiteralByLiteral((String)value);
      if (literal == null)
      {
        throw new CDORestException(422, "invalid-value", "The enumeration literal is not defined by the attribute's type."); //$NON-NLS-1$
      }

      return Integer.valueOf(literal.getValue());
    }

    if (dataType.getInstanceClass() == String.class)
    {
      if (!(value instanceof String))
      {
        throw new CDORestException(422, "invalid-value", "String attributes require a JSON string.");
      }

      return value;
    }

    if (dataType.getInstanceClass() == Boolean.class || dataType.getInstanceClass() == Boolean.TYPE)
    {
      if (!(value instanceof Boolean))
      {
        throw new CDORestException(422, "invalid-value", "Boolean attributes require a JSON boolean.");
      }

      return value;
    }

    if (value instanceof Number)
    {
      try
      {
        return EcoreUtil.createFromString(dataType, value.toString());
      }
      catch (RuntimeException ex)
      {
        throw new CDORestException(422, "invalid-value", "The numeric value is outside the attribute's supported range.");
      }
    }

    if (value instanceof String)
    {
      try
      {
        return EcoreUtil.createFromString(dataType, (String)value);
      }
      catch (RuntimeException ex)
      {
        throw new CDORestException(422, "invalid-value", "The value cannot be converted to the attribute's data type.");
      }
    }

    throw new CDORestException(422, "invalid-value", "The JSON value is not compatible with the attribute's data type.");
  }

  private void authorizeLobSource(Map<String, Object> metadata, String kind, byte[] id, long size)
  {
    Object sourceValue = metadata.get("source"); //$NON-NLS-1$
    if (sourceValue == null)
    {
      throw new CDORestException(403, "lob-source-required", "A stored LOB can be reused only when its source revision is readable."); //$NON-NLS-1$
    }

    Map<String, Object> source = requireObject(sourceValue, "large-object source"); //$NON-NLS-1$
    requireOnly(source, "object", "branch", "version", "feature", "index"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
    String objectID = requiredString(source, "object"); //$NON-NLS-1$
    String branch = requiredString(source, "branch"); //$NON-NLS-1$
    int version = integer(source.get("version"), "version"); //$NON-NLS-1$
    String featureName = requiredString(source, "feature"); //$NON-NLS-1$
    InternalCDORevision revision = ObjectRevisionService.getRevision(context, RestUtil.parseID(objectID), branch, version);

    if (!context.getPermission(revision).isReadable())
    {
      throw new CDORestException(403, "lob-source-access-denied", "The authenticated identity cannot read the LOB source revision."); //$NON-NLS-1$
    }

    EStructuralFeature sourceFeature = revision.getEClass().getEStructuralFeature(featureName);
    if (!(sourceFeature instanceof EAttribute)
        || ((EAttribute)sourceFeature).getEAttributeType().getInstanceClass() != ("blob".equals(kind) ? CDOBlob.class : CDOClob.class) //$NON-NLS-1$
        || !CDOModelUtil.getClassInfo(revision.getEClass()).isPersistent(sourceFeature) || sourceFeature.isDerived() || sourceFeature.isVolatile())
    {
      throw new CDORestException(422, "invalid-lob-source", "The source feature does not contain the claimed large-object kind."); //$NON-NLS-1$
    }

    Object sourceLOB;

    if (sourceFeature.isMany())
    {
      int index = integer(source.get("index"), "index"); //$NON-NLS-1$
      if (index < 0 || index >= revision.size(sourceFeature))
      {
        throw new CDORestException(422, "invalid-lob-source", "The source collection index is outside the feature bounds."); //$NON-NLS-1$
      }

      repository.ensureChunk(revision, sourceFeature, index, index + 1);
      CDOList values = revision.getListOrNull(sourceFeature);
      if (values == null || !values.isLoadedAt(index))
      {
        throw new CDORestException(422, "invalid-lob-source", "The source collection value could not be loaded."); //$NON-NLS-1$
      }

      sourceLOB = values.get(index, false);
    }
    else
    {
      if (source.containsKey("index")) //$NON-NLS-1$
      {
        throw new CDORestException(422, "invalid-lob-source", "A single-valued LOB source cannot specify an index."); //$NON-NLS-1$
      }

      sourceLOB = revision.getValue(sourceFeature);
    }

    if (!(sourceLOB instanceof CDOLob) || ((CDOLob<?>)sourceLOB).getSize() != size || !Arrays.equals(((CDOLob<?>)sourceLOB).getID(), id))
    {
      throw new CDORestException(422, "invalid-lob-source", "The source revision does not contain the claimed large-object identity and size."); //$NON-NLS-1$
    }
  }

  private CDOID referenceID(Object rawValue)
  {
    Map<String, Object> reference = requireObject(rawValue, "reference value");

    if (reference.size() == 1 && reference.get("$uri") instanceof String)
    {
      String uri = (String)reference.get("$uri");
      if (uri.isEmpty())
      {
        throw new CDORestException(422, "invalid-reference", "External reference URIs must not be empty.");
      }

      return CDOIDUtil.createExternal(uri);
    }

    if (reference.size() != 1 || !(reference.get("$ref") instanceof String))
    {
      throw new CDORestException(422, "invalid-reference", "References must use either the {$ref: objectId} or {$uri: uri} form.");
    }

    return resolveID((String)reference.get("$ref"));
  }

  private CDOID resolveID(String value)
  {
    if (value.startsWith("/"))
    {
      CDOID id = resourcePathIDs.get(value);
      if (id == null)
      {
        throw new CDORestException(400, "invalid-resource-path", "A resource path identifier was not captured before batch application.");
      }

      return id;
    }

    if (value.startsWith("tmp:"))
    {
      CDOID temporaryID = temporaryIDs.get(value);
      if (temporaryID == null)
      {
        throw new CDORestException(400, "invalid-object-id", "A temporary object ID is not declared by this batch.");
      }

      return temporaryID;
    }

    try
    {
      CDOID id = CDOIDUtil.read(value);
      if (CDOIDUtil.isNull(id))
      {
        throw new IllegalArgumentException();
      }

      return id;
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(400, "invalid-object-id", "An object ID in the batch is not a valid opaque CDO Object ID.");
    }
  }

  private List<Object> values(InternalCDORevision revision, EStructuralFeature feature)
  {
    if (!feature.isMany())
    {
      return Collections.singletonList(revision.getValue(feature));
    }

    int size = revision.size(feature);
    if (size > 0)
    {
      int chunkSize = context.getConfiguration().getRevisionReferenceChunk();
      if (chunkSize == CDORevision.UNCHUNKED)
      {
        repository.ensureChunk(revision, feature, 0, size);
      }
      else
      {
        for (int start = 0; start < size;)
        {
          int end = (int)Math.min(size, (long)start + chunkSize);
          repository.ensureChunk(revision, feature, start, end);
          start = end;
        }
      }
    }

    CDOList list = revision.getListOrNull(feature);
    if (size > 0 && list == null)
    {
      throw new CDORestException(500, "revision-not-loaded", "The repository did not load a modified collection.");
    }

    List<Object> result = new ArrayList<>(size);

    for (int i = 0; list != null && i < size; i++)
    {
      if (!list.isLoadedAt(i))
      {
        throw new CDORestException(500, "revision-not-loaded", "The repository did not load a modified collection.");
      }

      result.add(list.get(i, false));
    }

    return result;
  }

  private int currentSize(InternalCDORevision revision, EStructuralFeature feature)
  {
    return feature.isMany() ? revision.size(feature) : 1;
  }

  private void addClientIDMappings(InternalCommitContext commit)
  {
    if (repository.getIDGenerationLocation() != IDGenerationLocation.CLIENT || newObjects.isEmpty())
    {
      return;
    }

    Function<CDORevision, CDOID> idGenerator = repository.getIDGenerator();
    if (idGenerator == null && repository.getObjectIDTypes().contains(CDOID.ObjectType.UUID))
    {
      idGenerator = revision -> CDOIDGenerator.UUID.generateCDOID(null);
    }

    if (idGenerator == null)
    {
      throw new CDORestException(501, "unsupported-id-generation", "This repository requires client-assigned object IDs but has no compatible ID generator.");
    }

    Set<CDOID> assignedIDs = new HashSet<>();

    for (InternalCDORevision revision : newObjects.values())
    {
      if (!revision.getID().isTemporary())
      {
        continue;
      }

      CDOID id = idGenerator.apply(revision);
      if (!(id instanceof InternalCDOIDObject) //
          || CDOIDUtil.isNull(id) //
          || id.isTemporary() //
          || !repository.getObjectIDTypes().contains(((InternalCDOIDObject)id).getSubType()))
      {
        throw new CDORestException(501, "unsupported-id-generation", "The repository ID generator returned an unsupported object ID.");
      }

      if (!assignedIDs.add(id))
      {
        throw new CDORestException(500, "id-generation-failed", "The repository ID generator returned the same object ID more than once.");
      }

      // Client-assigned-ID stores don't allocate replacements for temporary IDs; register them so the normal commit
      // path rewrites both revision IDs and references before any store data is written.
      commit.addIDMapping(revision.getID(), id);
    }
  }

  private void commitChanges(CDORestResponse response, CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment, String baseMode,
      CDOBranchPoint base, CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase) throws IOException
  {
    prepareDetachedObjects();
    validateTouchedFeatures();

    List<InternalCDORevisionDelta> deltas = new ArrayList<>();

    for (Map.Entry<CDOID, InternalCDORevision> entry : changedObjects.entrySet())
    {
      Set<EStructuralFeature> features = touchedFeatures.get(entry.getKey());
      if (features == null)
      {
        features = Collections.emptySet();
      }

      // The list delta analyzer uses its origin list as scratch; compare a copy and load only touched collections.
      InternalCDORevision comparisonOrigin = originalObjects.get(entry.getKey()).copy();

      for (EStructuralFeature feature : features)
      {
        if (feature.isMany())
        {
          values(comparisonOrigin, feature);
        }
      }

      InternalCDORevisionDelta delta = entry.getValue().compare(comparisonOrigin, features);
      if (delta != null && !delta.isEmpty())
      {
        deltas.add(delta);
      }
    }

    if (newObjects.isEmpty() && deltas.isEmpty() && detachedObjects.isEmpty())
    {
      throw new CDORestException(422, "empty-commit", "The modification batch does not change repository state.");
    }

    InternalTransaction transaction = context.openTransaction();
    long transactionTimeStamp = transaction.getTimeStamp();
    boolean staleMergeTarget = expectedTarget != null
        && (!transaction.getBranch().equals(expectedTarget.getBranch()) || (transactionTimeStamp == CDOBranchPoint.UNSPECIFIED_DATE
            ? !expectedTarget.equals(RepositoryRequestContext.currentHead(repository, expectedTarget.getBranch()))
            : transactionTimeStamp != expectedTarget.getTimeStamp()));
    if (staleMergeTarget)
    {
      throw new CDORestException(409, "stale-merge-target", "The target branch advanced after the merge result was calculated."); //$NON-NLS-1$
    }

    InternalCommitContext commit = transaction.createCommitContext();
    Set<InternalCDOPackageUnit> newPackageUnits = new HashSet<>();

    for (InternalCDORevision revision : newObjects.values())
    {
      CDOPackageUnit packageUnit = repository.getPackageRegistry().getPackageUnit(revision.getEClass().getEPackage());
      if (packageUnit.getState() == CDOPackageUnit.State.NEW)
      {
        newPackageUnits.add((InternalCDOPackageUnit)packageUnit);
      }
    }

    boolean success = false;
    CDOBranchPoint commitBranchPoint = null;
    long commitTimeStamp = 0;
    Map<CDOID, CDOID> idMappings = null;

    try
    {
      commit.preWrite();
      commit.setNewPackageUnits(newPackageUnits.toArray(new InternalCDOPackageUnit[newPackageUnits.size()]));
      commit.setNewObjects(newObjects.values().toArray(new InternalCDORevision[newObjects.size()]));
      commit.setDirtyObjectDeltas(deltas.toArray(new InternalCDORevisionDelta[deltas.size()]));
      commit.setDetachedObjects(detachedObjects.toArray(new CDOID[detachedObjects.size()]));
      commit.setDetachedObjectTypes(detachedTypes.isEmpty() ? null : detachedTypes);
      commit.setDetachedObjectVersions(detachedVersions.isEmpty() ? null : detachedVersions.toArray(new CDOBranchVersion[detachedVersions.size()]));
      addClientIDMappings(commit);
      commit.setUsingEcore(false);
      commit.setUsingEtypes(false);
      commit.setClearResourcePathCache(resourceNamespaceChanged);
      commit.setCommitComment(comment == null ? "CDO REST API " + RestUtil.API_VERSION : comment);

      if (mergeSource != null)
      {
        commit.setCommitMergeSource(mergeSource);
      }

      List<CDOLob<?>> commitLobs = collectCommitLobs();

      try
      {
        if (commitLobs.isEmpty())
        {
          repository.commit(commit, new Monitor());
        }
        else
        {
          try (LobService.LobTransfer transfer = lobService.createTransfer(repository, context.getSession().getUserID(), commitLobs, stagedLobLease))
          {
            commit.setLobs(transfer.getInput());
            repository.commit(commit, new Monitor());
          }
        }
      }
      catch (RuntimeException ex)
      {
        throwNamespaceFailure(ex);
        throw ex;
      }

      if (commit.getRollbackMessage() != null)
      {
        if (commit.getFailure() instanceof SecurityException)
        {
          throw new CDORestException(403, "write-access-denied", "The authenticated identity is not authorized to commit these changes."); //$NON-NLS-1$
        }

        throwNamespaceFailure(commit.getFailure());

        byte rollbackReason = commit.getRollbackReason();
        if (rollbackReason == CDOProtocolConstants.ROLLBACK_REASON_OPTIMISTIC_LOCKING || rollbackReason == CDOProtocolConstants.ROLLBACK_REASON_COMMIT_CONFLICT)
        {
          throw new CDORestException(409, "conflict", "The repository rejected the batch because it conflicts with the current repository state."); //$NON-NLS-1$
        }

        if (rollbackReason == CDOProtocolConstants.ROLLBACK_REASON_VALIDATION_ERROR)
        {
          throw new CDORestException(400, "invalid-commit", "The repository rejected the batch because its data failed validation."); //$NON-NLS-1$
        }

        if (rollbackReason == CDOProtocolConstants.ROLLBACK_REASON_UNKNOWN && commit.getFailure() != null)
        {
          throw new CDORestException(500, "commit-failed", "The repository could not persist the batch."); //$NON-NLS-1$
        }

        throw new CDORestException(409, "commit-rejected", "The repository rejected the batch."); //$NON-NLS-1$
      }

      success = true;
      commitBranchPoint = commit.getBranchPoint();
      commitTimeStamp = commit.getTimeStamp();

      Map<CDOID, CDOID> mappings = commit.getIDMappings();
      idMappings = mappings == null ? Collections.emptyMap() : new LinkedHashMap<>(mappings);
    }
    finally
    {
      commit.postCommit(success);
    }

    context.closeTransaction();

    writeCommitResult(response, commitBranchPoint, commitTimeStamp, idMappings, mergeSource, expectedTarget, comment, baseMode, base, targetBase, sourceBase,
        resultBase);
  }

  private void throwNamespaceFailure(Throwable failure)
  {
    for (Throwable cause = failure; cause != null; cause = cause.getCause())
    {
      if (cause instanceof CDODuplicateResourceException)
      {
        throw new CDORestException(409, "duplicate-resource", "The resource namespace already contains a node with that name.");
      }

      if (cause instanceof ConcurrentResourceNamespaceChangeException)
      {
        throw new CDORestException(409, "conflict", "The resource namespace changed concurrently while the batch was being committed.");
      }
    }
  }

  private List<CDOLob<?>> collectCommitLobs()
  {
    List<CDOLob<?>> result = new ArrayList<>();

    for (InternalCDORevision revision : newObjects.values())
    {
      for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
      {
        if (isLobFeature(feature))
        {
          collectLobs(revision, feature, result);
        }
      }
    }

    for (Map.Entry<CDOID, InternalCDORevision> entry : changedObjects.entrySet())
    {
      Set<EStructuralFeature> features = touchedFeatures.get(entry.getKey());
      if (features != null)
      {
        for (EStructuralFeature feature : features)
        {
          if (isLobFeature(feature))
          {
            collectLobs(entry.getValue(), feature, result);
          }
        }
      }
    }

    return result;
  }

  private void writeCommitResult(CDORestResponse response, CDOBranchPoint branchPoint, long commitTimeStamp, Map<CDOID, CDOID> mappings,
      CDOBranchPoint mergeSource, CDOBranchPoint expectedTarget, String comment, String baseMode, CDOBranchPoint base, CDOBranchPoint targetBase,
      CDOBranchPoint sourceBase, CDOBranchPoint resultBase) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();

    if (mergeSource != null)
    {
      json.writeStringField("status", "applied"); //$NON-NLS-1$
      json.writeFieldName("source"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, mergeSource);
      json.writeFieldName("target"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, expectedTarget);
      json.writeStringField("baseMode", baseMode); //$NON-NLS-1$

      if (comment != null)
      {
        json.writeStringField("comment", comment); //$NON-NLS-1$
      }

      writeMergePoint(json, "base", base); //$NON-NLS-1$
      writeMergePoint(json, "targetBase", targetBase); //$NON-NLS-1$
      writeMergePoint(json, "sourceBase", sourceBase); //$NON-NLS-1$
      writeMergePoint(json, "resultBase", resultBase); //$NON-NLS-1$
      json.writeObjectFieldStart("commit"); //$NON-NLS-1$
      json.writeFieldName("branchPoint"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, branchPoint.getBranch().getPoint(commitTimeStamp));
    }
    else
    {
      json.writeStringField("branch", branchPoint.getBranch().getPathName()); //$NON-NLS-1$
      json.writeNumberField("timestamp", commitTimeStamp); //$NON-NLS-1$
      json.writeFieldName("branchPoint"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, branchPoint.getBranch().getPoint(commitTimeStamp));
    }

    json.writeObjectFieldStart("idMappings");

    if (mappings != null)
    {
      for (Map.Entry<String, CDOID> entry : temporaryIDs.entrySet())
      {
        CDOID permanentID = mappings.get(entry.getValue());
        if (permanentID != null)
        {
          json.writeStringField(entry.getKey(), JsonUtil.idString(permanentID));
        }
      }
    }

    json.writeEndObject();
    json.writeArrayFieldStart("revisions");

    Config config = new Config(LookupMode.CACHE_THEN_LOADER, CDORevision.DEPTH_NONE, false, context.getConfiguration().getRevisionReferenceChunk());

    for (CDOID id : changedObjects.keySet())
    {
      CDOID permanentID = mappings.getOrDefault(id, id);

      CDORevision revision = repository.getRevisionManager().getRevision(permanentID, branchPoint, config);
      if (revision != null)
      {
        json.writeStartObject();

        if (mergeSource == null)
        {
          json.writeStringField("id", JsonUtil.idString(permanentID));
          json.writeNumberField("version", revision.getVersion());
          json.writeStringField("branch", revision.getBranch().getPathName());
        }

        writeRevisionIdentity(json, permanentID, revision, mergeSource != null);
        json.writeEndObject();
      }
    }

    for (Map.Entry<CDOID, CDOID> entry : mappings.entrySet())
    {
      CDORevision revision = repository.getRevisionManager().getRevision(entry.getValue(), branchPoint, config);
      if (revision != null)
      {
        json.writeStartObject();

        if (mergeSource == null)
        {
          json.writeStringField("id", JsonUtil.idString(entry.getValue()));
          json.writeNumberField("version", revision.getVersion());
          json.writeStringField("branch", revision.getBranch().getPathName());
        }

        writeRevisionIdentity(json, entry.getValue(), revision, mergeSource != null);
        json.writeEndObject();
      }
    }

    json.writeEndArray();

    if (mergeSource != null)
    {
      json.writeEndObject();
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private void ensureNotDetached(CDOID id)
  {
    if (detachedIDs.contains(id))
    {
      throw new CDORestException(422, "invalid-detach", "An object already detached in this batch cannot be used again.");
    }
  }

  private void prepareDetachedObjects()
  {
    List<CDOID> createdDetached = new ArrayList<>();

    for (InternalCDORevision revision : newObjects.values())
    {
      if (attachedNewObjects.contains(revision.getID()) && isDetached(revision))
      {
        createdDetached.add(revision.getID());
      }
    }

    for (CDOID id : createdDetached)
    {
      InternalCDORevision revision = newObjects.get(id);
      if (revision != null)
      {
        detachSubgraph(revision);
      }
    }

    for (InternalCDORevision revision : newObjects.values())
    {
      if (isDetached(revision))
      {
        throw new CDORestException(422, "orphaned-object", "An object created in the batch must remain attached to a resource.");
      }

      if (revision.isResourceNode())
      {
        EStructuralFeature nameFeature = revision.getEClass().getEStructuralFeature("name");
        Object name = nameFeature == null ? null : revision.getValue(nameFeature);
        validateResourceNodeName(name);
      }
    }

    List<CDOID> detached = new ArrayList<>();

    for (Map.Entry<CDOID, InternalCDORevision> entry : originalObjects.entrySet())
    {
      InternalCDORevision revision = changedObjects.get(entry.getKey());
      if (revision != null && !isDetached(entry.getValue()) && isDetached(revision))
      {
        detached.add(entry.getKey());
      }
    }

    for (CDOID id : detached)
    {
      detachSubgraph(mutableRevision(id));
    }
  }

  private void detachSubgraph(InternalCDORevision root)
  {
    List<CDOID> subtree = new ArrayList<>();
    Set<CDOID> visited = new HashSet<>();

    Deque<CDOID> pending = new ArrayDeque<>();
    pending.addLast(root.getID());

    while (!pending.isEmpty())
    {
      CDOID id = pending.removeFirst();
      if (!visited.add(id) || detachedIDs.contains(id))
      {
        continue;
      }

      InternalCDORevision revision = mutableRevision(id);
      subtree.add(id);

      for (EStructuralFeature feature : revision.getEClass().getEAllStructuralFeatures())
      {
        if (feature instanceof EReference && ((EReference)feature).isContainment())
        {
          for (Object value : values(revision, feature))
          {
            if (value instanceof CDOID && !CDOIDUtil.isNull((CDOID)value))
            {
              pending.addLast((CDOID)value);
            }
          }
        }
      }
    }

    removeFromContainer(root);

    for (CDOID id : subtree)
    {
      markDetached(id);
    }
  }

  private void markDetached(CDOID id)
  {
    if (!detachedIDs.add(id))
    {
      return;
    }

    InternalCDORevision newObject = newObjects.remove(id);
    changedObjects.remove(id);
    InternalCDORevision original = originalObjects.remove(id);

    if (newObject != null)
    {
      return;
    }

    if (original == null)
    {
      original = validatedRevisions.get(id);
      if (original == null)
      {
        original = context.getRevision(id);
      }
    }

    if (original == null)
    {
      throw new CDORestException(404, "unknown-object", "A detached subgraph contains an object that does not exist.");
    }

    detachedObjects.add(id);
    detachedTypes.put(id, original.getEClass());
    detachedVersions.add(original.getBranch().getVersion(original.getVersion()));
  }

  private void ensureAcyclicContainment(InternalCDORevision child, InternalCDORevision parent)
  {
    CDOID childID = child.getID();
    Set<CDOID> seen = new HashSet<>();
    InternalCDORevision current = parent;

    while (current != null && seen.add(current.getID()))
    {
      if (childID.equals(current.getID()))
      {
        throw new CDORestException(422, "containment-cycle", "A containment change cannot make an object its own ancestor.");
      }

      Object containerID = current.data().getContainerID();
      current = containerID instanceof CDOID && !CDOIDUtil.isNull((CDOID)containerID) ? resolveRevision((CDOID)containerID) : null;
    }

    if (current != null)
    {
      throw new CDORestException(422, "containment-cycle", "The existing containment hierarchy contains a cycle.");
    }
  }

  private void validateTouchedFeatures()
  {
    for (Map.Entry<CDOID, Set<EStructuralFeature>> entry : touchedFeatures.entrySet())
    {
      InternalCDORevision revision = resolveRevision(entry.getKey());
      if (revision == null)
      {
        continue;
      }

      for (EStructuralFeature feature : entry.getValue())
      {
        if (!feature.isChangeable() || feature.isDerived() || !CDOModelUtil.getClassInfo(revision.getEClass()).isPersistent(feature) || feature.isVolatile())
        {
          continue;
        }

        int size = feature.isMany() ? revision.size(feature) : isSet(revision, feature) ? 1 : 0;
        validateMultiplicity(feature, size);
      }
    }

    for (InternalCDORevision revision : newObjects.values())
    {
      for (EStructuralFeature feature : revision.getEClass().getEAllStructuralFeatures())
      {
        if (!feature.isChangeable() || feature.isDerived() || !CDOModelUtil.getClassInfo(revision.getEClass()).isPersistent(feature) || feature.isVolatile())
        {
          continue;
        }

        int size = feature.isMany() ? revision.size(feature) : isSet(revision, feature) ? 1 : 0;
        validateMultiplicity(feature, size);
      }
    }
  }

  private void markFeature(InternalCDORevision revision, EStructuralFeature feature)
  {
    touchedFeatures.computeIfAbsent(revision.getID(), key -> new HashSet<>()).add(feature);
  }

  private static void writeRevisionIdentity(JsonGenerator json, CDOID objectID, CDORevision revision, boolean includeVersion) throws IOException
  {
    json.writeStringField("objectId", JsonUtil.idString(objectID)); //$NON-NLS-1$
    json.writeFieldName("branchPoint"); //$NON-NLS-1$
    BranchService.writeBranchPoint(json, revision.getBranch().getPoint(revision.getTimeStamp()));
  
    if (includeVersion)
    {
      json.writeNumberField("version", revision.getVersion()); //$NON-NLS-1$
    }
  }

  private static void writeMergePoint(JsonGenerator json, String name, CDOBranchPoint point) throws IOException
  {
    if (point != null)
    {
      json.writeFieldName(name);
      BranchService.writeBranchPoint(json, point);
    }
  }

  private static boolean isLobFeature(EStructuralFeature feature)
  {
    if (!(feature instanceof EAttribute))
    {
      return false;
    }

    Class<?> instanceClass = ((EAttribute)feature).getEAttributeType().getInstanceClass();
    return instanceClass == CDOBlob.class || instanceClass == CDOClob.class;
  }

  private static void collectLobs(InternalCDORevision revision, EStructuralFeature feature, List<CDOLob<?>> result)
  {
    if (!feature.isMany())
    {
      Object value = revision.getValue(feature);
      if (value instanceof CDOLob)
      {
        result.add((CDOLob<?>)value);
      }

      return;
    }

    CDOList values = revision.getListOrNull(feature);

    for (int i = 0; values != null && i < revision.size(feature); i++)
    {
      if (values.isLoadedAt(i) && values.get(i, false) instanceof CDOLob)
      {
        result.add((CDOLob<?>)values.get(i, false));
      }
    }
  }

  private static boolean sameResourceID(CDOID left, CDOID right)
  {
    boolean leftIsNull = CDOIDUtil.isNull(left);
    boolean rightIsNull = CDOIDUtil.isNull(right);
    return leftIsNull ? rightIsNull : !rightIsNull && left.equals(right);
  }

  private static void validateResourceNodeName(Object value)
  {
    if (!(value instanceof String))
    {
      throw new CDORestException(422, "invalid-resource-name", "Resource and folder names must be non-empty path segments.");
    }

    String name = (String)value;
    if (name.isEmpty() || ".".equals(name) || "..".equals(name) || name.indexOf('/') != -1)
    {
      throw new CDORestException(422, "invalid-resource-name", "Resource and folder names must be non-empty path segments other than '.' or '..'.");
    }
  }

  private static boolean isDetached(InternalCDORevision revision)
  {
    Object containerID = revision.getContainerID();
    CDOID resourceID = revision.getResourceID();
    return (!(containerID instanceof CDOID) || CDOIDUtil.isNull((CDOID)containerID)) && CDOIDUtil.isNull(resourceID);
  }

  private static void validateMultiplicity(EStructuralFeature feature, int size)
  {
    int upperBound = feature.getUpperBound();
    if (upperBound != -1 && size > feature.getUpperBound())
    {
      throw new CDORestException(422, "multiplicity-violation", "A graph modification violates a feature's upper bound.");
    }
  }

  private static boolean isSet(InternalCDORevision revision, EStructuralFeature feature)
  {
    Object value = revision.getValue(feature);
    return value != null && value != CDORevisionData.NIL;
  }

  private static void requireOnly(Map<String, Object> values, String... allowed)
  {
    for (String name : values.keySet())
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
        throw new CDORestException(400, "invalid-operation", "An operation contains an unsupported field.");
      }
    }
  }

  private static Map<String, Object> requireObject(Object value, String name)
  {
    if (!(value instanceof Map<?, ?>))
    {
      throw new CDORestException(400, "invalid-batch", "The " + name + " value must be a JSON object.");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>)value;
    return result;
  }

  private static String requiredString(Map<String, Object> values, String name)
  {
    Object value = values.get(name);
    if (!(value instanceof String) || ((String)value).isEmpty())
    {
      throw new CDORestException(400, "invalid-batch", "The " + name + " field must be a non-empty string.");
    }

    return (String)value;
  }

  private static String asString(Object value, String name)
  {
    if (!(value instanceof String) || ((String)value).isEmpty())
    {
      throw new CDORestException(400, "invalid-batch", "The " + name + " field must be a non-empty string.");
    }

    return (String)value;
  }

  private static int integer(Object value, String name)
  {
    if (!(value instanceof BigInteger))
    {
      throw new CDORestException(400, "invalid-operation", "The " + name + " field must be an integer.");
    }

    try
    {
      return ((BigInteger)value).intValueExact();
    }
    catch (ArithmeticException ex)
    {
      throw new CDORestException(400, "invalid-operation", "The " + name + " field must be an integer in range.");
    }
  }

  private static long longInteger(Object value, String name)
  {
    try
    {
      if (value instanceof BigInteger)
      {
        return ((BigInteger)value).longValueExact();
      }

      if (value instanceof BigDecimal)
      {
        return ((BigDecimal)value).longValueExact();
      }

      if (value instanceof Number)
      {
        return new BigDecimal(value.toString()).longValueExact();
      }
    }
    catch (ArithmeticException ex)
    {
      throw new CDORestException(400, "invalid-number", "The " + name + " value must be an integer in the supported range."); //$NON-NLS-1$ //$NON-NLS-2$
    }

    throw new CDORestException(400, "invalid-number", "The " + name + " value must be an integer."); //$NON-NLS-1$ //$NON-NLS-2$
  }
}
