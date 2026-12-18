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
package org.eclipse.emf.spi.cdo;

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;

import org.eclipse.emf.ecore.EStructuralFeature;

import java.util.Set;

/**
 * Provides revision-level operations for constructing and comparing merge goal states independently of transaction
 * object materialization.
 *
 * @author Eike Stepper
 * @since 4.32
 */
public final class CDORevisionChangeUtil
{
  private CDORevisionChangeUtil()
  {
  }

  /**
   * Applies a change-set delta to a copy of its base revision and assigns the branch-point coordinates of the resulting
   * goal state. The supplied base must already have every collection needed by the delta materialized at its original
   * revision coordinates.
   *
   * @param baseRevision the revision from which the change-set delta starts
   * @param goalDelta the delta that transforms the base into the goal state
   * @param goalBranchPoint the branch point at which the goal state is being calculated
   * @return the request-local goal revision
   */
  public static InternalCDORevision createGoalRevision(InternalCDORevision baseRevision, CDORevisionDelta goalDelta, CDOBranchPoint goalBranchPoint)
  {
    InternalCDORevision goalRevision = baseRevision.copy();
    goalRevision.setBranchPoint(goalBranchPoint);
    goalRevision.setRevised(CDORevision.UNSPECIFIED_DATE);

    InternalCDORevisionDelta delta = (InternalCDORevisionDelta)goalDelta.copy();
    delta.setTarget(null);
    delta.applyTo(goalRevision);
    return goalRevision;
  }

  /**
   * Calculates a target-relative revision delta while protecting both supplied revisions from the native list delta
   * analyzer, which may use the origin collection as scratch storage. Callers must materialize the relevant collection
   * values before invoking this method so copies retain the correct original revision coordinates.
   *
   * @param targetRevision the current target state
   * @param goalRevision the desired merged state
   * @param features the persistent features to compare, or {@code null} to compare all persistent features
   * @return the delta that transforms the target state into the goal state
   */
  public static InternalCDORevisionDelta compareFeatures(InternalCDORevision targetRevision, InternalCDORevision goalRevision, Set<EStructuralFeature> features)
  {
    InternalCDORevision targetCopy = targetRevision.copy();
    InternalCDORevision goalCopy = goalRevision.copy();
    return goalCopy.compare(targetCopy, features);
  }
}
