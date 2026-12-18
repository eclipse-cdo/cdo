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

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.commit.CDORevisionAvailabilityInfo;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import org.eclipse.net4j.util.om.monitor.Monitor;

import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.MergeDataResult;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares repository branch points using native CDO merge discovery and emits a commit-compatible REST document.
 *
 * @author Eike Stepper
 */
public final class ChangeSetService
{

  /**
   * Checks whether a revision provider represents an identity detached by a planned merge application.
   *
   * @param provider the destination revision provider
   * @param id the identity to check
   * @return {@code true} if the planned application detaches the identity
   */
  public static boolean isPlannedDetached(CDORevisionProvider provider, CDOID id)
  {
    return provider instanceof ApplicationDestinationProvider && ((ApplicationDestinationProvider)provider).isDetached(id);
  }

  private ChangeSetService()
  {
  }

  /**
   * Compares two stable branch points and writes native new, changed, and detached object differences.
   *
   * @param response the response receiving comparison metadata and an executable document when complete
   * @param context the authenticated repository request context
   * @param origin the starting state
   * @param destination the resulting state
   * @throws IOException if the response cannot be written
   */
  public static void writeChangeSet(CDORestResponse response, RepositoryRequestContext context, CDOBranchPoint origin, CDOBranchPoint destination)
      throws IOException
  {
    InternalRepository repository = context.getRepository();
    CDORevisionAvailabilityInfo originInfo = new CDORevisionAvailabilityInfo(origin, repository.getRevisionManager());
    CDORevisionAvailabilityInfo destinationInfo = new CDORevisionAvailabilityInfo(destination, repository.getRevisionManager());

    // Native merge-data loading is not interruptible by this REST request's work budget.
    MergeDataResult mergeData = repository.getMergeData2(destinationInfo, originInfo, null, null, new Monitor());
    Set<CDOID> affectedIDs = mergeData.getIDs();

    int configuredMaxAffected = context.getConfiguration().getMaxAffectedObjects();
    if (configuredMaxAffected != CDORestConfiguration.UNLIMITED && affectedIDs.size() > configuredMaxAffected)
    {
      writeIncomplete(response, origin, destination, "affected-object-limit"); //$NON-NLS-1$
      return;
    }

    int configuredMaxOperations = context.getConfiguration().getMaxOperations();
    int maxOperations = configuredMaxOperations;

    try
    {
      context.getWorkBudget().charge(affectedIDs.size());

      Map<CDOID, InternalCDORevision> originRevisions = CDOIDUtil.createMap();
      Map<CDOID, InternalCDORevision> destinationRevisions = CDOIDUtil.createMap();
      int maxCollectionSize = context.getConfiguration().getMaxCollectionLimit();

      for (CDOID id : affectedIDs)
      {
        context.getWorkBudget().chargeRevisionLookup();
        InternalCDORevision originRevision = (InternalCDORevision)originInfo.getRevision(id);

        context.getWorkBudget().chargeRevisionLookup();

        InternalCDORevision destinationRevision = (InternalCDORevision)destinationInfo.getRevision(id);
        if (originRevision != null)
        {
          originRevision = RevisionComparisonUtil.copyWithBoundedCollections(repository, originRevision, maxCollectionSize, context.getWorkBudget());
          if (originRevision == null)
          {
            writeIncomplete(response, origin, destination, "collection-limit"); //$NON-NLS-1$
            return;
          }

          originRevisions.put(id, originRevision);
        }

        if (destinationRevision != null)
        {
          destinationRevision = RevisionComparisonUtil.copyWithBoundedCollections(repository, destinationRevision, maxCollectionSize, context.getWorkBudget());
          if (destinationRevision == null)
          {
            writeIncomplete(response, origin, destination, "collection-limit"); //$NON-NLS-1$
            return;
          }

          destinationRevisions.put(id, destinationRevision);
        }
      }

      CDORevisionProvider originProvider = id -> originRevisions.get(id);
      CDORevisionProvider destinationProvider = id -> destinationRevisions.get(id);
      CDOChangeSetData data = CDORevisionUtil.createChangeSetData(affectedIDs, originProvider, destinationProvider);
      DocumentResult result = buildDocument(context, origin, destination, data, originProvider, destinationProvider, maxOperations, false);
      ChangeDocument document = result.document;
      List<String> limitations = result.limitations;
      boolean executable = limitations.isEmpty() && !document.getOperations().isEmpty();
      byte[] changeDocumentJSON = null;

      if (executable)
      {
        changeDocumentJSON = serializeDocument(context, document);
      }

      response.setStatus(200);
      response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
      int responseLimit = executable ? getMaxCalculationResponseBytes(context) : Integer.MAX_VALUE;
      BoundedOutputStream responseBuffer = new BoundedOutputStream(responseLimit, "calculation-response-size-limit"); //$NON-NLS-1$
      JsonGenerator json = JsonUtil.createGenerator(responseBuffer);
      json.writeStartObject();
      json.writeBooleanField("executable", executable); //$NON-NLS-1$
      writePoint(json, "origin", origin); //$NON-NLS-1$
      writePoint(json, "destination", destination); //$NON-NLS-1$
      json.writeFieldName("changeDocument"); //$NON-NLS-1$

      if (executable)
      {
        json.writeRawValue(new String(changeDocumentJSON, StandardCharsets.UTF_8));
      }
      else
      {
        json.writeNull();
      }

      if (!limitations.isEmpty())
      {
        json.writeArrayFieldStart("limitations"); //$NON-NLS-1$

        for (String limitation : limitations)
        {
          json.writeString(limitation);
        }

        json.writeEndArray();
      }

      json.writeEndObject();
      JsonUtil.finish(json);
      response.getOutputStream().write(responseBuffer.toByteArray());
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, origin, destination, ex.getLimitation());
    }
  }

  /**
   * Builds a commit-compatible document for a planned merge application.
   *
   * @param context the authenticated repository request context
   * @param origin the starting branch point
   * @param destination the resulting branch point
   * @param applicationPlan the planned merge result
   * @param originProvider revisions at the selected target point
   * @param identityProvider revisions at the source point
   * @param maxOperations the maximum number of document operations, or {@link CDORestConfiguration#UNLIMITED}
   * @return the generated document and any limitations that prevent its execution
   */
  public static DocumentResult buildDocument(RepositoryRequestContext context, CDOBranchPoint origin, CDOBranchPoint destination,
      MergeApplicationPlanner.ApplicationPlan applicationPlan, CDORevisionProvider originProvider, CDORevisionProvider identityProvider, int maxOperations)
  {
    context.getWorkBudget().charge(applicationPlan.getPlannedRevisions().size());
    CDOChangeSetData data = applicationPlan.getChangeSetData().copy();
    List<CDOIDAndVersion> replacementNewObjects = new ArrayList<>();

    for (CDOIDAndVersion key : data.getNewObjects())
    {
      InternalCDORevision identity = (InternalCDORevision)identityProvider.getRevision(key.getID());
      if (identity == null)
      {
        replacementNewObjects.add(key);
        continue;
      }

      InternalCDORevision createRevision = ((InternalCDORevision)key).copy();
      createRevision.setBranchPoint(identity.getBranch().getPoint(identity.getTimeStamp()));
      createRevision.setVersion(identity.getVersion());
      createRevision.setRevised(identity.getRevised());
      replacementNewObjects.add(createRevision);
    }

    data.getNewObjects().clear();
    data.getNewObjects().addAll(replacementNewObjects);

    for (MergeApplicationPlanner.PlannedRevision planned : applicationPlan.getPlannedRevisions().values())
    {
      if (planned.getClassification() != MergeApplicationPlanner.Classification.REATTACHED)
      {
        continue;
      }

      if (planned.getTargetRevision() != null && !(planned.getTargetRevision() instanceof DetachedCDORevision))
      {
        continue;
      }

      InternalCDORevision identity = (InternalCDORevision)identityProvider.getRevision(planned.getID());
      if (identity == null)
      {
        throw new CDORestException(409, "missing-identity-source", "The merge result does not provide a revision for a reattached identity."); //$NON-NLS-1$
      }

      InternalCDORevision createRevision = planned.getGoalRevision().copy();
      createRevision.setBranchPoint(identity.getBranch().getPoint(identity.getTimeStamp()));
      createRevision.setVersion(identity.getVersion());
      createRevision.setRevised(identity.getRevised());
      data.getNewObjects().removeIf(value -> value.getID().equals(planned.getID()));
      data.getChangedObjects().removeIf(value -> value.getID().equals(planned.getID()));
      data.getNewObjects().add(createRevision);
    }

    CDORevisionProvider destinationProvider = new ApplicationDestinationProvider(applicationPlan, originProvider);
    return buildDocument(context, origin, destination, data, originProvider, destinationProvider, maxOperations, true);
  }

  /**
   * Serializes a change document subject to the configured document size limits.
   *
   * @param context the authenticated repository request context
   * @param document the document to serialize
   * @return the serialized JSON bytes
   * @throws IOException if JSON serialization fails
   */
  public static byte[] serializeDocument(RepositoryRequestContext context, ChangeDocument document) throws IOException
  {
    BoundedOutputStream buffer = new BoundedOutputStream(getMaxDocumentBytes(context), "document-size-limit"); //$NON-NLS-1$
    JsonGenerator documentJSON = JsonUtil.createGenerator(buffer);
    ChangeDocumentWriter.write(documentJSON, document, context.getWorkBudget());
    JsonUtil.finish(documentJSON);
    return buffer.toByteArray();
  }

  /**
   * Returns the byte limit applied to complete calculation responses.
   *
   * @param context the authenticated repository request context
   * @return the configured response limit in bytes, or {@link Integer#MAX_VALUE} when unlimited
   */
  public static int getMaxCalculationResponseBytes(RepositoryRequestContext context)
  {
    return toByteLimit(context.getConfiguration().getMaxCalculationResponseBytes());
  }

  private static DocumentResult buildDocument(RepositoryRequestContext context, CDOBranchPoint origin, CDOBranchPoint destination, CDOChangeSetData data,
      CDORevisionProvider originProvider, CDORevisionProvider destinationProvider, int maxOperations, boolean allowOriginOwnerFallback)
  {
    context.getWorkBudget().charge(data.getNewObjects().size() + (long)data.getChangedObjects().size() + data.getDetachedObjects().size());
    ChangeDocument document = new ChangeDocument();
    List<String> limitations = new ArrayList<>();
    Set<CDOID> integratedIDs = new HashSet<>();

    List<CDOIDAndVersion> newObjects = new ArrayList<>(data.getNewObjects());
    newObjects.sort(Comparator.comparing(value -> JsonUtil.idString(value.getID())));
    List<CDORevisionKey> changedObjects = new ArrayList<>(data.getChangedObjects());
    changedObjects.sort(Comparator.comparing(value -> JsonUtil.idString(value.getID())));
    List<CDOIDAndVersion> detachedObjects = new ArrayList<>(data.getDetachedObjects());
    detachedObjects.sort(Comparator.comparing(value -> JsonUtil.idString(value.getID())));
    Map<CDOID, CDOID> parentCoveredChildren = getParentCoveredChildren(changedObjects, originProvider, destinationProvider, context.getWorkBudget(),
        context.getConfiguration().getMaxCollectionLimit());

    for (CDOIDAndVersion value : newObjects)
    {
      integratedIDs.add(value.getID());
    }

    for (CDOIDAndVersion value : newObjects)
    {
      context.getWorkBudget().charge(1);
      InternalCDORevision revision = (InternalCDORevision)value;
      context.getWorkBudget().chargeRevisionLookup();
      InternalCDORevision persistedRevision = context.getRevision(revision.getID(), destination);
      CDOBranchPoint authorizationPoint = destination;

      if (persistedRevision == null)
      {
        context.getWorkBudget().chargeRevisionLookup();
        persistedRevision = context.getRevision(revision.getID(), origin);
        authorizationPoint = origin;
      }

      if (persistedRevision == null)
      {
        limitations.add("dependency-not-present-at-destination:" + JsonUtil.idString(revision.getID())); //$NON-NLS-1$
        continue;
      }

      if (!context.getPermission(persistedRevision, authorizationPoint).isReadable())
      {
        throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision in this change set."); //$NON-NLS-1$
      }

      authorizeIntegratedDependencies(context, revision, origin, destination, integratedIDs, document, limitations);
      document.addOperation(maxOperations, "op", "create", "id", JsonUtil.idString(revision.getID()), "type", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          Map.of("package", revision.getEClass().getEPackage().getNsURI(), "name", revision.getEClass().getName()), //$NON-NLS-1$ //$NON-NLS-2$
          "identitySource", Map.of("branch", revision.getBranch().getPathName(), "timestamp", Long.valueOf(revision.getTimeStamp()), //$NON-NLS-1$ //$NON-NLS-2$
              "version", Integer.valueOf(revision.getVersion()))); //$NON-NLS-1$
    }

    for (CDORevisionKey value : changedObjects)
    {
      context.getWorkBudget().charge(1);
      CDORevisionDelta delta = (CDORevisionDelta)value;
      InternalCDORevision before = (InternalCDORevision)originProvider.getRevision(delta.getID());
      InternalCDORevision after = (InternalCDORevision)destinationProvider.getRevision(delta.getID());
      context.getWorkBudget().chargeRevisionLookup();
      InternalCDORevision persistedBefore = context.getRevision(delta.getID(), origin);
      context.getWorkBudget().chargeRevisionLookup();
      InternalCDORevision persistedAfter = context.getRevision(delta.getID(), destination);
      CDOBranchPoint afterAuthorizationPoint = destination;

      if (persistedAfter == null)
      {
        context.getWorkBudget().chargeRevisionLookup();
        persistedAfter = context.getRevision(delta.getID(), origin);
        afterAuthorizationPoint = origin;
      }

      if (before == null || after == null || persistedBefore == null || persistedAfter == null || !context.getPermission(persistedBefore, origin).isReadable()
          || !context.getPermission(persistedAfter, afterAuthorizationPoint).isReadable() || !context.getPermission(after, destination).isReadable())
      {
        throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision in this change set."); //$NON-NLS-1$
      }

      ChangeDocumentBuilder.Result result = ChangeDocumentBuilder.build(context, before, after, delta, after, destinationProvider, integratedIDs, origin,
          destination, parentCoveredChildren, allowOriginOwnerFallback);
      List<Map<String, Object>> operationsToAdd = result.getChangeDocument().getOperations();

      if (maxOperations != CDORestConfiguration.UNLIMITED && (long)document.getOperations().size() + operationsToAdd.size() > maxOperations)
      {
        limitations.add("operation-limit"); //$NON-NLS-1$
        break;
      }

      context.getWorkBudget().charge(operationsToAdd.size());
      document.getExpectedVersions().putAll(result.getChangeDocument().getExpectedVersions());
      document.getOperations().addAll(operationsToAdd);
      limitations.addAll(result.getLimitations());
    }

    for (CDOIDAndVersion key : detachedObjects)
    {
      context.getWorkBudget().charge(1);

      InternalCDORevision before = (InternalCDORevision)originProvider.getRevision(key.getID());
      if (before == null || !context.getPermission(before, origin).isReadable())
      {
        throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision in this change set."); //$NON-NLS-1$
      }

      ChangeDocumentBuilder.addDetachDependencies(context, before, origin, document, limitations);
      context.getWorkBudget().charge(1);
      document.addPrecondition(before);
      context.getWorkBudget().charge(1);
      document.addOperation(maxOperations, "op", "detach", "object", JsonUtil.idString(key.getID())); //$NON-NLS-1$ //$NON-NLS-2$
    }

    if (document.isOperationLimitExceeded() || maxOperations != CDORestConfiguration.UNLIMITED && document.getOperations().size() > maxOperations)
    {
      limitations.add("operation-limit"); //$NON-NLS-1$
    }

    if (document.getOperations().isEmpty() && limitations.isEmpty())
    {
      limitations.add("no-changes"); //$NON-NLS-1$
    }

    return new DocumentResult(document, limitations);
  }

  private static int getMaxDocumentBytes(RepositoryRequestContext context)
  {
    return minimumByteLimit(context.getConfiguration().getMaxRequestBytes(), context.getConfiguration().getMaxCalculationResponseBytes());
  }

  private static int minimumByteLimit(int first, int second)
  {
    if (first == CDORestConfiguration.UNLIMITED)
    {
      return toByteLimit(second);
    }

    if (second == CDORestConfiguration.UNLIMITED)
    {
      return first;
    }

    return Math.min(first, second);
  }

  private static int toByteLimit(int configuredLimit)
  {
    return configuredLimit == CDORestConfiguration.UNLIMITED ? Integer.MAX_VALUE : configuredLimit;
  }

  private static Map<CDOID, CDOID> getParentCoveredChildren(List<CDORevisionKey> changedObjects, CDORevisionProvider originProvider,
      CDORevisionProvider destinationProvider, RestWorkBudget workBudget, int maxCollectionSize)
  {
    Map<CDOID, CDOID> result = new HashMap<>();
    for (CDORevisionKey value : changedObjects)
    {
      CDORevisionDelta delta = (CDORevisionDelta)value;
      workBudget.charge(1);

      InternalCDORevision before = (InternalCDORevision)originProvider.getRevision(delta.getID());
      InternalCDORevision after = (InternalCDORevision)destinationProvider.getRevision(delta.getID());
      if (before == null || after == null)
      {
        continue;
      }

      for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
      {
        EStructuralFeature feature = featureDelta.getFeature();
        if (!(feature instanceof EReference) || !((EReference)feature).isContainment())
        {
          continue;
        }

        List<Object> destinationValues = containmentValues(after, feature, workBudget, maxCollectionSize);
        Set<Object> originValues = new HashSet<>(containmentValues(before, feature, workBudget, maxCollectionSize));

        for (Object childID : destinationValues)
        {
          workBudget.charge(1);
          if (childID instanceof CDOID && !originValues.contains(childID))
          {
            result.put((CDOID)childID, after.getID());
          }
        }
      }
    }

    return result;
  }

  private static List<Object> containmentValues(InternalCDORevision revision, EStructuralFeature feature, RestWorkBudget workBudget, int maxCollectionSize)
  {
    List<Object> result = new ArrayList<>();

    if (feature.isMany())
    {
      int size = revision.size(feature);
      workBudget.chargeCollection(size, maxCollectionSize);

      for (int i = 0; i < size; i++)
      {
        workBudget.charge(1);
        result.add(revision.data().get(feature, i));
      }
    }
    else
    {
      workBudget.charge(1);
      result.add(revision.data().getValue(feature));
    }

    return result;
  }

  private static void authorizeIntegratedDependencies(RepositoryRequestContext context, InternalCDORevision source, CDOBranchPoint origin,
      CDOBranchPoint destination, Set<CDOID> integratedIDs, ChangeDocument document, List<String> limitations)
  {
    InternalRepository repository = context.getRepository();
    context.getWorkBudget().charge(1);
    InternalCDORevision revision = source.copy();
    int maxCollectionSize = context.getConfiguration().getMaxCollectionLimit();

    for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
    {
      context.getWorkBudget().charge(1);

      if (!(feature instanceof EReference))
      {
        continue;
      }

      List<Object> values = new ArrayList<>();

      if (feature.isMany())
      {
        int size = revision.size(feature);
        context.getWorkBudget().chargeCollection(size, maxCollectionSize);

        if (size > 0)
        {
          repository.ensureChunk(revision, feature, 0, size);
        }

        CDOList list = revision.getListOrNull(feature);

        for (int i = 0; list != null && i < size; i++)
        {
          context.getWorkBudget().charge(1);

          if (!list.isLoadedAt(i))
          {
            limitations.add("revision-not-loaded"); //$NON-NLS-1$
            break;
          }

          values.add(list.get(i, false));
        }
      }
      else
      {
        context.getWorkBudget().charge(1);
        values.add(revision.getValue(feature));
      }

      for (Object value : values)
      {
        context.getWorkBudget().charge(1);

        if (!(value instanceof CDOID) || value instanceof CDOIDExternal || CDOIDUtil.isNull((CDOID)value) || integratedIDs.contains(value))
        {
          continue;
        }

        CDOID id = (CDOID)value;
        context.getWorkBudget().chargeRevisionLookup();

        InternalCDORevision destinationRevision = context.getRevision(id, destination);
        if (destinationRevision == null)
        {
          limitations.add("dependency-not-present-at-destination:" + JsonUtil.idString(id)); //$NON-NLS-1$
          continue;
        }

        if (!context.getPermission(destinationRevision, destination).isReadable())
        {
          throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision in this change set."); //$NON-NLS-1$
        }

        context.getWorkBudget().chargeRevisionLookup();

        InternalCDORevision originRevision = context.getRevision(id, origin);
        if (originRevision == null)
        {
          limitations.add("dependency-not-present-at-origin:" + JsonUtil.idString(id)); //$NON-NLS-1$
          continue;
        }

        if (!context.getPermission(originRevision, origin).isReadable())
        {
          throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision in this change set."); //$NON-NLS-1$
        }

        context.getWorkBudget().charge(1);
        document.addPrecondition(originRevision);
      }
    }
  }

  private static void writeIncomplete(CDORestResponse response, CDOBranchPoint origin, CDOBranchPoint destination, String limitation) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeBooleanField("executable", false); //$NON-NLS-1$
    writePoint(json, "origin", origin); //$NON-NLS-1$
    writePoint(json, "destination", destination); //$NON-NLS-1$
    json.writeNullField("changeDocument"); //$NON-NLS-1$
    json.writeArrayFieldStart("limitations"); //$NON-NLS-1$
    json.writeString(limitation);
    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private static void writePoint(JsonGenerator json, String name, CDOBranchPoint point) throws IOException
  {
    json.writeObjectFieldStart(name);
    json.writeStringField("branch", point.getBranch().getPathName()); //$NON-NLS-1$
    json.writeNumberField("timestamp", point.getTimeStamp()); //$NON-NLS-1$
    json.writeEndObject();
  }

  /**
   * Buffers a JSON document up to a fixed size and stops serialization when the configured response cap is reached.
   *
   * @author Eike Stepper
   */
  public static final class BoundedOutputStream extends OutputStream
  {
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private final int limit;

    private final String limitation;

    /**
     * Creates a bounded buffer that reports the supplied limitation when the size is exceeded.
     *
     * @param limit the maximum number of bytes
     * @param limitation the work-budget limitation to report
     */
    public BoundedOutputStream(int limit, String limitation)
    {
      this.limit = limit;
      this.limitation = limitation;
    }

    /**
     * Returns the bytes written to this buffer.
     *
     * @return the buffered bytes
     */
    public byte[] toByteArray()
    {
      return buffer.toByteArray();
    }

    @Override
    public void write(int value)
    {
      if (buffer.size() < limit)
      {
        buffer.write(value);
      }
      else
      {
        throw new RestWorkBudget.LimitExceededException(limitation);
      }
    }

    @Override
    public void write(byte[] bytes, int offset, int length)
    {
      int remaining = limit - buffer.size();
      if (length > remaining)
      {
        throw new RestWorkBudget.LimitExceededException(limitation);
      }

      buffer.write(bytes, offset, length);
    }
  }

  /**
   * Holds a generated change document and any limitations that prevent its execution.
   *
   * @author Eike Stepper
   */
  public static final class DocumentResult
  {
    private final ChangeDocument document;

    private final List<String> limitations;

    public DocumentResult(ChangeDocument document, List<String> limitations)
    {
      this.document = document;
      this.limitations = limitations;
    }

    /**
     * Returns the generated change document.
     *
     * @return the generated document
     */
    public ChangeDocument getDocument()
    {
      return document;
    }

    /**
     * Returns the limitations that prevent the generated document from being executed.
     *
     * @return the limitation identifiers
     */
    public List<String> getLimitations()
    {
      return limitations;
    }
  }

  /**
   * Resolves planned goals first, suppresses detached identities, and falls back only to selected-target survivors.
   *
   * @author Eike Stepper
   */
  private static final class ApplicationDestinationProvider implements CDORevisionProvider
  {
    private final MergeApplicationPlanner.ApplicationPlan applicationPlan;

    private final CDORevisionProvider selectedTargetProvider;

    public ApplicationDestinationProvider(MergeApplicationPlanner.ApplicationPlan applicationPlan, CDORevisionProvider selectedTargetProvider)
    {
      this.applicationPlan = applicationPlan;
      this.selectedTargetProvider = selectedTargetProvider;
    }

    @Override
    public CDORevision getRevision(CDOID id)
    {
      CDORevision revision = applicationPlan.getRevision(id);
      return applicationPlan.isDetached(id) ? null : revision != null ? revision : selectedTargetProvider.getRevision(id);
    }

    private boolean isDetached(CDOID id)
    {
      return applicationPlan.isDetached(id);
    }
  }
}
