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

import org.eclipse.emf.cdo.server.rest.CDORestException;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Immutable, request-scoped controls for graph expansion, feature projection, collection bounds, and technical
 * metadata selection.
 *
 * @author Eike Stepper
 */
final class GraphOptions
{
  private static final Set<String> METADATA_NAMES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList( //
      "identity", "version", "branch", "created", "revised", "resource", "container", "containerFeature", "permission")));

  private final int containmentDepth;

  private final int referenceDepth;

  private final int collectionLimit;

  private final int collectionOffset;

  private final Set<String> metadata;

  private final Set<String> features;

  private GraphOptions(int containmentDepth, int referenceDepth, int collectionLimit, int collectionOffset, //
      Set<String> metadata, Set<String> features)
  {
    this.containmentDepth = containmentDepth;
    this.referenceDepth = referenceDepth;
    this.collectionLimit = collectionLimit;
    this.collectionOffset = collectionOffset;
    this.metadata = metadata;
    this.features = features;
  }

  int getContainmentDepth()
  {
    return containmentDepth;
  }

  int getReferenceDepth()
  {
    return referenceDepth;
  }

  int getCollectionLimit()
  {
    return collectionLimit;
  }

  int getCollectionOffset()
  {
    return collectionOffset;
  }

  Set<String> getMetadata()
  {
    return metadata;
  }

  boolean includesFeature(String featureName)
  {
    return features == null || features.contains(featureName);
  }

  boolean includesMetadata(String name)
  {
    return metadata.contains(name);
  }

  static GraphOptions create(int containmentDepth, int referenceDepth, int collectionLimit, int collectionOffset, String metadata, String features)
  {
    Set<String> metadataSet = new LinkedHashSet<>();

    if ("all".equals(metadata))
    {
      metadataSet.addAll(METADATA_NAMES);
    }
    else if (!"none".equals(metadata))
    {
      for (String name : metadata.split(",", -1))
      {
        if (!METADATA_NAMES.contains(name))
        {
          throw new CDORestException(400, "invalid-metadata", "The metadata parameter contains an unsupported field.");
        }

        metadataSet.add(name);
      }
    }

    Set<String> featureSet = null;

    if (features != null && !features.isEmpty())
    {
      featureSet = new LinkedHashSet<>();

      for (String name : features.split(",", -1))
      {
        if (name.isEmpty())
        {
          throw new CDORestException(400, "invalid-features", "The features parameter contains an empty feature name.");
        }

        featureSet.add(name);
      }
    }

    return new GraphOptions(containmentDepth, referenceDepth, collectionLimit, collectionOffset, //
        Collections.unmodifiableSet(metadataSet), //
        featureSet == null ? null : Collections.unmodifiableSet(featureSet));
  }
}
