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

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.server.IView;

import org.eclipse.net4j.util.container.ContainerEventAdapter;
import org.eclipse.net4j.util.container.IContainer;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Allocates reusable IDs for genuine server-side views and transactions associated with one session. The utility
 * never pools view instances: each call opens a new view or transaction, and the returned object is closed through its
 * ordinary lifecycle API.
 * <p>
 * A session must have only one {@code PooledViews} owner, and callers must not concurrently open views outside this
 * utility. The session API has no atomic ID reservation operation. Existing views are detected and skipped when an ID
 * is selected, but exclusive ownership is required to prevent a concurrent external open from racing that check.
 * <p>
 * Allocation and session-event processing are thread-safe. Only positive IDs are allocated; zero is reserved for the
 * session's temporary view mechanism. Released IDs are reused before new positive IDs are allocated. An ID becomes
 * reusable only after the session has removed its view and finished close processing. The positive ID space is limited
 * to {@code 1} through {@link Integer#MAX_VALUE}.
 *
 * @author Eike Stepper
 * @since 4.27
 */
public final class PooledViews implements AutoCloseable
{
  private final InternalSession session;

  private final Deque<Integer> reusableIDs = new ArrayDeque<>();

  private final Map<Integer, Allocation> allocations = new HashMap<>();

  private final IListener sessionListener = new ContainerEventAdapter<IView>()
  {
    @Override
    protected void onAdded(IContainer<IView> container, IView view)
    {
      recordAdded(view);
    }

    @Override
    protected void onRemoved(IContainer<IView> container, IView view)
    {
      recordRemoved(view);
    }
  };

  /**
   * Zero is the exhausted sentinel; allocated IDs are always positive.
   */
  private int nextID = 1;

  private boolean closed;

  /**
   * Creates an ID allocator for an active internal session.
   * <p>
   * The caller owns the session and must ensure that no other component concurrently opens views on it with IDs that
   * this allocator may select. Views that were already open when this object is created are skipped during allocation.
   * Closing the allocator removes its session listener and prevents future allocations; active views remain owned by
   * their callers and are closed through their ordinary lifecycle API.
   *
   * @param session the active internal session whose view IDs are allocated
   * @throws NullPointerException if {@code session} is {@code null}
   * @throws IllegalStateException if {@code session} is not active
   */
  public PooledViews(InternalSession session)
  {
    this.session = Objects.requireNonNull(session, "session"); //$NON-NLS-1$

    if (!LifecycleUtil.isActive(session))
    {
      throw new IllegalStateException("The pooled view ID allocator requires an active session"); //$NON-NLS-1$
    }

    session.addListener(sessionListener);

    if (!LifecycleUtil.isActive(session))
    {
      session.removeListener(sessionListener);
      throw new IllegalStateException("The session deactivated while the pooled view ID allocator was being created"); //$NON-NLS-1$
    }
  }

  /**
   * Opens a new server-side read view at the supplied branch point with a reusable ID.
   * <p>
   * The returned view is a normal session view. Callers close it through its ordinary lifecycle API when the
   * request-specific work is complete. Its ID becomes reusable only after the session has completed view removal.
   *
   * @param branchPoint the branch point to view
   * @return a newly created view with a positive ID unique among currently open views in the owned session
   * @throws NullPointerException if {@code branchPoint} is {@code null}
   * @throws IllegalStateException if this allocator or its session is closed, or the positive ID space is exhausted
   */
  public IView openView(CDOBranchPoint branchPoint)
  {
    Objects.requireNonNull(branchPoint, "branchPoint"); //$NON-NLS-1$
    Allocation allocation = allocate();
    IView view;

    try
    {
      view = session.openView(allocation.viewID, branchPoint);
    }
    catch (RuntimeException | Error ex)
    {
      failOpen(allocation, ex);
      throw ex;
    }

    return completeOpen(allocation, view);
  }

  /**
   * Opens a new server-side transaction at the supplied branch point with a reusable ID.
   * <p>
   * The returned transaction has fresh state and is closed through its ordinary lifecycle API. The transaction object
   * itself is never reused.
   *
   * @param branchPoint the branch point to modify
   * @return a newly created transaction with a positive ID unique among currently open views in the owned session
   * @throws NullPointerException if {@code branchPoint} is {@code null}
   * @throws IllegalStateException if this allocator or its session is closed, or the positive ID space is exhausted
   */
  public InternalTransaction openTransaction(CDOBranchPoint branchPoint)
  {
    Objects.requireNonNull(branchPoint, "branchPoint"); //$NON-NLS-1$
    Allocation allocation = allocate();
    InternalTransaction transaction;

    try
    {
      transaction = session.openTransaction(allocation.viewID, branchPoint);
    }
    catch (RuntimeException | Error ex)
    {
      failOpen(allocation, ex);
      throw ex;
    }

    return completeOpen(allocation, transaction);
  }

  /**
   * Stops ID allocation and removes the session listener. Active views remain owned by their callers and must still be
   * closed through their ordinary lifecycle API. A repository context should close this utility after all request
   * leases have finished and before deactivating its session.
   */
  @Override
  public void close()
  {
    synchronized (this)
    {
      if (closed)
      {
        return;
      }

      closed = true;
      reusableIDs.clear();
      allocations.clear();
    }

    session.removeListener(sessionListener);
  }

  private Allocation allocate()
  {
    if (!LifecycleUtil.isActive(session))
    {
      throw new IllegalStateException("The pooled view ID allocator session is closed"); //$NON-NLS-1$
    }

    synchronized (this)
    {
      if (closed)
      {
        throw new IllegalStateException("The pooled view ID allocator is closed"); //$NON-NLS-1$
      }

      while (!reusableIDs.isEmpty())
      {
        int id = reusableIDs.removeFirst();
        if (id > 0 && !allocations.containsKey(id) && session.getView(id) == null)
        {
          Allocation allocation = new Allocation(id);
          allocations.put(id, allocation);
          return allocation;
        }
      }

      while (nextID > 0)
      {
        int id = nextID;
        nextID = id == Integer.MAX_VALUE ? 0 : id + 1;

        if (!allocations.containsKey(id) && session.getView(id) == null)
        {
          Allocation allocation = new Allocation(id);
          allocations.put(id, allocation);
          return allocation;
        }
      }
    }

    throw new IllegalStateException("The session view ID space is exhausted"); //$NON-NLS-1$
  }

  private <T extends IView> T completeOpen(Allocation allocation, T view)
  {
    boolean closeView = false;
    boolean inconsistentView = false;
    synchronized (this)
    {
      Allocation current = allocations.get(allocation.viewID);
      if (current != allocation)
      {
        closeView = true;
      }
      else
      {
        if (allocation.view == null)
        {
          allocation.view = view;
        }

        inconsistentView = allocation.view != view;
        allocation.opening = false;
        closeView = closed || allocation.removed || inconsistentView;
        if (closed || allocation.removed)
        {
          releaseAllocation(allocation);
        }
      }
    }

    if (closeView)
    {
      Exception failure = LifecycleUtil.deactivate(view);
      if (failure != null)
      {
        throw new IllegalStateException("The view could not be closed after its session became unavailable", failure); //$NON-NLS-1$
      }

      String message = inconsistentView ? "The session registered a different view for an allocated ID" //$NON-NLS-1$
          : "The session became unavailable while a view was opening"; //$NON-NLS-1$
      throw new IllegalStateException(message);
    }

    return view;
  }

  private void failOpen(Allocation allocation, Throwable failure)
  {
    IView view;
    synchronized (this)
    {
      view = allocation.view;
    }

    if (view == null)
    {
      try
      {
        view = session.getView(allocation.viewID);
      }
      catch (RuntimeException ex)
      {
        failure.addSuppressed(ex);
      }
    }

    if (view != null)
    {
      synchronized (this)
      {
        if (allocation.view == null)
        {
          allocation.view = view;
        }
      }

      try
      {
        Exception closeFailure = LifecycleUtil.deactivate(view);
        if (closeFailure != null)
        {
          failure.addSuppressed(closeFailure);
        }
      }
      catch (RuntimeException | Error closeFailure)
      {
        failure.addSuppressed(closeFailure);
      }
    }

    boolean removed = view == null;
    if (view != null)
    {
      try
      {
        removed = session.getView(allocation.viewID) != view;
      }
      catch (RuntimeException ex)
      {
        failure.addSuppressed(ex);
      }
    }

    synchronized (this)
    {
      allocation.opening = false;
      if (allocations.get(allocation.viewID) == allocation && (view == null || allocation.removed || removed))
      {
        releaseAllocation(allocation);
      }
    }
  }

  private synchronized void recordAdded(IView view)
  {
    Allocation allocation = allocations.get(view.getViewID());
    if (allocation != null && allocation.view == null)
    {
      allocation.view = view;
    }
  }

  private synchronized void recordRemoved(IView view)
  {
    Allocation allocation = allocations.get(view.getViewID());
    if (allocation != null && (allocation.view == view || allocation.view == null && allocation.opening))
    {
      if (allocation.view == null)
      {
        allocation.view = view;
      }

      allocation.removed = true;
      if (!allocation.opening)
      {
        releaseAllocation(allocation);
      }
    }
  }

  private void releaseAllocation(Allocation allocation)
  {
    if (allocations.remove(allocation.viewID, allocation) && !closed)
    {
      reusableIDs.addLast(allocation.viewID);
    }
  }

  /**
   * Tracks the view while its creation call and the session's synchronous container events are in progress.
   *
   * @author Eike Stepper
   */
  private static final class Allocation
  {
    public final int viewID;

    public IView view;

    public boolean opening = true;

    public boolean removed;

    public Allocation(int viewID)
    {
      this.viewID = viewID;
    }
  }
}
