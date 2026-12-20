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
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Provides bounded, object-scoped access to native CDO revision history and exact revisions.
 *
 * @author Eike Stepper
 */
public final class ObjectRevisionService
{
  private static final int MAX_DETACH_LOOKUP_COMMITS = 10000;

  private ObjectRevisionService()
  {
  }

  /**
   * Writes a bounded page of the selected persistent object's revisions, including detached-object history where the
   * native revision manager exposes it.
   *
   * @param response the HTTP response receiving the history page
   * @param context the request context for the selected branch point and permission checks
   * @param id the persistent CDO object identifier
   * @param branchName the requested branch path, or {@code null} to use the request branch
   * @param cursor an opaque continuation cursor from a prior page, or {@code null} for the first page
   * @param limit the maximum number of revisions to return
   * @throws IOException if the response cannot be written
   */
  public static void writeHistory(CDORestResponse response, RepositoryRequestContext context, CDOID id, String branchName, String cursor, int limit)
      throws IOException
  {
    InternalRepository repository = context.getRepository();
    requireAuditing(repository);

    CDOBranch branch = branchName == null ? context.getBranch() : repository.getBranchManager().getBranch(branchName);
    if (branch == null)
    {
      throw new CDORestException(404, "unknown-branch", "The requested branch does not exist.");
    }

    if (!repository.isSupportingBranches() && branch.getID() != CDOBranch.MAIN_BRANCH_ID)
    {
      throw new CDORestException(501, "branching-unsupported", "This repository does not support branch-specific object history.");
    }

    CDOBranchPoint selectedPoint = context.getBranchPoint();
    if (selectedPoint.getBranch().getID() != branch.getID())
    {
      throw new CDORestException(400, "history-context-mismatch", "The history branch must match the request context.");
    }

    InternalCDORevision revision;
    boolean detached = false;

    if (cursor == null)
    {
      revision = context.getRevision(id);
      if (revision instanceof DetachedCDORevision)
      {
        detached = true;
        revision = revisionBeforeDetach(repository, id, (DetachedCDORevision)revision);
      }
      else if (revision == null)
      {
        revision = findRevisionBeforeDetach(repository, id, branch, selectedPoint);
        detached = revision != null;
      }
    }
    else
    {
      revision = revisionFromCursor(repository, id, branch, selectedPoint, cursor);
      revision = baseRevision(repository, revision);
    }

    if (revision == null)
    {
      throw new CDORestException(404, "unknown-object", "The requested persistent object does not exist in the selected branch lineage.");
    }

    List<InternalCDORevision> revisions = new ArrayList<>(limit + 1);

    while (revision != null && revisions.size() <= limit)
    {
      authorizeHistoryRevision(context, revision);
      revisions.add(revision);
      revision = baseRevision(repository, revision);
    }

    boolean hasMore = revisions.size() > limit;
    if (hasMore)
    {
      revisions.remove(revisions.size() - 1);
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeStringField("object", JsonUtil.idString(id)); //$NON-NLS-1$
    BranchService.writeBranchValue(json, "branch", branch); //$NON-NLS-1$
    json.writeNumberField("limit", limit); //$NON-NLS-1$
    json.writeBooleanField("hasMore", hasMore); //$NON-NLS-1$

    if (hasMore && !revisions.isEmpty())
    {
      InternalCDORevision lastRevision = revisions.get(revisions.size() - 1);
      json.writeStringField("nextCursor", cursorFor(lastRevision)); //$NON-NLS-1$
    }

    json.writeArrayFieldStart("revisions"); //$NON-NLS-1$

    for (int i = 0; i < revisions.size(); i++)
    {
      writeRevisionSummary(json, revisions.get(i), branch, detached && i == 0);
    }

    json.writeEndArray();
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Resolves one exact audited revision of a persistent object on the selected branch.
   *
   * @param context the request context providing the repository and default branch
   * @param id the persistent CDO object identifier
   * @param branchName the branch path containing the revision, or {@code null} for the request branch
   * @param version the positive version number on that branch
   * @return the exact native revision
   * @throws CDORestException if auditing is unavailable or the branch, version, or revision is invalid
   */
  public static InternalCDORevision getRevision(RepositoryRequestContext context, CDOID id, String branchName, int version)
  {
    InternalRepository repository = context.getRepository();
    requireAuditing(repository);

    CDOBranch branch = branchName == null ? context.getBranch() : repository.getBranchManager().getBranch(branchName);
    if (branch == null)
    {
      throw new CDORestException(404, "unknown-branch", "The requested branch does not exist.");
    }

    if (version < CDORevision.FIRST_VERSION)
    {
      throw new CDORestException(400, "invalid-version", "A revision version must be a positive integer.");
    }

    CDORevision revision = repository.getRevisionManager().request().lookupCacheThenLoader().getRevisionByVersion(id, branch.getVersion(version));
    if (revision == null)
    {
      throw new CDORestException(404, "unknown-revision", "The requested object revision does not exist.");
    }

    return (InternalCDORevision)revision;
  }

  private static InternalCDORevision findRevisionBeforeDetach(InternalRepository repository, CDOID id, CDOBranch branch, CDOBranchPoint selectedPoint)
  {
    int inspectedCommits = 0;
    CDOBranch currentBranch = branch;
    long upperTimeStamp = selectedPoint.getTimeStamp();

    while (currentBranch != null)
    {
      CDOBranchPoint base = currentBranch.getBase();
      long lowerTimeStamp = base.getBranch() == null ? CDOBranchPoint.UNSPECIFIED_DATE : base.getTimeStamp();
      CDOCommitInfo commit = repository.getCommitInfoManager().getCommitInfo(currentBranch, upperTimeStamp, false);

      while (commit != null && commit.getTimeStamp() > lowerTimeStamp)
      {
        if (++inspectedCommits > MAX_DETACH_LOOKUP_COMMITS)
        {
          throw new CDORestException(413, "history-lookup-limit", "The detached object's last revision could not be located within the bounded commit lookup.");
        }

        if (CDOIDUtil.getKey(commit.getDetachedObjects(), id) != null)
        {
          CDORevision candidate = repository.getRevisionManager().request().lookupCacheThenLoader().getRevision(id,
              currentBranch.getPoint(commit.getTimeStamp() - 1));
          return candidate instanceof DetachedCDORevision ? null : (InternalCDORevision)candidate;
        }

        commit = repository.getCommitInfoManager().getCommitInfo(currentBranch, commit.getTimeStamp() - 1, false);
      }

      if (base.getBranch() == null)
      {
        break;
      }

      upperTimeStamp = Math.min(upperTimeStamp, base.getTimeStamp());
      currentBranch = base.getBranch();
    }

    return null;
  }

  private static InternalCDORevision revisionBeforeDetach(InternalRepository repository, CDOID id, DetachedCDORevision detachedRevision)
  {
    long timeStamp = detachedRevision.getTimeStamp();
    if (timeStamp <= 1)
    {
      return null;
    }

    CDORevision revision = repository.getRevisionManager().request().lookupCacheThenLoader().getRevision(id,
        detachedRevision.getBranch().getPoint(timeStamp - 1));
    return revision instanceof DetachedCDORevision ? null : (InternalCDORevision)revision;
  }

  private static InternalCDORevision revisionFromCursor(InternalRepository repository, CDOID id, CDOBranch selectedBranch, CDOBranchPoint selectedPoint,
      String cursor)
  {
    int separator = cursor.indexOf(':');
    if (separator <= 0 || separator == cursor.length() - 1)
    {
      throw new CDORestException(400, "invalid-history-cursor", "The history cursor is malformed.");
    }

    int branchID;
    int version;

    try
    {
      branchID = Integer.parseInt(cursor.substring(0, separator));
      version = Integer.parseInt(cursor.substring(separator + 1));
    }
    catch (NumberFormatException ex)
    {
      throw new CDORestException(400, "invalid-history-cursor", "The history cursor is malformed.");
    }

    if (version < CDORevision.FIRST_VERSION)
    {
      throw new CDORestException(400, "invalid-history-cursor", "The history cursor is malformed.");
    }

    CDOBranch cursorBranch = repository.getBranchManager().getBranch(branchID);
    CDORevision revision = repository.getRevisionManager().request().lookupCacheThenLoader().getRevisionByVersion(id, cursorBranch.getVersion(version));
    if (revision == null || !isInLineage(revision, selectedBranch, selectedPoint.getTimeStamp()))
    {
      throw new CDORestException(400, "invalid-history-cursor", "The history cursor is not part of the selected branch history.");
    }

    return (InternalCDORevision)revision;
  }

  private static boolean isInLineage(CDORevision revision, CDOBranch selectedBranch, long selectedTimeStamp)
  {
    CDOBranch branch = selectedBranch;
    long upperTimeStamp = selectedTimeStamp;

    while (branch != null)
    {
      if (branch.getID() == revision.getBranch().getID())
      {
        return revision.getTimeStamp() <= upperTimeStamp;
      }

      CDOBranchPoint base = branch.getBase();
      if (base.getBranch() == null)
      {
        break;
      }

      upperTimeStamp = base.getTimeStamp();
      branch = base.getBranch();
    }

    return false;
  }

  private static InternalCDORevision baseRevision(InternalRepository repository, CDORevision revision)
  {
    return repository.getRevisionManager().getBaseRevision(revision, Config.DEFAULT);
  }

  private static String cursorFor(CDORevision revision)
  {
    return revision.getBranch().getID() + ":" + revision.getVersion(); //$NON-NLS-1$
  }

  private static void authorizeHistoryRevision(RepositoryRequestContext context, InternalCDORevision revision)
  {
    CDOPermission permission = context.getPermission(revision, revision.getBranch().getPoint(revision.getTimeStamp()));
    if (!permission.isReadable())
    {
      throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read the complete object history."); //$NON-NLS-1$
    }
  }

  private static void writeRevisionSummary(JsonGenerator json, InternalCDORevision revision, CDOBranch selectedBranch, boolean detached) throws IOException
  {
    json.writeStartObject();
    json.writeObjectFieldStart("identity"); //$NON-NLS-1$
    json.writeStringField("objectId", JsonUtil.idString(revision.getID())); //$NON-NLS-1$
    json.writeFieldName("branchPoint"); //$NON-NLS-1$
    BranchService.writeBranchPoint(json, revision.getBranch().getPoint(revision.getTimeStamp()));
    json.writeNumberField("version", revision.getVersion()); //$NON-NLS-1$
    json.writeEndObject();
    json.writeBooleanField("inherited", revision.getBranch().getID() != selectedBranch.getID()); //$NON-NLS-1$
    json.writeBooleanField("detached", detached); //$NON-NLS-1$

    BranchService.writeBranchValue(json, "selectedBranch", selectedBranch); //$NON-NLS-1$

    if (revision.getRevised() != CDORevision.UNSPECIFIED_DATE)
    {
      json.writeNumberField("revised", revision.getRevised()); //$NON-NLS-1$
    }

    json.writeEndObject();
  }

  private static void requireAuditing(InternalRepository repository)
  {
    if (!repository.isSupportingAudits())
    {
      throw new CDORestException(501, "auditing-unsupported", "This repository does not retain historical object revisions.");
    }
  }
}
