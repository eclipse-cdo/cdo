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
package org.eclipse.emf.cdo.spi.server;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IRepositoryProvider;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Provides an immutable, explicitly selected set of repositories by configured names or aliases. The copied mapping
 * prevents later caller changes from altering repository exposure, and its enumeration is a stable snapshot for the
 * lifetime of this provider.
 *
 * @author Eike Stepper
 * @since 4.27
 */
public final class MapRepositoryProvider implements IRepositoryProvider
{
  private final Map<String, IRepository> repositories;

  /**
   * Creates a provider from an explicit mapping of lookup names to repositories. Lookup names are independent of the
   * values returned by {@link IRepository#getName()}, allowing deployments to expose repositories under aliases.
   *
   * @param repositories the names to expose and their repository instances
   * @throws NullPointerException if the map, a name, or a repository is {@code null}
   */
  public MapRepositoryProvider(Map<String, ? extends IRepository> repositories)
  {
    Objects.requireNonNull(repositories, "repositories"); //$NON-NLS-1$
    Map<String, IRepository> copy = new LinkedHashMap<>();

    for (Map.Entry<String, ? extends IRepository> entry : repositories.entrySet())
    {
      copy.put(Objects.requireNonNull(entry.getKey(), "repository name"), Objects.requireNonNull(entry.getValue(), "repository")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    this.repositories = Collections.unmodifiableMap(copy);
  }

  @Override
  public IRepository getRepository(String name)
  {
    return repositories.get(name);
  }

  @Override
  public Set<String> getRepositoryNames()
  {
    return repositories.keySet();
  }
}
