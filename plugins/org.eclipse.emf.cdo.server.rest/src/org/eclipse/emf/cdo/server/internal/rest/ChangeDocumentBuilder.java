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
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.delta.CDOAddFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOClearFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOContainerFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOListFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOMoveFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORemoveFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Converts one native revision delta into the operations and branch-aware preconditions accepted by the REST commit endpoint.
 *
 * @author Eike Stepper
 */
public final class ChangeDocumentBuilder
{
  private ChangeDocumentBuilder()
  {
  }

  /**
   * Converts the native delta from {@code origin} to {@code destination} into an ordinary REST commit document while
   * checking changed references and source revisions for read authorization.
   *
   * @param context the authenticated request context used for repository access and permission checks
   * @param origin the base revision whose state the generated precondition describes
   * @param destination the compared revision supplying target feature values
   * @param delta the native delta in origin-to-destination order
   * @param destinationValues a bounded copy containing values loaded for changed features
   * @return the generated document and any reasons it cannot be applied
   */
  public static Result build(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      InternalCDORevision destinationValues)
  {
    return build(context, origin, destination, delta, destinationValues, Collections.emptySet());
  }

  /**
   * Converts a native object delta while treating the supplied persistent identities as objects declared for integration
   * by the enclosing repository change set. References to those identities require destination authorization but do
   * not need an origin revision precondition because they are introduced by their own provenance-checked create
   * operation.
   *
   * @param context the authenticated request context
   * @param origin the starting object revision
   * @param destination the resulting object revision
   * @param delta the native origin-to-destination revision delta
   * @param destinationValues the destination values loaded for changed features
   * @param integratedIDs the persistent identities declared by the containing change set
   * @return the converted operations and any limitations
   */
  public static Result build(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      InternalCDORevision destinationValues, Set<CDOID> integratedIDs)
  {
    CDOBranchPoint originContext = origin.getBranch().getPoint(origin.getTimeStamp());
    CDOBranchPoint destinationContext = destination.getBranch().getPoint(destination.getTimeStamp());
    return build(context, origin, destination, delta, destinationValues, integratedIDs, originContext, destinationContext);
  }

  /**
   * Converts a native object delta while authorizing its dependencies at the selected repository branch points.
   * Revision coordinates remain attached to the supplied revisions; the contexts determine authorization and
   * precondition lookup for inherited objects whose own revisions predate either selected point.
   *
   * @param context the authenticated request context
   * @param origin the starting object revision
   * @param destination the resulting object revision
   * @param delta the native origin-to-destination revision delta
   * @param destinationValues the destination values loaded for changed features
   * @param integratedIDs the persistent identities declared by the containing change set
   * @param originContext the selected origin repository branch point
   * @param destinationContext the selected destination repository branch point
   * @return the converted operations and any limitations
   */
  public static Result build(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      InternalCDORevision destinationValues, Set<CDOID> integratedIDs, CDOBranchPoint originContext, CDOBranchPoint destinationContext)
  {
    return build(context, origin, destination, delta, destinationValues, null, integratedIDs, originContext, destinationContext);
  }

  /**
   * Builds a change document and resolves changed containment dependencies against the calculated destination state.
   * The provider is used when a new container revision exists only in the application plan and is not yet available
   * from the repository at the destination branch point.
   *
   * @param context the authenticated request context
   * @param origin the revision before the planned change
   * @param destination the calculated destination revision
   * @param delta the target-relative revision delta
   * @param destinationValues the prepared destination values for the changed object
   * @param destinationProvider the planned destination revisions, or {@code null} when no application plan is used
   * @param integratedIDs the identities created by the same document
   * @param originContext the branch point used for origin-side authorization and preconditions
   * @param destinationContext the branch point used for destination-side authorization
   * @return the generated operations and any limitations
   */
  public static Result build(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      InternalCDORevision destinationValues, CDORevisionProvider destinationProvider, Set<CDOID> integratedIDs, CDOBranchPoint originContext,
      CDOBranchPoint destinationContext)
  {
    return build(context, origin, destination, delta, destinationValues, destinationProvider, integratedIDs, originContext, destinationContext, Map.of(),
        false);
  }

