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

import org.eclipse.emf.cdo.server.IRepositoryProvider;

/**
 * Provides repository-specific REST authentication and identity-retention settings in addition to repository lookup.
 * <p>
 * A service can still use a plain {@link IRepositoryProvider}; such providers have no repository-specific authenticator
 * and use the default retention timeout. Implementations of this extension should return stable settings for each
 * configured alias while the corresponding repository exposure is active.
 *
 * @author Eike Stepper
 */
public interface CDORestRepositoryProvider extends IRepositoryProvider
{
  /**
   * Returns the authenticator configured for one exposed repository alias.
   *
   * @param alias the REST lookup alias
   * @return the authenticator, or {@code null} when the exposure is anonymous
   */
  public CDORestAuthenticator getAuthenticator(String alias);

  /**
   * Returns the inactivity retention timeout for security identities used through one repository alias.
   *
   * @param alias the REST lookup alias
   * @return milliseconds, where {@code -1} retains until repository-context deactivation and {@code 0} releases after
   *         the last active request
   */
  public long getUserIDRetentionTimeout(String alias);
}
