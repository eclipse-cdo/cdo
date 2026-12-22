/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.internal.cdo.util;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Provides the small amount of exception-graph handling needed by CDO's recovery paths.
 *
 * @author Eike Stepper
 */
public final class CDOExceptionUtil
{
  private CDOExceptionUtil()
  {
  }

  /**
   * Adds a cleanup failure to a primary failure unless that would be a self-reference, a duplicate direct suppression,
   * or a cycle through an existing cause or suppressed-exception relationship.
   *
   * @param primary the failure that remains primary
   * @param secondary the cleanup failure to retain when it can be attached safely
   */
  public static void addSuppressedIfDistinct(Throwable primary, Throwable secondary)
  {
    if (primary == null || secondary == null || primary == secondary)
    {
      return;
    }

    for (Throwable suppressed : primary.getSuppressed())
    {
      if (suppressed == secondary)
      {
        return;
      }
    }

    if (containsThrowable(secondary, primary))
    {
      return;
    }

    primary.addSuppressed(secondary);
  }

  private static boolean containsThrowable(Throwable root, Throwable target)
  {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());

    Deque<Throwable> pending = new ArrayDeque<>();
    pending.add(root);

    while (!pending.isEmpty())
    {
      Throwable current = pending.removeFirst();
      if (current == target)
      {
        return true;
      }

      if (!visited.add(current))
      {
        continue;
      }

      Throwable cause = current.getCause();
      if (cause != null)
      {
        pending.addLast(cause);
      }

      for (Throwable suppressed : current.getSuppressed())
      {
        pending.addLast(suppressed);
      }
    }

    return false;
  }
}
