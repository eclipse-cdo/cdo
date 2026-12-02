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

import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.internal.rest.bundle.OM;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.PooledViews;

import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.Monitor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimerTask;
import java.util.concurrent.TimeUnit;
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
  private final LifecycleEventAdapter repositoryListener = new LifecycleEventAdapter()
  {
    @Override
    protected void onAboutToDeactivate(ILifecycle lifecycle)
    {
      close();
      deactivationCallback.accept(RepositoryContext.this);
    }
  };

  private final InternalRepository repository;

  private final InternalSession session;

  private final PooledViews pooledViews;

  private final Consumer<RepositoryContext> deactivationCallback;

  private final long userIDRetentionTimeout;

  private final Map<IPermissionManager, Map<String, UserIDEntry>> retainedUserIDs = new IdentityHashMap<>();

  private int activeRequests;

  private boolean closing;

  private boolean disposed;

  private TimerTask userIDCleanupTask;

  public RepositoryContext(InternalRepository repository, Consumer<RepositoryContext> deactivationCallback, long userIDRetentionTimeout)
  {
    this.repository = repository;
    this.deactivationCallback = deactivationCallback;

    if (userIDRetentionTimeout < -1)
    {
      throw new IllegalArgumentException("userIDRetentionTimeout must be -1, zero, or positive"); //$NON-NLS-1$
    }

    this.userIDRetentionTimeout = userIDRetentionTimeout;

    if (!LifecycleUtil.isActive(repository))
    {
      throw new IllegalStateException("A REST repository context requires an active repository"); //$NON-NLS-1$
    }

    InternalSession openedSession = InternalSession.withThreadLocalUserIDHolder(() -> repository.getSessionManager().openSession(null));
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

    if (userIDRetentionTimeout > 0)
    {
      try
      {
        userIDCleanupTask = Monitor.scheduleAtFixedRate(this::expireRetainedUserIDs, userIDRetentionTimeout, userIDRetentionTimeout);
      }
      catch (RuntimeException | Error ex)
      {
        close();
        throw ex;
      }
    }

    if (!LifecycleUtil.isActive(repository))
    {
      close();
      throw new IllegalStateException("The repository deactivated while its REST context was being created"); //$NON-NLS-1$
    }
  }

  public InternalRepository getRepository()
  {
    return repository;
  }

  public InternalSession getSession()
  {
    return session;
  }

  public PooledViews getPooledViews()
  {
    return pooledViews;
  }

  private UserIDLease retainUserID(String userID, IPermissionManager permissionManager)
  {
    if (userID == null || permissionManager == null)
    {
      return new UserIDLease(this, null, null);
    }

    synchronized (this)
    {
      if (closing || disposed)
      {
        throw new IllegalStateException("The REST repository context is not available"); //$NON-NLS-1$
      }

      Map<String, UserIDEntry> users = retainedUserIDs.computeIfAbsent(permissionManager, key -> new HashMap<>());

      UserIDEntry entry = users.get(userID);
      if (entry == null)
      {
        try
        {
          permissionManager.retainUserID(userID);
        }
        catch (RuntimeException | Error ex)
        {
          removeEmptyUserMap(permissionManager, users);
          throw ex;
        }

        entry = new UserIDEntry();
        users.put(userID, entry);
      }

      ++entry.activeRequests;
      return new UserIDLease(this, permissionManager, userID);
    }
  }

  private void releaseUserID(IPermissionManager permissionManager, String userID)
  {
    if (permissionManager == null)
    {
      return;
    }

    boolean release = false;

    synchronized (this)
    {
      Map<String, UserIDEntry> users = retainedUserIDs.get(permissionManager);
      UserIDEntry entry = users == null ? null : users.get(userID);
      if (entry == null || entry.activeRequests == 0)
      {
        throw new IllegalStateException("A REST user identity lease was released more than once"); //$NON-NLS-1$
      }

      --entry.activeRequests;
      if (entry.activeRequests == 0)
      {
        entry.inactiveSince = System.nanoTime();
        if (userIDRetentionTimeout == 0)
        {
          users.remove(userID);
          removeEmptyUserMap(permissionManager, users);
          release = true;
        }
      }
    }

    if (release)
    {
      releaseUserIDSafely(permissionManager, userID);
    }
  }

  private void expireRetainedUserIDs()
  {
    long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(userIDRetentionTimeout);
    long now = System.nanoTime();
    List<UserIDRelease> expired = new ArrayList<>();

    synchronized (this)
    {
      if (closing || disposed)
      {
        return;
      }

      for (Map.Entry<IPermissionManager, Map<String, UserIDEntry>> managerEntry : retainedUserIDs.entrySet())
      {
        Map<String, UserIDEntry> users = managerEntry.getValue();

        for (Map.Entry<String, UserIDEntry> userEntry : new ArrayList<>(users.entrySet()))
        {
          UserIDEntry entry = userEntry.getValue();
          if (entry.activeRequests == 0 && now - entry.inactiveSince >= timeoutNanos)
          {
            users.remove(userEntry.getKey());
            expired.add(new UserIDRelease(managerEntry.getKey(), userEntry.getKey()));
          }
        }
      }

      retainedUserIDs.values().removeIf(Map::isEmpty);
    }

    for (UserIDRelease release : expired)
    {
      releaseUserIDSafely(release.permissionManager, release.userID);
    }
  }

  private void removeEmptyUserMap(IPermissionManager permissionManager, Map<String, UserIDEntry> users)
  {
    if (users.isEmpty())
    {
      retainedUserIDs.remove(permissionManager);
    }
  }

  private static void releaseUserIDSafely(IPermissionManager permissionManager, String userID)
  {
    try
    {
      permissionManager.releaseUserID(userID);
    }
    catch (RuntimeException ex)
    {
      OM.LOG.error("Failed to release a retained REST user identity", ex); //$NON-NLS-1$
    }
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
    TimerTask cleanupTask;

    synchronized (this)
    {
      if (closing)
      {
        return;
      }

      closing = true;
      disposeNow = activeRequests == 0;
      cleanupTask = userIDCleanupTask;
      userIDCleanupTask = null;
    }

    if (cleanupTask != null)
    {
      cleanupTask.cancel();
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

    try
    {
      pooledViews.close();
    }
    finally
    {
      try
      {
        releaseAllUserIDs();
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          OM.LOG.error("Failed to deactivate a REST repository session", failure); //$NON-NLS-1$
        }
      }
    }
  }

  private void releaseAllUserIDs()
  {
    List<UserIDRelease> releases = new ArrayList<>();

    synchronized (this)
    {
      for (Map.Entry<IPermissionManager, Map<String, UserIDEntry>> managerEntry : retainedUserIDs.entrySet())
      {
        for (String userID : managerEntry.getValue().keySet())
        {
          releases.add(new UserIDRelease(managerEntry.getKey(), userID));
        }
      }

      retainedUserIDs.clear();
    }

    for (UserIDRelease release : releases)
    {
      releaseUserIDSafely(release.permissionManager, release.userID);
    }
  }

  /**
   * Prevents this context from disposing its session while one request is using it. Repository shutdown can still
   * deactivate the session manager and invalidate the leased session.
   *
   * @author Eike Stepper
   */
  public static final class Lease implements AutoCloseable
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

    public UserIDLease retainUserID(String userID, IPermissionManager permissionManager)
    {
      return context.retainUserID(userID, permissionManager);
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

  /**
   * Represents an active request's use of one retained security identity.
   *
   * @author Eike Stepper
   */
  public static final class UserIDLease implements AutoCloseable
  {
    private final RepositoryContext context;

    private final IPermissionManager permissionManager;

    private final String userID;

    private boolean closed;

    public UserIDLease(RepositoryContext context, IPermissionManager permissionManager, String userID)
    {
      this.context = context;
      this.permissionManager = permissionManager;
      this.userID = userID;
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

      context.releaseUserID(permissionManager, userID);
    }
  }

  /**
   * Tracks concurrent requests and the beginning of an identity's inactive period.
   *
   * @author Eike Stepper
   */
  private static final class UserIDEntry
  {
    public int activeRequests;

    public long inactiveSince;

    public UserIDEntry()
    {
    }
  }

  /**
   * Identifies a permission-manager callback to perform after leaving the repository-context lock.
   *
   * @author Eike Stepper
   */
  private static final class UserIDRelease
  {
    public final IPermissionManager permissionManager;

    public final String userID;

    public UserIDRelease(IPermissionManager permissionManager, String userID)
    {
      this.permissionManager = permissionManager;
      this.userID = userID;
    }
  }
}
