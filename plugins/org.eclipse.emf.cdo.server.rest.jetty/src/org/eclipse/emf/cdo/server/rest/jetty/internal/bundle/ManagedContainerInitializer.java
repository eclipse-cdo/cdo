/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.cdo.server.rest.jetty.internal.bundle;

import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.container.IManagedContainerInitializer;
import org.eclipse.net4j.util.om.OMPlatform;

/**
 * Prepares native Jetty REST transport contributions in standalone Java runtimes.
 *
 * @author Eike Stepper
 */
public final class ManagedContainerInitializer implements IManagedContainerInitializer
{
  private static final String BUNDLE_ID = "org.eclipse.emf.cdo.server.rest.jetty"; //$NON-NLS-1$

  @Override
  public void initialize(IManagedContainer container)
  {
    OMPlatform.INSTANCE.bundle(BUNDLE_ID, ManagedContainerInitializer.class).prepareContainer(container);
  }
}
