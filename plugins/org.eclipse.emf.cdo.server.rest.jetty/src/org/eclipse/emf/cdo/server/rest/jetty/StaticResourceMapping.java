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
package org.eclipse.emf.cdo.server.rest.jetty;

import org.eclipse.net4j.util.factory.AnnotationFactory.InjectAttribute;
import org.eclipse.net4j.util.lifecycle.Lifecycle;

import java.util.Objects;

/**
 * Describes one explicitly configured public static resource context for the standalone Jetty REST listener.
 *
 * @author Eike Stepper
 */
public final class StaticResourceMapping extends Lifecycle
{
  /**
   * Factory product group used by nested {@code static} transport elements.
   */
  public static final String PRODUCT_GROUP = "org.eclipse.emf.cdo.server.rest.jetty.staticResources"; //$NON-NLS-1$

  private String path;

  private String resourceBase;

  /**
   * Creates an empty mapping for AnnotationFactory configuration.
   */
  public StaticResourceMapping()
  {
  }

  /**
   * Creates a mapping for the given URL path and filesystem directory.
   *
   * @param path an absolute URL context path
   * @param resourceBase a filesystem directory to expose
   */
  public StaticResourceMapping(String path, String resourceBase)
  {
    setPath(path);
    setResourceBase(resourceBase);
  }

  /**
   * Returns the URL context path that identifies this static resource context.
   *
   * @return the configured absolute context path
   */
  public String getPath()
  {
    return path;
  }

  /**
   * Sets the URL context path before this mapping is configured.
   *
   * @param path the absolute URL context path
   */
  @InjectAttribute(name = "path")
  public void setPath(String path)
  {
    checkInactive();
    this.path = Objects.requireNonNull(path, "path");
  }

  /**
   * Returns the filesystem directory exposed by this mapping.
   *
   * @return the configured filesystem path
   */
  public String getResourceBase()
  {
    return resourceBase;
  }

  /**
   * Sets the filesystem directory exposed by this mapping.
   *
   * @param resourceBase the directory path resolved by the server process
   */
  @InjectAttribute(name = "resourceBase")
  public void setResourceBase(String resourceBase)
  {
    checkInactive();
    this.resourceBase = Objects.requireNonNull(resourceBase, "resourceBase");
  }

  @Override
  protected void doBeforeActivate() throws Exception
  {
    super.doBeforeActivate();
    checkState(path, "path"); //$NON-NLS-1$
    checkState(resourceBase, "resourceBase"); //$NON-NLS-1$
  }
}
