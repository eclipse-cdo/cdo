/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.spi.cdo;

/**
 * Represents the authoritative outcome of one deferred lock-change action.
 *
 * @author Eike Stepper
 * @since 4.32
 */
public interface InternalCDOLockChangeCompletion
{
  /**
   * Waits until the associated lock-change action has reached a terminal outcome, preserving the caller's interrupt
   * status when the wait is interrupted.
   *
   * @since 4.32
   */
  public void awaitUninterruptibly();
}