  /**
   * Builds a bounded change document using planned containment dependencies and selected authorization contexts.
   *
   * @param context the authenticated request context
   * @param origin the revision before the planned change
   * @param destination the calculated destination revision
   * @param delta the target-relative revision delta
   * @param destinationValues the prepared destination values for the changed object
   * @param destinationProvider the planned destination revisions, or {@code null} when no application plan is used
   * @param integratedIDs the identities created by the same document
   * @param originContext the branch point used for origin-side authorization and preconditions
   * @param destinationContext the branch point used for destination-side authorization
   * @param parentCoveredChildren persistent children whose preconditions are covered by a parent operation
   * @param allowOriginOwnerFallback whether an origin owner may substitute for an absent destination owner
   * @return the generated operations and any limitations
   */
  public static Result build(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      InternalCDORevision destinationValues, CDORevisionProvider destinationProvider, Set<CDOID> integratedIDs, CDOBranchPoint originContext,
      CDOBranchPoint destinationContext, Map<CDOID, CDOID> parentCoveredChildren, boolean allowOriginOwnerFallback)
  {
    InternalRepository repository = context.getRepository();
    context.getWorkBudget().charge(1);
    int maxOperations = context.getConfiguration().getMaxOperations();
    int maxCollectionSize = context.getConfiguration().getMaxCollectionLimit();
    ChangeDocument changeDocument = new ChangeDocument();
    List<String> limitations = new ArrayList<>();
    context.getWorkBudget().charge(1);
    changeDocument.addPrecondition(origin);

    if (delta != null)
    {
      context.getWorkBudget().charge(delta.getFeatureDeltas().size());
    }

    if (hasOversizedChangedCollection(origin, destination, delta, maxCollectionSize))
    {
      limitations.add("collection-limit"); //$NON-NLS-1$
      return new Result(changeDocument, limitations);
    }

    authorizeChangedReferences(context, origin, destination, delta, changeDocument, limitations, integratedIDs, originContext, destinationContext);

    boolean originDetached = origin instanceof DetachedCDORevision;
    boolean destinationDetached = destination instanceof DetachedCDORevision;
    if (originDetached && !destinationDetached)
    {
      limitations.add("reattachment-requires-additional-object-operations"); //$NON-NLS-1$
    }
    else if (!originDetached && destinationDetached)
    {
      addContainerPrecondition(context, origin, originContext, changeDocument, limitations);
      context.getWorkBudget().charge(1);
      changeDocument.addOperation(maxOperations, "op", "detach", "object", JsonUtil.idString(origin.getID())); //$NON-NLS-1$ //$NON-NLS-2$
    }
    else if (delta == null || delta.isEmpty())
    {
      limitations.add("no-changes"); //$NON-NLS-1$
    }
    else
    {
      for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
      {
        if (featureDelta instanceof CDOContainerFeatureDelta)
        {
          writeContainerChange(changeDocument, maxOperations, context, origin, destination, destinationProvider, (CDOContainerFeatureDelta)featureDelta,
              limitations, integratedIDs, originContext, destinationContext, parentCoveredChildren, allowOriginOwnerFallback);
          continue;
        }

        EStructuralFeature feature = featureDelta.getFeature();
        if (feature == null)
        {
          limitations.add("unsupported-native-delta:" + featureDelta.getType().name()); //$NON-NLS-1$
          continue;
        }

        writeFeatureOperations(changeDocument, maxOperations, repository, context.getWorkBudget(), destinationValues, featureDelta, feature);
      }
    }

    if (changeDocument.isOperationLimitExceeded())
    {
      limitations.add("operation-limit"); //$NON-NLS-1$
    }

    return new Result(changeDocument, limitations);
  }

  /**
   * Adds the persisted owner dependency for an explicit detach operation.
   *
   * @param context the authenticated repository request context
   * @param revision the persisted object revision being detached
   * @param originContext the selected origin branch point
   * @param changeDocument the document receiving the owner precondition
   * @param limitations the limitations receiving a missing-owner reason
   */
  public static void addDetachDependencies(RepositoryRequestContext context, InternalCDORevision revision, CDOBranchPoint originContext,
      ChangeDocument changeDocument, List<String> limitations)
  {
    addContainerPrecondition(context, revision, originContext, changeDocument, limitations);
  }

