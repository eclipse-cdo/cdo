/*
 * Copyright (c) 2016, 2023, 2025 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */

/**
 * Provides the versioned, transport-neutral REST API for accessing CDO repositories as typed, revision-based object
 * graphs.
 *
 * <p>The package exposes the embeddable service boundary. HTTP server adapters translate native request and response
 * objects into this boundary and do not own repository lifecycle.</p>
 */
package org.eclipse.emf.cdo.server.rest.servlet.jakarta;
