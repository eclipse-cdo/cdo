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

import org.eclipse.emf.cdo.common.branch.CDOBranchDoesNotExistException;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.util.AuthorizationException;
import org.eclipse.emf.cdo.common.util.CDOException;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ConcurrentModificationException;
import java.util.Map;

/**
 * Shared decoding and request-value validation for REST endpoint services.
 *
 * @author Eike Stepper
 */
public final class RestUtil
{
  /**
   * Version of the REST contract consumed by internal endpoint services.
   */
  public static final String API_VERSION = "1.1.0";

  private RestUtil()
  {
  }

  /**
   * Decodes a URL path segment while preserving plus signs as literal path characters.
   *
   * @param value the encoded segment
   * @return the decoded segment
   */
  public static String decodePathSegment(String value)
  {
    try
    {
      return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name()); //$NON-NLS-1$
    }
    catch (Exception ex)
    {
      throw new CDORestException(400, "invalid-path-encoding", "A path segment contains invalid percent encoding."); //$NON-NLS-1$
    }
  }

  /**
   * Decodes a query component using form-style plus handling.
   *
   * @param value the encoded query component
   * @return the decoded component
   */
  public static String decodeQueryComponent(String value)
  {
    try
    {
      return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
    }
    catch (Exception ex)
    {
      throw new CDORestException(400, "invalid-query", "The query string contains invalid percent encoding."); //$NON-NLS-1$
    }
  }

  /**
   * Parses a non-null opaque CDO ID and maps invalid values to the REST object-ID error.
   *
   * @param value the textual ID
   * @return the parsed ID
   */
  public static CDOID parseID(String value)
  {
    try
    {
      CDOID id = CDOIDUtil.read(value);
      if (id == null || CDOIDUtil.isNull(id))
      {
        throw new IllegalArgumentException();
      }

      return id;
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(400, "invalid-object-id", "The object ID is not a valid opaque CDO Object ID."); //$NON-NLS-1$
    }
  }

  /**
   * Reads an optional non-negative integer query value while preserving the endpoint's chosen error status.
   *
   * @param value the query value
   * @param name the parameter name
   * @param status the HTTP status used for invalid values
   * @return the parsed value, or {@code null} when absent
   */
  public static Long parseLong(String value, String name, int status)
  {
    if (value == null)
    {
      return null;
    }

    try
    {
      long result = Long.parseLong(value);
      if (result < 0)
      {
        throw new NumberFormatException();
      }

      return Long.valueOf(result);
    }
    catch (NumberFormatException ex)
    {
      throw new CDORestException(status, "invalid-parameter", "The " + name + " parameter must be an integer."); //$NON-NLS-1$
    }
  }

  /**
   * Reads a required non-empty string using endpoint-specific error details.
   *
   * @param values the decoded request fields
   * @param name the field name
   * @param code the stable REST problem code
   * @param detail the client-visible error detail
   * @return the required string
   */
  public static String requiredString(Map<String, Object> values, String name, String code, String detail)
  {
    Object value = values.get(name);
    if (!(value instanceof String) || ((String)value).isEmpty())
    {
      throw new CDORestException(400, code, detail);
    }

    return (String)value;
  }

  /**
   * Reads a required non-empty string using the standard request-body validation error.
   *
   * @param values the decoded request fields
   * @param name the field name
   * @return the required string
   */
  public static String requiredString(Map<String, Object> values, String name)
  {
    return requiredString(values, name, "missing-field", "The request body must contain a non-empty '" + name + "' string."); //$NON-NLS-1$ //$NON-NLS-2$
  }

  /**
   * Reads a required non-negative integer using endpoint-specific error details.
   *
   * @param values the decoded request fields
   * @param name the field name
   * @param code the stable REST problem code
   * @param detail the client-visible error detail
   * @return the required number
   */
  public static long requiredNumber(Map<String, Object> values, String name, String code, String detail)
  {
    Object value = values.get(name);
    if (!(value instanceof Long) || ((Long)value).longValue() < 0)
    {
      throw new CDORestException(400, code, detail);
    }

    return ((Long)value).longValue();
  }

  /**
   * Reads a required non-negative integer using the standard request-body validation error.
   *
   * @param values the decoded request fields
   * @param name the field name
   * @return the required number
   */
  public static long requiredNumber(Map<String, Object> values, String name)
  {
    return requiredNumber(values, name, "missing-field", "The request body must contain a non-negative '" + name + "' integer."); //$NON-NLS-1$ //$NON-NLS-2$
  }

  /**
   * Requires both an authenticated identity and native repository operation authorization.
   *
   * @param repository the repository to modify
   * @param userID the authenticated identity
   */
  public static void requireOperationAuthorization(IRepository repository, String userID)
  {
    if (userID == null || !repository.isAuthorizingOperations())
    {
      throw new CDORestException(403, "repository-administration-denied", //$NON-NLS-1$
          "Repository branch and tag administration requires an authenticated identity and native operation authorization."); //$NON-NLS-1$
    }
  }

  /**
   * Maps known native branch and tag administration failures to stable REST problem responses.
   *
   * @param failure the native operation failure
   * @return the mapped REST exception, or the original failure when it is not recognized
   */
  public static RuntimeException mapAdminOperationFailure(RuntimeException failure)
  {
    if (failure instanceof CDORestException || failure instanceof SecurityException)
    {
      return failure;
    }

    if (failure instanceof AuthorizationException)
    {
      return new CDORestException(403, "repository-administration-denied", //$NON-NLS-1$
          "The authenticated identity is not authorized for this branch or tag operation."); //$NON-NLS-1$
    }

    if (failure instanceof UnsupportedOperationException)
    {
      return new CDORestException(501, "branch-operation-unsupported", //$NON-NLS-1$
          "The repository store does not support this branch or tag operation."); //$NON-NLS-1$
    }

    if (failure instanceof CDOException || failure instanceof IllegalArgumentException || failure instanceof IllegalStateException
        || failure instanceof ConcurrentModificationException || failure instanceof CDOBranchDoesNotExistException)
    {
      return new CDORestException(409, "branch-operation-conflict", //$NON-NLS-1$
          "The native branch or tag operation conflicted with the current repository state."); //$NON-NLS-1$
    }

    return failure;
  }
}
