/*
 * Copyright (c) 2009, 2011, 2012, 2015, 2019, 2021, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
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

import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.container.IManagedContainerProvider;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * Resolves named repository instances from a managed container through {@link RepositoryFactory}. It lets server
 * clients locate repositories that were configured as container elements.
 *
 * @author Eike Stepper
 * @since 2.0
 */
public class ContainerRepositoryProvider implements IRepositoryProvider, IManagedContainerProvider
{
  private IManagedContainer container;

  public ContainerRepositoryProvider(IManagedContainer container)
  {
    this.container = container;
  }

  @Override
  public IManagedContainer getContainer()
  {
    return container;
  }

  @Override
  public IRepository getRepository(String name)
  {
    try
    {
      return RepositoryFactory.get(container, name);
    }
    catch (Exception ex)
    {
      return null;
    }
  }

  /**
   * Returns a sorted snapshot of the descriptions used for default repository elements in the managed container. These
   * descriptions are the names accepted by {@link #getRepository(String)} and can therefore preserve container aliases
   * that differ from {@link IRepository#getName()}.
   *
   * @return an immutable snapshot of the current default repository lookup names
   */
  @Override
  public Set<String> getRepositoryNames()
  {
    Set<String> names = new TreeSet<>();

    for (Object element : container.getElements(RepositoryFactory.PRODUCT_GROUP, RepositoryFactory.TYPE))
    {
      String[] key = container.getElementKey(element);
      if (key != null)
      {
        names.add(key[2]);
      }
    }

    return Collections.unmodifiableSet(names);
  }
}
