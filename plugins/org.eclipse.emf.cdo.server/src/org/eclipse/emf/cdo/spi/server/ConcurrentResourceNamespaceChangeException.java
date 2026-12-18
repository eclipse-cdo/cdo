/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.cdo.spi.server;

/**
 * An unchecked exception indicating that a concurrent resource namespace change prevented a server-side operation
 * from acquiring the namespace lock it requires. This condition is distinct from a duplicate resource name because
 * lock contention does not establish that the requested namespace entry already exists.
 *
 * @author Eike Stepper
 * @since 4.28
 */
public final class ConcurrentResourceNamespaceChangeException extends IllegalStateException
{
  private static final long serialVersionUID = 1L;

  public ConcurrentResourceNamespaceChangeException(String message)
  {
    super(message);
  }
}