  private static void authorizeChangedReferences(RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination,
      CDORevisionDelta delta, ChangeDocument changeDocument, List<String> limitations, Set<CDOID> integratedIDs, CDOBranchPoint originContext,
      CDOBranchPoint destinationContext)
  {
    if (delta == null)
    {
      return;
    }

    context.getWorkBudget().charge(delta.getFeatureDeltas().size());

    for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
    {
      if (featureDelta instanceof CDOContainerFeatureDelta)
      {
        continue;
      }

      EStructuralFeature feature = featureDelta.getFeature();
      if (!(feature instanceof EReference))
      {
        continue;
      }

      authorizeDependenciesForRevision(context, origin, feature, originContext, originContext, false, changeDocument, limitations, integratedIDs);
      authorizeDependenciesForRevision(context, destination, feature, destinationContext, originContext, true, changeDocument, limitations, integratedIDs);
    }
  }

  private static void authorizeDependenciesForRevision(RepositoryRequestContext context, InternalCDORevision source, EStructuralFeature feature,
      CDOBranchPoint valuePoint, CDOBranchPoint originPoint, boolean destinationValues, ChangeDocument changeDocument, List<String> limitations,
      Set<CDOID> integratedIDs)
  {
    int configuredMaxCollection = context.getConfiguration().getMaxCollectionLimit();
    int maxCollectionSize = configuredMaxCollection;

    for (Object value : values(source, feature, context.getRepository(), context.getWorkBudget(), maxCollectionSize))
    {
      context.getWorkBudget().charge(1);

      if (!(value instanceof CDOID) || value instanceof CDOIDExternal || CDOIDUtil.isNull((CDOID)value) || source.getID().equals(value))
      {
        continue;
      }

      context.getWorkBudget().chargeRevisionLookup();

      InternalCDORevision valueRevision = context.getRevision((CDOID)value, valuePoint);
      if (valueRevision != null)
      {
        requireReadable(context, valueRevision, valuePoint);
      }

      context.getWorkBudget().chargeRevisionLookup();

      InternalCDORevision originRevision = context.getRevision((CDOID)value, originPoint);
      if (originRevision == null)
      {
        if (destinationValues && !integratedIDs.contains(value))
        {
          limitations.add("dependency-not-present-at-origin:" + JsonUtil.idString((CDOID)value)); //$NON-NLS-1$
        }

        continue;
      }

      requireReadable(context, originRevision, originPoint);
      changeDocument.addPrecondition(originRevision);
    }
  }

