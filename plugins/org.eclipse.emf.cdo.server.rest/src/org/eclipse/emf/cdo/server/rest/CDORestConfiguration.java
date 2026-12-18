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
package org.eclipse.emf.cdo.server.rest;

import org.eclipse.emf.cdo.common.revision.CDORevision;

import org.eclipse.net4j.util.collection.Tree;
import org.eclipse.net4j.util.om.OMPlatform;

import java.util.Objects;

/**
 * Mutable configuration for one CDO REST service. A new instance reads its defaults from {@link OMPlatform} once when
 * this class is initialized. A service copies the supplied instance when it is constructed, so later changes to this
 * object do not affect an active service.
 * <p>
 * Resource limits use {@link #UNLIMITED} when disabling the limit is meaningful. Depth and offset limits also allow
 * zero. The default collection limit accepts {@link #UNLIMITED} to remove its page-size bound, while a finite maximum
 * collection limit still caps the effective default. The revision reference chunk accepts {@link CDORevision#UNCHUNKED}
 * to use the repository's unchunked legacy loading path.
 *
 * @author Eike Stepper
 */
public final class CDORestConfiguration
{
  /**
   * Sentinel for a configurable resource limit that is disabled.
   */
  public static final int UNLIMITED = -1;

  private static final int DEFAULT_MAX_REQUEST_BYTES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxRequestBytes", 1024 * 1024); //$NON-NLS-1$

