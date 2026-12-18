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

import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import org.eclipse.emf.ecore.EStructuralFeature;

/**
 * Creates request-local revision operands for native comparisons without modifying repository-cached revisions.
 *
 * @author Eike Stepper
 */
public final class RevisionComparisonUtil
{
  private RevisionComparisonUtil()
  {
  }

  /**
   * Copies a revision and materializes all of its many-valued persistent features before a comparison can mutate an
   * origin list. Chunks are loaded from the revision's original branch point because the copy retains its source
   * coordinates until every feature is materialized.
   *
   * @param repository the repository that owns the revision manager and chunk loader
   * @param revision the cached revision to copy
   * @param maxCollectionSize the largest collection size that can be materialized for REST output
   * @return the bounded, fully materialized revision copy, or {@code null} if a collection exceeds the bound
   */
  public static InternalCDORevision copyWithBoundedCollections(InternalRepository repository, InternalCDORevision revision, int maxCollectionSize)
  {
    return copyWithBoundedCollections(repository, revision, maxCollectionSize, null);
  }

  /**
   * Copies a revision while charging its collection preparation against the shared request budget.
   *
   * @param repository the repository that owns the revision manager and chunk loader
   * @param revision the cached revision to copy
   * @param maxCollectionSize the largest collection size that can be materialized, or {@link CDORestConfiguration#UNLIMITED}
   * @param budget the request-scoped work budget
   * @return the bounded, fully materialized revision copy, or {@code null} if a collection exceeds the bound
   */
  public static InternalCDORevision copyWithBoundedCollections(InternalRepository repository, InternalCDORevision revision, int maxCollectionSize,
      RestWorkBudget budget)
  {
    for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
    {
      if (budget != null)
      {
        budget.charge(1);
      }

      if (!feature.isMany())
      {
        continue;
      }

      int size = revision.size(feature);
      if (maxCollectionSize != CDORestConfiguration.UNLIMITED && size > maxCollectionSize)
      {
        if (budget != null)
        {
          budget.chargeCollection(size, maxCollectionSize);
        }

        return null;
      }

      if (budget != null)
      {
        budget.chargeCollection(size, maxCollectionSize);
      }
    }

    InternalCDORevision copy = revision.copy();

    for (EStructuralFeature feature : copy.getClassInfo().getAllPersistentFeatures())
    {
      if (feature.isMany())
      {
        int size = copy.size(feature);
        if (size > 0)
        {
          repository.ensureChunk(copy, feature, 0, size);
        }
      }
    }

    return copy;
  }
}