  private static void writeContainerChange(ChangeDocument changeDocument, int maxOperations, RepositoryRequestContext context, InternalCDORevision origin,
      InternalCDORevision destination, CDORevisionProvider destinationProvider, CDOContainerFeatureDelta delta, List<String> limitations,
      Set<CDOID> integratedIDs, CDOBranchPoint originContext, CDOBranchPoint destinationContext, Map<CDOID, CDOID> parentCoveredChildren,
      boolean allowOriginOwnerFallback)
  {
    CDOID oldOwnerID = ownerID(origin);
    CDOID newOwnerID = ownerID(destination);
    boolean parentCovered = newOwnerID != null && newOwnerID.equals(parentCoveredChildren.get(destination.getID()));

    if (oldOwnerID != null)
    {
      addOwnerPrecondition(context, oldOwnerID, originContext, changeDocument, limitations);
    }

    if (newOwnerID == null)
    {
      limitations.add("resource-root-change-requires-additional-operations"); //$NON-NLS-1$
      return;
    }

    InternalCDORevision newOwner = destinationProvider == null ? null : (InternalCDORevision)destinationProvider.getRevision(newOwnerID);
    if (newOwner == null)
    {
      if (ChangeSetService.isPlannedDetached(destinationProvider, newOwnerID))
      {
        limitations.add("container-detached-at-destination:" + JsonUtil.idString(newOwnerID)); //$NON-NLS-1$
        return;
      }

      context.getWorkBudget().chargeRevisionLookup();
      newOwner = context.getRevision(newOwnerID, destinationContext);
    }

    if (newOwner == null)
    {
      limitations.add("container-not-present-at-destination:" + JsonUtil.idString(newOwnerID)); //$NON-NLS-1$
      return;
    }

    context.getWorkBudget().chargeRevisionLookup();

    InternalCDORevision destinationOwner = context.getRevision(newOwnerID, destinationContext);
    if (destinationOwner != null)
    {
      requireReadable(context, destinationOwner, destinationContext);
    }
    else if (!integratedIDs.contains(newOwnerID) && allowOriginOwnerFallback)
    {
      context.getWorkBudget().chargeRevisionLookup();

      InternalCDORevision originOwner = context.getRevision(newOwnerID, originContext);
      if (originOwner == null)
      {
        limitations.add("container-not-present-at-destination:" + JsonUtil.idString(newOwnerID)); //$NON-NLS-1$
        return;
      }

      requireReadable(context, originOwner, originContext);
    }

    if (!integratedIDs.contains(newOwnerID))
    {
      addOwnerPrecondition(context, newOwnerID, originContext, changeDocument, limitations);
    }

    EStructuralFeature feature;

    if (destination.getContainerID() instanceof CDOID && !CDOIDUtil.isNull((CDOID)destination.getContainerID()))
    {
      feature = CDORevisionData.calculateContainingReference(delta.getContainerFeatureID(), destination.getEClass(), newOwner.getEClass());
    }
    else if (newOwner.isResource())
    {
      feature = EresourcePackage.eINSTANCE.getCDOResource_Contents();
    }
    else
    {
      limitations.add("unsupported-container-feature"); //$NON-NLS-1$
      return;
    }

    if (!(feature instanceof EReference) || !((EReference)feature).isContainment())
    {
      limitations.add("unsupported-container-feature"); //$NON-NLS-1$
      return;
    }

    if (!feature.isMany())
    {
      if (parentCovered)
      {
        return;
      }

      context.getWorkBudget().charge(1);
      changeDocument.addOperation(maxOperations, "op", "set", "object", JsonUtil.idString(newOwnerID), "feature", feature.getName(), "value", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          Collections.singletonMap("$ref", JsonUtil.idString(destination.getID()))); //$NON-NLS-1$
      return;
    }

    int index = indexOf(context.getRepository(), context.getWorkBudget(), newOwner, feature, destination.getID(),
        context.getConfiguration().getMaxCollectionLimit());
    if (index < 0)
    {
      limitations.add("container-child-not-found"); //$NON-NLS-1$
      return;
    }

    if (parentCovered)
    {
      return;
    }

    context.getWorkBudget().charge(1);
    changeDocument.addOperation(maxOperations, "op", "add", "object", JsonUtil.idString(newOwnerID), "feature", feature.getName(), "index", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        Integer.valueOf(index), "value", Collections.singletonMap("$ref", JsonUtil.idString(destination.getID()))); //$NON-NLS-1$
  }

  private static void addContainerPrecondition(RepositoryRequestContext context, InternalCDORevision revision, CDOBranchPoint originContext,
      ChangeDocument changeDocument, List<String> limitations)
  {
    CDOID ownerID = ownerID(revision);
    if (ownerID != null)
    {
      addOwnerPrecondition(context, ownerID, originContext, changeDocument, limitations);
    }
  }

  private static void addOwnerPrecondition(RepositoryRequestContext context, CDOID ownerID, CDOBranchPoint originContext, ChangeDocument changeDocument,
      List<String> limitations)
  {
    context.getWorkBudget().chargeRevisionLookup();

    InternalCDORevision owner = context.getRevision(ownerID, originContext);
    if (owner == null)
    {
      limitations.add("container-not-present-at-origin:" + JsonUtil.idString(ownerID)); //$NON-NLS-1$
      return;
    }

    requireReadable(context, owner, originContext);
    context.getWorkBudget().charge(1);
    changeDocument.addPrecondition(owner);
  }

