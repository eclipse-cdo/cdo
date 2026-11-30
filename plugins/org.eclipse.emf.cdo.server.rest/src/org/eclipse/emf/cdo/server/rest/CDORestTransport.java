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

import org.eclipse.net4j.util.lifecycle.ILifecycle;

/**
 * A transport component managed by a configured REST service. Implementations adapt the shared REST request and response
 * contract to one HTTP environment and must not assume ownership of customer-managed servers or containers.
 *
 * @author Eike Stepper
 */
public interface CDORestTransport extends ILifecycle
{
  /**
   * Product group used to discover transport implementations through the Net4j managed-container factory registry.
   */
  public static final String PRODUCT_GROUP = "org.eclipse.emf.cdo.server.rest.transports"; //$NON-NLS-1$

  /**
   * Supplies the service that receives requests from this transport. The service calls this method before activation.
   *
   * @param service the transport-neutral service to delegate requests to
   */
  public void setRestService(CDORestService service);
}
