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
import org.eclipse.emf.cdo.common.branch.CDOBranchTag;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;

import com.fasterxml.jackson.core.JsonGenerator;

import java.io.IOException;
import java.util.Map;

/**
 * Implements REST tag discovery, serialization, and native tag administration.
 *
 * @author Eike Stepper
 */
public final class TagService
{
  private TagService()
  {
  }

  /**
   * Writes a page of tags for the selected branch.
   *
   * @param response the response to write
   * @param branch the branch whose tags are listed
   * @param offset the first tag index
   * @param limit the maximum number of tags
   * @throws IOException if the response cannot be written
   */
  public static void writeTags(CDORestResponse response, CDOBranch branch, int offset, int limit) throws IOException
  {
    CDOBranchTag[] tags = branch.getBranchManager().getTagList().getTags(branch);
    int start = Math.min(offset, tags.length);
    int end = (int)Math.min(tags.length, (long)start + limit);
    response.setStatus(200);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    json.writeArrayFieldStart("tags"); //$NON-NLS-1$

    for (int i = start; i < end; i++)
    {
      json.writeStartObject();
      writeTag(json, tags[i]);
      json.writeEndObject();
    }

    json.writeEndArray();
    json.writeNumberField("total", tags.length); //$NON-NLS-1$

    if (end < tags.length)
    {
      json.writeNumberField("nextOffset", end); //$NON-NLS-1$
    }

    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Creates and writes a tag at the requested branch point.
   *
   * @param response the response to write
   * @param repository the repository to modify
   * @param name the new tag name
   * @param branchName the tag branch path
   * @param timestamp the tagged timestamp
   * @throws IOException if the response cannot be written
   */
  public static void createTag(CDORestResponse response, IRepository repository, String name, String branchName, long timestamp) throws IOException
  {
    CDOBranch branch = repository.getBranchManager().getBranch(branchName);
    if (branch == null || branch.isDeleted())
    {
      throw new CDORestException(404, "unknown-branch", "The requested tag branch does not exist."); //$NON-NLS-1$
    }

    CDOBranchTag tag = repository.getBranchManager().createTag(name, branch.getPoint(timestamp));
    writeTag(response, tag, 201);
  }

  /**
   * Writes one tag representation with the supplied HTTP status.
   *
   * @param response the response to write
   * @param tag the tag to serialize
   * @param status the response status
   * @throws IOException if the response cannot be written
   */
  public static void writeTag(CDORestResponse response, CDOBranchTag tag, int status) throws IOException
  {
    response.setStatus(status);
    response.setHeader("Content-Type", "application/json; charset=utf-8"); //$NON-NLS-1$
    JsonGenerator json = JsonUtil.createGenerator(response.getOutputStream());
    json.writeStartObject();
    writeTag(json, tag);
    json.writeEndObject();
    JsonUtil.finish(json);
  }

  /**
   * Resolves a live tag by its native name.
   *
   * @param repository the repository to query
   * @param name the tag name
   * @return the live tag
   */
  public static CDOBranchTag getTag(IRepository repository, String name)
  {
    CDOBranchTag tag = repository.getBranchManager().getTag(name);
    if (tag == null || tag.isDeleted())
    {
      throw new CDORestException(404, "unknown-tag", "The requested branch tag does not exist."); //$NON-NLS-1$
    }

    return tag;
  }

  /**
   * Applies a validated rename or move request to a tag.
   *
   * @param repository the repository that owns the tag
   * @param tag the tag to update
   * @param input the decoded request fields
   */
  public static void updateTag(IRepository repository, CDOBranchTag tag, Map<String, Object> input)
  {
    if (input.containsKey("name") && input.size() == 1) //$NON-NLS-1$
    {
      tag.setName(RestUtil.requiredString(input, "name", "missing-field", "The request body must contain a non-empty 'name' string.")); //$NON-NLS-1$
    }
    else if (input.containsKey("branch") && input.containsKey("timestamp") && input.size() == 2) //$NON-NLS-1$ //$NON-NLS-2$
    {
      String branchName = RestUtil.requiredString(input, "branch", "missing-field", "The request body must contain a non-empty 'branch' string."); //$NON-NLS-1$
      long timestamp = RestUtil.requiredNumber(input, "timestamp", "missing-field", "The request body must contain a non-negative 'timestamp' integer."); //$NON-NLS-1$

      CDOBranch branch = repository.getBranchManager().getBranch(branchName);
      if (branch == null || branch.isDeleted())
      {
        throw new CDORestException(404, "unknown-branch", "The requested tag branch does not exist."); //$NON-NLS-1$
      }

      tag.move(branch.getPoint(timestamp));
    }
    else
    {
      throw new CDORestException(400, "invalid-tag-update", "Rename a tag with name, or move it with branch and timestamp."); //$NON-NLS-1$
    }

  }

  /**
   * Deletes a tag through the native branch tag API.
   *
   * @param tag the tag to delete
   */
  public static void deleteTag(CDOBranchTag tag)
  {
    tag.delete();
  }

  private static void writeTag(JsonGenerator json, CDOBranchTag tag) throws IOException
  {
    json.writeStringField("name", tag.getName()); //$NON-NLS-1$
    json.writeStringField("branch", tag.getBranch().getPathName()); //$NON-NLS-1$
    json.writeNumberField("branchID", tag.getBranch().getID()); //$NON-NLS-1$
    json.writeNumberField("timestamp", tag.getTimeStamp()); //$NON-NLS-1$
  }
}
