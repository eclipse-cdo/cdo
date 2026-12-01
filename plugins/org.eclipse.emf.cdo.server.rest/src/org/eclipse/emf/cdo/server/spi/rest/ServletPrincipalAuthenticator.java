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
package org.eclipse.emf.cdo.server.spi.rest;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;

import java.security.Principal;

/**
 * Maps a principal supplied by a trusted HTTP transport to its CDO user ID.
 * <p>
 * The default mapping is the exact value returned by {@link Principal#getName()}. The authenticator does not inspect
 * request headers and has no dependency on a Servlet API; a Servlet adapter may supply the standard authenticated
 * principal through {@link CDORestRequest#getPrincipal()}.
 *
 * @author Eike Stepper
 */
public final class ServletPrincipalAuthenticator implements CDORestAuthenticator
{
  /**
   * Annotation-factory type used for principal authentication configuration.
   */
  public static final String FACTORY_TYPE = "principal"; //$NON-NLS-1$

  /**
   * Creates the transport-neutral principal authenticator.
   */
  public ServletPrincipalAuthenticator()
  {
  }

  @Override
  public String authenticate(CDORestRequest request, IRepository repository)
  {
    Principal principal = request.getPrincipal();
    if (principal == null)
    {
      throw new CDORestAuthenticationException("A trusted authenticated principal is required."); //$NON-NLS-1$
    }

    String userID = principal.getName();
    if (userID == null || userID.isEmpty())
    {
      throw new CDORestAuthenticationException("A trusted authenticated principal is required."); //$NON-NLS-1$
    }

    return userID;
  }
}