  private static final int DEFAULT_MAX_OPERATIONS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxOperations", 1000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_AFFECTED_OBJECTS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxAffectedObjects", 1000); //$NON-NLS-1$

  private static final long DEFAULT_MAX_PROCESSING_WORK = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxProcessingWork", 100000L); //$NON-NLS-1$

  private static final int DEFAULT_MAX_CALCULATION_RESPONSE_BYTES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxCalculationResponseBytes", 16 * 1024 * 1024); //$NON-NLS-1$

  private static final int DEFAULT_MAX_JSON_DEPTH = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxJsonDepth", 32); //$NON-NLS-1$

  private static final int DEFAULT_MAX_PATH_LENGTH = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxPathLength", 8192); //$NON-NLS-1$

  private static final int DEFAULT_MAX_QUERY_LENGTH = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxQueryLength", 16384); //$NON-NLS-1$

  private static final int DEFAULT_MAX_QUERY_PARAMETERS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxQueryParameters", 32); //$NON-NLS-1$

  private static final int DEFAULT_MAX_CONTAINMENT_DEPTH = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxContainmentDepth", 16); //$NON-NLS-1$

  private static final int DEFAULT_MAX_REFERENCE_DEPTH = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxReferenceDepth", 8); //$NON-NLS-1$

  private static final int DEFAULT_COLLECTION_LIMIT = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.defaultCollectionLimit", 100); //$NON-NLS-1$

  private static final int DEFAULT_MAX_COLLECTION_LIMIT = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxCollectionLimit", 5000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_COLLECTION_OFFSET = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxCollectionOffset", 1000000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_GRAPH_OBJECTS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxGraphObjects", 10000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_GRAPH_VALUES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxGraphValues", 100000); //$NON-NLS-1$

  private static final int DEFAULT_REVISION_REFERENCE_CHUNK = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.revisionReferenceChunk", 64); //$NON-NLS-1$

  private static final long DEFAULT_MAX_LOB_UPLOAD_BYTES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxLobUploadBytes", 1024L * 1024 * 1024); //$NON-NLS-1$

  private static final long DEFAULT_MAX_STAGED_LOB_BYTES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxStagedLobBytes", 4L * 1024 * 1024 * 1024); //$NON-NLS-1$

  private static final long DEFAULT_MAX_LOB_STORAGE_BYTES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxLobStorageBytes", 16L * 1024 * 1024 * 1024); //$NON-NLS-1$

  private static final long DEFAULT_LOB_STAGING_TIMEOUT_MILLIS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.lobStagingTimeoutMillis", 30L * 60 * 1000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_QUERY_CANDIDATES = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxQueryCandidates", 10000); //$NON-NLS-1$

  private static final int DEFAULT_MAX_QUERY_RESULTS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.maxQueryResults", 1000); //$NON-NLS-1$

  private static final long DEFAULT_QUERY_TIMEOUT_MILLIS = //
      OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.server.rest.queryTimeoutMillis", 30000L); //$NON-NLS-1$

  private int maxRequestBytes;

  private int maxOperations;

  private int maxAffectedObjects;

  private long maxProcessingWork;

  private int maxCalculationResponseBytes;

  private int maxJsonDepth;

  private int maxPathLength;

  private int maxQueryLength;

  private int maxQueryParameters;

  private int maxContainmentDepth;

  private int maxReferenceDepth;

  private int defaultCollectionLimit;

  private int maxCollectionLimit;

  private int maxCollectionOffset;

  private int maxGraphObjects;

  private int maxGraphValues;

  private int revisionReferenceChunk;

  private long maxLobUploadBytes;

  private long maxStagedLobBytes;

  private long maxLobStorageBytes;

  private long lobStagingTimeoutMillis;

  private int maxQueryCandidates;

  private int maxQueryResults;

  private long queryTimeoutMillis;

  /**
   * Creates a configuration using the system-property values read when this class was initialized, or their fallback
   * values when no property is set.
   * <p>
   * Each property is evaluated once for the class, so later system-property changes do not alter this instance.
   *
   * @throws IllegalArgumentException if a configured property has a value outside its supported range
   */
  public CDORestConfiguration()
  {
    setMaxRequestBytes(DEFAULT_MAX_REQUEST_BYTES);
    setMaxOperations(DEFAULT_MAX_OPERATIONS);
    setMaxAffectedObjects(DEFAULT_MAX_AFFECTED_OBJECTS);
    setMaxProcessingWork(DEFAULT_MAX_PROCESSING_WORK);
    setMaxCalculationResponseBytes(DEFAULT_MAX_CALCULATION_RESPONSE_BYTES);
    setMaxJsonDepth(DEFAULT_MAX_JSON_DEPTH);
    setMaxPathLength(DEFAULT_MAX_PATH_LENGTH);
    setMaxQueryLength(DEFAULT_MAX_QUERY_LENGTH);
    setMaxQueryParameters(DEFAULT_MAX_QUERY_PARAMETERS);
    setMaxContainmentDepth(DEFAULT_MAX_CONTAINMENT_DEPTH);
    setMaxReferenceDepth(DEFAULT_MAX_REFERENCE_DEPTH);
    setDefaultCollectionLimit(DEFAULT_COLLECTION_LIMIT);
    setMaxCollectionLimit(DEFAULT_MAX_COLLECTION_LIMIT);
    setMaxCollectionOffset(DEFAULT_MAX_COLLECTION_OFFSET);
    setMaxGraphObjects(DEFAULT_MAX_GRAPH_OBJECTS);
    setMaxGraphValues(DEFAULT_MAX_GRAPH_VALUES);
    setRevisionReferenceChunk(DEFAULT_REVISION_REFERENCE_CHUNK);
    setMaxLobUploadBytes(DEFAULT_MAX_LOB_UPLOAD_BYTES);
    setMaxStagedLobBytes(DEFAULT_MAX_STAGED_LOB_BYTES);
    setMaxLobStorageBytes(DEFAULT_MAX_LOB_STORAGE_BYTES);
    setLobStagingTimeoutMillis(DEFAULT_LOB_STAGING_TIMEOUT_MILLIS);
    setMaxQueryCandidates(DEFAULT_MAX_QUERY_CANDIDATES);
    setMaxQueryResults(DEFAULT_MAX_QUERY_RESULTS);
    setQueryTimeoutMillis(DEFAULT_QUERY_TIMEOUT_MILLIS);
  }

  /**
   * Creates a configuration from repository settings in a configuration tree. Missing or blank attributes use the
   * corresponding system-property defaults captured when this class was initialized. Explicit tree values are parsed
   * and validated directly, so an unused system-property default cannot reject an explicit override.
   *
   * @param config the tree containing REST configuration attributes
   * @throws NullPointerException if {@code config} is {@code null}
   * @throws IllegalArgumentException if a supplied value is not an integer or falls outside the setting's range
   */
  public CDORestConfiguration(Tree config)
  {
    Objects.requireNonNull(config, "config"); //$NON-NLS-1$
    setMaxRequestBytes(parseInteger(config, "maxRequestBytes", DEFAULT_MAX_REQUEST_BYTES)); //$NON-NLS-1$
    setMaxOperations(parseInteger(config, "maxOperations", DEFAULT_MAX_OPERATIONS)); //$NON-NLS-1$
    setMaxAffectedObjects(parseInteger(config, "maxAffectedObjects", DEFAULT_MAX_AFFECTED_OBJECTS)); //$NON-NLS-1$
    setMaxProcessingWork(parseLong(config, "maxProcessingWork", DEFAULT_MAX_PROCESSING_WORK)); //$NON-NLS-1$
    setMaxCalculationResponseBytes(parseInteger(config, "maxCalculationResponseBytes", DEFAULT_MAX_CALCULATION_RESPONSE_BYTES)); //$NON-NLS-1$
    setMaxJsonDepth(parseInteger(config, "maxJsonDepth", DEFAULT_MAX_JSON_DEPTH)); //$NON-NLS-1$
    setMaxPathLength(parseInteger(config, "maxPathLength", DEFAULT_MAX_PATH_LENGTH)); //$NON-NLS-1$
    setMaxQueryLength(parseInteger(config, "maxQueryLength", DEFAULT_MAX_QUERY_LENGTH)); //$NON-NLS-1$
    setMaxQueryParameters(parseInteger(config, "maxQueryParameters", DEFAULT_MAX_QUERY_PARAMETERS)); //$NON-NLS-1$
    setMaxContainmentDepth(parseInteger(config, "maxContainmentDepth", DEFAULT_MAX_CONTAINMENT_DEPTH)); //$NON-NLS-1$
    setMaxReferenceDepth(parseInteger(config, "maxReferenceDepth", DEFAULT_MAX_REFERENCE_DEPTH)); //$NON-NLS-1$
    setDefaultCollectionLimit(parseInteger(config, "defaultCollectionLimit", DEFAULT_COLLECTION_LIMIT)); //$NON-NLS-1$
    setMaxCollectionLimit(parseInteger(config, "maxCollectionLimit", DEFAULT_MAX_COLLECTION_LIMIT)); //$NON-NLS-1$
    setMaxCollectionOffset(parseInteger(config, "maxCollectionOffset", DEFAULT_MAX_COLLECTION_OFFSET)); //$NON-NLS-1$
    setMaxGraphObjects(parseInteger(config, "maxGraphObjects", DEFAULT_MAX_GRAPH_OBJECTS)); //$NON-NLS-1$
    setMaxGraphValues(parseInteger(config, "maxGraphValues", DEFAULT_MAX_GRAPH_VALUES)); //$NON-NLS-1$
    setRevisionReferenceChunk(parseInteger(config, "revisionReferenceChunk", DEFAULT_REVISION_REFERENCE_CHUNK)); //$NON-NLS-1$
    setMaxLobUploadBytes(parseLong(config, "maxLobUploadBytes", DEFAULT_MAX_LOB_UPLOAD_BYTES)); //$NON-NLS-1$
    setMaxStagedLobBytes(parseLong(config, "maxStagedLobBytes", DEFAULT_MAX_STAGED_LOB_BYTES)); //$NON-NLS-1$
    setMaxLobStorageBytes(parseLong(config, "maxLobStorageBytes", DEFAULT_MAX_LOB_STORAGE_BYTES)); //$NON-NLS-1$
    setLobStagingTimeoutMillis(parseLong(config, "lobStagingTimeoutMillis", DEFAULT_LOB_STAGING_TIMEOUT_MILLIS)); //$NON-NLS-1$
    setMaxQueryCandidates(parseInteger(config, "maxQueryCandidates", DEFAULT_MAX_QUERY_CANDIDATES)); //$NON-NLS-1$
    setMaxQueryResults(parseInteger(config, "maxQueryResults", DEFAULT_MAX_QUERY_RESULTS)); //$NON-NLS-1$
    setQueryTimeoutMillis(parseLong(config, "queryTimeoutMillis", DEFAULT_QUERY_TIMEOUT_MILLIS)); //$NON-NLS-1$
  }

  /**
   * Copies all configured values from another configuration without re-reading any system properties.
   *
   * @param source the configuration to copy
   * @throws NullPointerException if {@code source} is {@code null}
   */
  public CDORestConfiguration(CDORestConfiguration source)
  {
    Objects.requireNonNull(source, "source"); //$NON-NLS-1$
    maxRequestBytes = source.maxRequestBytes;
    maxOperations = source.maxOperations;
    maxAffectedObjects = source.maxAffectedObjects;
    maxProcessingWork = source.maxProcessingWork;
    maxCalculationResponseBytes = source.maxCalculationResponseBytes;
    maxJsonDepth = source.maxJsonDepth;
    maxPathLength = source.maxPathLength;
    maxQueryLength = source.maxQueryLength;
    maxQueryParameters = source.maxQueryParameters;
    maxContainmentDepth = source.maxContainmentDepth;
    maxReferenceDepth = source.maxReferenceDepth;
    defaultCollectionLimit = source.defaultCollectionLimit;
    maxCollectionLimit = source.maxCollectionLimit;
    maxCollectionOffset = source.maxCollectionOffset;
    maxGraphObjects = source.maxGraphObjects;
    maxGraphValues = source.maxGraphValues;
    revisionReferenceChunk = source.revisionReferenceChunk;
    maxLobUploadBytes = source.maxLobUploadBytes;
    maxStagedLobBytes = source.maxStagedLobBytes;
    maxLobStorageBytes = source.maxLobStorageBytes;
    lobStagingTimeoutMillis = source.lobStagingTimeoutMillis;
    maxQueryCandidates = source.maxQueryCandidates;
    maxQueryResults = source.maxQueryResults;
    queryTimeoutMillis = source.queryTimeoutMillis;
  }

  /**
   * Compares this configuration with another by all configured values. The configured default collection limit is
   * compared directly rather than through its effective, maximum-capped value.
   *
   * @param obj the object to compare with this configuration
   * @return {@code true} if {@code obj} is a configuration with the same configured values
   */
  @Override
  public boolean equals(Object obj)
  {
    if (this == obj)
    {
      return true;
    }

    if (!(obj instanceof CDORestConfiguration))
    {
      return false;
    }

    CDORestConfiguration other = (CDORestConfiguration)obj;
    return maxRequestBytes == other.maxRequestBytes //
        && maxOperations == other.maxOperations //
        && maxAffectedObjects == other.maxAffectedObjects //
        && maxProcessingWork == other.maxProcessingWork //
        && maxCalculationResponseBytes == other.maxCalculationResponseBytes //
        && maxJsonDepth == other.maxJsonDepth //
        && maxPathLength == other.maxPathLength //
        && maxQueryLength == other.maxQueryLength //
        && maxQueryParameters == other.maxQueryParameters //
        && maxContainmentDepth == other.maxContainmentDepth //
        && maxReferenceDepth == other.maxReferenceDepth //
        && defaultCollectionLimit == other.defaultCollectionLimit //
        && maxCollectionLimit == other.maxCollectionLimit //
        && maxCollectionOffset == other.maxCollectionOffset //
        && maxGraphObjects == other.maxGraphObjects //
        && maxGraphValues == other.maxGraphValues //
        && revisionReferenceChunk == other.revisionReferenceChunk //
        && maxLobUploadBytes == other.maxLobUploadBytes //
        && maxStagedLobBytes == other.maxStagedLobBytes //
        && maxLobStorageBytes == other.maxLobStorageBytes //
        && lobStagingTimeoutMillis == other.lobStagingTimeoutMillis //
        && maxQueryCandidates == other.maxQueryCandidates //
        && maxQueryResults == other.maxQueryResults //
        && queryTimeoutMillis == other.queryTimeoutMillis;
  }

  /**
   * Returns a hash code based on all configured values.
   *
   * @return a hash code consistent with {@link #equals(Object)}
   */
  @Override
  public int hashCode()
  {
    return Objects.hash(maxRequestBytes, maxOperations, maxAffectedObjects, maxProcessingWork, maxCalculationResponseBytes, //
        maxJsonDepth, maxPathLength, maxQueryLength, maxQueryParameters, maxContainmentDepth, maxReferenceDepth, //
        defaultCollectionLimit, maxCollectionLimit, maxCollectionOffset, maxGraphObjects, maxGraphValues, //
        revisionReferenceChunk, maxLobUploadBytes, maxStagedLobBytes, maxLobStorageBytes, lobStagingTimeoutMillis, //
        maxQueryCandidates, maxQueryResults, queryTimeoutMillis);
  }

  /**
   * Returns the maximum number of bytes accepted for a commit request body, or {@link #UNLIMITED}.
   *
   * @return the request-body byte limit
   */
  public int getMaxRequestBytes()
  {
    return maxRequestBytes;
  }

  /**
   * Sets the maximum number of bytes accepted for a commit request body.
   *
   * @param value a positive byte limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxRequestBytes(int value)
  {
    maxRequestBytes = validateLimit("maxRequestBytes", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum number of operations accepted in one commit request, or {@link #UNLIMITED}.
   *
   * @return the operation-count limit
   */
  public int getMaxOperations()
  {
    return maxOperations;
  }

  /**
   * Sets the maximum number of operations accepted in one commit request.
   *
   * @param value a positive operation count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxOperations(int value)
  {
    maxOperations = validateLimit("maxOperations", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum number of distinct objects included in one REST comparison or merge calculation.
   *
   * @return the affected-object limit, or {@link #UNLIMITED}
   * @since 1.1
   */
  public int getMaxAffectedObjects()
  {
    return maxAffectedObjects;
  }

  /**
   * Sets the maximum number of distinct objects included in one REST comparison or merge calculation.
   *
   * @param value a positive object count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxAffectedObjects(int value)
  {
    maxAffectedObjects = validateLimit("maxAffectedObjects", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the aggregate REST-side processing work limit for one comparison or merge calculation.
   * <p>
   * Work is measured in units charged for revision lookup attempts, prepared collection values, containment traversal,
   * dependency authorization, preconditions, and generated operations. {@link #UNLIMITED} disables this aggregate
   * limit.
   *
   * @return the aggregate work limit, or {@link #UNLIMITED}
   * @since 1.1
   */
  public long getMaxProcessingWork()
  {
    return maxProcessingWork;
  }

  /**
   * Sets the aggregate REST-side processing work limit for one comparison or merge calculation.
   * <p>
   * The default is 100,000 work units. Each internal operation is charged before its corresponding work begins where
   * possible. {@link #UNLIMITED} disables this aggregate limit.
   *
   * @param value a positive work-unit count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxProcessingWork(long value)
  {
    maxProcessingWork = validateLongLimit("maxProcessingWork", value); //$NON-NLS-1$
  }

  /**
   * Returns the maximum serialized byte size of a comparison, change-set, merge, or conflict result.
   *
   * @return the generated calculation response limit, or {@link #UNLIMITED}
   * @since 1.1
   */
  public int getMaxCalculationResponseBytes()
  {
    return maxCalculationResponseBytes;
  }

  /**
   * Sets the maximum serialized byte size of a comparison, change-set, merge, or conflict result.
   *
   * @param value a positive byte count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxCalculationResponseBytes(int value)
  {
    maxCalculationResponseBytes = validateLimit("maxCalculationResponseBytes", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum JSON nesting depth accepted in a commit request, or {@link #UNLIMITED}.
   *
   * @return the JSON nesting limit
   */
  public int getMaxJsonDepth()
  {
    return maxJsonDepth;
  }

  /**
   * Sets the maximum JSON nesting depth accepted in a commit request.
   *
   * @param value a positive depth limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxJsonDepth(int value)
  {
    maxJsonDepth = validateLimit("maxJsonDepth", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum request path length, or {@link #UNLIMITED}.
   *
   * @return the path-length limit
   */
  public int getMaxPathLength()
  {
    return maxPathLength;
  }

  /**
   * Sets the maximum request path length.
   *
   * @param value a positive character limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxPathLength(int value)
  {
    maxPathLength = validateLimit("maxPathLength", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum encoded query-string length, or {@link #UNLIMITED}.
   *
   * @return the query-string length limit
   */
  public int getMaxQueryLength()
  {
    return maxQueryLength;
  }

  /**
   * Sets the maximum encoded query-string length.
   *
   * @param value a positive character limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxQueryLength(int value)
  {
    maxQueryLength = validateLimit("maxQueryLength", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum number of query parameters, or {@link #UNLIMITED}.
   *
   * @return the query-parameter count limit
   */
  public int getMaxQueryParameters()
  {
    return maxQueryParameters;
  }

  /**
   * Sets the maximum number of query parameters.
   *
   * @param value a positive parameter count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxQueryParameters(int value)
  {
    maxQueryParameters = validateLimit("maxQueryParameters", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum containment traversal depth, or {@link #UNLIMITED}.
   *
   * @return the containment-depth limit
   */
  public int getMaxContainmentDepth()
  {
    return maxContainmentDepth;
  }

  /**
   * Sets the maximum containment traversal depth.
   *
   * @param value a non-negative depth limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is negative and is not {@link #UNLIMITED}
   */
  public void setMaxContainmentDepth(int value)
  {
    maxContainmentDepth = validateLimit("maxContainmentDepth", value, true); //$NON-NLS-1$
  }

  /**
   * Returns the maximum non-containment reference traversal depth, or {@link #UNLIMITED}.
   *
   * @return the reference-depth limit
   */
  public int getMaxReferenceDepth()
  {
    return maxReferenceDepth;
  }

  /**
   * Sets the maximum non-containment reference traversal depth.
   *
   * @param value a non-negative depth limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is negative and is not {@link #UNLIMITED}
   */
  public void setMaxReferenceDepth(int value)
  {
    maxReferenceDepth = validateLimit("maxReferenceDepth", value, true); //$NON-NLS-1$
  }

  /**
   * Returns the effective default number of values emitted for each collection. A finite maximum collection limit caps
   * an unlimited or larger default.
   *
   * @return the effective default collection limit, or {@link #UNLIMITED}
   */
  public int getDefaultCollectionLimit()
  {
    if (defaultCollectionLimit == UNLIMITED)
    {
      return maxCollectionLimit;
    }

    if (maxCollectionLimit == UNLIMITED)
    {
      return defaultCollectionLimit;
    }

    return Math.min(defaultCollectionLimit, maxCollectionLimit);
  }

  /**
   * Sets the default number of values emitted for each collection. The effective value is capped by the configured
   * maximum collection limit when that maximum is enabled.
   *
   * @param value a positive number of values or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setDefaultCollectionLimit(int value)
  {
    defaultCollectionLimit = validateLimit("defaultCollectionLimit", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum requested collection output size, or {@link #UNLIMITED}.
   *
   * @return the collection-size limit
   */
  public int getMaxCollectionLimit()
  {
    return maxCollectionLimit;
  }

  /**
   * Sets the maximum requested collection output size. A positive maximum below the configured default collection
   * limit caps the effective default without making setter order significant.
   *
   * @param value a positive collection-size limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxCollectionLimit(int value)
  {
    maxCollectionLimit = validateLimit("maxCollectionLimit", value, false);
  }

  /**
   * Returns the maximum collection offset, or {@link #UNLIMITED}.
   *
   * @return the collection-offset limit
   */
  public int getMaxCollectionOffset()
  {
    return maxCollectionOffset;
  }

  /**
   * Sets the maximum collection offset.
   *
   * @param value a non-negative offset limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is negative and is not {@link #UNLIMITED}
   */
  public void setMaxCollectionOffset(int value)
  {
    maxCollectionOffset = validateLimit("maxCollectionOffset", value, true); //$NON-NLS-1$
  }

  /**
   * Returns the maximum graph objects prepared for one response, or {@link #UNLIMITED}.
   *
   * @return the graph-object limit
   */
  public int getMaxGraphObjects()
  {
    return maxGraphObjects;
  }

  /**
   * Sets the maximum graph objects prepared for one response.
   *
   * @param value a positive object count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxGraphObjects(int value)
  {
    maxGraphObjects = validateLimit("maxGraphObjects", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the maximum graph values prepared for one response, or {@link #UNLIMITED}.
   *
   * @return the graph-value limit
   */
  public int getMaxGraphValues()
  {
    return maxGraphValues;
  }

  /**
   * Sets the maximum graph values prepared for one response.
   *
   * @param value a positive value count or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link #UNLIMITED}
   */
  public void setMaxGraphValues(int value)
  {
    maxGraphValues = validateLimit("maxGraphValues", value, false); //$NON-NLS-1$
  }

  /**
   * Returns the reference chunk used by the legacy revision-loading path.
   *
   * @return a positive chunk size or {@link CDORevision#UNCHUNKED}
   */
  public int getRevisionReferenceChunk()
  {
    return revisionReferenceChunk;
  }

  /**
   * Sets the reference chunk used by the legacy revision-loading path.
   *
   * @param value a positive chunk size or {@link CDORevision#UNCHUNKED}
   * @throws IllegalArgumentException if {@code value} is neither positive nor {@link CDORevision#UNCHUNKED}
   */
  public void setRevisionReferenceChunk(int value)
  {
    if (value != CDORevision.UNCHUNKED && value < 1)
    {
      throw new IllegalArgumentException("revisionReferenceChunk must be positive or CDORevision.UNCHUNKED"); //$NON-NLS-1$
    }

    revisionReferenceChunk = value;
  }

  /**
   * Returns the maximum HTTP body size for one BLOB or CLOB upload, or {@link #UNLIMITED}.
   *
   * @return the per-upload byte limit
   * @since 1.1
   */
  public long getMaxLobUploadBytes()
  {
    return maxLobUploadBytes;
  }

  /**
   * Sets the maximum HTTP body size for one BLOB or CLOB upload.
   *
   * @param value a positive byte limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is zero or less than {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxLobUploadBytes(long value)
  {
    maxLobUploadBytes = validateLongLimit("maxLobUploadBytes", value); //$NON-NLS-1$
  }

  /**
   * Returns the staged native content byte limit for one repository and authenticated identity, or {@link #UNLIMITED}.
   *
   * @return the per-identity staging limit
   * @since 1.1
   */
  public long getMaxStagedLobBytes()
  {
    return maxStagedLobBytes;
  }

  /**
   * Sets the staged native content byte limit for one repository and authenticated identity.
   *
   * @param value a positive byte limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is zero or less than {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxStagedLobBytes(long value)
  {
    maxStagedLobBytes = validateLongLimit("maxStagedLobBytes", value); //$NON-NLS-1$
  }

  /**
   * Returns the aggregate byte limit for all files owned by the REST LOB service, or {@link #UNLIMITED}.
   *
   * @return the service-wide staging storage limit
   * @since 1.1
   */
  public long getMaxLobStorageBytes()
  {
    return maxLobStorageBytes;
  }

  /**
   * Sets the aggregate byte limit for all files owned by the REST LOB service.
   *
   * @param value a positive byte limit or {@link #UNLIMITED}
   * @throws IllegalArgumentException if {@code value} is zero or less than {@link #UNLIMITED}
   * @since 1.1
   */
  public void setMaxLobStorageBytes(long value)
  {
    maxLobStorageBytes = validateLongLimit("maxLobStorageBytes", value); //$NON-NLS-1$
  }

  /**
   * Returns the idle time after which an abandoned LOB staging area expires.
   *
   * @return a positive duration in milliseconds
   * @since 1.1
   */
  public long getLobStagingTimeoutMillis()
  {
    return lobStagingTimeoutMillis;
  }

  /**
   * Sets the idle time after which an abandoned LOB staging area expires.
   *
   * @param value a positive duration in milliseconds
   * @throws IllegalArgumentException if {@code value} is not positive
   * @since 1.1
   */
  public void setLobStagingTimeoutMillis(long value)
  {
    if (value <= 0)
    {
      throw new IllegalArgumentException("lobStagingTimeoutMillis must be positive"); //$NON-NLS-1$
    }

    lobStagingTimeoutMillis = value;
  }

  /**
   * Returns the maximum number of native query candidates examined before a query may be marked potentially incomplete.
   *
   * @return the positive candidate limit
   * @since 1.1
   */
  public int getMaxQueryCandidates()
  {
    return maxQueryCandidates;
  }

  /**
   * Sets the maximum number of native query candidates examined before a query may be marked potentially incomplete.
   *
   * @param value a positive candidate limit
   * @throws IllegalArgumentException if {@code value} is not positive
   * @since 1.1
   */
  public void setMaxQueryCandidates(int value)
  {
    maxQueryCandidates = validatePositive("maxQueryCandidates", value); //$NON-NLS-1$
  }

  /**
   * Returns the maximum number of authorized query results emitted in one response.
   *
   * @return the positive result limit
   * @since 1.1
   */
  public int getMaxQueryResults()
  {
    return maxQueryResults;
  }

  /**
   * Sets the maximum number of authorized query results emitted in one response.
   *
   * @param value a positive result limit
   * @throws IllegalArgumentException if {@code value} is not positive
   * @since 1.1
   */
  public void setMaxQueryResults(int value)
  {
    maxQueryResults = validatePositive("maxQueryResults", value); //$NON-NLS-1$
  }

  /**
   * Returns the maximum execution time for one native repository query.
   *
   * @return a positive duration in milliseconds
   * @since 1.1
   */
  public long getQueryTimeoutMillis()
  {
    return queryTimeoutMillis;
  }

  /**
   * Sets the maximum execution time for one native repository query.
   *
   * @param value a positive duration in milliseconds
   * @throws IllegalArgumentException if {@code value} is not positive
   * @since 1.1
   */
  public void setQueryTimeoutMillis(long value)
  {
    if (value <= 0)
    {
      throw new IllegalArgumentException("queryTimeoutMillis must be positive"); //$NON-NLS-1$
    }

    queryTimeoutMillis = value;
  }

  private static int parseInteger(Tree config, String name, int defaultValue)
  {
    String value = config.attribute(name);
    if (value == null || value.isBlank())
    {
      return defaultValue;
    }

    try
    {
      return Integer.parseInt(value);
    }
    catch (NumberFormatException ex)
    {
      throw new IllegalArgumentException("The REST " + name + " setting must be an integer", ex);
    }
  }

  private static int validateLimit(String name, int value, boolean allowZero)
  {
    if (value == UNLIMITED || allowZero && value == 0 || value > 0)
    {
      return value;
    }

    throw new IllegalArgumentException(name + " must be positive" + (allowZero ? ", zero, or UNLIMITED" : " or UNLIMITED")); //$NON-NLS-1$
  }

  private static long parseLong(Tree config, String name, long defaultValue)
  {
    String value = config.attribute(name);
    if (value == null || value.isBlank())
    {
      return defaultValue;
    }

    try
    {
      return Long.parseLong(value);
    }
    catch (NumberFormatException ex)
    {
      throw new IllegalArgumentException("The REST " + name + " setting must be an integer", ex); //$NON-NLS-1$
    }
  }

  private static long validateLongLimit(String name, long value)
  {
    if (value == UNLIMITED || value > 0)
    {
      return value;
    }

    throw new IllegalArgumentException(name + " must be positive or UNLIMITED"); //$NON-NLS-1$
  }

  private static int validatePositive(String name, int value)
  {
    if (value > 0)
    {
      return value;
    }

    throw new IllegalArgumentException(name + " must be positive"); //$NON-NLS-1$
  }
}
