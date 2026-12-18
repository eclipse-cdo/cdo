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
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOListFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;

import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.spi.cdo.CDORevisionChangeUtil;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans the revision-level application of a result-base-relative REST merge to a selected target state.
 * <p>
 * The plan owns target-relative classification, goal revision construction, feature-scoped delta calculation,
 * detachment closure discovery, containment dependency validation, and revision lineage decisions. It contains no
 * transaction objects or execution state. Callers remain responsible for preparing private revision copies with the
 * collection values required by their environment and for materializing the resulting plan.
 *
 * @author Eike Stepper
 * @since 4.31
 */
public final class MergeApplicationPlanner
{
  private MergeApplicationPlanner()
  {
  }

  /**
   * Calculates an application plan without changing the supplied change set, revision providers, or revisions.
   * <p>
   * {@code resultBaseProvider} must provide every revision needed by an incoming CHANGED goal. The target provider may
   * return detached revisions. The preparer must return a private working copy and load the requested features while
   * that copy still has the coordinates of the revision it was copied from.
   *
   * @param goalData the merger's NEW, CHANGED, and DETACHED classifications relative to its result base
   * @param resultBaseProvider the revisions against which changed goal deltas are defined
   * @param targetProvider the revisions at the selected target state
   * @param sourceProvider the revisions at the selected source state
   * @param sourceSelectedIDs the persistent identities selected for the source state
   * @param targetBranchPoint the coordinates assigned to calculated goal revisions
   * @param preparer creates private revisions and materializes the requested features
   * @return the target-relative plan
   * @throws IllegalStateException if a required revision or containment dependency is unavailable
   * @throws InvalidGoalException if the merger result contains inconsistent containment decisions
   */
  public static ApplicationPlan plan(CDOChangeSetData goalData, CDORevisionProvider resultBaseProvider, CDORevisionProvider targetProvider,
      CDORevisionProvider sourceProvider, Set<CDOID> sourceSelectedIDs, CDOBranchPoint targetBranchPoint, RevisionPreparer preparer)
  {
    return plan(goalData, resultBaseProvider, targetProvider, sourceProvider, sourceSelectedIDs, targetBranchPoint, preparer, null);
  }

  /**
   * Builds a target-relative plan while charging request-scoped REST work.
   *
   * @param goalData the merger's calculated goal
   * @param resultBaseProvider revisions at the selected result base
   * @param targetProvider revisions at the application target
   * @param sourceProvider revisions selected by the source side
   * @param sourceSelectedIDs identities selected from the source
   * @param targetBranchPoint coordinates for goal revisions
   * @param preparer creates private revisions and materializes requested features
   * @param workBudget the shared budget for this request
   * @return the target-relative plan
   */
  public static ApplicationPlan plan(CDOChangeSetData goalData, CDORevisionProvider resultBaseProvider, CDORevisionProvider targetProvider,
      CDORevisionProvider sourceProvider, Set<CDOID> sourceSelectedIDs, CDOBranchPoint targetBranchPoint, RevisionPreparer preparer, RestWorkBudget workBudget)
  {
    return new Planner(goalData, resultBaseProvider, targetProvider, sourceProvider, sourceSelectedIDs, targetBranchPoint, preparer, workBudget).plan();
  }

  /**
   * Returns the many-valued features whose list coordinates can change while applying the supplied delta.
   *
   * @param delta the feature delta to inspect
   * @return the coordinate-changing many-valued features
   */
  private static Set<EStructuralFeature> getCoordinateChangingFeatures(CDORevisionDelta delta)
  {
    Set<EStructuralFeature> result = new HashSet<>();

    for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
    {
      addCoordinateChangingFeatures(result, featureDelta);
    }

    return result;
  }

  private static void addCoordinateChangingFeatures(Set<EStructuralFeature> result, CDOFeatureDelta delta)
  {
    if (delta instanceof CDOListFeatureDelta)
    {
      for (CDOFeatureDelta listDelta : ((CDOListFeatureDelta)delta).getListChanges())
      {
        addCoordinateChangingFeature(result, listDelta);
      }
    }
    else
    {
      addCoordinateChangingFeature(result, delta);
    }
  }

  private static void addCoordinateChangingFeature(Set<EStructuralFeature> result, CDOFeatureDelta delta)
  {
    CDOFeatureDelta.Type type = delta.getType();
    if ((type == CDOFeatureDelta.Type.ADD || type == CDOFeatureDelta.Type.REMOVE || type == CDOFeatureDelta.Type.MOVE) && delta.getFeature() != null
        && delta.getFeature().isMany())
    {
      result.add(delta.getFeature());
    }
  }