  private static CDOID ownerID(InternalCDORevision revision)
  {
    Object containerID = revision.getContainerID();
    if (containerID instanceof CDOID && !CDOIDUtil.isNull((CDOID)containerID))
    {
      return (CDOID)containerID;
    }

    CDOID resourceID = revision.getResourceID();
    if (resourceID != null && !CDOIDUtil.isNull(resourceID) && !revision.isResource())
    {
      return resourceID;
    }

    return null;
  }

  private static void writeFeatureOperations(ChangeDocument changeDocument, int maxOperations, InternalRepository repository, RestWorkBudget workBudget,
      InternalCDORevision destination, CDOFeatureDelta delta, EStructuralFeature feature)
  {
    if (delta.getType() == CDOFeatureDelta.Type.UNSET)
    {
      workBudget.charge(1);
      changeDocument.addOperation(maxOperations, "op", "unset", "object", JsonUtil.idString(destination.getID()), "feature", feature.getName()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      return;
    }

    if (feature.isMany())
    {
      if (delta instanceof CDOListFeatureDelta
          && writeListOperations(changeDocument, maxOperations, workBudget, destination, (CDOListFeatureDelta)delta, feature))
      {
        return;
      }

      int size = destination.size(feature);
      workBudget.charge(size);

      if (size > 0)
      {
        repository.ensureChunk(destination, feature, 0, size);
      }

      CDOList values = destination.getListOrNull(feature);
      if (size > 0 && values == null)
      {
        throw new CDORestException(500, "revision-not-loaded", "The repository did not load a changed collection value."); //$NON-NLS-1$
      }

      List<Object> serializedValues = new ArrayList<>(size);

      for (int i = 0; values != null && i < size; i++)
      {
        workBudget.charge(1);

        if (!values.isLoadedAt(i))
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load a changed collection value."); //$NON-NLS-1$
        }

        serializedValues.add(JsonUtil.featureValue(feature, values.get(i, false), destination, i));
      }

      workBudget.charge(1);
      changeDocument.addOperation(maxOperations, "op", "set", "object", JsonUtil.idString(destination.getID()), "feature", feature.getName(), "value", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          serializedValues);
      return;
    }

    workBudget.charge(1);
    changeDocument.addOperation(maxOperations, "op", "set", "object", JsonUtil.idString(destination.getID()), "feature", feature.getName(), "value", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        JsonUtil.featureValue(feature, destination.getValue(feature), destination, -1));
  }

  private static boolean writeListOperations(ChangeDocument changeDocument, int maxOperations, RestWorkBudget workBudget, InternalCDORevision destination,
      CDOListFeatureDelta delta, EStructuralFeature feature)
  {
    if (feature instanceof EAttribute)
    {
      Class<?> instanceClass = ((EAttribute)feature).getEAttributeType().getInstanceClass();
      if (instanceClass == CDOBlob.class || instanceClass == CDOClob.class)
      {
        return false;
      }
    }

    if (delta.getListChanges().isEmpty())
    {
      return false;
    }

    workBudget.charge(delta.getListChanges().size());

    for (CDOFeatureDelta listDelta : delta.getListChanges())
    {
      if (listDelta instanceof CDOClearFeatureDelta
          || !(listDelta instanceof CDOAddFeatureDelta || listDelta instanceof CDORemoveFeatureDelta || listDelta instanceof CDOMoveFeatureDelta))
      {
        return false;
      }
    }

    for (CDOFeatureDelta listDelta : delta.getListChanges())
    {
      String object = JsonUtil.idString(destination.getID());

      if (listDelta instanceof CDOAddFeatureDelta)
      {
        CDOAddFeatureDelta add = (CDOAddFeatureDelta)listDelta;
        changeDocument.addOperation(maxOperations, "op", "add", "object", object, "feature", feature.getName(), "index", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Integer.valueOf(add.getIndex()), "value", JsonUtil.featureValue(feature, add.getValue())); //$NON-NLS-1$
      }
      else if (listDelta instanceof CDORemoveFeatureDelta)
      {
        CDORemoveFeatureDelta remove = (CDORemoveFeatureDelta)listDelta;
        changeDocument.addOperation(maxOperations, "op", "remove", "object", object, "feature", feature.getName(), "index", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Integer.valueOf(remove.getIndex()));
      }
      else
      {
        CDOMoveFeatureDelta move = (CDOMoveFeatureDelta)listDelta;
        changeDocument.addOperation(maxOperations, "op", "move", "object", object, "feature", feature.getName(), "from", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
            Integer.valueOf(move.getOldPosition()), "to", Integer.valueOf(move.getNewPosition())); //$NON-NLS-1$
      }
    }

    return true;
  }

