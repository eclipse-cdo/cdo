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

import java.util.Objects;

/**
 * Represents a safe REST problem that can be translated into an HTTP status and an RFC 9457 response body.
 * <p>
 * The status and problem code are part of the client-visible REST contract. The message is also sent to the caller and
 * must therefore be written for clients; it must not contain stack traces, internal paths, credentials, or other
 * implementation details. This exception is used by the REST service and may also be used by transport-neutral REST
 * extensions that need to return a specific safe problem.
 *
 * @author Eike Stepper
 */
public final class CDORestException extends RuntimeException
{
  private static final long serialVersionUID = 1L;

  private final int status;

  private final String code;

  /**
   * Creates a REST problem with an HTTP status, stable machine-readable code, and client-visible message.
   *
   * @param status an HTTP error status from 400 through 599
   * @param code a non-empty machine-readable problem code containing lowercase ASCII letters, digits, or hyphens
   * @param message a safe explanation suitable for transmission to an HTTP caller
   * @throws IllegalArgumentException if the status or code is invalid
   * @throws NullPointerException if the code or message is {@code null}
   */
  public CDORestException(int status, String code, String message)
  {
    super(Objects.requireNonNull(message, "message")); //$NON-NLS-1$

    if (status < 400 || status > 599)
    {
      throw new IllegalArgumentException("A REST problem status must be between 400 and 599"); //$NON-NLS-1$
    }

    String checkedCode = Objects.requireNonNull(code, "code"); //$NON-NLS-1$
    if (!checkedCode.matches("[a-z0-9-]+")) //$NON-NLS-1$
    {
      throw new IllegalArgumentException("A REST problem code must contain only lowercase letters, digits, or hyphens"); //$NON-NLS-1$
    }

    this.status = status;
    this.code = checkedCode;
  }

  /**
   * Returns the HTTP status code associated with this problem.
   *
   * @return the HTTP status code
   */
  public int getStatus()
  {
    return status;
  }

  /**
   * Returns the stable machine-readable problem code.
   *
   * @return the problem code
   */
  public String getCode()
  {
    return code;
  }
}