  private static Set<EStructuralFeature> getFeatures(CDORevisionDelta delta)
  {
    Set<EStructuralFeature> result = new HashSet<>();

    for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
    {
      if (featureDelta.getFeature() != null)
      {
        result.add(featureDelta.getFeature());
      }
    }

    return result;
  }

  private static Set<EStructuralFeature> getPersistentFeatures(InternalCDORevision revision)
  {
    Set<EStructuralFeature> result = new HashSet<>();
    Collections.addAll(result, revision.getClassInfo().getAllPersistentFeatures());
    return result;
  }

  /**
   * Creates private, appropriately materialized revision copies for the planner.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  @FunctionalInterface
  public interface RevisionPreparer
  {
    /**
     * Creates a private copy and loads all supplied feature values without changing its original branch-point
     * coordinates before loading completes.
     *
     * @param revision the provider-owned revision to copy
     * @param features the feature values required by the planner
     * @return the private, prepared revision
     */
    public InternalCDORevision prepare(InternalCDORevision revision, Set<EStructuralFeature> features);
  }

  /**
   * Describes why a target-relative object application is required.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public enum Classification
  {
    /**
     * A persistent identity absent from the target is introduced for the first time.
     */
    NEW,

    /**
     * A result-base NEW goal is reconciled with an identity already present in the target.
     */
    CHANGED,

    /**
     * A changed goal restores an identity absent or detached in the target state.
     */
    REATTACHED,

    /**
     * A target revision is detached by the goal.
     */
    DETACHED,

    /**
     * The result-base goal produces no target-relative state change.
     */
    UNCHANGED
  }

  /**
   * Signals a merger result whose object containment decisions do not describe one consistent goal state.
   *
   * @author Eike Stepper
   */
  public static final class InvalidGoalException extends RuntimeException
  {
    private static final long serialVersionUID = 1L;

    private InvalidGoalException(CDOID childID, CDOID parentID)
    {
      super("The merged goal does not place reattached object " + childID + " in its selected container " + parentID); //$NON-NLS-1$
    }
  }

  /**
   * Holds the finalized target-relative REST merge plan.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class ApplicationPlan implements CDORevisionProvider
  {
    private final CDOChangeSetData changeSetData;

    private final Map<CDOID, PlannedRevision> revisions;

    private final Set<CDOID> detachedIDs;

    private ApplicationPlan(CDOChangeSetData changeSetData, Map<CDOID, PlannedRevision> revisions, Set<CDOID> detachedIDs)
    {
      this.changeSetData = changeSetData;
      this.revisions = revisions;
      this.detachedIDs = Set.copyOf(detachedIDs);
    }

    /**
     * Returns the normalized target-relative changes.
     *
     * @return the normalized change-set data
     */
    public CDOChangeSetData getChangeSetData()
    {
      return changeSetData;
    }

    /**
     * Returns all planned revisions keyed by persistent identity.
     *
     * @return an unmodifiable view of the planned revisions
     */
    public Map<CDOID, PlannedRevision> getPlannedRevisions()
    {
      return Collections.unmodifiableMap(revisions);
    }

    /**
     * Returns the calculated goal revision for an identity in the application plan.
     *
     * @param id the persistent identity
     * @return the calculated goal revision, or {@code null} if the identity has no goal
     */
    @Override
    public CDORevision getRevision(CDOID id)
    {
      PlannedRevision planned = revisions.get(id);
      return planned == null ? null : planned.goalRevision;
    }

    /**
     * Returns whether the finalized application detaches this identity explicitly or through containment.
     *
     * @param id the persistent identity
     * @return {@code true} if the identity is detached by the finalized goal
     */
    public boolean isDetached(CDOID id)
    {
      return detachedIDs.contains(id);
    }
  }

  /**
   * Holds the source state, target state, goal state, target-relative delta, and lineage needed for one identity.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class PlannedRevision
  {
    private final CDOID id;

    private final Classification classification;

    private final InternalCDORevision targetRevision;

    private final InternalCDORevision goalRevision;

    private final InternalCDORevision predecessorRevision;

    private final InternalCDORevisionDelta targetDelta;

    private final Set<EStructuralFeature> affectedFeatures;

    private PlannedRevision(CDOID id, Classification classification, InternalCDORevision targetRevision, InternalCDORevision goalRevision,
        InternalCDORevision predecessorRevision, InternalCDORevisionDelta targetDelta, Set<EStructuralFeature> affectedFeatures)
    {
      this.id = id;
      this.classification = classification;
      this.targetRevision = targetRevision;
      this.goalRevision = goalRevision;
      this.predecessorRevision = predecessorRevision;
      this.targetDelta = targetDelta;
      this.affectedFeatures = affectedFeatures == null ? Set.of() : Set.copyOf(affectedFeatures);
    }

    /**
     * Returns the persistent identity.
     *
     * @return the persistent identity
     */
    public CDOID getID()
    {
      return id;
    }

    /**
     * Returns the target-relative application classification.
     *
     * @return the target-relative application classification
     */
    public Classification getClassification()
    {
      return classification;
    }

    /**
     * Returns the original target revision, or {@code null} when the identity is absent.
     *
     * @return the original target revision, or {@code null} when the identity is absent
     */
    public InternalCDORevision getTargetRevision()
    {
      return targetRevision;
    }

    /**
     * Returns the complete calculated goal revision, or {@code null} for a detached-only identity.
     *
     * @return the complete calculated goal revision, or {@code null} for a detached-only identity
     */
    public InternalCDORevision getGoalRevision()
    {
      return goalRevision;
    }

  }

  /**
   * Builds a private target-relative plan from the supplied providers.
   *
   * @author Eike Stepper
   */
  private static final class Planner
  {
    private final CDOChangeSetData goalData;

    private final CDORevisionProvider resultBaseProvider;

    private final CDORevisionProvider targetProvider;

    private final CDORevisionProvider sourceProvider;

    private final Set<CDOID> sourceSelectedIDs;

    private final CDOBranchPoint targetBranchPoint;

    private final RevisionPreparer preparer;

    private final RestWorkBudget workBudget;

    private final Map<CDOID, PlannedRevision> revisions = new LinkedHashMap<>();

    private final Map<CDOID, String> claims = new LinkedHashMap<>();

    private final List<CDOID> detachedRoots = new ArrayList<>();

    private final Set<CDOID> detachClosureSet = new HashSet<>();

    private final Set<CDOID> effectiveDetachIDs = new HashSet<>();

    private final Set<CDOID> preservedDescendantIDs = new HashSet<>();

    private final Set<CDOID> effectiveDetachRoots = new HashSet<>();

    public Planner(CDOChangeSetData goalData, CDORevisionProvider resultBaseProvider, CDORevisionProvider targetProvider, CDORevisionProvider sourceProvider,
        Set<CDOID> sourceSelectedIDs, CDOBranchPoint targetBranchPoint, RevisionPreparer preparer, RestWorkBudget workBudget)
    {
      this.workBudget = workBudget;
      charge(goalData.getNewObjects().size() + (long)goalData.getChangedObjects().size() + goalData.getDetachedObjects().size());
      this.goalData = goalData.copy();
      this.resultBaseProvider = resultBaseProvider;
      this.targetProvider = targetProvider;
      this.sourceProvider = sourceProvider;
      this.sourceSelectedIDs = sourceSelectedIDs == null ? Set.of() : Set.copyOf(sourceSelectedIDs);
      this.targetBranchPoint = targetBranchPoint;
      this.preparer = preparer == null ? (revision, features) -> revision.copy() : preparer;
    }

    private ApplicationPlan plan()
    {
      planDetachments();
      planNewObjects();
      planChangedObjects();
      reconcileContainment();
      calculateFinalDetachState();

      List<CDOIDAndVersion> newObjects = new ArrayList<>();
      List<CDORevisionKey> changedObjects = new ArrayList<>();
      List<CDOIDAndVersion> detachedObjects = new ArrayList<>();

      for (PlannedRevision planned : revisions.values())
      {
        if (effectiveDetachIDs.contains(planned.id))
        {
          continue;
        }

        if (planned.classification == Classification.NEW)
        {
          newObjects.add(planned.goalRevision);
        }
        else if (planned.targetDelta != null && !planned.targetDelta.isEmpty())
        {
          changedObjects.add(planned.targetDelta);
        }
      }

      for (CDOID id : detachedRoots)
      {
        if (effectiveDetachRoots.contains(id))
        {
          detachedObjects.add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
        }
      }

      CDOChangeSetData normalized = CDORevisionUtil.createChangeSetData(newObjects, changedObjects, detachedObjects);
      return new ApplicationPlan(normalized, new LinkedHashMap<>(revisions), effectiveDetachIDs);
    }

    private void planDetachments()
    {
      for (CDOIDAndVersion key : goalData.getDetachedObjects())
      {
        CDOID id = key.getID();
        claim(id, "DETACHED"); //$NON-NLS-1$
        effectiveDetachIDs.add(id);

        InternalCDORevision target = targetRevision(id);
        if (!isLive(target))
        {
          revisions.put(id, new PlannedRevision(id, Classification.UNCHANGED, target, null, null, null, null));
          continue;
        }

        detachedRoots.add(id);
        addDetachClosure(id);
        revisions.put(id, new PlannedRevision(id, Classification.DETACHED, target, null, null, null, null));
      }
    }

    private void addDetachClosure(CDOID rootID)
    {
      ArrayDeque<CDOID> pending = new ArrayDeque<>();
      pending.add(rootID);

      while (!pending.isEmpty())
      {
        charge(1);
        CDOID id = pending.removeFirst();

        if (!detachClosureSet.add(id))
        {
          continue;
        }

        InternalCDORevision revision = targetRevision(id);
        if (!isLive(revision))
        {
          continue;
        }

        Set<EStructuralFeature> containmentFeatures = getContainmentFeatures(revision);
        revision = prepare(revision, containmentFeatures);

        for (EStructuralFeature feature : containmentFeatures)
        {
          if (feature.isMany())
          {
            charge(revision.size(feature));
            for (int i = 0; i < revision.size(feature); i++)
            {
              addContainedID(pending, revision.data().get(feature, i));
            }
          }
          else
          {
            addContainedID(pending, revision.data().getValue(feature));
          }
        }
      }
    }

    private void addContainedID(ArrayDeque<CDOID> pending, Object value)
    {
      if (value instanceof CDOID && !CDOIDUtil.isNull((CDOID)value))
      {
        InternalCDORevision child = targetRevision((CDOID)value);
        if (isLive(child))
        {
          pending.addLast((CDOID)value);
        }
      }
    }

    private void planNewObjects()
    {
      for (CDOIDAndVersion key : goalData.getNewObjects())
      {
        InternalCDORevision sourceGoal = (InternalCDORevision)key;
        CDOID id = sourceGoal.getID();
        claim(id, "NEW"); //$NON-NLS-1$
        InternalCDORevision target = targetRevision(id);
        Set<EStructuralFeature> features = getPersistentFeatures(sourceGoal);
        InternalCDORevision goal = prepare(sourceGoal, features);

        if (isLive(target) && !detachClosureSet.contains(id))
        {
          InternalCDORevision preparedTarget = prepare(target, features);
          goal.setBranchPoint(targetBranchPoint);
          goal.setVersion(target.getVersion());
          goal.setRevised(CDORevision.UNSPECIFIED_DATE);

          InternalCDORevisionDelta delta = CDORevisionChangeUtil.compareFeatures(preparedTarget, goal, features);
          if (!delta.isEmpty())
          {
            delta.setVersion(target.getVersion());
          }
          Classification classification = delta.isEmpty() ? Classification.UNCHANGED : Classification.CHANGED;
          revisions.put(id, new PlannedRevision(id, classification, target, goal, null, delta, features));
        }
        else
        {
          InternalCDORevision predecessor = getPredecessor(id, target);
          prepareNewLineage(goal, predecessor);
          Classification classification = detachClosureSet.contains(id) ? Classification.REATTACHED : Classification.NEW;
          InternalCDORevisionDelta delta = null;

          if (classification == Classification.REATTACHED)
          {
            InternalCDORevision preparedPredecessor = prepare(predecessor, features);
            delta = CDORevisionChangeUtil.compareFeatures(preparedPredecessor, goal, features);
            if (!delta.isEmpty())
            {
              delta.setVersion(predecessor.getVersion());
            }
          }

          revisions.put(id, new PlannedRevision(id, classification, target, goal, predecessor, delta, features));
        }
      }
    }

    private void planChangedObjects()
    {
      for (CDORevisionKey key : goalData.getChangedObjects())
      {
        InternalCDORevisionDelta inputDelta = (InternalCDORevisionDelta)((InternalCDORevisionDelta)key).copy();
        inputDelta.setTarget(null);
        CDOID id = inputDelta.getID();
        claim(id, "CHANGED"); //$NON-NLS-1$

        InternalCDORevision base = resultBaseRevision(id);
        if (base == null)
        {
          throw new IllegalStateException("CHANGED goal has no result-base revision: " + id); //$NON-NLS-1$
        }

        Set<EStructuralFeature> features = getFeatures(inputDelta);
        InternalCDORevision preparedBase = prepare(base, getCoordinateChangingFeatures(inputDelta));
        InternalCDORevision goal = CDORevisionChangeUtil.createGoalRevision(preparedBase, inputDelta, targetBranchPoint);
        InternalCDORevision target = targetRevision(id);

        boolean reattaches = !isLive(target) || detachClosureSet.contains(id);
        if (reattaches)
        {
          InternalCDORevision predecessor = getPredecessor(id, target);
          if (predecessor == null)
          {
            predecessor = base;
          }

          goal.setBranchPoint(targetBranchPoint);
          goal.setVersion(predecessor.getVersion());
          goal.setRevised(CDORevision.UNSPECIFIED_DATE);
          InternalCDORevision compareBase = prepare(predecessor, features);
          InternalCDORevisionDelta delta = CDORevisionChangeUtil.compareFeatures(compareBase, goal, features);
          revisions.put(id, new PlannedRevision(id, Classification.REATTACHED, target, goal, predecessor, delta, features));
        }
        else
        {
          InternalCDORevision preparedTarget = prepare(target, features);
          goal.setVersion(target.getVersion());

          InternalCDORevisionDelta delta = CDORevisionChangeUtil.compareFeatures(preparedTarget, goal, features);
          if (!delta.isEmpty())
          {
            delta.setVersion(target.getVersion());
          }

          Classification classification = delta.isEmpty() ? Classification.UNCHANGED : Classification.CHANGED;
          revisions.put(id, new PlannedRevision(id, classification, target, goal, null, delta, features));
        }
      }
    }

    private void reconcileContainment()
    {
      List<PlannedRevision> reattachments = new ArrayList<>();
      Map<CDOID, Map<EReference, List<CDOID>>> restorations = new LinkedHashMap<>();

      for (PlannedRevision planned : revisions.values())
      {
        if (planned.classification == Classification.REATTACHED)
        {
          reattachments.add(planned);
        }
      }

      for (PlannedRevision originalChild : reattachments)
      {
        PlannedRevision child = revisions.get(originalChild.id);
        InternalCDORevision childGoal = child.goalRevision;

        CDOID containerID = getFinalContainerID(child.id);
        if (containerID == null)
        {
          continue;
        }

        PlannedRevision plannedParent = revisions.get(containerID);
        InternalCDORevision targetParent = targetRevision(containerID);
        if (plannedParent != null && plannedParent.classification == Classification.DETACHED)
        {
          throw new InvalidGoalException(child.id, containerID);
        }

        if (plannedParent == null || plannedParent.goalRevision == null)
        {
          if (!isLive(targetParent))
          {
            throw new IllegalStateException("The reattached object has no target container revision: " + child.id); //$NON-NLS-1$
          }
        }

        InternalCDORevision parentState = plannedParent != null && plannedParent.goalRevision != null ? plannedParent.goalRevision : targetParent;
        parentState = prepare(parentState, getContainmentFeatures(parentState));

        EStructuralFeature feature = getFinalContainmentFeature(childGoal, parentState);
        if (!(feature instanceof EReference) || !((EReference)feature).isContainment())
        {
          throw new IllegalStateException("The reattached object's containment reference is unavailable: " + child.id); //$NON-NLS-1$
        }

        int index;

        if (feature.isMany())
        {
          charge(parentState.size(feature));
          index = parentState.data().indexOf(feature, child.id);
        }
        else
        {
          Object selectedChild = parentState.data().getValue(feature);
          index = child.id.equals(selectedChild) ? -1 : -2;
        }

        if (index < 0 && feature.isMany() || index == -2)
        {
          if (!sourceSelectedIDs.contains(child.id))
          {
            throw new InvalidGoalException(child.id, containerID);
          }

          restorations.computeIfAbsent(containerID, key -> new LinkedHashMap<>()).computeIfAbsent((EReference)feature, key -> new ArrayList<>()).add(child.id);
        }
      }

      List<CDOID> containerIDs = new ArrayList<>(restorations.keySet());
      containerIDs.sort((left, right) -> left.toString().compareTo(right.toString()));

      for (CDOID containerID : containerIDs)
      {
        List<EReference> features = new ArrayList<>(restorations.get(containerID).keySet());
        features.sort((left, right) -> Integer.compare(left.getFeatureID(), right.getFeatureID()));

        for (EReference feature : features)
        {
          restoreSelectedContainment(containerID, feature, restorations.get(containerID).get(feature));
        }
      }

      for (PlannedRevision originalChild : reattachments)
      {
        PlannedRevision child = revisions.get(originalChild.id);
        InternalCDORevision childGoal = child.goalRevision;

        CDOID containerID = getFinalContainerID(child.id);
        if (containerID == null)
        {
          continue;
        }

        PlannedRevision plannedParent = revisions.get(containerID);
        InternalCDORevision parentState = plannedParent != null && plannedParent.goalRevision != null ? plannedParent.goalRevision
            : targetRevision(containerID);
        if (!isLive(parentState))
        {
          throw new InvalidGoalException(child.id, containerID);
        }

        parentState = prepare(parentState, getContainmentFeatures(parentState));
        EStructuralFeature feature = getFinalContainmentFeature(childGoal, parentState);
        boolean contained;

        if (feature.isMany())
        {
          charge(parentState.size(feature));
          contained = parentState.data().indexOf(feature, child.id) >= 0;
        }
        else
        {
          contained = child.id.equals(parentState.data().getValue(feature));
        }

        if (!contained)
        {
          throw new InvalidGoalException(child.id, containerID);
        }
      }
    }

    private void calculateFinalDetachState()
    {
      Set<CDOID> detachedRootIDs = new HashSet<>(detachedRoots);
      effectiveDetachIDs.addAll(getFinalDetachClosure(detachedRoots));

      for (CDOID rootID : detachedRoots)
      {
        boolean nested = false;
        CDOID parentID = getFinalContainerID(rootID);
        Set<CDOID> visitedAncestors = new HashSet<>();

        while (parentID != null && visitedAncestors.add(parentID))
        {
          charge(1);

          if (detachedRootIDs.contains(parentID))
          {
            nested = true;
            break;
          }

          parentID = getFinalContainerID(parentID);
        }

        if (!nested)
        {
          effectiveDetachRoots.add(rootID);
        }
      }

      preservedDescendantIDs.addAll(detachClosureSet);
      preservedDescendantIDs.removeAll(effectiveDetachIDs);

      for (CDOID id : preservedDescendantIDs)
      {
        PlannedRevision planned = revisions.get(id);
        if (planned != null && planned.classification == Classification.REATTACHED && isLive(planned.targetRevision))
        {
          revisions.put(id, new PlannedRevision(id, Classification.CHANGED, planned.targetRevision, planned.goalRevision, null, planned.targetDelta,
              planned.affectedFeatures));
        }
      }
    }

    private Set<CDOID> getFinalDetachClosure(List<CDOID> rootIDs)
    {
      Set<CDOID> closure = new HashSet<>();

      ArrayDeque<CDOID> pending = new ArrayDeque<>();
      pending.addAll(rootIDs);

      while (!pending.isEmpty())
      {
        charge(1);

        CDOID parentID = pending.removeFirst();
        if (!closure.add(parentID))
        {
          continue;
        }

        InternalCDORevision parent = getGoalOrTargetRevision(parentID);
        if (!isLive(parent))
        {
          continue;
        }

        Set<EStructuralFeature> features = getContainmentFeatures(parent);
        parent = prepare(parent, features);

        for (EStructuralFeature feature : features)
        {
          if (feature.isMany())
          {
            charge(parent.size(feature));

            for (int i = 0; i < parent.size(feature); i++)
            {
              addFinalContainedID(pending, parentID, feature, parent.data().get(feature, i));
            }
          }
          else
          {
            addFinalContainedID(pending, parentID, feature, parent.data().getValue(feature));
          }
        }
      }

      return closure;
    }

    private CDOID getFinalContainerID(CDOID id)
    {
      InternalCDORevision revision = getGoalOrTargetRevision(id);
      CDORevision parent = revision == null ? null : CDORevisionUtil.getParentRevision(revision, this::getGoalOrTargetRevision);
      return parent == null ? null : parent.getID();
    }

    private void addFinalContainedID(ArrayDeque<CDOID> pending, CDOID parentID, EStructuralFeature feature, Object value)
    {
      if (!(value instanceof CDOID) || CDOIDUtil.isNull((CDOID)value))
      {
        return;
      }

      CDOID childID = (CDOID)value;
      InternalCDORevision child = getGoalOrTargetRevision(childID);
      if (!isLive(child) || !parentID.equals(getFinalContainerID(childID)))
      {
        return;
      }

      InternalCDORevision parent = getGoalOrTargetRevision(parentID);
      EStructuralFeature actualFeature = getFinalContainmentFeature(child, parent);
      if (feature.equals(actualFeature))
      {
        pending.addLast(childID);
      }
    }

    private EStructuralFeature getFinalContainmentFeature(InternalCDORevision child, InternalCDORevision parent)
    {
      Object containerID = child.data().getContainerID();
      if (containerID instanceof CDOID && !CDOIDUtil.isNull((CDOID)containerID))
      {
        return CDORevisionData.calculateContainingReference(child.data().getContainerFeatureID(), child.getEClass(), parent.getEClass());
      }

      Object resourceID = child.data().getResourceID();
      if (resourceID instanceof CDOID && parent.isResource() && parent.getID().equals(resourceID))
      {
        return EresourcePackage.eINSTANCE.getCDOResource_Contents();
      }

      return null;
    }

    private InternalCDORevision getGoalOrTargetRevision(CDOID id)
    {
      PlannedRevision planned = revisions.get(id);
      return planned != null && planned.goalRevision != null ? planned.goalRevision : targetRevision(id);
    }

    private void restoreSelectedContainment(CDOID containerID, EReference feature, List<CDOID> childIDs)
    {
      InternalCDORevision selectedParent = sourceProvider == null ? null : (InternalCDORevision)sourceProvider.getRevision(containerID);
      if (selectedParent == null)
      {
        throw new InvalidGoalException(childIDs.get(0), containerID);
      }

      InternalCDORevision preparedSelectedParent = prepare(selectedParent, Set.of(feature));
      PlannedRevision plannedParent = revisions.get(containerID);
      InternalCDORevision targetParent = targetRevision(containerID);

      if (plannedParent != null && plannedParent.classification == Classification.DETACHED)
      {
        throw new InvalidGoalException(childIDs.get(0), containerID);
      }

      InternalCDORevision parentGoal = plannedParent != null && plannedParent.goalRevision != null ? plannedParent.goalRevision
          : isLive(targetParent) ? prepare(targetParent, getContainmentFeatures(targetParent)) : null;
      if (parentGoal == null)
      {
        throw new InvalidGoalException(childIDs.get(0), containerID);
      }

      if (feature.isMany())
      {
        Map<CDOID, Integer> sourceIndexes = new LinkedHashMap<>();
        int sourceSize = preparedSelectedParent.size(feature);

        for (CDOID childID : childIDs)
        {
          charge(sourceSize);

          int sourceIndex = preparedSelectedParent.data().indexOf(feature, childID);
          if (sourceIndex < 0)
          {
            throw new InvalidGoalException(childID, containerID);
          }

          sourceIndexes.put(childID, Integer.valueOf(sourceIndex));
        }

        long childCount = childIDs.size();
        int sortLevels = 32 - Integer.numberOfLeadingZeros((int)childCount);
        charge(childCount * sortLevels);
        childIDs.sort((left, right) -> Integer.compare(sourceIndexes.get(left).intValue(), sourceIndexes.get(right).intValue()));
        Set<CDOID> selectedIDs = new HashSet<>(childIDs);

        for (CDOID childID : childIDs)
        {
          int sourceIndex = sourceIndexes.get(childID).intValue();
          int leftIndex = -1;
          int rightIndex = -1;
          for (int i = sourceIndex - 1; i >= 0 && leftIndex < 0; i--)
          {
            charge(1);

            Object sibling = preparedSelectedParent.data().get(feature, i);
            if (sibling instanceof CDOID)
            {
              charge(parentGoal.size(feature));
              leftIndex = parentGoal.data().indexOf(feature, sibling);
            }
          }

          for (int i = sourceIndex + 1; i < preparedSelectedParent.data().size(feature) && rightIndex < 0; i++)
          {
            charge(1);

            Object sibling = preparedSelectedParent.data().get(feature, i);
            if (sibling instanceof CDOID)
            {
              boolean parentContainsSibling = false;
              if (!selectedIDs.contains(sibling))
              {
                parentContainsSibling = true;
              }
              else
              {
                charge(parentGoal.size(feature));
                parentContainsSibling = parentGoal.data().indexOf(feature, sibling) >= 0;
              }

              if (parentContainsSibling)
              {
                charge(parentGoal.size(feature));
                rightIndex = parentGoal.data().indexOf(feature, sibling);
              }
            }
          }

          int insertionIndex;
          int goalSize = parentGoal.data().size(feature);

          if (leftIndex >= 0 && rightIndex >= 0 && rightIndex > leftIndex)
          {
            insertionIndex = rightIndex;
          }
          else if (leftIndex >= 0 && rightIndex >= 0)
          {
            throw new InvalidGoalException(childID, containerID);
          }
          else if (leftIndex >= 0 && rightIndex < 0)
          {
            insertionIndex = goalSize;
          }
          else if (leftIndex < 0 && rightIndex >= 0)
          {
            insertionIndex = rightIndex;
          }
          else if (goalSize == 0)
          {
            insertionIndex = 0;
          }
          else
          {
            throw new InvalidGoalException(childID, containerID);
          }

          charge(goalSize - insertionIndex);
          parentGoal.add(feature, insertionIndex, childID);
        }
      }
      else
      {
        Object sourceChild = preparedSelectedParent.data().getValue(feature);
        Object selectedChild = parentGoal.data().getValue(feature);
        if (childIDs.size() != 1 || !childIDs.get(0).equals(sourceChild) || !CDOIDUtil.isNull((CDOID)selectedChild))
        {
          throw new InvalidGoalException(childIDs.get(0), containerID);
        }

        parentGoal.setValue(feature, childIDs.get(0));
      }

      Set<EStructuralFeature> features = new HashSet<>();

      if (plannedParent != null)
      {
        features.addAll(plannedParent.affectedFeatures);
      }

      features.add(feature);
      InternalCDORevisionDelta delta = null;
      Classification classification = plannedParent == null ? Classification.CHANGED : plannedParent.classification;

      if (isLive(targetParent))
      {
        InternalCDORevision preparedTargetParent = prepare(targetParent, features);
        delta = CDORevisionChangeUtil.compareFeatures(preparedTargetParent, parentGoal, features);
        if (!delta.isEmpty())
        {
          delta.setVersion(targetParent.getVersion());
          if (classification == Classification.UNCHANGED)
          {
            classification = Classification.CHANGED;
          }
        }
      }

      PlannedRevision updatedParent = new PlannedRevision(containerID, classification, targetParent, parentGoal,
          plannedParent == null ? null : plannedParent.predecessorRevision, delta, features);
      revisions.put(containerID, updatedParent);
    }

    private void prepareNewLineage(InternalCDORevision goal, InternalCDORevision predecessor)
    {
      goal.setBranchPoint(targetBranchPoint);
      int version = predecessor == null ? 0 : predecessor.getVersion();

      goal.setVersion(version);
      goal.setRevised(CDORevision.UNSPECIFIED_DATE);
    }

    private InternalCDORevision getPredecessor(CDOID id, InternalCDORevision target)
    {
      if (detachClosureSet.contains(id) && isLive(target))
      {
        return target;
      }

      return null;
    }

    private InternalCDORevision targetRevision(CDOID id)
    {
      return targetProvider == null ? null : (InternalCDORevision)targetProvider.getRevision(id);
    }

    private void claim(CDOID id, String changeKind)
    {
      String oldChangeKind = claims.put(id, changeKind);
      if (oldChangeKind != null)
      {
        throw new IllegalArgumentException("Object " + id + " occurs as both " + oldChangeKind + " and " + changeKind); //$NON-NLS-1$
      }
    }

    private InternalCDORevision resultBaseRevision(CDOID id)
    {
      return resultBaseProvider == null ? null : (InternalCDORevision)resultBaseProvider.getRevision(id);
    }

    private InternalCDORevision prepare(InternalCDORevision revision, Set<EStructuralFeature> features)
    {
      charge(Math.max(1, features.size()));
      return preparer.prepare(revision, features);
    }

    private void charge(long units)
    {
      if (workBudget != null)
      {
        workBudget.charge(units);
      }
    }

    private boolean isLive(InternalCDORevision revision)
    {
      return revision != null;
    }

    private Set<EStructuralFeature> getContainmentFeatures(InternalCDORevision revision)
    {
      Set<EStructuralFeature> result = new HashSet<>();
      for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
      {
        if (feature instanceof EReference && ((EReference)feature).isContainment())
        {
          result.add(feature);
        }
      }

      return result;
    }
  }
}
