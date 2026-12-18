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
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;

import org.eclipse.net4j.util.om.monitor.Monitor;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;

/**
 * Implements REST branch discovery, serialization, and native branch administration.
 *
 * @author Eike Stepper
 */
public final class BranchService
{
  private BranchService()
  {
  }

  /**
   * Writes a bounded page of branches, including MAIN when its ID slot is requested.
   *
   * @param response the response to write
   * @param repository the repository to query
   * @param fromID the first branch ID slot
   * @param limit the maximum number of ID slots
   * @throws IOException if the response cannot be written
   */
  public static void writeBranches(CDORestResponse response, IRepository repository, int fromID, int limit) throws IOException
  {
    ArrayList<CDOBranch> branches = new ArrayList<>();
    int lastID = repository.isSupportingBranches() ? repository.getStore().getLastBranchID() : 0;
    long requestedEndID = (long)fromID + limit - 1L;
    long endID = Math.min(lastID, requestedEndID);
    boolean hasIDRange = fromID <= endID;

    if (hasIDRange && fromID == CDOBranch.MAIN_BRANCH_ID)
    {
      branches.add(repository.getBranchManager().getMainBranch());
    }

    if (hasIDRange && repository.isSupportingBranches() && endID >= Math.max(1, fromID))
    {
      int firstBranchID = Math.max(1, fromID);
      repository.getBranchManager().getBranches(firstBranchID, (int)endID, branches::add);
    }

    branches.sort(Comparator.comparingInt(CDOBranch::getID));
    Long nextFromID = hasIDRange && endID < lastID ? endID + 1L : null;

    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeArrayFieldStart("branches"); //$NON-NLS-1$

    for (CDOBranch branch : branches)
    {
      json.writeStartObject();
      writeBranch(json, branch, repository);
      json.writeEndObject();
    }

    json.writeEndArray();

    if (nextFromID != null)
    {
      json.writeNumberField("nextFromID", nextFromID.longValue()); //$NON-NLS-1$
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Writes one branch with an endpoint-selected status.
   *
   * @param response the response to write
   * @param branch the branch to serialize
   * @param repository the branch's repository
   * @param status the HTTP status
   * @throws IOException if the response cannot be written
   */
  public static void writeBranch(CDORestResponse response, CDOBranch branch, IRepository repository, int status) throws IOException
  {
    response.setStatus(status);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$

    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    writeBranch(json, branch, repository);
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Creates a branch from a live base branch.
   *
   * @param repository the repository to modify
   * @param name the new branch name
   * @param baseBranchName the base branch path
   * @param baseTimestamp the base branch timestamp
   * @return the created branch
   */
  public static CDOBranch createBranch(IRepository repository, String name, String baseBranchName, long baseTimestamp)
  {
    CDOBranch baseBranch = repository.getBranchManager().getBranch(baseBranchName);
    if (baseBranch == null || baseBranch.isDeleted())
    {
      throw new CDORestException(404, "unknown-branch", "The requested base branch does not exist."); //$NON-NLS-1$
    }

    return baseBranch.createBranch(name, baseTimestamp);
  }

  /**
   * Finds a branch by exactly one of its native ID or path keys.
   *
   * @param repository the repository to query
   * @param branchID the branch ID, or {@code null}
   * @param branchPath the branch path, or {@code null}
   * @return the found branch, or {@code null}
   */
  public static CDOBranch findBranch(IRepository repository, Integer branchID, String branchPath)
  {
    return branchID == null ? repository.getBranchManager().getBranch(branchPath) : repository.getBranchManager().getBranch(branchID.intValue());
  }

  /**
   * Requires a branch lookup to resolve to a live branch.
   *
   * @param branch the branch lookup result
   * @return the live branch
   * @throws CDORestException if the branch is absent or deleted
   */
  public static CDOBranch requireLiveBranch(CDOBranch branch)
  {
    if (branch == null || branch.isDeleted())
    {
      throw new CDORestException(404, "unknown-branch", "The requested branch does not exist."); //$NON-NLS-1$
    }

    return branch;
  }

  /**
   * Renames a branch through the native branch API.
   *
   * @param branch the branch to rename
   * @param name the new name
   */
  public static void renameBranch(CDOBranch branch, String name)
  {
    branch.setName(name);
  }

  /**
   * Deletes a branch through the native branch API.
   *
   * @param branch the branch to delete
   */
  public static void deleteBranch(CDOBranch branch)
  {
    branch.delete(new Monitor());
  }

  /**
   * Writes a branch representation into a surrounding JSON object.
   *
   * @param json the JSON generator
   * @param branch the branch to serialize
   * @param repository the branch's repository
   * @throws IOException if the response cannot be written
   */
  private static void writeBranch(JsonGenerator json, CDOBranch branch, IRepository repository) throws IOException
  {
    json.writeNumberField("id", branch.getID()); //$NON-NLS-1$
    json.writeStringField("name", branch.getName()); //$NON-NLS-1$
    json.writeStringField("path", branch.getPathName()); //$NON-NLS-1$
    json.writeBooleanField("main", branch.isMainBranch()); //$NON-NLS-1$
    json.writeBooleanField("local", branch.isLocal()); //$NON-NLS-1$
    json.writeStringField("head", "HEAD"); //$NON-NLS-1$
  
    if (repository.isSupportingAudits())
    {
      long headTimestamp = repository.getCommitInfoManager().getLastCommitOfBranch(branch, true);
      if (headTimestamp == CDOBranchPoint.UNSPECIFIED_DATE)
      {
        json.writeNullField("headTimestamp"); //$NON-NLS-1$
      }
      else
      {
        json.writeNumberField("headTimestamp", headTimestamp); //$NON-NLS-1$
      }
    }
    else
    {
      json.writeNullField("headTimestamp"); //$NON-NLS-1$
    }
  
    if (!branch.isMainBranch())
    {
      CDOBranchPoint base = branch.getBase();
      json.writeObjectFieldStart("base"); //$NON-NLS-1$
      json.writeNumberField("branchID", base.getBranch().getID()); //$NON-NLS-1$
      json.writeStringField("branch", base.getBranch().getPathName()); //$NON-NLS-1$
      json.writeNumberField("timestamp", base.getTimeStamp()); //$NON-NLS-1$
      json.writeEndObject();
    }
  }
}
