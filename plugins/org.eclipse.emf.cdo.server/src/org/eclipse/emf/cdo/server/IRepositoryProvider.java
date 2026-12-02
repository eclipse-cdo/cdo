/*
 * Copyright (c) 2007, 2011, 2012, 2015, 2019, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.server;

import java.util.Set;

/**
 * Provides CDO {@link IRepository repositories} through names understood by the provider. A name may be the
 * repository's own name or an alias selected by the provider.
 *
 * @author Eike Stepper
 */
@FunctionalInterface
public interface IRepositoryProvider
{
  /**
   * Resolves a repository by a name understood by this provider.
   *
   * @param name the repository lookup name or alias
   * @return the repository associated with the name, or {@code null} if the provider has no such repository
   */
  public IRepository getRepository(String name);

  /**
   * Returns a snapshot of the names that this provider can currently use to resolve repositories. The names are
   * provider lookup names and may be aliases; they are not required to equal {@link IRepository#getName()}. A name in
   * the returned snapshot resolves through {@link #getRepository(String)} when it is returned, but a dynamic provider
   * may be changed immediately afterwards. The returned set must not change after this method returns.
   *
   * @return an immutable snapshot, which may be empty when enumeration is supported but no repositories are available
   * @throws UnsupportedOperationException if this provider cannot enumerate its lookup names
   * @since 4.27
   */
  public default Set<String> getRepositoryNames()
  {
    throw new UnsupportedOperationException("Repository enumeration is not supported"); //$NON-NLS-1$
  }
}
