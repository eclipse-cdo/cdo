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

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;

/**
 * Writes a {@link ChangeDocument} in the exact shape accepted by the REST commit endpoint.
 *
 * @author Eike Stepper
 */
public final class ChangeDocumentWriter
{
  private ChangeDocumentWriter()
  {
  }

  /**
   * Writes a complete change document in the JSON shape accepted by the REST commits endpoint.
   *
   * @param json the generator receiving the document
   * @param changeDocument the expected versions and ordered operations to serialize
   * @throws IOException if the generator cannot write the JSON document
   */
  public static void write(JsonGenerator json, ChangeDocument changeDocument) throws IOException
  {
    write(json, changeDocument, null);
  }

  /**
   * Writes a change document while charging its generated entries against the request budget.
   *
   * @param json the generator receiving the document
   * @param changeDocument the expected versions and ordered operations to serialize
   * @param workBudget the shared request budget, or {@code null} when no request budget applies
   * @throws IOException if the generator cannot write the JSON document
   */
  public static void write(JsonGenerator json, ChangeDocument changeDocument, RestWorkBudget workBudget) throws IOException
  {
    if (workBudget != null)
    {
      workBudget.charge(changeDocument.getExpectedVersions().size() + (long)changeDocument.getOperations().size());
    }

    json.writeStartObject();
    json.writeFieldName("expectedVersions"); //$NON-NLS-1$
    JsonUtil.writeJSONValue(json, changeDocument.getExpectedVersions());
    json.writeArrayFieldStart("operations"); //$NON-NLS-1$

    for (Object operation : changeDocument.getOperations())
    {
      if (workBudget != null)
      {
        workBudget.charge(1);
      }

      JsonUtil.writeJSONValue(json, operation);
    }

    json.writeEndArray();
    json.writeEndObject();
  }
}
