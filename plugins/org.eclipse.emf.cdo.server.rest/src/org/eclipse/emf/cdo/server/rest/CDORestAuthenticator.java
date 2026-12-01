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

import org.eclipse.emf.cdo.server.IRepository;

import java.util.Map;

/**
 * Authenticates one REST request and maps its trusted credentials to an opaque CDO user ID.
 * <p>
 * Implementations receive transport-neutral request metadata, including copied HTTP headers and an optional principal
 * supplied by a trusted transport. They must support concurrent calls, authenticate every request independently, and
 * return a non-empty user ID without changing its spelling or case. Invalid or missing credentials should result in a
 * {@link CDORestAuthenticationException}. Repository authorization remains the responsibility of the repository's
 * configured permission manager.
 * <p>
 * Authenticator instances are owned by repository exposures. A lifecycle-aware implementation is activated and
 * deactivated with its exposure. Authentication results and credentials are never placed in the managed container.
 *
 * @author Eike Stepper
 */
public interface CDORestAuthenticator
{
  /**
   * Managed-container product group used to create authenticator instances from repository-exposure configuration.
   */
  public static final String PRODUCT_GROUP = "org.eclipse.emf.cdo.server.rest.authenticators"; //$NON-NLS-1$

  /**
   * Authenticates one request for the addressed repository.
   *
   * @param request the transport-neutral request, including headers and any trusted transport principal
   * @param repository the repository selected by the request route
   * @return the opaque CDO user ID associated with the authenticated caller
   * @throws CDORestAuthenticationException if the request is missing valid credentials
   */
  public String authenticate(CDORestRequest request, IRepository repository);

  /**
   * Returns an optional HTTP authentication challenge for missing or invalid credentials.
   *
   * @return a value suitable for {@code WWW-Authenticate}, or {@code null} when no challenge applies
   */
  public default String getChallenge()
  {
    return null;
  }

  /**
   * Returns an optional stable name for an OpenAPI security scheme supplied by this authenticator.
   *
   * @return the scheme name, or {@code null} when this mechanism has no static OpenAPI representation
   */
  public default String getOpenAPISecuritySchemeName()
  {
    return null;
  }

  /**
   * Returns an optional OpenAPI Security Scheme object for this authenticator. The returned map must contain only
   * public scheme metadata and must never contain credentials or secret configuration.
   *
   * @return an OpenAPI Security Scheme object, or {@code null} when this mechanism has no static representation
   */
  public default Map<String, Object> getOpenAPISecurityScheme()
  {
    return null;
  }
}
