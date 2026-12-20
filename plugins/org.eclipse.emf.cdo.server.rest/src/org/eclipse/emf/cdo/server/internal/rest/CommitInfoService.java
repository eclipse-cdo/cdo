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
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.util.ArrayList;

/**
 * Reads native commit information and writes the REST commit history and commit representations.
 *
 * @author Eike Stepper
 */
public final class CommitInfoService
{
  private CommitInfoService()
  {
  }

  /**
   * Writes a bounded history for a branch.
   *
   * @param response the response to write
   * @param repository the repository to query
   * @param branchName the selected branch path, or {@code null} for MAIN
   * @param from the inclusive lower commit timestamp, or {@code null}
   * @param before the exclusive upper commit timestamp, or {@code null}
   * @param limit the maximum returned commits
   * @throws IOException if the response cannot be written
   */
  public static void writeHistory(CDORestResponse response, IRepository repository, String branchName, Long from, Long before, int limit) throws IOException
  {
    CDOBranch branch = branchName == null ? repository.getBranchManager().getMainBranch() : repository.getBranchManager().getBranch(branchName);
    if (branch == null || branch.isDeleted())
    {
      throw new CDORestException(404, "unknown-branch", "The requested branch does not exist."); //$NON-NLS-1$
    }

    int fetchCount = limit + 1;
    long startTime = before == null ? branch.getHead().getTimeStamp() : Math.max(0, before.longValue() - 1);
    ArrayList<CDOCommitInfo> commits = new ArrayList<>(Math.min(fetchCount, 1024));
    repository.getCommitInfoManager().getCommitInfos(branch, startTime, null, null, -fetchCount, commits::add);

    if (from != null)
    {
      commits.removeIf(commit -> commit.getTimeStamp() < from.longValue());
    }

    boolean hasMore = commits.size() > limit;
    if (hasMore)
    {
      commits.subList(limit, commits.size()).clear();
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    BranchService.writeBranchValue(json, "branch", branch); //$NON-NLS-1$
    json.writeArrayFieldStart("commits"); //$NON-NLS-1$

    for (CDOCommitInfo commit : commits)
    {
      json.writeStartObject();
      writeCommitInfo(json, commit);
      json.writeEndObject();
    }

    json.writeEndArray();

    if (hasMore && !commits.isEmpty())
    {
      json.writeNumberField("nextBefore", commits.get(commits.size() - 1).getTimeStamp()); //$NON-NLS-1$
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Writes the commit at the given timestamp.
   *
   * @param response the response to write
   * @param repository the repository to query
   * @param commitTime the commit timestamp
   * @throws IOException if the response cannot be written
   */
  public static void writeCommit(CDORestResponse response, IRepository repository, long commitTime) throws IOException
  {
    CDOCommitInfo commit = repository.getCommitInfoManager().getCommitInfo(commitTime, true);
    if (commit == null)
    {
      throw new CDORestException(404, "unknown-commit", "The requested commit does not exist."); //$NON-NLS-1$
    }

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    writeCommitInfo(json, commit);
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  private static void writeCommitInfo(JsonGenerator json, CDOCommitInfo commit) throws IOException
  {
    json.writeFieldName("branchPoint"); //$NON-NLS-1$
    BranchService.writeBranchPoint(json, commit);
    json.writeBooleanField("initial", commit.isInitialCommit()); //$NON-NLS-1$
    writeNullableString(json, "user", commit.getUserID()); //$NON-NLS-1$
    writeNullableString(json, "comment", commit.getComment()); //$NON-NLS-1$

    CDOBranchPoint mergeSource = commit.getMergeSource();
    if (mergeSource != null)
    {
      json.writeFieldName("mergeSource"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, mergeSource);
    }

    CDOCommitInfo previousCommit = commit.getPreviousCommitInfo();
    if (previousCommit == null)
    {
      json.writeNullField("previousBranchPoint"); //$NON-NLS-1$
    }
    else
    {
      json.writeFieldName("previousBranchPoint"); //$NON-NLS-1$
      BranchService.writeBranchPoint(json, previousCommit);
    }
  }

  private static void writeNullableString(JsonGenerator json, String name, String value) throws IOException
  {
    if (value == null)
    {
      json.writeNullField(name);
    }
    else
    {
      json.writeStringField(name, value);
    }
  }
}