  private static int indexOf(InternalRepository repository, RestWorkBudget workBudget, InternalCDORevision revision, EStructuralFeature feature, CDOID id,
      int maxCollectionSize)
  {
    int size = revision.size(feature);
    workBudget.chargeCollection(size, maxCollectionSize);
    InternalCDORevision copy = revision.copy();

    if (size > 0)
    {
      repository.ensureChunk(copy, feature, 0, size);
    }

    CDOList values = copy.getListOrNull(feature);

    for (int i = 0; values != null && i < size; i++)
    {
      if (!values.isLoadedAt(i))
      {
        throw new CDORestException(500, "revision-not-loaded", "The repository did not load a changed collection value."); //$NON-NLS-1$
      }

      if (id.equals(values.get(i, false)))
      {
        return i;
      }
    }

    return -1;
  }

  private static List<Object> values(InternalCDORevision revision, EStructuralFeature feature, InternalRepository repository, RestWorkBudget workBudget,
      int maxCollectionSize)
  {
    int size = feature.isMany() ? revision.size(feature) : 1;
    workBudget.chargeCollection(size, maxCollectionSize);
    InternalCDORevision copy = revision.copy();

    if (!feature.isMany())
    {
      return Collections.singletonList(copy.getValue(feature));
    }

    size = copy.size(feature);
    if (size > 0)
    {
      repository.ensureChunk(copy, feature, 0, size);
    }

    CDOList list = copy.getListOrNull(feature);
    List<Object> result = new ArrayList<>(size);

    for (int i = 0; list != null && i < size; i++)
    {
      if (!list.isLoadedAt(i))
      {
        throw new CDORestException(500, "revision-not-loaded", "The repository did not load a changed collection value."); //$NON-NLS-1$
      }

      result.add(list.get(i, false));
    }

    return result;
  }

  private static boolean hasOversizedChangedCollection(InternalCDORevision origin, InternalCDORevision destination, CDORevisionDelta delta,
      int maxCollectionSize)
  {
    if (delta == null)
    {
      return false;
    }

    for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
    {
      EStructuralFeature feature = featureDelta.getFeature();
      if (feature != null //
          && feature.isMany()//
          && maxCollectionSize != CDORestConfiguration.UNLIMITED //
          && (origin.size(feature) > maxCollectionSize //
              || destination.size(feature) > maxCollectionSize))
      {
        return true;
      }
    }

    return false;
  }

  private static void requireReadable(RepositoryRequestContext context, InternalCDORevision revision, CDOBranchPoint securityContext)
  {
    CDOPermission permission = context.getPermission(revision, securityContext);
    if (!permission.isReadable())
    {
      throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read both selected revisions and their dependencies."); //$NON-NLS-1$
    }
  }

  /**
   * Contains the converted commit document and reasons that prevent its execution.
   *
   * @author Eike Stepper
   */
  public static final class Result
  {
    private final ChangeDocument changeDocument;

    private final List<String> limitations;

    /**
     * Creates a conversion result.
     *
     * @param changeDocument the commit-compatible operation document
     * @param limitations reasons that prevent safe execution
     */
    public Result(ChangeDocument changeDocument, List<String> limitations)
    {
      this.changeDocument = changeDocument;
      this.limitations = limitations;
    }

    /**
     * Returns the generated commit document.
     *
     * @return the document, which may contain inspection data when a limitation was found
     */
    public ChangeDocument getChangeDocument()
    {
      return changeDocument;
    }

    /**
     * Returns the reasons that prevent the generated operations from being submitted as a complete change.
     *
     * @return the ordered limitation codes
     */
    public List<String> getLimitations()
    {
      return limitations;
    }
  }
}
