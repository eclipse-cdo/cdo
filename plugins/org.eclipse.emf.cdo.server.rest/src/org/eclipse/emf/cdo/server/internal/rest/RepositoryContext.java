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

import org.eclipse.emf.cdo.server.internal.rest.bundle.OM;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.PooledViews;

import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import java.util.function.Consumer;

/**
 * Owns one protocol-less internal session and its reusable view ID allocator for a REST repository instance. Request
 * leases prevent this context from deactivating the session while requests are using it; closing the context prevents
 * new leases and defers its own session deactivation until the last in-flight request releases its lease. Repository
 * shutdown can independently deactivate the session manager and invalidate the session before a lease is released.
 *
 * @author Eike Stepper
 */
final class RepositoryContext implements AutoCloseable
{
  private final InternalSession session;

  private final PooledViews pooledViews;

  private final Consumer<RepositoryContext> deactivationCallback;

  private final LifecycleEventAdapter repositoryListener = new LifecycleEventAdapter()
  {
    @Override
    protected void onAboutToDeactivate(ILifecycle lifecycle)
    {
      close();
      deactivationCallback.accept(RepositoryContext.this);
    }
  };

  private int activeRequests;

  private boolean closing;

  private boolean disposed;

  public RepositoryContext(InternalRepository repository, Consumer<RepositoryContext> deactivationCallback)
  {
    this.deactivationCallback = deactivationCallback;

    if (!LifecycleUtil.isActive(repository))
    {
      throw new IllegalStateException("A REST repository context requires an active repository"); //$NON-NLS-1$
    }

    InternalSession openedSession = repository.getSessionManager().openSession(null);
    PooledViews openedPooledViews;

    try
    {
      openedPooledViews = new PooledViews(openedSession);
    }
    catch (RuntimeException | Error ex)
    {
      Exception failure = LifecycleUtil.deactivate(openedSession);
      if (failure != null)
      {
        ex.addSuppressed(failure);
      }

      throw ex;
    }

    session = openedSession;
    pooledViews = openedPooledViews;

    repository.addListener(repositoryListener);

    if (!LifecycleUtil.isActive(repository))
    {
      close();
      throw new IllegalStateException("The repository deactivated while its REST context was being created"); //$NON-NLS-1$
    }
  }

  public InternalRepository getRepository()
  {
    return session.getRepository();
  }

  public InternalSession getSession()
  {
    return session;
  }

  public PooledViews getPooledViews()
  {
    return pooledViews;
  }

  public Lease acquire()
  {
    if (!LifecycleUtil.isActive(getRepository()) || !LifecycleUtil.isActive(session))
    {
      throw new IllegalStateException("The REST repository context is not available"); //$NON-NLS-1$
    }

    synchronized (this)
    {
      if (closing)
      {
        throw new IllegalStateException("The REST repository context is not available"); //$NON-NLS-1$
      }

      ++activeRequests;
      return new Lease(this);
    }
  }

  @Override
  public void close()
  {
    boolean disposeNow;

    synchronized (this)
    {
      if (closing)
      {
        return;
      }

      closing = true;
      disposeNow = activeRequests == 0;
    }

    getRepository().removeListener(repositoryListener);

    if (disposeNow)
    {
      dispose();
    }
  }

  private void release()
  {
    boolean disposeNow;

    synchronized (this)
    {
      if (activeRequests == 0)
      {
        throw new IllegalStateException("A REST repository context lease was released more than once"); //$NON-NLS-1$
      }

      --activeRequests;
      disposeNow = closing && activeRequests == 0;
    }

    if (disposeNow)
    {
      dispose();
    }
  }

  private void dispose()
  {
    synchronized (this)
    {
      if (disposed)
      {
        return;
      }

      disposed = true;
    }

    pooledViews.close();

    Exception failure = LifecycleUtil.deactivate(session);
    if (failure != null)
    {
      OM.LOG.error("Failed to deactivate a REST repository session", failure); //$NON-NLS-1$
    }
  }

  /**
   * Prevents this context from disposing its session while one request is using it. Repository shutdown can still
   * deactivate the session manager and invalidate the leased session.
   *
   * @author Eike Stepper
   */
  static final class Lease implements AutoCloseable
  {
    private final RepositoryContext context;

    private boolean closed;

    public Lease(RepositoryContext context)
    {
      this.context = context;
    }

    public InternalRepository getRepository()
    {
      return context.getRepository();
    }

    public InternalSession getSession()
    {
      return context.getSession();
    }

    public PooledViews getPooledViews()
    {
      return context.getPooledViews();
    }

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
      }

      context.release();
    }
  }
}
