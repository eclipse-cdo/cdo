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
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.common.util.CDOCommonUtil;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.commit.CDORevisionAvailabilityInfo;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.transaction.CDOMerger.ConflictException;

import org.eclipse.net4j.util.om.monitor.Monitor;

import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.MergeDataResult;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger.ChangedInSourceAndDetachedInTargetConflict;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger.ChangedInSourceAndTargetConflict;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger.ChangedInTargetAndDetachedInSourceConflict;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger.Conflict;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Calculates native branch merges, exports target-relative REST commit documents, and applies complete results through
 * the atomic REST commit path when requested.
 *
 * @author Eike Stepper
 */
public final class MergeService
{
  private MergeService()
  {
  }

  /**
   * Calculates a native CDO merge between stable source and target branch points. The returned document, when
   * executable, is relative to the selected target and can be submitted unchanged to the REST commit endpoint.
   *
   * @param response the response receiving merge metadata and an executable document when applicable
   * @param context the authenticated request context for the target branch point
   * @param target the selected target state
   * @param source the selected source state
   * @throws IOException if the response cannot be written
   */
  public static void writeMerge(CDORestResponse response, RepositoryRequestContext context, CDOBranchPoint target, CDOBranchPoint source) throws IOException
  {
    writeMerge(response, context, target, source, null, null, null);
  }

  /**
   * Recalculates a merge with request-local conflict selections. No merge state is retained after this call.
   *
   * @param response the response receiving merge metadata and a document when all conflicts are resolved
   * @param context the authenticated request context for the target branch point
   * @param target the selected target state
   * @param source the selected source state
   * @param requestedBaseBranch the base branch supplied by a resolution request, or {@code null} for inspection
   * @param requestedBaseTimeStamp the base timestamp supplied by a resolution request
   * @param body the JSON resolution request body, or {@code null} for inspection
   * @throws IOException if the response or request body cannot be processed
   */
  public static void writeMerge(CDORestResponse response, RepositoryRequestContext context, CDOBranchPoint target, CDOBranchPoint source,
      String requestedBaseBranch, Long requestedBaseTimeStamp, InputStream body) throws IOException
  {
    CDOBranchPoint base = CDOBranchUtil.getAncestor(target, source);

    if (requestedBaseBranch != null)
    {
      InternalRepository repository = context.getRepository();
      CDOBranch branch = repository.getBranchManager().getBranch(requestedBaseBranch);
      CDOBranchPoint requestedBase = branch == null || requestedBaseTimeStamp == null ? null : branch.getPoint(requestedBaseTimeStamp.longValue());
      if (requestedBase == null || !CDOBranchUtil.isContainedBy(requestedBase, target) || !CDOBranchUtil.isContainedBy(requestedBase, source))
      {
        throw new CDORestException(409, "stale-merge-base", "The supplied common merge base is not contained by both selected branch points."); //$NON-NLS-1$
      }

      base = requestedBase;
    }

    writeMerge(response, context, target, source, base, base, "common", false, null, body); //$NON-NLS-1$
  }

  static void writeMerge(CDORestResponse response, RepositoryRequestContext context, CDOBranchPoint target, CDOBranchPoint source,
      CDOBranchPoint requestedTargetBase, CDOBranchPoint requestedSourceBase, String baseMode, boolean apply, GraphWriterService graphWriter, InputStream body)
      throws IOException
  {
    writeMerge(response, context, target, source, requestedTargetBase, requestedSourceBase, baseMode, apply, graphWriter, body, null);
  }

