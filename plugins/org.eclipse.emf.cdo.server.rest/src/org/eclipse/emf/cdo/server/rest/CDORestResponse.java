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

import java.io.IOException;
import java.io.OutputStream;

/**
 * Minimal response operations needed by the REST engine. An adapter implements this interface over its HTTP server's
 * response and remains responsible for the server-specific request lifecycle.
 *
 * @author Eike Stepper
 */
public interface CDORestResponse
{
  /**
   * Sets the HTTP status before response bytes are written.
   *
   * @param status the numeric HTTP status
   */
  public void setStatus(int status);

  /**
   * Sets a response header before response bytes are written.
   *
   * @param name the header name
   * @param value the header value
   */
  public void setHeader(String name, String value);

  /**
   * Returns the response body stream. The service flushes but does not close this stream.
   *
   * @return the transport-owned response body stream
   */
  public OutputStream getOutputStream() throws IOException;

  /**
   * Indicates whether the transport has committed any response bytes. Once committed, the service will not attempt to
   * append a Problem Details body after a serialization or transport failure.
   *
   * @return {@code true} if the response can no longer be replaced
   */
  public boolean isCommitted();
}
