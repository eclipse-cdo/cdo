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
import org.eclipse.emf.cdo.common.id.CDOIDGenerator;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config.LookupMode;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.id.InternalCDOIDObject;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageUnit;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.server.InternalCommitContext;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalTransaction;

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
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
final class RevisionGraphWriter
{
  private final RepositoryRequestContext context;

  private final InternalRepository repository;

  private final JsonFactory jsonFactory;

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

  private final Map<CDOID, Set<EStructuralFeature>> touchedFeatures = CDOIDUtil.createMap();

  private int nextTemporaryID = 1;

  private boolean resourceNamespaceChanged;

  public RevisionGraphWriter(RepositoryRequestContext context)
  {
    this.context = context;
    repository = context.getRepository();
    int maxJsonDepth = context.getConfiguration().getMaxJsonDepth();
    int parserDepth = maxJsonDepth == CDORestConfiguration.UNLIMITED ? Integer.MAX_VALUE : maxJsonDepth;
    int maxRequestBytes = context.getConfiguration().getMaxRequestBytes();
    int parserLength = maxRequestBytes == CDORestConfiguration.UNLIMITED ? Integer.MAX_VALUE : maxRequestBytes;
    StreamReadConstraints constraints = StreamReadConstraints.builder().maxNestingDepth(parserDepth).maxStringLength(parserLength).maxNumberLength(parserLength)
        .build();
    jsonFactory = JsonFactory.builder().streamReadConstraints(constraints).build();
  }

  public void commit(InputStream input, CDORestResponse response) throws IOException
  {
    Map<String, Object> document = readDocument(input);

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

    commitChanges(response);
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

      if (version.size() != 2 || !version.containsKey("branch") || !version.containsKey("version") //$NON-NLS-1$
          || !(version.get("branch") instanceof String) || ((String)version.get("branch")).isEmpty()) //$NON-NLS-1$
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

      requireOnly(values, "op", "id", "type", "resource", "container", "feature");

      boolean hasResource = values.containsKey("resource");
      boolean hasContainer = values.containsKey("container");
      boolean hasFeature = values.containsKey("feature");
      if (hasContainer != hasFeature || hasResource && hasContainer)
      {
        throw new CDORestException(400, "invalid-operation", "A create operation must use either resource or container and feature.");
      }

      String key = requiredString(values, "id");
      if (!key.startsWith("tmp:") || key.length() == 4 || temporaryIDs.containsKey(key))
      {
        throw new CDORestException(422, "invalid-temporary-id", "Created objects must use unique IDs beginning with 'tmp:'.");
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

      CDOID tempID = CDOIDUtil.createTempObject(nextTemporaryID++);
      temporaryIDs.put(key, tempID);

      InternalCDORevision revision = (InternalCDORevision)repository.getRevisionManager().getFactory().createRevision(eClass);
      revision.setID(tempID);
      revision.setBranchPoint(context.getBranchPoint());

      newObjects.put(tempID, revision);
      resourceNamespaceChanged |= revision.isResourceNode();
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
        Object converted = convertAttribute((EAttribute)feature, value);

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
          : convertAttribute((EAttribute)feature, operation.get("value"));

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
      value = convertAttribute((EAttribute)feature, rawValue);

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
    if (opposite != null && (!opposite.isChangeable() || opposite.isDerived() || opposite.isTransient() || opposite.isVolatile()))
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
      if (reference.isContainment())
      {
        InternalCDORevision oldChild = mutableRevision(oldID);
        clearContainer(oldChild);
      }

      if (opposite != null)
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

      if (opposite != null)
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

    if (!feature.isChangeable() || feature.isDerived() || feature.isTransient() || feature.isVolatile())
    {
      throw new CDORestException(422, "immutable-feature", "The requested feature cannot be modified through CDO revisions.");
    }

    markFeature(revision, feature);
    resourceNamespaceChanged |= revision.isResourceNode();
    return feature;
  }

  private Object convertAttribute(EAttribute feature, Object value)
  {
    if (value == null)
    {
      return null;
    }

    EDataType dataType = feature.getEAttributeType();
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

  private CDOID referenceID(Object rawValue)
  {
    Map<String, Object> reference = requireObject(rawValue, "reference value");
    if (reference.size() != 1 || !(reference.get("$ref") instanceof String))
    {
      throw new CDORestException(422, "invalid-reference", "Object references must use the {$ref: objectId} form.");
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

  private void commitChanges(CDORestResponse response) throws IOException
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
      commit.setCommitComment("CDO REST API " + RestDispatcher.API_VERSION);

      try
      {
        repository.commit(commit, new Monitor());
      }
      catch (IllegalStateException ex)
      {
        String message = ex.getMessage();
        if (message != null && (message.startsWith("Duplicate resource:") || message.startsWith("Duplicate resource node in folder")))
        {
          throw new CDORestException(409, "duplicate-resource", "The resource namespace already contains a node with that name.");
        }

        if (message != null && message.startsWith("Concurrent resource namespace change"))
        {
          throw new CDORestException(409, "conflict", "The resource namespace changed concurrently while the batch was being committed.");
        }

        throw ex;
      }

      if (commit.getRollbackMessage() != null)
      {
        if (commit.getFailure() instanceof SecurityException)
        {
          throw new CDORestException(403, "write-access-denied", "The authenticated identity is not authorized to commit these changes."); //$NON-NLS-1$
        }

        throw new CDORestException(409, "conflict", "The repository rejected the batch because one or more revisions changed concurrently.");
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
    writeCommitResult(response, commitBranchPoint, commitTimeStamp, idMappings);
  }

  private void writeCommitResult(CDORestResponse response, CDOBranchPoint branchPoint, long commitTimeStamp, Map<CDOID, CDOID> mappings) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8");

    JsonGenerator json = RestDispatcher.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("branch", branchPoint.getBranch().getPathName());
    json.writeNumberField("timestamp", commitTimeStamp);
    json.writeObjectFieldStart("idMappings");

    if (mappings != null)
    {
      for (Map.Entry<String, CDOID> entry : temporaryIDs.entrySet())
      {
        CDOID permanentID = mappings.get(entry.getValue());
        if (permanentID != null)
        {
          json.writeStringField(entry.getKey(), idString(permanentID));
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
        json.writeStringField("id", idString(permanentID));
        json.writeNumberField("version", revision.getVersion());
        json.writeStringField("branch", revision.getBranch().getPathName());
        json.writeEndObject();
      }
    }

    for (Map.Entry<CDOID, CDOID> entry : mappings.entrySet())
    {
      CDORevision revision = repository.getRevisionManager().getRevision(entry.getValue(), branchPoint, config);
      if (revision != null)
      {
        json.writeStartObject();
        json.writeStringField("id", idString(entry.getValue()));
        json.writeNumberField("version", revision.getVersion());
        json.writeStringField("branch", revision.getBranch().getPathName());
        json.writeEndObject();
      }
    }

    json.writeEndArray();
    json.writeEndObject();
    RestDispatcher.finish(json);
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
        if (!feature.isChangeable() || feature.isDerived() || feature.isTransient() || feature.isVolatile())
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
        if (!feature.isChangeable() || feature.isDerived() || feature.isTransient() || feature.isVolatile())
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

  private static String idString(CDOID id)
  {
    StringBuilder builder = new StringBuilder();
    CDOIDUtil.write(builder, id);
    return builder.toString();
  }
}
