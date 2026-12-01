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

/**
 * Reports missing or invalid authentication information at the REST boundary.
 * <p>
 * The exception always maps to HTTP 401 and carries only a safe client-visible explanation. An optional challenge is
 * copied to the {@code WWW-Authenticate} response header after rejecting header-injection characters.
 *
 * @author Eike Stepper
 */
public final class CDORestAuthenticationException extends CDORestException
{
  private static final long serialVersionUID = 1L;

  private final String challenge;

  /**
   * Creates an authentication failure without an HTTP challenge.
   *
   * @param message a safe explanation suitable for transmission to an HTTP caller
   */
  public CDORestAuthenticationException(String message)
  {
    this(message, null);
  }

  /**
   * Creates an authentication failure with an optional HTTP authentication challenge.
   *
   * @param message a safe explanation suitable for transmission to an HTTP caller
   * @param challenge the value for {@code WWW-Authenticate}, or {@code null} when no challenge applies
   * @throws IllegalArgumentException if the challenge contains a carriage return or line feed
   * @throws NullPointerException if {@code message} is {@code null}
   */
  public CDORestAuthenticationException(String message, String challenge)
  {
    super(401, "authentication-required", message); //$NON-NLS-1$

    if (challenge != null && (challenge.indexOf('\r') >= 0 || challenge.indexOf('\n') >= 0))
    {
      throw new IllegalArgumentException("An authentication challenge must not contain line breaks"); //$NON-NLS-1$
    }

    this.challenge = challenge;
  }

  /**
   * Returns the optional value to send in the {@code WWW-Authenticate} response header.
   *
   * @return the challenge, or {@code null} when no challenge is available
   */
  public String getChallenge()
  {
    return challenge;
  }
}
