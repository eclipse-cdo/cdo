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
   * @param branch the tag branch
   * @param timestamp the tagged timestamp
   * @throws IOException if the response cannot be written
   */
  public static void createTag(CDORestResponse response, IRepository repository, String name, CDOBranch branch, long timestamp) throws IOException
  {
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
      Object branchValue = input.get("branch"); //$NON-NLS-1$
      long timestamp = RestUtil.requiredNumber(input, "timestamp", "missing-field", "The request body must contain a non-negative 'timestamp' integer."); //$NON-NLS-1$

      CDOBranch branch = readBranchSelector(repository, branchValue);
      if (branch == null || branch.isDeleted())
      {
        throw new CDORestException(404, "unknown-branch", "The requested tag branch does not exist."); //$NON-NLS-1$
      }

      tag.move(branch.getPoint(timestamp));
    }
    else
    {
      throw new CDORestException(400, "invalid-tag-update", "Rename a tag with name only, or move it with a branch selector and timestamp."); //$NON-NLS-1$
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

  static CDOBranch readBranchSelector(IRepository repository, Object value)
  {
    if (!(value instanceof Map<?, ?>))
    {
      throw new CDORestException(400, "invalid-branch-selector", "branch must contain either an integer id or a full path."); //$NON-NLS-1$
    }

    Map<?, ?> selector = (Map<?, ?>)value;
    if (selector.size() != 1)
    {
      throw new CDORestException(400, "invalid-branch-selector", "branch must contain exactly one of id or path."); //$NON-NLS-1$
    }

    Object id = selector.get("id"); //$NON-NLS-1$
    if (id instanceof Long)
    {
      long branchID = ((Long)id).longValue();
      if (branchID < 0 || branchID > Integer.MAX_VALUE)
      {
        throw new CDORestException(400, "invalid-branch-selector", "branch.id must be a non-negative 32-bit integer."); //$NON-NLS-1$
      }

      return repository.getBranchManager().getBranch((int)branchID);
    }

    Object path = selector.get("path"); //$NON-NLS-1$
    if (path instanceof String && !((String)path).isEmpty())
    {
      CDOBranch branch = repository.getBranchManager().getBranch((String)path);
      if (branch != null && !((String)path).equals(branch.getPathName()))
      {
        throw new CDORestException(400, "invalid-branch-selector", "branch.path must be the full branch path."); //$NON-NLS-1$
      }

      return branch;
    }

    throw new CDORestException(400, "invalid-branch-selector", "branch must contain either an integer id or a non-empty full path."); //$NON-NLS-1$
  }

  private static void writeTag(JsonGenerator json, CDOBranchTag tag) throws IOException
  {
    json.writeStringField("name", tag.getName()); //$NON-NLS-1$
    json.writeFieldName("branchPoint"); //$NON-NLS-1$
    BranchService.writeBranchPoint(json, tag.getBranch().getPoint(tag.getTimeStamp()));
  }
}
