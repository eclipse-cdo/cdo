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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Holds the preconditions and operations accepted by the REST commit endpoint.
 *
 * @author Eike Stepper
 */
public final class ChangeDocument
{
  private final Map<String, Object> expectedVersions = new LinkedHashMap<>();

  private final List<Map<String, Object>> operations = new ArrayList<>();

  private boolean operationLimitExceeded;

  /**
   * Creates an empty change document with no preconditions or operations.
   */
  public ChangeDocument()
  {
  }

  /**
   * Adds the supplied persistent revision's branch-aware version precondition to this document.
   *
   * @param revision the revision whose persistent identity and version must still match at commit time
   */
  public void addPrecondition(InternalCDORevision revision)
  {
    Map<String, Object> version = new LinkedHashMap<>();
    version.put("branch", revision.getBranch().getPathName()); //$NON-NLS-1$
    version.put("version", Integer.valueOf(revision.getVersion())); //$NON-NLS-1$
    expectedVersions.put(JsonUtil.idString(revision.getID()), version);
  }

  /**
   * Adds an operation represented by alternating string keys and JSON-compatible values, unless the operation limit
   * has already been reached.
   *
   * @param maxOperations the maximum number of operations to retain, or {@link CDORestConfiguration#UNLIMITED} for no operation-count limit
   * @param fields alternating field names and values for the commit operation
   */
  public void addOperation(int maxOperations, Object... fields)
  {
    if (maxOperations != CDORestConfiguration.UNLIMITED && operations.size() >= maxOperations)
    {
      operationLimitExceeded = true;
      return;
    }

    Map<String, Object> operation = new LinkedHashMap<>();

    for (int i = 0; i < fields.length; i += 2)
    {
      operation.put((String)fields[i], fields[i + 1]);
    }

    operations.add(operation);
  }

  /**
   * Returns the preconditions keyed by persistent object ID.
   *
   * @return the mutable expected-version map used by the document writer
   */
  public Map<String, Object> getExpectedVersions()
  {
    return expectedVersions;
  }

  /**
   * Returns the operations in commit order.
   *
   * @return the mutable ordered operation list
   */
  public List<Map<String, Object>> getOperations()
  {
    return operations;
  }

  /**
   * Reports whether an attempted operation was omitted because the configured limit had been reached.
   *
   * @return {@code true} when at least one operation could not be retained
   */
  public boolean isOperationLimitExceeded()
  {
    return operationLimitExceeded;
  }
}