  static void writeMerge(CDORestResponse response, RepositoryRequestContext context, CDOBranchPoint target, CDOBranchPoint source,
      CDOBranchPoint requestedTargetBase, CDOBranchPoint requestedSourceBase, String baseMode, boolean apply, GraphWriterService graphWriter, InputStream body,
      String comment) throws IOException
  {
    InternalRepository repository = context.getRepository();
    boolean automatic = "auto".equals(baseMode); //$NON-NLS-1$
    CDOBranchPoint commonBase = CDOBranchUtil.getAncestor(target, source);

    if (!automatic && (!CDOBranchUtil.isContainedBy(requestedTargetBase, target) || !CDOBranchUtil.isContainedBy(requestedSourceBase, source)))
    {
      throw new CDORestException(400, "invalid-merge-base", "Each explicit merge base must be contained by its selected branch point."); //$NON-NLS-1$
    }

    Map<String, DefaultCDOMerger.ResolutionPreference> featureResolutions = new LinkedHashMap<>();
    Map<String, DefaultCDOMerger.ResolutionPreference> objectResolutions = new LinkedHashMap<>();

    if (body != null)
    {
      readResolutions(body, context, featureResolutions, objectResolutions);
    }

    CDORevisionAvailabilityInfo targetInfo = new CDORevisionAvailabilityInfo(target, repository.getRevisionManager());
    CDORevisionAvailabilityInfo sourceInfo = new CDORevisionAvailabilityInfo(source, repository.getRevisionManager());
    CDOBranchPoint targetBasePoint = automatic ? CDOBranchUtil.AUTO_BRANCH_POINT : requestedTargetBase;
    CDOBranchPoint sourceBasePoint = automatic ? CDOBranchUtil.AUTO_BRANCH_POINT : requestedSourceBase;
    CDORevisionAvailabilityInfo targetBaseInfo = new CDORevisionAvailabilityInfo(targetBasePoint, repository.getRevisionManager());
    CDORevisionAvailabilityInfo sourceBaseInfo = new CDORevisionAvailabilityInfo(sourceBasePoint, repository.getRevisionManager());

    // Native merge-data loading is not interruptible by this REST request's work budget.
    MergeDataResult mergeData = repository.getMergeData2(targetInfo, sourceInfo, targetBaseInfo, sourceBaseInfo, new Monitor());
    targetBasePoint = targetBaseInfo.getBranchPoint();
    sourceBasePoint = sourceBaseInfo.getBranchPoint();
    CDOBranchPoint resultBasePoint = mergeData.getResultBase() == null ? targetBasePoint : mergeData.getResultBase();
    Set<CDOID> affectedIDs = mergeData.getIDs();

    int configuredMaxAffected = context.getConfiguration().getMaxAffectedObjects();
    if (configuredMaxAffected != CDORestConfiguration.UNLIMITED && affectedIDs.size() > configuredMaxAffected)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, "affected-object-limit"); //$NON-NLS-1$
      return;
    }

    int configuredMaxOperations = context.getConfiguration().getMaxOperations();
    int maxOperations = configuredMaxOperations;

    try
    {
      context.getWorkBudget().charge(affectedIDs.size());
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    int configuredMaxCollectionSize = context.getConfiguration().getMaxCollectionLimit();
    int maxCollectionSize = configuredMaxCollectionSize;
    CDORevisionProvider targetProvider;
    CDORevisionProvider sourceProvider;

    try
    {
      targetProvider = copyProvider(repository, targetInfo, affectedIDs, maxCollectionSize, context);
      sourceProvider = copyProvider(repository, sourceInfo, affectedIDs, maxCollectionSize, context);
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    CDORevisionAvailabilityInfo resultBaseInfo = resultBasePoint.equals(targetBasePoint) ? targetBaseInfo
        : new CDORevisionAvailabilityInfo(resultBasePoint, repository.getRevisionManager());
    CDORevisionProvider targetBaseProvider;
    CDORevisionProvider sourceDataBaseProvider;
    CDORevisionProvider resultBaseProvider;

    try
    {
      targetBaseProvider = copyProvider(repository, targetBaseInfo, affectedIDs, maxCollectionSize, context);
      sourceDataBaseProvider = copyProvider(repository, sourceBaseInfo, affectedIDs, maxCollectionSize, context);
      resultBaseProvider = mergeData.getResultBase() == null ? targetBaseProvider
          : copyOnDemandProvider(repository, resultBaseInfo, context, resultBasePoint, maxCollectionSize);
      authorizeSelectedRevisions(context, source, target, targetBasePoint, sourceBasePoint, resultBasePoint, affectedIDs, sourceProvider, targetProvider,
          targetBaseProvider, sourceDataBaseProvider, resultBaseProvider);
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    CDOChangeSetData targetData = CDORevisionUtil.createChangeSetData(mergeData.getTargetIDs(), targetBaseProvider, targetProvider);
    CDOChangeSetData sourceData = CDORevisionUtil.createChangeSetData(mergeData.getSourceIDs(), sourceDataBaseProvider, sourceProvider);
    CDOChangeSet targetChanges = CDOCommonUtil.createCDOChangeSet(targetBasePoint, target, targetData, targetBaseProvider);
    CDOChangeSet sourceChanges = CDOCommonUtil.createCDOChangeSet(sourceBasePoint, source, sourceData, sourceDataBaseProvider);

    Set<String> usedResolutions = new HashSet<>();
    Set<CDOID> sourceSelectedIDs = new HashSet<>();

    DefaultCDOMerger.PerFeature.ManyValued merger = new DefaultCDOMerger.PerFeature.ManyValued()
    {
      @Override
      protected CDOFeatureDelta resolveChangedInSourceAndTargetConflict(CDOID id, EStructuralFeature feature, CDOFeatureDelta targetFeatureDelta,
          CDOFeatureDelta sourceFeatureDelta)
      {
        String key = featureKey(id, feature);
        DefaultCDOMerger.ResolutionPreference choice = featureResolutions.get(key);
        if (choice != null)
        {
          usedResolutions.add(key);
          return choice == DefaultCDOMerger.ResolutionPreference.SOURCE_OVER_TARGET ? sourceFeatureDelta : targetFeatureDelta;
        }

        return super.resolveChangedInSourceAndTargetConflict(id, feature, targetFeatureDelta, sourceFeatureDelta);
      }

      @Override
      protected Object changedInSourceAndDetachedInTarget(CDORevisionDelta sourceDelta)
      {
        return resolveObjectConflict(sourceDelta.getID(), sourceDelta, true);
      }

      @Override
      protected Object changedInTargetAndDetachedInSource(CDORevisionDelta targetDelta)
      {
        return resolveObjectConflict(targetDelta.getID(), targetDelta, false);
      }

      private Object resolveObjectConflict(CDOID id, CDORevisionDelta changedDelta, boolean sourceChanged)
      {
        String key = idKey(id);
        DefaultCDOMerger.ResolutionPreference choice = objectResolutions.get(key);
        if (choice == null)
        {
          return sourceChanged ? super.changedInSourceAndDetachedInTarget(changedDelta) : super.changedInTargetAndDetachedInSource(changedDelta);
        }

        usedResolutions.add(key);

        boolean chooseSource = choice == DefaultCDOMerger.ResolutionPreference.SOURCE_OVER_TARGET;
        boolean chooseChangedRevision = sourceChanged == chooseSource;
        if (chooseChangedRevision)
        {
          if (sourceChanged && chooseSource)
          {
            sourceSelectedIDs.add(id);
          }

          return changedDelta;
        }

        return id;
      }
    };

    CDOChangeSetData mergedGoal;

    try
    {
      if (!targetBasePoint.equals(sourceBasePoint))
      {
        mergedGoal = merger.merge(targetChanges, sourceChanges, targetBaseProvider, sourceDataBaseProvider, resultBaseProvider);
      }
      else
      {
        mergedGoal = merger.merge(targetChanges, sourceChanges);
      }
    }
    catch (ConflictException ex)
    {
      validateUsedResolutions(featureResolutions, objectResolutions, usedResolutions);
      Map<CDOID, Conflict> conflicts = ((DefaultCDOMerger)ex.getMerger()).getConflicts();

      try
      {
        writeConflictResult(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, conflicts, resultBaseProvider,
            targetBaseProvider, sourceDataBaseProvider, sourceProvider, targetProvider, context);
      }
      catch (RestWorkBudget.LimitExceededException limit)
      {
        writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, limit.getLimitation());
      }

      return;
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    validateUsedResolutions(featureResolutions, objectResolutions, usedResolutions);

    if (mergedGoal == null)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, "native-merger-returned-no-result"); //$NON-NLS-1$
      return;
    }

    CDORevisionProvider targetFallbackProvider = copyOnDemandProvider(repository, targetInfo, context, target, maxCollectionSize);
    CDORevisionProvider applicationTargetProvider = id -> {
      CDORevision revision = targetProvider.getRevision(id);
      return revision == null ? targetFallbackProvider.getRevision(id) : revision;
    };

    MergeApplicationPlanner.ApplicationPlan applicationPlan;

    try
    {
      applicationPlan = MergeApplicationPlanner.plan(mergedGoal, resultBaseProvider, applicationTargetProvider, sourceProvider, sourceSelectedIDs, target,
          (revision, features) -> {
            InternalCDORevision copy = RevisionComparisonUtil.copyWithBoundedCollections(repository, revision, maxCollectionSize, context.getWorkBudget());
            if (copy == null)
            {
              throw new RestWorkBudget.LimitExceededException("collection-limit"); //$NON-NLS-1$
            }

            return copy;
          }, context.getWorkBudget());
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }
    catch (MergeApplicationPlanner.InvalidGoalException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, "inconsistent-containment-goal"); //$NON-NLS-1$
      return;
    }

    ChangeSetService.DocumentResult documentResult;

    try
    {
      documentResult = ChangeSetService.buildDocument(context, target, source, applicationPlan, applicationTargetProvider, sourceProvider, maxOperations);
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    ChangeDocument document = documentResult.getDocument();
    List<String> limitations = documentResult.getLimitations();
    boolean executable = limitations.isEmpty() && !document.getOperations().isEmpty();
    byte[] documentJSON = null;

    if (executable)
    {
      try
      {
        documentJSON = ChangeSetService.serializeDocument(context, document);
      }
      catch (RestWorkBudget.LimitExceededException ex)
      {
        limitations.add(ex.getLimitation());
        executable = false;
      }
    }

    byte[] calculationResponse;

    try
    {
      calculationResponse = serializeResult(context, executable, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode,
          documentJSON, limitations);
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, source, target, commonBase, targetBasePoint, sourceBasePoint, resultBasePoint, baseMode, ex.getLimitation());
      return;
    }

    if (apply && executable)
    {
      if (graphWriter == null)
      {
        throw new IllegalStateException("A complete merge application requires the request's graph writer."); //$NON-NLS-1$
      }

      graphWriter.commitAuthoritativeMerge(new ByteArrayInputStream(documentJSON), response, source, target, comment, baseMode, commonBase, targetBasePoint,
          sourceBasePoint, resultBasePoint);
      return;
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    response.getOutputStream().write(calculationResponse);
  }

  private static void writeConflictResult(CDORestResponse response, CDOBranchPoint source, CDOBranchPoint target, CDOBranchPoint base,
      CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase, String baseMode, Map<CDOID, Conflict> conflicts,
      CDORevisionProvider resultBaseProvider, CDORevisionProvider targetBaseProvider, CDORevisionProvider sourceBaseProvider,
      CDORevisionProvider sourceProvider, CDORevisionProvider targetProvider, RepositoryRequestContext context) throws IOException
  {
    RestWorkBudget workBudget = context.getWorkBudget();
    workBudget.charge(conflicts.size());

    ChangeSetService.BoundedOutputStream buffer = new ChangeSetService.BoundedOutputStream(ChangeSetService.getMaxCalculationResponseBytes(context),
        "conflict-response-size-limit"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(buffer);
    json.writeStartObject();
    json.writeStringField("status", "unresolved"); //$NON-NLS-1$ //$NON-NLS-2$
    json.writeBooleanField("executable", false); //$NON-NLS-1$
    writePoint(json, "source", source); //$NON-NLS-1$
    writePoint(json, "target", target); //$NON-NLS-1$
    writePoint(json, "base", base); //$NON-NLS-1$
    writePoint(json, "targetBase", targetBase); //$NON-NLS-1$
    writePoint(json, "sourceBase", sourceBase); //$NON-NLS-1$
    writePoint(json, "resultBase", resultBase); //$NON-NLS-1$
    json.writeStringField("baseMode", baseMode); //$NON-NLS-1$
    json.writeNullField("changeDocument"); //$NON-NLS-1$
    json.writeArrayFieldStart("limitations"); //$NON-NLS-1$
    json.writeEndArray();
    json.writeNullField("commit"); //$NON-NLS-1$
    json.writeArrayFieldStart("conflicts"); //$NON-NLS-1$

    List<Conflict> orderedConflicts = new ArrayList<>(conflicts.values());
    orderedConflicts.sort(Comparator.comparing(conflict -> JsonUtil.idString(conflict.getID())));

    for (Conflict conflict : orderedConflicts)
    {
      workBudget.charge(1);
      json.writeStartObject();
      json.writeStringField("object", JsonUtil.idString(conflict.getID())); //$NON-NLS-1$

      if (conflict instanceof ChangedInSourceAndTargetConflict)
      {
        ChangedInSourceAndTargetConflict changed = (ChangedInSourceAndTargetConflict)conflict;
        json.writeStringField("kind", "changed-in-source-and-target"); //$NON-NLS-1$
        json.writeArrayFieldStart("features"); //$NON-NLS-1$
        workBudget.charge(changed.getTargetDelta().getFeatureDeltas().size());
        List<CDOFeatureDelta> targetDeltas = new ArrayList<>(changed.getTargetDelta().getFeatureDeltas());
        targetDeltas.sort(Comparator.comparing(delta -> featureSortKey(delta.getFeature())));

        for (CDOFeatureDelta targetDelta : targetDeltas)
        {
          EStructuralFeature feature = targetDelta.getFeature();
          workBudget.charge(changed.getSourceDelta().getFeatureDeltas().size());

          CDOFeatureDelta sourceDelta = changed.getSourceDelta().getFeatureDeltas().stream().filter(delta -> delta.getFeature().equals(feature)).findFirst()
              .orElse(null);
          if (sourceDelta != null)
          {
            writeFeatureConflict(json, feature, targetDelta, sourceDelta, resultBaseProvider, targetBaseProvider, sourceBaseProvider, sourceProvider,
                targetProvider, conflict.getID(), context);
          }
        }

        json.writeEndArray();
        json.writeArrayFieldStart("choices"); //$NON-NLS-1$
        json.writeString("SOURCE_OVER_TARGET"); //$NON-NLS-1$
        json.writeString("TARGET_OVER_SOURCE"); //$NON-NLS-1$
        json.writeEndArray();
      }
      else if (conflict instanceof ChangedInSourceAndDetachedInTargetConflict)
      {
        json.writeStringField("kind", "changed-in-source-and-detached-in-target"); //$NON-NLS-1$
        json.writeArrayFieldStart("features"); //$NON-NLS-1$
        writeObjectStateFeatures(json, conflict.getID(), resultBaseProvider, targetBaseProvider, sourceBaseProvider, sourceProvider, targetProvider, context);
        json.writeEndArray();
        writeObjectChoices(json);
      }
      else if (conflict instanceof ChangedInTargetAndDetachedInSourceConflict)
      {
        json.writeStringField("kind", "changed-in-target-and-detached-in-source"); //$NON-NLS-1$
        json.writeArrayFieldStart("features"); //$NON-NLS-1$
        writeObjectStateFeatures(json, conflict.getID(), resultBaseProvider, targetBaseProvider, sourceBaseProvider, sourceProvider, targetProvider, context);
        json.writeEndArray();
        writeObjectChoices(json);
      }

      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    response.getOutputStream().write(buffer.toByteArray());
  }

  private static void writeObjectChoices(JsonGenerator json) throws IOException
  {
    json.writeArrayFieldStart("choices"); //$NON-NLS-1$
    json.writeString("SOURCE_OVER_TARGET"); //$NON-NLS-1$
    json.writeString("TARGET_OVER_SOURCE"); //$NON-NLS-1$
    json.writeEndArray();
  }

  private static void writeObjectStateFeatures(JsonGenerator json, CDOID id, CDORevisionProvider resultBaseProvider, CDORevisionProvider targetBaseProvider,
      CDORevisionProvider sourceBaseProvider, CDORevisionProvider sourceProvider, CDORevisionProvider targetProvider, RepositoryRequestContext context)
      throws IOException
  {
    InternalCDORevision resultBase = (InternalCDORevision)resultBaseProvider.getRevision(id);
    InternalCDORevision targetBase = (InternalCDORevision)targetBaseProvider.getRevision(id);
    InternalCDORevision sourceBase = (InternalCDORevision)sourceBaseProvider.getRevision(id);
    InternalCDORevision source = (InternalCDORevision)sourceProvider.getRevision(id);
    InternalCDORevision target = (InternalCDORevision)targetProvider.getRevision(id);
    InternalCDORevision sample = source != null ? source : target != null ? target : resultBase;
    if (sample == null)
    {
      return;
    }

    List<EStructuralFeature> features = new ArrayList<>();
    EStructuralFeature[] persistentFeatures = sample.getClassInfo().getAllPersistentFeatures();
    context.getWorkBudget().charge(persistentFeatures.length);

    for (EStructuralFeature feature : persistentFeatures)
    {
      context.getWorkBudget().charge(1);
      features.add(feature);
    }

    features.sort(Comparator.comparing(MergeService::featureSortKey));

    for (EStructuralFeature feature : features)
    {
      context.getWorkBudget().charge(1);
      json.writeStartObject();
      writeFeatureIdentity(json, feature);
      writeRevisionValue(json, "base", resultBase, feature, context); //$NON-NLS-1$
      writeRevisionValue(json, "targetBase", targetBase, feature, context); //$NON-NLS-1$
      writeRevisionValue(json, "sourceBase", sourceBase, feature, context); //$NON-NLS-1$
      writeRevisionValue(json, "source", source, feature, context); //$NON-NLS-1$
      writeRevisionValue(json, "target", target, feature, context); //$NON-NLS-1$
      json.writeEndObject();
    }
  }

  private static void writeFeatureConflict(JsonGenerator json, EStructuralFeature feature, CDOFeatureDelta targetDelta, CDOFeatureDelta sourceDelta,
      CDORevisionProvider resultBaseProvider, CDORevisionProvider targetBaseProvider, CDORevisionProvider sourceBaseProvider,
      CDORevisionProvider sourceProvider, CDORevisionProvider targetProvider, CDOID id, RepositoryRequestContext context) throws IOException
  {
    json.writeStartObject();
    writeFeatureIdentity(json, feature);
    InternalCDORevision resultBase = (InternalCDORevision)resultBaseProvider.getRevision(id);
    InternalCDORevision targetBase = (InternalCDORevision)targetBaseProvider.getRevision(id);
    InternalCDORevision sourceBase = (InternalCDORevision)sourceBaseProvider.getRevision(id);
    InternalCDORevision source = (InternalCDORevision)sourceProvider.getRevision(id);
    InternalCDORevision target = (InternalCDORevision)targetProvider.getRevision(id);
    writeRevisionValue(json, "base", resultBase, feature, context); //$NON-NLS-1$
    writeRevisionValue(json, "targetBase", targetBase, feature, context); //$NON-NLS-1$
    writeRevisionValue(json, "sourceBase", sourceBase, feature, context); //$NON-NLS-1$
    writeRevisionValue(json, "source", source, feature, context); //$NON-NLS-1$
    writeRevisionValue(json, "target", target, feature, context); //$NON-NLS-1$
    json.writeStringField("sourceDelta", sourceDelta.getType().name()); //$NON-NLS-1$
    json.writeStringField("targetDelta", targetDelta.getType().name()); //$NON-NLS-1$
    json.writeArrayFieldStart("choices"); //$NON-NLS-1$
    json.writeString("SOURCE_OVER_TARGET"); //$NON-NLS-1$
    json.writeString("TARGET_OVER_SOURCE"); //$NON-NLS-1$
    json.writeEndArray();
    json.writeEndObject();
  }

  private static void writeFeatureIdentity(JsonGenerator json, EStructuralFeature feature) throws IOException
  {
    json.writeObjectFieldStart("feature"); //$NON-NLS-1$
    json.writeObjectFieldStart("declaredBy"); //$NON-NLS-1$
    json.writeStringField("package", feature.getEContainingClass().getEPackage().getNsURI()); //$NON-NLS-1$
    json.writeStringField("name", feature.getEContainingClass().getName()); //$NON-NLS-1$
    json.writeEndObject();
    json.writeStringField("name", feature.getName()); //$NON-NLS-1$
    json.writeEndObject();
  }

  private static void writeRevisionValue(JsonGenerator json, String name, InternalCDORevision revision, EStructuralFeature feature,
      RepositoryRequestContext context) throws IOException
  {
    json.writeFieldName(name);

    if (revision == null)
    {
      json.writeNull();
    }
    else if (!feature.isMany())
    {
      JsonUtil.writeJSONValue(json, JsonUtil.featureValue(feature, revision.data().getValue(feature)));
    }
    else
    {
      json.writeStartArray();
      CDOList list = revision.data().getListOrNull(feature);
      int size = revision.data().size(feature);
      context.getWorkBudget().chargeCollection(size, context.getConfiguration().getMaxCollectionLimit());

      for (int i = 0; i < size; i++)
      {
        context.getWorkBudget().charge(1);
        Object value = list == null ? null : list.get(i, false);
        JsonUtil.writeJSONValue(json, JsonUtil.featureValue(feature, value, revision, i));
      }

      json.writeEndArray();
    }
  }

  private static void readResolutions(InputStream body, RepositoryRequestContext context, Map<String, DefaultCDOMerger.ResolutionPreference> featureResolutions,
      Map<String, DefaultCDOMerger.ResolutionPreference> objectResolutions) throws IOException
  {
    int configuredMaxBytes = context.getConfiguration().getMaxRequestBytes();
    int maxBytes = configuredMaxBytes == CDORestConfiguration.UNLIMITED ? 1024 * 1024 : configuredMaxBytes;

    byte[] bytes = body.readNBytes(maxBytes + 1);
    if (bytes.length > maxBytes)
    {
      throw new CDORestException(413, "request-too-large", "The merge resolution body exceeds the configured request-size limit."); //$NON-NLS-1$
    }

    try (JsonParser parser = JsonUtil.createParser(new ByteArrayInputStream(bytes), context.getConfiguration().getMaxJsonDepth(), maxBytes))
    {
      if (parser.nextToken() != JsonToken.START_OBJECT //
          || parser.nextToken() != JsonToken.FIELD_NAME //
          || !"resolutions".equals(parser.currentName()) //$NON-NLS-1$
          || parser.nextToken() != JsonToken.START_ARRAY)
      {
        throw invalidResolutionRequest();
      }

      while (parser.nextToken() == JsonToken.START_OBJECT)
      {
        String object = null;
        String scope = null;
        String choice = null;
        String packageURI = null;
        String className = null;
        String featureName = null;
        boolean hasFeature = false;
        Set<String> resolutionFields = new HashSet<>();

        while (parser.nextToken() == JsonToken.FIELD_NAME)
        {
          String field = parser.currentName();
          if (!resolutionFields.add(field))
          {
            throw invalidResolutionRequest();
          }

          JsonToken valueToken = parser.nextToken();

          if ("object".equals(field)) //$NON-NLS-1$
          {
            object = readString(parser, valueToken);
          }
          else if ("scope".equals(field)) //$NON-NLS-1$
          {
            scope = readString(parser, valueToken);
          }
          else if ("choice".equals(field)) //$NON-NLS-1$
          {
            choice = readString(parser, valueToken);
          }
          else if ("feature".equals(field)) //$NON-NLS-1$
          {
            if (valueToken != JsonToken.START_OBJECT)
            {
              throw invalidResolutionRequest();
            }

            hasFeature = true;
            Set<String> featureFields = new HashSet<>();

            while (parser.nextToken() == JsonToken.FIELD_NAME)
            {
              String featureField = parser.currentName();
              if (!featureFields.add(featureField))
              {
                throw invalidResolutionRequest();
              }

              JsonToken featureToken = parser.nextToken();
              if ("declaredBy".equals(featureField) && featureToken == JsonToken.START_OBJECT) //$NON-NLS-1$
              {
                Set<String> identityFields = new HashSet<>();

                while (parser.nextToken() == JsonToken.FIELD_NAME)
                {
                  String identityField = parser.currentName();
                  if (!identityFields.add(identityField))
                  {
                    throw invalidResolutionRequest();
                  }

                  String identityValue = readString(parser, parser.nextToken());
                  if ("package".equals(identityField)) //$NON-NLS-1$
                  {
                    packageURI = identityValue;
                  }
                  else if ("name".equals(identityField)) //$NON-NLS-1$
                  {
                    className = identityValue;
                  }
                  else
                  {
                    throw invalidResolutionRequest();
                  }
                }
              }
              else if ("name".equals(featureField)) //$NON-NLS-1$
              {
                featureName = readString(parser, featureToken);
              }
              else
              {
                throw invalidResolutionRequest();
              }
            }
          }
          else
          {
            throw invalidResolutionRequest();
          }
        }

        if (object == null //
            || choice == null //
            || hasFeature && (!"feature".equals(scope) || packageURI == null || className == null || featureName == null) //$NON-NLS-1$
            || !hasFeature && !"object".equals(scope)) //$NON-NLS-1$
        {
          throw invalidResolutionRequest();
        }

        DefaultCDOMerger.ResolutionPreference preference;

        try
        {
          preference = DefaultCDOMerger.ResolutionPreference.valueOf(choice);
        }
        catch (IllegalArgumentException ex)
        {
          throw new CDORestException(400, "invalid-merge-resolution", "The merge resolution choice is not supported."); //$NON-NLS-1$
        }

        if (preference != DefaultCDOMerger.ResolutionPreference.SOURCE_OVER_TARGET && preference != DefaultCDOMerger.ResolutionPreference.TARGET_OVER_SOURCE)
        {
          throw new CDORestException(400, "invalid-merge-resolution", "The merge resolution choice is not supported."); //$NON-NLS-1$
        }

        CDOID id = parseObjectID(object);
        String key = hasFeature ? featureKey(id, packageURI, className, featureName) : idKey(id);

        Map<String, DefaultCDOMerger.ResolutionPreference> target = hasFeature ? featureResolutions : objectResolutions;
        if (target.putIfAbsent(key, preference) != null)
        {
          throw new CDORestException(400, "contradictory-merge-resolution", "The merge resolution request contains duplicate or contradictory choices."); //$NON-NLS-1$
        }
      }

      if (parser.currentToken() != JsonToken.END_ARRAY || parser.nextToken() != JsonToken.END_OBJECT || parser.nextToken() != null)
      {
        throw invalidResolutionRequest();
      }
    }
    catch (CDORestException ex)
    {
      throw ex;
    }
    catch (IOException | RuntimeException ex)
    {
      throw invalidResolutionRequest();
    }

    for (String id : objectResolutions.keySet())
    {
      for (String featureKey : featureResolutions.keySet())
      {
        if (featureKey.startsWith(id + "|") || featureKey.equals(id)) //$NON-NLS-1$
        {
          throw new CDORestException(400, "contradictory-merge-resolution", //$NON-NLS-1$
              "An object-level choice cannot be combined with a feature-level choice for the same object.");
        }
      }
    }
  }

  private static String readString(JsonParser parser, JsonToken token) throws IOException
  {
    if (token != JsonToken.VALUE_STRING)
    {
      throw invalidResolutionRequest();
    }

    return parser.getText();
  }

  private static CDORestException invalidResolutionRequest()
  {
    return new CDORestException(400, "invalid-merge-resolution", "The merge resolution body is malformed or contains unsupported fields."); //$NON-NLS-1$
  }

  private static CDOID parseObjectID(String object)
  {
    try
    {
      CDOID id = CDOIDUtil.read(object);
      if (id == null || !object.equals(JsonUtil.idString(id)))
      {
        throw invalidResolutionRequest();
      }

      return id;
    }
    catch (RuntimeException ex)
    {
      throw invalidResolutionRequest();
    }
  }

  private static String idKey(CDOID id)
  {
    return JsonUtil.idString(id);
  }

  private static String featureKey(CDOID id, EStructuralFeature feature)
  {
    return featureKey(id, feature.getEContainingClass().getEPackage().getNsURI(), feature.getEContainingClass().getName(), feature.getName());
  }

  private static String featureKey(CDOID id, String packageURI, String className, String featureName)
  {
    return idKey(id) + "|" + packageURI + "|" + className + "|" + featureName; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
  }

  private static String featureSortKey(EStructuralFeature feature)
  {
    return feature.getEContainingClass().getEPackage().getNsURI() + "|" + feature.getEContainingClass().getName() + "|" + feature.getName(); //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static void validateUsedResolutions(Map<String, DefaultCDOMerger.ResolutionPreference> featureResolutions,
      Map<String, DefaultCDOMerger.ResolutionPreference> objectResolutions, Set<String> usedResolutions)
  {
    if (usedResolutions.size() != featureResolutions.size() + objectResolutions.size())
    {
      throw new CDORestException(400, "inapplicable-merge-resolution", "At least one supplied merge resolution does not match a current conflict."); //$NON-NLS-1$
    }
  }

  private static CDORevisionProvider copyProvider(InternalRepository repository, CDORevisionAvailabilityInfo info, Set<CDOID> ids, int maxCollectionSize,
      RepositoryRequestContext context)
  {
    Map<CDOID, InternalCDORevision> revisions = CDOIDUtil.createMap();

    for (CDOID id : ids)
    {
      context.getWorkBudget().chargeRevisionLookup();

      InternalCDORevision revision = (InternalCDORevision)info.getRevision(id);
      if (revision == null)
      {
        continue;
      }

      InternalCDORevision copy = RevisionComparisonUtil.copyWithBoundedCollections(repository, revision, maxCollectionSize, context.getWorkBudget());
      if (copy == null)
      {
        throw new RestWorkBudget.LimitExceededException("collection-limit"); //$NON-NLS-1$
      }

      revisions.put(id, copy);
    }

    return revisions::get;
  }

  private static CDORevisionProvider copyOnDemandProvider(InternalRepository repository, CDORevisionAvailabilityInfo info, RepositoryRequestContext context,
      CDOBranchPoint point, int maxCollectionSize)
  {
    Map<CDOID, InternalCDORevision> revisions = CDOIDUtil.createMap();
    Set<CDOID> lookedUp = new HashSet<>();

    return id -> {
      if (lookedUp.contains(id))
      {
        return revisions.get(id);
      }

      context.getWorkBudget().chargeRevisionLookup();
      lookedUp.add(id);

      InternalCDORevision revision = (InternalCDORevision)info.getRevision(id);
      if (revision == null)
      {
        return null;
      }

      requireReadable(context, revision, point);

      InternalCDORevision copy = RevisionComparisonUtil.copyWithBoundedCollections(repository, revision, maxCollectionSize, context.getWorkBudget());
      if (copy == null)
      {
        throw new RestWorkBudget.LimitExceededException("collection-limit"); //$NON-NLS-1$
      }

      revisions.put(id, copy);
      return copy;
    };
  }

  private static void authorizeSelectedRevisions(RepositoryRequestContext context, CDOBranchPoint source, CDOBranchPoint target, CDOBranchPoint targetBase,
      CDOBranchPoint sourceBase, CDOBranchPoint resultBase, Set<CDOID> ids, CDORevisionProvider sourceProvider, CDORevisionProvider targetProvider,
      CDORevisionProvider targetBaseProvider, CDORevisionProvider sourceBaseProvider, CDORevisionProvider resultBaseProvider)
  {
    for (CDOID id : ids)
    {
      context.getWorkBudget().charge(5);
      requireReadable(context, (InternalCDORevision)sourceProvider.getRevision(id), source);
      requireReadable(context, (InternalCDORevision)targetProvider.getRevision(id), target);
      requireReadable(context, (InternalCDORevision)targetBaseProvider.getRevision(id), targetBase);
      requireReadable(context, (InternalCDORevision)sourceBaseProvider.getRevision(id), sourceBase);
      requireReadable(context, (InternalCDORevision)resultBaseProvider.getRevision(id), resultBase);
    }
  }

  private static void requireReadable(RepositoryRequestContext context, InternalCDORevision revision, CDOBranchPoint point)
  {
    if (revision != null && !context.getPermission(revision, point).isReadable())
    {
      throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read every revision used by this merge."); //$NON-NLS-1$
    }
  }

  private static void writeIncomplete(CDORestResponse response, CDOBranchPoint source, CDOBranchPoint target, CDOBranchPoint base, CDOBranchPoint targetBase,
      CDOBranchPoint sourceBase, CDOBranchPoint resultBase, String baseMode, String limitation) throws IOException
  {
    writeResult(response, false, source, target, base, targetBase, sourceBase, resultBase, baseMode, null, List.of(limitation));
  }

  private static void writeResult(CDORestResponse response, boolean executable, CDOBranchPoint source, CDOBranchPoint target, CDOBranchPoint base,
      CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase, String baseMode, byte[] document, List<String> limitations)
      throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("status", limitations.isEmpty() ? "empty" : "limited"); //$NON-NLS-1$ //$NON-NLS-2$
    json.writeBooleanField("executable", executable); //$NON-NLS-1$
    writePoint(json, "source", source); //$NON-NLS-1$
    writePoint(json, "target", target); //$NON-NLS-1$
    writePoint(json, "base", base); //$NON-NLS-1$
    writePoint(json, "targetBase", targetBase); //$NON-NLS-1$
    writePoint(json, "sourceBase", sourceBase); //$NON-NLS-1$
    writePoint(json, "resultBase", resultBase); //$NON-NLS-1$
    json.writeStringField("baseMode", baseMode); //$NON-NLS-1$
    json.writeFieldName("changeDocument"); //$NON-NLS-1$

    if (executable)
    {
      json.writeRawValue(new String(document, StandardCharsets.UTF_8));
    }
    else
    {
      json.writeNull();
    }

    json.writeNullField("commit"); //$NON-NLS-1$
    json.writeArrayFieldStart("conflicts"); //$NON-NLS-1$
    json.writeEndArray();
    json.writeArrayFieldStart("limitations"); //$NON-NLS-1$

    for (String limitation : limitations)
    {
      json.writeString(limitation);
    }

    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private static byte[] serializeResult(RepositoryRequestContext context, boolean executable, CDOBranchPoint source, CDOBranchPoint target, CDOBranchPoint base,
      CDOBranchPoint targetBase, CDOBranchPoint sourceBase, CDOBranchPoint resultBase, String baseMode, byte[] document, List<String> limitations)
      throws IOException
  {
    boolean empty = !executable && limitations.size() == 1 && "no-changes".equals(limitations.get(0)); //$NON-NLS-1$
    List<String> reportedLimitations = empty ? List.of() : limitations;
    int byteLimit = executable ? ChangeSetService.getMaxCalculationResponseBytes(context) : Integer.MAX_VALUE;
    ChangeSetService.BoundedOutputStream buffer = new ChangeSetService.BoundedOutputStream(byteLimit, "calculation-response-size-limit"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(buffer);
    json.writeStartObject();
    json.writeStringField("status", executable ? "ready" : empty ? "empty" : "limited"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    json.writeBooleanField("executable", executable); //$NON-NLS-1$
    writePoint(json, "source", source); //$NON-NLS-1$
    writePoint(json, "target", target); //$NON-NLS-1$
    writePoint(json, "base", base); //$NON-NLS-1$
    writePoint(json, "targetBase", targetBase); //$NON-NLS-1$
    writePoint(json, "sourceBase", sourceBase); //$NON-NLS-1$
    writePoint(json, "resultBase", resultBase); //$NON-NLS-1$
    json.writeStringField("baseMode", baseMode); //$NON-NLS-1$
    json.writeFieldName("changeDocument"); //$NON-NLS-1$

    if (executable)
    {
      json.writeRawValue(new String(document, StandardCharsets.UTF_8));
    }
    else
    {
      json.writeNull();
    }

    json.writeNullField("commit"); //$NON-NLS-1$
    json.writeArrayFieldStart("conflicts"); //$NON-NLS-1$
    json.writeEndArray();
    json.writeArrayFieldStart("limitations"); //$NON-NLS-1$

    for (String limitation : reportedLimitations)
    {
      json.writeString(limitation);
    }

    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
    return buffer.toByteArray();
  }

  private static void writePoint(JsonGenerator json, String name, CDOBranchPoint point) throws IOException
  {
    json.writeFieldName(name);
    BranchService.writeBranchPoint(json, point);
  }
}
