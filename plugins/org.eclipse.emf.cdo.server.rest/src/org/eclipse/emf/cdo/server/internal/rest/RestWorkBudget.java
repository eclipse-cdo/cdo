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
package org.eclipse.emf.cdo.server.internal.rest;

import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;

/**
 * Accounts for REST-side work performed while preparing one comparison, change set, or merge result.
 * <p>
 * A work unit represents one revision lookup attempt, one collection value prepared or traversed, one containment or
 * dependency visit, or one generated precondition or operation. Callers charge before starting the corresponding work
 * whenever its cost is known in advance. The native repository merge-data calculation is outside this budget.
 *
 * @author Eike Stepper
 */
public final class RestWorkBudget
{
  private final long maximum;

  private long consumed;

  /**
   * Creates the request budget for one REST calculation.
   *
   * @param maximum the maximum work units, or {@link CDORestConfiguration#UNLIMITED}
   */
  public RestWorkBudget(long maximum)
  {
    this.maximum = maximum;
  }

  /**
   * Charges one revision lookup attempt, including attempts that find no revision.
   */
  public void chargeRevisionLookup()
  {
    charge(1);
  }

  /**
   * Charges a known amount of REST-side processing before it begins.
   *
   * @param units the positive work-unit count
   * @throws LimitExceededException if this charge would exceed the configured budget
   */
  public void charge(long units)
  {
    if (units < 0)
    {
      throw new IllegalArgumentException("Work units must not be negative"); //$NON-NLS-1$
    }

    if (maximum != CDORestConfiguration.UNLIMITED && units > maximum - consumed)
    {
      throw new LimitExceededException("processing-work-limit"); //$NON-NLS-1$
    }

    if (units > Long.MAX_VALUE - consumed)
    {
      consumed = Long.MAX_VALUE;
    }
    else
    {
      consumed += units;
    }
  }

  /**
   * Enforces the maximum size of one collection and charges its values for aggregate processing.
   *
   * @param size the collection size
   * @param maximumCollectionSize the individual collection limit, or {@link CDORestConfiguration#UNLIMITED}
   * @throws LimitExceededException if either limit would be exceeded
   */
  public void chargeCollection(int size, int maximumCollectionSize)
  {
    if (size < 0)
    {
      throw new IllegalArgumentException("Collection size must not be negative"); //$NON-NLS-1$
    }

    if (maximumCollectionSize != CDORestConfiguration.UNLIMITED && size > maximumCollectionSize)
    {
      throw new LimitExceededException("collection-limit"); //$NON-NLS-1$
    }

    charge(size);
  }

  /**
   * Returns the configured maximum number of work units.
   *
   * @return the maximum, or {@link CDORestConfiguration#UNLIMITED}
   */
  public long getMaximum()
  {
    return maximum;
  }

  /**
   * Returns the number of charged work units.
   *
   * @return consumed work units
   */
  public long getConsumed()
  {
    return consumed;
  }

  /**
   * Signals the configured resource limit that prevented further REST-side processing.
   *
   * @author Eike Stepper
   */
  public static final class LimitExceededException extends RuntimeException
  {
    private static final long serialVersionUID = 1L;

    private final String limitation;

    /**
     * Creates a failure with the limitation code that describes the exceeded resource.
     *
     * @param limitation the stable result limitation code
     */
    public LimitExceededException(String limitation)
    {
      super(limitation);
      this.limitation = limitation;
    }

    /**
     * Returns the stable non-executable-result limitation code.
     *
     * @return the limitation code
     */
    public String getLimitation()
    {
      return limitation;
    }
  }
}
