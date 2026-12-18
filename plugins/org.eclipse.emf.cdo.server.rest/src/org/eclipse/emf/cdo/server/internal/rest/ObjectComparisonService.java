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
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Authorizes and compares two native revisions, delegating commit-document construction to reusable infrastructure.
 *
 * @author Eike Stepper
 */
public final class ObjectComparisonService
{
  private ObjectComparisonService()
  {
  }

  static void writeIncomplete(CDORestResponse response, InternalCDORevision origin, InternalCDORevision destination, String limitation) throws IOException
  {
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeBooleanField("executable", false); //$NON-NLS-1$
    json.writeObjectFieldStart("origin"); //$NON-NLS-1$
    json.writeStringField("object", JsonUtil.idString(origin.getID())); //$NON-NLS-1$
    json.writeStringField("branch", origin.getBranch().getPathName()); //$NON-NLS-1$
    json.writeNumberField("version", origin.getVersion()); //$NON-NLS-1$
    json.writeNumberField("timestamp", origin.getTimeStamp()); //$NON-NLS-1$
    json.writeEndObject();
    json.writeObjectFieldStart("destination"); //$NON-NLS-1$
    json.writeStringField("object", JsonUtil.idString(destination.getID())); //$NON-NLS-1$
    json.writeStringField("branch", destination.getBranch().getPathName()); //$NON-NLS-1$
    json.writeNumberField("version", destination.getVersion()); //$NON-NLS-1$
    json.writeNumberField("timestamp", destination.getTimeStamp()); //$NON-NLS-1$
    json.writeEndObject();
    json.writeNullField("changeDocument"); //$NON-NLS-1$
    json.writeArrayFieldStart("limitations"); //$NON-NLS-1$
    json.writeString(limitation);
    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Authorizes and compares two revisions of the same object, then writes comparison metadata and an executable
   * ordinary commit document when every required operation and dependency is available.
   *
   * @param response the HTTP response receiving the comparison result
   * @param context the request context used for the origin branch point and repository access
   * @param origin the starting revision of the comparison
   * @param destination the target revision of the comparison
   * @param destinationContext the selected destination branch point used for dependency authorization
   * @throws IOException if the response cannot be written
   */
  public static void writeComparison(CDORestResponse response, RepositoryRequestContext context, InternalCDORevision origin, InternalCDORevision destination,
      CDOBranchPoint destinationContext) throws IOException
  {
    if (!origin.getID().equals(destination.getID()))
    {
      throw new CDORestException(400, "revision-object-mismatch", "Both revisions must identify the same persistent object."); //$NON-NLS-1$
    }

    CDOBranchPoint originContext = context.getBranchPoint();
    requireReadable(context, origin, originContext);
    requireReadable(context, destination, destinationContext);
    InternalRepository repository = context.getRepository();
    InternalCDORevision originCopy = null;
    InternalCDORevision destinationCopy = null;
    CDORevisionDelta delta = null;
    List<String> preComparisonLimitations = new ArrayList<>();
    ChangeDocumentBuilder.Result result = null;

    try
    {
      context.getWorkBudget().charge(2);
      if (!(origin instanceof DetachedCDORevision) && !(destination instanceof DetachedCDORevision))
      {
        int maxCollectionSize = context.getConfiguration().getMaxCollectionLimit();

        originCopy = RevisionComparisonUtil.copyWithBoundedCollections(repository, origin, maxCollectionSize, context.getWorkBudget());
        destinationCopy = RevisionComparisonUtil.copyWithBoundedCollections(repository, destination, maxCollectionSize, context.getWorkBudget());
        if (originCopy == null || destinationCopy == null)
        {
          preComparisonLimitations.add("collection-limit"); //$NON-NLS-1$
        }
        else
        {
          // Native list comparison uses the origin list as scratch storage. Both operands are request-local copies.
          delta = destinationCopy.compare(originCopy);
        }
      }

      if (!preComparisonLimitations.isEmpty())
      {
        ChangeDocument changeDocument = new ChangeDocument();
        changeDocument.addPrecondition(origin);
        result = new ChangeDocumentBuilder.Result(changeDocument, preComparisonLimitations);
      }
      else
      {
        result = ChangeDocumentBuilder.build(context, origin, destination, delta, destinationCopy == null ? destination : destinationCopy, Set.of(),
            originContext, destinationContext);
      }
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      preComparisonLimitations.add(ex.getLimitation());
      ChangeDocument changeDocument = new ChangeDocument();
      changeDocument.addPrecondition(origin);
      result = new ChangeDocumentBuilder.Result(changeDocument, preComparisonLimitations);
    }

    List<String> limitations = result.getLimitations();
    ChangeDocument changeDocument = result.getChangeDocument();
    boolean executable = limitations.isEmpty() && !changeDocument.getOperations().isEmpty();
    byte[] documentJSON = null;

    if (executable)
    {
      try
      {
        documentJSON = ChangeSetService.serializeDocument(context, changeDocument);
      }
      catch (RestWorkBudget.LimitExceededException ex)
      {
        limitations.add(ex.getLimitation());
        executable = false;
      }

    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    int responseLimit = executable ? ChangeSetService.getMaxCalculationResponseBytes(context) : Integer.MAX_VALUE;
    ChangeSetService.BoundedOutputStream responseBuffer = new ChangeSetService.BoundedOutputStream(responseLimit, "calculation-response-size-limit"); //$NON-NLS-1$

    try
    {
      JsonGenerator json = JsonUtil.createGenerator(responseBuffer);
      json.writeStartObject();
      json.writeBooleanField("executable", executable); //$NON-NLS-1$
      json.writeObjectFieldStart("origin"); //$NON-NLS-1$
      writeRevisionKey(json, origin);
      json.writeEndObject();
      json.writeObjectFieldStart("destination"); //$NON-NLS-1$
      writeRevisionKey(json, destination);
      json.writeEndObject();
      json.writeFieldName("changeDocument"); //$NON-NLS-1$

      if (executable)
      {
        json.writeRawValue(new String(documentJSON, StandardCharsets.UTF_8));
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
    }
    catch (RestWorkBudget.LimitExceededException ex)
    {
      writeIncomplete(response, origin, destination, ex.getLimitation());
      return;
    }

    response.getOutputStream().write(responseBuffer.toByteArray());
  }

  private static void requireReadable(RepositoryRequestContext context, InternalCDORevision revision, CDOBranchPoint securityContext)
  {
    if (!context.getPermission(revision, securityContext).isReadable())
    {
      throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read both selected revisions and their dependencies."); //$NON-NLS-1$
    }
  }

  private static void writeRevisionKey(JsonGenerator json, InternalCDORevision revision) throws IOException
  {
    json.writeStringField("object", JsonUtil.idString(revision.getID())); //$NON-NLS-1$
    json.writeStringField("branch", revision.getBranch().getPathName()); //$NON-NLS-1$
    json.writeNumberField("version", revision.getVersion()); //$NON-NLS-1$
    json.writeNumberField("timestamp", revision.getTimeStamp()); //$NON-NLS-1$
  }
}
