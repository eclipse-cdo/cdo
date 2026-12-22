/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Caspar De Groot - initial API and implementation
 */
package org.eclipse.emf.cdo.tests.general;

import org.eclipse.emf.cdo.CDOLock;
import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo.Operation;
import org.eclipse.emf.cdo.common.lock.CDOLockDelta;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.lock.CDOLockUtil;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol.CommitNotificationInfo;
import org.eclipse.emf.cdo.common.revision.CDOIDAndBranch;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config.LookupMode;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.CDORevisionsLoadedEvent;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.common.util.CDOException;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.internal.common.commit.CDOCommitDataImpl;
import org.eclipse.emf.cdo.internal.common.revision.CDORevisionImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDORevisionDeltaImpl;
import org.eclipse.emf.cdo.internal.net4j.protocol.LockStateRequest;
import org.eclipse.emf.cdo.internal.net4j.protocol.LockStateSnapshotRequest;
import org.eclipse.emf.cdo.internal.server.Session;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.session.CDOSessionLocksChangedEvent;
import org.eclipse.emf.cdo.spi.common.lock.InternalCDOLockState;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionCache;
import org.eclipse.emf.cdo.spi.server.InternalLockManager;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.cdo.tests.AbstractLockingTest;
import org.eclipse.emf.cdo.tests.config.IModelConfig;
import org.eclipse.emf.cdo.tests.config.IRepositoryConfig;
import org.eclipse.emf.cdo.tests.config.ISessionConfig;
import org.eclipse.emf.cdo.tests.model1.Category;
import org.eclipse.emf.cdo.tests.model1.Company;
import org.eclipse.emf.cdo.tests.model1.Product1;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.ConcurrentAccessException;
import org.eclipse.emf.cdo.view.CDOLockStatePrefetcher;
import org.eclipse.emf.cdo.view.CDOView;
import org.eclipse.emf.cdo.view.CDOViewLocksChangedEvent;

import org.eclipse.emf.internal.cdo.object.CDOObjectMerger;
import org.eclipse.emf.internal.cdo.session.CDOSessionImpl;
import org.eclipse.emf.internal.cdo.session.DelegatingSessionProtocol;
import org.eclipse.emf.internal.cdo.transaction.CDOTransactionImpl;
import org.eclipse.emf.internal.cdo.view.AbstractCDOView;
import org.eclipse.emf.internal.cdo.view.CDOViewImpl;

import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.signal.SignalCounter;
import org.eclipse.net4j.util.concurrent.Access;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;
import org.eclipse.net4j.util.tests.TestListener2;

import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.spi.cdo.CDOLockStateCache;
import org.eclipse.emf.spi.cdo.CDOPermissionUpdater;
import org.eclipse.emf.spi.cdo.CDOPermissionUpdater3;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.ChangeLockAreaResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.CommitTransactionResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.LockObjectsResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.LockStateQueryResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.LockStateSnapshotResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.UnlockObjectsResult;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOSessionInvalidationEvent;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;
import org.eclipse.emf.spi.cdo.InternalCDOView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * @author Caspar De Groot
 */
public class LockingNotificationsTest extends AbstractLockingTest
{
  private static final AtomicLong TEST_LONG_ID = new AtomicLong(Long.MAX_VALUE);

  private volatile CountDownLatch lockNotificationSubmitted;

  private volatile CountDownLatch lockNotificationBlocked;

  private volatile CountDownLatch lockNotificationRelease;

  @Override
  protected void beforeLockNotificationSubmitted(long lockModCount)
  {
    CountDownLatch blocked = lockNotificationBlocked;
    CountDownLatch release = lockNotificationRelease;

    if (lockModCount > 0L && blocked != null && release != null)
    {
      blocked.countDown();

      try
      {
        if (!release.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS))
        {
          throw new IllegalStateException("Lock notification was not released"); //$NON-NLS-1$
        }
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    }
  }

  @Override
  protected void afterLockNotificationSubmitted(long lockModCount)
  {
    CountDownLatch latch = lockNotificationSubmitted;
    if (lockModCount > 0L && latch != null)
    {
      latch.countDown();
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_CHUNKING)
  @Skips(IModelConfig.CAPABILITY_LEGACY)
  @SuppressWarnings("deprecation") // Testing legacy CollectionLoadingPolicy.
  public void testRecursiveRemoteLockPreservesPartialUnrelatedList() throws Exception
  {
    CDOSession session1 = openSession();
    session1.options().setCollectionLoadingPolicy(CDOUtil.createCollectionLoadingPolicy(1, 1));
    CDOTransaction transaction1 = session1.openTransaction();
    transaction1.options().setLockNotificationEnabled(true);

    CDOResource resource1 = transaction1.createResource(getResourcePath("r1"));
    Category category1 = getModel1Factory().createCategory();
    resource1.getContents().add(category1);
    for (int i = 0; i < 8; i++)
    {
      Product1 product = getModel1Factory().createProduct1();
      product.setName("product" + i);
      resource1.getContents().add(product);
      category1.getTopProducts().add(product);
    }
    transaction1.commit();

    session1.close();
    session1 = openSession();
    session1.options().setCollectionLoadingPolicy(CDOUtil.createCollectionLoadingPolicy(1, 1));
    transaction1 = session1.openTransaction();
    transaction1.options().setLockNotificationEnabled(true);
    category1 = (Category)transaction1.getResource(getResourcePath("r1")).getContents().get(0);

    CDOObject cdoCategory1 = CDOUtil.getCDOObject(category1);
    category1.getTopProducts().get(0);
    InternalCDORevision revision = (InternalCDORevision)cdoCategory1.cdoRevision();
    CDOList topProducts = revision.getListOrNull(getModel1Package().getCategory_TopProducts());
    assertFalse(topProducts.isFullyLoaded());

    TestListener2 listener = new TestListener2(CDOViewLocksChangedEvent.class);
    transaction1.addListener(listener);

    CDOSession session2 = openSession();
    CDOView view2 = openViewWithLockNotifications(session2, transaction1.getBranch());
    CDOObject cdoCategory2 = CDOUtil.getCDOObject(view2.getObject(cdoCategory1.cdoID()));
    view2.lockObjects(Collections.singleton(cdoCategory2), LockType.WRITE, DEFAULT_TIMEOUT, true);

    listener.waitFor(1);
    assertEquals(true, cdoCategory1.cdoWriteLock().isLockedByOthers());
    assertFalse(topProducts.isFullyLoaded());

    view2.unlockObjects(Collections.singleton(cdoCategory2), LockType.WRITE, true);
    listener.waitFor(2);
    assertFalse(topProducts.isFullyLoaded());

    session2.close();
    session1.close();
  }

  public void testSameBranchDifferentSession_WithoutAutoRelease() throws Exception
  {
    sameBranchDifferentSession(false);
  }

  public void testSameBranchDifferentSession_WithAutoRelease() throws Exception
  {
    sameBranchDifferentSession(true);
  }

  public void testSameBranchSameSession_WithoutAutoRelease() throws Exception
  {
    sameBranchSameSession(false);
  }

  public void testSameBranchSameSession_WithAutoRelease() throws Exception
  {
    sameBranchSameSession(true);
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testDifferentBranchDifferentSession() throws Exception
  {
    differentBranchDifferentSession(false);
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testDifferentBranchDifferentSession_WithAutoRelease() throws Exception
  {
    differentBranchDifferentSession(true);
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testDifferentBranchSameSession() throws Exception
  {
    differentBranchSameSession(false);
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testDifferentBranchSameSession_WithAutoRelease() throws Exception
  {
    differentBranchSameSession(true);
  }

  public void testEnableDisableNotifications() throws Exception
  {
    CDOSession session1 = openSession();
    CDOSession session2 = openSession();
    CDOView controlView = session2.openView();
    withoutAutoRelease(session1, controlView, false);

    controlView.options().setLockNotificationEnabled(true);
    withoutAutoRelease(session1, controlView, true);

    controlView.options().setLockNotificationEnabled(false);
    withoutAutoRelease(session1, controlView, false);

    session1.close();
    session2.close();
  }

  public void testEnableDisableNotificationsSameSession() throws Exception
  {
    CDOSession session1 = openSession();
    CDOView controlView = session1.openView();
    withoutAutoRelease(session1, controlView, false);

    controlView.options().setLockNotificationEnabled(true);
    withoutAutoRelease(session1, controlView, true);

    controlView.options().setLockNotificationEnabled(false);
    withoutAutoRelease(session1, controlView, false);

    session1.close();
  }

  public void testLockUnlockAndDurableAreaResponsesCarryTheirExactCounts() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("lockModCount"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();

    CDOObject cdoCompany = CDOUtil.getCDOObject(company);
    CDORevisionKey revisionKey = cdoCompany.cdoRevision();
    CDOSessionProtocol protocol = ((InternalCDOSession)session).getSessionProtocol();
    int viewID = ((CDOViewImpl)transaction).getViewID();

    LockObjectsResult lockResult = protocol.lockObjects2(Collections.singletonList(revisionKey), viewID, transaction.getBranch(), LockType.WRITE, false,
        DEFAULT_TIMEOUT);
    assertTrue(lockResult.isSuccessful());
    assertTrue(lockResult.getLockModCount() > 0L);

    LockObjectsResult repeatedLockResult = protocol.lockObjects2(Collections.singletonList(revisionKey), viewID, transaction.getBranch(), LockType.WRITE, false,
        DEFAULT_TIMEOUT);
    assertTrue(repeatedLockResult.isSuccessful());
    assertEquals(0L, repeatedLockResult.getLockModCount());

    UnlockObjectsResult partialUnlockResult = protocol.unlockObjects2(transaction, Collections.singletonList(cdoCompany.cdoID()), LockType.WRITE, false);
    assertEquals(0L, partialUnlockResult.getLockModCount());

    UnlockObjectsResult unlockResult = protocol.unlockObjects2(transaction, Collections.singletonList(cdoCompany.cdoID()), LockType.WRITE, false);
    assertEquals(lockResult.getLockModCount() + 1L, unlockResult.getLockModCount());

    LockObjectsResult durableLockResult = protocol.lockObjects2(Collections.singletonList(revisionKey), viewID, transaction.getBranch(), LockType.WRITE, false,
        DEFAULT_TIMEOUT);
    assertTrue(durableLockResult.getLockModCount() > unlockResult.getLockModCount());

    ChangeLockAreaResult enableResult = protocol.changeLockArea2(transaction, true);
    assertNotNull(enableResult.getDurableLockingID());
    assertEquals(durableLockResult.getLockModCount() + 1L, enableResult.getLockModCount());

    ChangeLockAreaResult disableResult = protocol.changeLockArea2(transaction, false);
    assertNull(disableResult.getDurableLockingID());
    assertEquals(enableResult.getLockModCount() + 1L, disableResult.getLockModCount());

    transaction.close();
    session.close();
  }

  public void testOwnerRemapAndUnlockCarriersCanArriveInReverseOrder() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("lockSequence"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();

    CDOObject cdoCompany = CDOUtil.getCDOObject(company);
    CDOBranch branch = transaction.getBranch();
    CDOLockOwner oldOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 1, "durable");
    CDOLockOwner newOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 1, null);
    CDOLockState initialState = CDOLockUtil.createLockState(cdoCompany.cdoID());
    ((InternalCDOLockState)initialState).addOwner(oldOwner, LockType.WRITE);

    CDOLockStateCache cache = ((InternalCDOSession)session).getLockStateCache();
    cache.addLockStates(branch, Collections.singletonList(initialState), null);

    CDOLockDelta unlock = CDOLockUtil.createLockDelta(cdoCompany.cdoID(), LockType.WRITE, newOwner, null);
    CDOLockChangeInfo unlockInfo = CDOLockUtil.createLockChangeInfo(branch.getHead(), newOwner, Collections.singletonList(unlock), Collections.emptyList());

    submitLockNotification((InternalCDOSession)session, 2L, unlockInfo);
    assertEquals(oldOwner, cache.getLockState(branch, cdoCompany.cdoID()).getWriteLockOwner());

    CDOSessionImpl internalSession = (CDOSessionImpl)session;
    internalSession.handleLockOwnerRemappedNotification(1L, branch, oldOwner, newOwner);
    internalSession.awaitLockChange(2L);

    assertEquals(2L, getCurrentLockModCount((InternalCDOSession)session));
    CDOLockState finalState = cache.getLockState(branch, cdoCompany.cdoID());
    assertTrue(finalState == null || finalState.getWriteLockOwner() == null);

    transaction.close();
    session.close();
  }

  public void testSnapshotReplacesStaleCacheAndResumesBufferedCarriers() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("lockSnapshot"));
    Company staleCompany = getModel1Factory().createCompany();
    Company lockedCompany = getModel1Factory().createCompany();
    resource.getContents().add(staleCompany);
    resource.getContents().add(lockedCompany);
    transaction.commit();

    Company newCompany = getModel1Factory().createCompany();
    resource.getContents().add(newCompany);
    CDOObject newObject = CDOUtil.getCDOObject(newCompany);
    newObject.cdoWriteLock().lock();

    CDOObject staleObject = CDOUtil.getCDOObject(staleCompany);
    CDOObject lockedObject = CDOUtil.getCDOObject(lockedCompany);
    CDOBranch branch = transaction.getBranch();
    CDOLockOwner staleOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 1, "stale");
    CDOLockOwner wrongOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 2, "wrong");
    CDOLockOwner durableOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 3, "durable");
    CDOLockOwner normalOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 3, null);
    CDOLockState staleState = CDOLockUtil.createLockState(staleObject.cdoID());
    ((InternalCDOLockState)staleState).addOwner(staleOwner, LockType.WRITE);
    CDOLockState wrongState = CDOLockUtil.createLockState(lockedObject.cdoID());
    ((InternalCDOLockState)wrongState).addOwner(wrongOwner, LockType.WRITE);
    CDOLockState authoritativeState = CDOLockUtil.createLockState(lockedObject.cdoID());
    ((InternalCDOLockState)authoritativeState).addOwner(durableOwner, LockType.WRITE);

    CDOLockStateCache cache = ((InternalCDOSession)session).getLockStateCache();
    cache.addLockStates(branch, Arrays.asList(staleState, wrongState), null);
    AtomicInteger lockEvents = new AtomicInteger();
    session.addListener(new IListener()
    {
      @Override
      public void notifyEvent(IEvent event)
      {
        if (event instanceof CDOSessionLocksChangedEvent)
        {
          lockEvents.incrementAndGet();
        }
      }
    });

    CDOSessionImpl implementation = (CDOSessionImpl)session;
    implementation.suspendLockChanges(0L);
    implementation.handleLockOwnerRemappedNotification(5L, branch, wrongOwner, staleOwner);

    CDOLockDelta unlock = CDOLockUtil.createLockDelta(lockedObject.cdoID(), LockType.WRITE, normalOwner, null);
    CDOLockChangeInfo unlockInfo = CDOLockUtil.createLockChangeInfo(branch.getHead(), normalOwner, Collections.singletonList(unlock), Collections.emptyList());
    submitLockNotification((InternalCDOSession)session, 7L, unlockInfo);
    implementation.handleLockOwnerRemappedNotification(6L, branch, durableOwner, normalOwner);

    assertEquals(staleOwner, cache.getLockState(branch, staleObject.cdoID()).getWriteLockOwner());
    assertEquals(wrongOwner, cache.getLockState(branch, lockedObject.cdoID()).getWriteLockOwner());
    assertEquals(0L, getCurrentLockModCount((InternalCDOSession)session));

    implementation.installLockStateSnapshot(new LockStateSnapshotResult(5L, Collections.singletonList(authoritativeState)));
    implementation.awaitLockChange(7L);

    assertEquals(7L, getCurrentLockModCount((InternalCDOSession)session));
    assertTrue(newObject.cdoWriteLock().isLocked());
    CDOLockState finalStaleState = cache.getLockState(branch, staleObject.cdoID());
    assertTrue(finalStaleState == null || finalStaleState.getWriteLockOwner() == null);
    CDOLockState finalLockedState = cache.getLockState(branch, lockedObject.cdoID());
    assertTrue(finalLockedState == null || finalLockedState.getWriteLockOwner() == null);
    assertEquals(1, lockEvents.get());

    newObject.cdoWriteLock().unlock();

    transaction.close();
    session.close();
  }

  public void testServerSnapshotReturnsMatchingSessionBaseline()
  {
    CDOSession session = openSession();
    LockStateSnapshotResult snapshot = ((InternalCDOSession)session).getSessionProtocol().getLockStateSnapshot();

    assertEquals(0L, snapshot.getLockModCount());
    assertNotNull(snapshot.getLockStates());

    session.close();
  }

  public void testLockChangeProgressTimeoutRejectsValuesBelowDisabledSentinel()
  {
    CDOSession session = openSession();
    long original = session.options().getLockChangeProgressTimeout();

    try
    {
      try
      {
        session.options().setLockChangeProgressTimeout(-2L);
        fail("A lock-change progress timeout below -1 must be rejected"); //$NON-NLS-1$
      }
      catch (IllegalArgumentException ex)
      {
        assertTrue(String.valueOf(ex.getMessage()).contains("non-negative or -1")); //$NON-NLS-1$
      }

      assertEquals(original, session.options().getLockChangeProgressTimeout());
    }
    finally
    {
      session.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndLockRecoveryAfterSuccessfulServerLock() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryLock"));
    Company predecessorCompany = getModel1Factory().createCompany();
    Company affectedCompany = getModel1Factory().createCompany();
    Company subsequentCompany = getModel1Factory().createCompany();
    setupResource.getContents().addAll(Arrays.asList(predecessorCompany, affectedCompany, subsequentCompany));
    setupTransaction.commit();
    CDOBranch branch = setupTransaction.getBranch();
    CDOID predecessorID = CDOUtil.getCDOObject(predecessorCompany).cdoID();
    CDOID affectedID = CDOUtil.getCDOObject(affectedCompany).cdoID();
    CDOID subsequentID = CDOUtil.getCDOObject(subsequentCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOObject observerAffected = observerTransaction.getObject(affectedID);

    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerPredecessor = lockerTransaction.getObject(predecessorID);
    CDOObject lockerAffected = lockerTransaction.getObject(affectedID);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol protocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), notificationRelease);
    protocol.snapshotResponseRelease = new CountDownLatch(1);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    AtomicInteger historicalEvents = new AtomicInteger();
    AtomicInteger supersededLocalEvents = new AtomicInteger();

    observerTransaction.addListener(event -> {
      if (event instanceof CDOViewLocksChangedEvent)
      {
        for (CDOLockDelta delta : ((CDOViewLocksChangedEvent)event).getLockDeltas())
        {
          if (isLockDeltaFor(delta, predecessorID))
          {
            historicalEvents.incrementAndGet();
          }

          if (isLockDeltaFor(delta, affectedID))
          {
            supersededLocalEvents.incrementAndGet();
          }
        }
      }
    });

    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerPredecessor), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The real predecessor lock did not reach the notification gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      Throwable failure = null;

      try
      {
        observerTransaction.lockObjects(Collections.singleton(observerAffected), LockType.WRITE, DEFAULT_TIMEOUT, false);
      }
      catch (Throwable ex)
      {
        failure = ex;
      }

      assertNotNull("The affected caller must observe the sequencing failure", failure); //$NON-NLS-1$
      assertTrue("The sequencing failure must be a CDO failure", failure instanceof CDOException); //$NON-NLS-1$
      assertEquals(1, protocol.lockCalls.get());

      CDOLockState serverAffectedState = getServerLockState(locker, branch, affectedID);
      assertNotNull(serverAffectedState);
      assertNotNull(serverAffectedState.getWriteLockOwner());

      assertTrue("Recovery did not request the authoritative snapshot", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertTrue(protocol.snapshotCalls.get() >= 1);

      awaitSuccessfulRecovery(observerTransaction, protocol, subsequentID);
      assertEquals(serverAffectedState.getWriteLockOwner(), getCachedLockState(internalObserver.getLockStateCache(), branch, affectedID).getWriteLockOwner());
      assertEquals(0, historicalEvents.get());
      assertEquals(0, supersededLocalEvents.get());
      assertEquals(1, protocol.lockCalls.get());
      assertTrue(protocol.queryCalls.get() >= 1);
      assertTrue(LifecycleUtil.isActive(observer));

      CDOObject observerSubsequent = observerTransaction.getObject(subsequentID);
      observerTransaction.lockObjects(Collections.singleton(observerSubsequent), LockType.WRITE, DEFAULT_TIMEOUT, false);
      observerTransaction.unlockObjects(Collections.singleton(observerSubsequent), LockType.WRITE, false);
      assertEquals(2, protocol.lockCalls.get());
      assertEquals(1, protocol.unlockCalls.get());
    }
    finally
    {
      notificationRelease.countDown();
      protocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.close();

      if (LifecycleUtil.isActive(locker) && lockerPredecessor.cdoWriteLock().isLocked())
      {
        lockerPredecessor.cdoWriteLock().unlock();
      }

      if (LifecycleUtil.isActive(locker) && lockerAffected.cdoWriteLock().isLocked())
      {
        lockerAffected.cdoWriteLock().unlock();
      }

      locker.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndUnlockRecoveryAfterSuccessfulServerUnlock() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryUnlock"));
    Company initiallyLockedCompany = getModel1Factory().createCompany();
    Company predecessorCompany = getModel1Factory().createCompany();
    Company subsequentCompany = getModel1Factory().createCompany();
    setupResource.getContents().addAll(Arrays.asList(initiallyLockedCompany, predecessorCompany, subsequentCompany));
    setupTransaction.commit();

    CDOBranch branch = setupTransaction.getBranch();
    CDOID initiallyLockedID = CDOUtil.getCDOObject(initiallyLockedCompany).cdoID();
    CDOID predecessorID = CDOUtil.getCDOObject(predecessorCompany).cdoID();
    CDOID subsequentID = CDOUtil.getCDOObject(subsequentCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOObject observerInitiallyLocked = observerTransaction.getObject(initiallyLockedID);

    CDOSession owner = openSession();
    CDOTransaction ownerTransaction = owner.openTransaction(branch);
    CDOObject ownerPredecessor = ownerTransaction.getObject(predecessorID);

    CDOSession remote = openSession();
    CDOTransaction remoteTransaction = remote.openTransaction(branch);
    CDOObject remotePredecessor = remoteTransaction.getObject(predecessorID);

    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    observerTransaction.lockObjects(Collections.singleton(observerInitiallyLocked), LockType.WRITE, DEFAULT_TIMEOUT, false);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol protocol = new RecoveryProtocol(originalProtocol, notificationRelease);
    protocol.snapshotResponseRelease = new CountDownLatch(1);
    AtomicInteger historicalEvents = new AtomicInteger();

    observerTransaction.addListener(event -> {
      if (event instanceof CDOViewLocksChangedEvent)
      {
        for (CDOLockDelta delta : ((CDOViewLocksChangedEvent)event).getLockDeltas())
        {
          if (isLockDeltaFor(delta, initiallyLockedID))
          {
            historicalEvents.incrementAndGet();
          }
        }
      }
    });

    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    try
    {
      ownerTransaction.lockObjects(Collections.singleton(ownerPredecessor), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The real predecessor lock did not reach the notification gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      Throwable failure = null;

      try
      {
        observerTransaction.unlockObjects(Collections.singleton(observerInitiallyLocked), LockType.WRITE, false);
      }
      catch (Throwable ex)
      {
        failure = ex;
      }

      assertNotNull("The affected caller must observe the sequencing failure", failure); //$NON-NLS-1$
      assertTrue(failure instanceof CDOException);
      assertEquals(1, protocol.unlockCalls.get());

      assertNull(getServerLockState(remote, branch, initiallyLockedID));
      assertNotNull(getServerLockState(remote, branch, predecessorID));
      assertTrue("Recovery did not request the authoritative snapshot", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      awaitSuccessfulRecovery(observerTransaction, protocol, subsequentID);
      assertNoLockOwners(getCachedLockState(internalObserver.getLockStateCache(), branch, initiallyLockedID));
      assertEquals(0, historicalEvents.get());
      assertTrue(LifecycleUtil.isActive(observer));

      observerTransaction.lockObjects(Collections.singleton(observerInitiallyLocked), LockType.WRITE, DEFAULT_TIMEOUT, false);
      observerTransaction.unlockObjects(Collections.singleton(observerInitiallyLocked), LockType.WRITE, false);
      assertEquals(1, protocol.lockCalls.get());
      assertEquals(2, protocol.unlockCalls.get());
    }
    finally
    {
      notificationRelease.countDown();
      protocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.close();

      if (LifecycleUtil.isActive(remote) && remotePredecessor.cdoWriteLock().isLocked())
      {
        remotePredecessor.cdoWriteLock().unlock();
      }

      if (LifecycleUtil.isActive(owner) && ownerPredecessor.cdoWriteLock().isLocked())
      {
        ownerPredecessor.cdoWriteLock().unlock();
      }

      owner.close();
      remote.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndSupersededRemoteLockNotification() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryRemote"));
    Company firstCompany = getModel1Factory().createCompany();
    Company thirdCompany = getModel1Factory().createCompany();
    Company probeCompany = getModel1Factory().createCompany();
    setupResource.getContents().addAll(Arrays.asList(firstCompany, thirdCompany, probeCompany));
    setupTransaction.commit();

    CDOBranch branch = setupTransaction.getBranch();
    CDOID firstID = CDOUtil.getCDOObject(firstCompany).cdoID();
    CDOID thirdID = CDOUtil.getCDOObject(thirdCompany).cdoID();
    CDOID probeID = CDOUtil.getCDOObject(probeCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);

    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerFirst = lockerTransaction.getObject(firstID);
    CDOObject lockerThird = lockerTransaction.getObject(thirdID);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol protocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), notificationRelease);
    protocol.snapshotResponseRelease = new CountDownLatch(1);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    AtomicInteger historicalEvents = new AtomicInteger();

    observerTransaction.addListener(event -> {
      if (event instanceof CDOViewLocksChangedEvent)
      {
        for (CDOLockDelta delta : ((CDOViewLocksChangedEvent)event).getLockDeltas())
        {
          if (isLockDeltaFor(delta, firstID))
          {
            historicalEvents.incrementAndGet();
          }
        }
      }
    });

    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerFirst), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The first remote notification did not reach its gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      lockerTransaction.unlockObjects(Collections.singleton(lockerFirst), LockType.WRITE, false);
      LockStateSnapshotResult serverSnapshot = ((InternalCDOSession)locker).getSessionProtocol().getLockStateSnapshot();
      LockStateSnapshotResult observerSnapshot = originalProtocol.getLockStateSnapshot();
      CDOLockState serverFirstState = getServerLockState(locker, branch, firstID);
      assertTrue("The real server unlock did not remove the authoritative lock", //$NON-NLS-1$
          serverFirstState == null || serverFirstState.getWriteLockOwner() == null);

      FutureTask<Void> waitTask = new FutureTask<>(() -> {
        internalObserver.awaitLockChange(observerSnapshot.getLockModCount());
        return null;
      });

      Thread waitThread = new Thread(waitTask, "superseded-lock-notification-waiter"); //$NON-NLS-1$
      waitThread.setDaemon(true);
      waitThread.start();

      Throwable failure = null;

      try
      {
        waitTask.get(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS);
        fail("The missing remote predecessor must fail the local wait"); //$NON-NLS-1$
      }
      catch (ExecutionException ex)
      {
        failure = ex.getCause();
      }
      finally
      {
        waitThread.join(DEFAULT_TIMEOUT);
      }

      assertFalse("The missing-predecessor waiter did not stop", waitThread.isAlive()); //$NON-NLS-1$
      assertNotNull(failure);
      assertTrue(failure instanceof CDOException);
      CDOLockState authoritativeFirstState = findLockState(serverSnapshot, firstID);
      assertTrue(authoritativeFirstState == null || authoritativeFirstState.getWriteLockOwner() == null);
      assertTrue("Recovery did not request the authoritative snapshot", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      lockerTransaction.lockObjects(Collections.singleton(lockerThird), LockType.WRITE, DEFAULT_TIMEOUT, false);
      LockStateSnapshotResult thirdSnapshot = originalProtocol.getLockStateSnapshot();
      assertTrue(thirdSnapshot.getLockModCount() > observerSnapshot.getLockModCount());
      awaitSuccessfulRecovery(observerTransaction, protocol, probeID);
      CDOLockState recoveredFirstState = getCachedLockState(internalObserver.getLockStateCache(), branch, firstID);
      assertTrue(recoveredFirstState == null || recoveredFirstState.getWriteLockOwner() == null);
      assertEquals(0, historicalEvents.get());
      assertEquals(lockerTransaction.getLockOwner(), getCachedLockState(internalObserver.getLockStateCache(), branch, thirdID).getWriteLockOwner());
    }
    finally
    {
      notificationRelease.countDown();
      protocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.close();

      if (LifecycleUtil.isActive(locker) && lockerFirst.cdoWriteLock().isLocked())
      {
        lockerFirst.cdoWriteLock().unlock();
      }

      if (LifecycleUtil.isActive(locker) && lockerThird.cdoWriteLock().isLocked())
      {
        lockerThird.cdoWriteLock().unlock();
      }

      locker.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndCommitRecoveryClosesTransactionAndPreservesCommit() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryCommit"));
    Company predecessorCompany = getModel1Factory().createCompany();
    setupResource.getContents().add(predecessorCompany);
    setupTransaction.commit();
    CDOBranch branch = setupTransaction.getBranch();
    CDOID predecessorID = CDOUtil.getCDOObject(predecessorCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    observerTransaction.options().setAutoReleaseLocksEnabled(false);
    CDOResource observerResource = observerTransaction.getResource(getResourcePath("recoveryCommit"));

    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerPredecessor = lockerTransaction.getObject(predecessorID);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol protocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), notificationRelease);
    protocol.snapshotResponseRelease = new CountDownLatch(1);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    AtomicReference<Company> committedCompany = new AtomicReference<>();
    AtomicReference<Throwable> commitFailure = new AtomicReference<>();
    CountDownLatch commitReturned = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    Thread commitThread = null;

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerPredecessor), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The real predecessor lock did not reach the notification gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      commitThread = new Thread(() -> {
        try
        {
          observerTransaction.commit(() -> {
            Company company = getModel1Factory().createCompany();
            company.setName("committed-after-sequencing-failure"); //$NON-NLS-1$
            observerResource.getContents().add(company);
            committedCompany.set(company);
            CDOUtil.getCDOObject(company).cdoWriteLock().lock();
          }, (Predicate<Long>)elapsed -> false, null);
        }
        catch (Throwable ex)
        {
          commitFailure.set(ex);
        }
        finally
        {
          commitReturned.countDown();
        }
      }, "end-to-end-commit-recovery"); //$NON-NLS-1$

      commitThread.start();

      assertTrue("The real server commit result was not received", //$NON-NLS-1$
          protocol.commitResultReceived.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertEquals(1, protocol.commitCalls.get());
      assertTrue(protocol.commitResult.get().getLockModCount() > 1L);
      assertTrue("The commit caller did not return after the local sequencing failure", //$NON-NLS-1$
          commitReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNotNull(commitFailure.get());
      assertTrue(commitFailure.get() instanceof CDOException);
      assertTrue(observerTransaction.isClosed());

      assertTrue("Recovery did not request the authoritative snapshot", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      CDOSession verifier = openSession();

      try
      {
        CDOTransaction verifierTransaction = verifier.openTransaction(branch);
        CDOResource verifierResource = verifierTransaction.getResource(getResourcePath("recoveryCommit"));
        assertTrue(verifierResource.getContents().stream()
            .anyMatch(object -> object instanceof Company && "committed-after-sequencing-failure".equals(((Company)object).getName()))); //$NON-NLS-1$
        verifierTransaction.close();
      }
      finally
      {
        verifier.close();
      }

      assertTrue("The recovered session was closed with its transaction", LifecycleUtil.isActive(observer)); //$NON-NLS-1$
      CDOTransaction subsequentTransaction = observer.openTransaction(branch);
      awaitSuccessfulRecovery(subsequentTransaction, protocol, predecessorID);
      CDOResource subsequentResource = subsequentTransaction.getResource(getResourcePath("recoveryCommit"));
      Company subsequentCompany = getModel1Factory().createCompany();
      subsequentCompany.setName("subsequent-transaction"); //$NON-NLS-1$
      subsequentResource.getContents().add(subsequentCompany);
      subsequentTransaction.commit();
      subsequentTransaction.close();

      CDOSession subsequentVerifier = openSession();

      try
      {
        CDOTransaction subsequentVerifierTransaction = subsequentVerifier.openTransaction(branch);
        CDOResource subsequentVerifierResource = subsequentVerifierTransaction.getResource(getResourcePath("recoveryCommit"));
        assertTrue(subsequentVerifierResource.getContents().stream()
            .anyMatch(object -> object instanceof Company && "subsequent-transaction".equals(((Company)object).getName()))); //$NON-NLS-1$
        subsequentVerifierTransaction.close();
      }
      finally
      {
        subsequentVerifier.close();
      }
    }
    finally
    {
      notificationRelease.countDown();
      protocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      internalObserver.setSessionProtocol(originalProtocol);

      if (commitThread != null)
      {
        commitThread.join(TimeUnit.SECONDS.toMillis(5));
      }

      if (LifecycleUtil.isActive(locker) && lockerPredecessor.cdoWriteLock().isLocked())
      {
        lockerPredecessor.cdoWriteLock().unlock();
      }

      locker.close();
      observer.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndRecoveryProcessesMandatoryInvalidation() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryInvalidation"));
    Company predecessorCompany = getModel1Factory().createCompany();
    Company company = getModel1Factory().createCompany();
    Company probeCompany = getModel1Factory().createCompany();
    company.setName("before-recovery"); //$NON-NLS-1$
    setupResource.getContents().addAll(Arrays.asList(predecessorCompany, company, probeCompany));
    setupTransaction.commit();

    CDOBranch branch = setupTransaction.getBranch();
    CDOID predecessorID = CDOUtil.getCDOObject(predecessorCompany).cdoID();
    CDOID companyID = CDOUtil.getCDOObject(company).cdoID();
    CDOID probeID = CDOUtil.getCDOObject(probeCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    Company observerCompany = (Company)CDOUtil.getEObject(observerTransaction.getObject(companyID));
    assertEquals("before-recovery", observerCompany.getName()); //$NON-NLS-1$

    CDOSession predecessorSession = openSession();
    CDOTransaction predecessorTransaction = predecessorSession.openTransaction(branch);
    CDOObject predecessorObject = predecessorTransaction.getObject(predecessorID);

    CDOSession remote = openSession();
    CDOTransaction remoteTransaction = remote.openTransaction(branch);
    remoteTransaction.options().setAutoReleaseLocksEnabled(false);
    AtomicReference<Company> remoteCompany = new AtomicReference<>();
    CDOResource remoteResource = remoteTransaction.getResource(getResourcePath("recoveryInvalidation"));

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol observerProtocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), notificationRelease);
    observerProtocol.snapshotResponseRelease = new CountDownLatch(1);
    RecoveryProtocol remoteProtocol = new RecoveryProtocol(((InternalCDOSession)remote).getSessionProtocol(), null);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    InternalCDOSession internalRemote = (InternalCDOSession)remote;
    CDOSessionProtocol originalObserverProtocol = internalObserver.getSessionProtocol();
    CDOSessionProtocol originalRemoteProtocol = internalRemote.getSessionProtocol();
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(observerProtocol);
    internalRemote.setSessionProtocol(remoteProtocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    Thread commitThread = null;
    AtomicReference<Throwable> remoteCommitFailure = new AtomicReference<>();

    try
    {
      predecessorTransaction.lockObjects(Collections.singleton(predecessorObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The predecessor lock did not reach its notification gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      commitThread = new Thread(() -> {
        try
        {
          remoteTransaction.commit(() -> {
            Company changedCompany = (Company)CDOUtil.getEObject(remoteTransaction.getObject(companyID));
            changedCompany.setName("after-recovery"); //$NON-NLS-1$
            Company lockCarrier = getModel1Factory().createCompany();
            remoteResource.getContents().add(lockCarrier);
            remoteCompany.set(lockCarrier);
            CDOUtil.getCDOObject(lockCarrier).cdoWriteLock().lock();
          }, (Predicate<Long>)elapsed -> false, null);
        }
        catch (Throwable ex)
        {
          remoteCommitFailure.set(ex);
        }
      }, "end-to-end-invalidation-recovery"); //$NON-NLS-1$

      commitThread.start();
      assertTrue("The remote commit did not reach the server", //$NON-NLS-1$
          remoteProtocol.commitResultReceived.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertTrue(remoteProtocol.commitResult.get().getLockModCount() > 0L);
      commitThread.join(TimeUnit.SECONDS.toMillis(5));
      assertFalse("The remote commit did not finish", commitThread.isAlive()); //$NON-NLS-1$
      assertNull(remoteCommitFailure.get());
      long observerLockModCount = originalObserverProtocol.getLockStateSnapshot().getLockModCount();

      Throwable failure = null;

      try
      {
        internalObserver.awaitLockChange(observerLockModCount);
      }
      catch (Throwable ex)
      {
        failure = ex;
      }

      assertNotNull("The invalidation wait must expose the missing predecessor", failure); //$NON-NLS-1$
      assertTrue(failure instanceof CDOException);
      assertTrue("Recovery did not request the authoritative snapshot", //$NON-NLS-1$
          observerProtocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      LockStateSnapshotResult observerSnapshot = originalObserverProtocol.getLockStateSnapshot();
      assertTrue(observerSnapshot.getLockModCount() > 0L);
      awaitSuccessfulRecovery(observerTransaction, observerProtocol, probeID);
      assertTrue(observerTransaction.waitForUpdate(remoteProtocol.commitResult.get().getTimeStamp(), DEFAULT_TIMEOUT));
      assertEquals("after-recovery", observerCompany.getName()); //$NON-NLS-1$
    }
    finally
    {
      notificationRelease.countDown();
      observerProtocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.close();
      internalRemote.setSessionProtocol(originalRemoteProtocol);

      if (commitThread != null)
      {
        commitThread.join(TimeUnit.SECONDS.toMillis(5));
      }

      if (LifecycleUtil.isActive(predecessorSession) && predecessorObject.cdoWriteLock().isLocked())
      {
        predecessorObject.cdoWriteLock().unlock();
      }

      if (LifecycleUtil.isActive(remote) && remoteCompany.get() != null && CDOUtil.getCDOObject(remoteCompany.get()).cdoWriteLock().isLocked())
      {
        CDOUtil.getCDOObject(remoteCompany.get()).cdoWriteLock().unlock();
      }

      remote.close();
      predecessorSession.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testTransactionDeferredCompletionRetainsEarlierSupersededFailure() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("deferredCompletion"));
    Company company = getModel1Factory().createCompany();
    setupResource.getContents().add(company);
    setupTransaction.commit();
    CDOBranch branch = setupTransaction.getBranch();
    CDOID companyID = CDOUtil.getCDOObject(company).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalObserverProtocol = internalObserver.getSessionProtocol();

    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerCompany = lockerTransaction.getObject(companyID);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerCompany), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The first lock notification did not reach its gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      long firstLockModCount = originalObserverProtocol.getLockStateSnapshot().getLockModCount();

      lockerTransaction.unlockObjects(Collections.singleton(lockerCompany), LockType.WRITE, false);
      long secondLockModCount = originalObserverProtocol.getLockStateSnapshot().getLockModCount();

      lockerTransaction.lockObjects(Collections.singleton(lockerCompany), LockType.WRITE, DEFAULT_TIMEOUT, false);
      long thirdLockModCount = originalObserverProtocol.getLockStateSnapshot().getLockModCount();
      assertTrue(firstLockModCount > 0L);
      assertEquals(firstLockModCount + 1L, secondLockModCount);
      assertEquals(secondLockModCount + 1L, thirdLockModCount);

      LockStateSnapshotResult authoritativeSnapshot = originalObserverProtocol.getLockStateSnapshot();
      assertTrue(authoritativeSnapshot.getLockModCount() >= thirdLockModCount);

      AtomicReference<Throwable> failure = new AtomicReference<>();

      try
      {
        CDOTransactionImpl transaction = (CDOTransactionImpl)observerTransaction;

        observerTransaction.commit(() -> {
          assertTrue(transaction.deferLockChangeWait(secondLockModCount, () -> {
          }, null));

          assertTrue(transaction.deferLockChangeWait(thirdLockModCount, () -> {
          }, () -> {
          }));

          ((CDOSessionImpl)internalObserver).installLockStateSnapshot(authoritativeSnapshot);
        }, (Predicate<Long>)elapsed -> false, null);
      }
      catch (Throwable ex)
      {
        failure.set(ex);
      }

      assertNotNull("The earlier superseded deferred completion failure was lost", failure.get()); //$NON-NLS-1$
      assertTrue(failure.get() instanceof CDOException);
      assertTrue("Unexpected deferred failure: " + failure.get(), //$NON-NLS-1$
          String.valueOf(failure.get().getMessage()).contains("Lock change " + secondLockModCount)); //$NON-NLS-1$
      assertTrue("The recovered session became inactive", LifecycleUtil.isActive(observer)); //$NON-NLS-1$

      CDOLockState authoritativeState = getServerLockState(locker, branch, companyID);
      assertNotNull(authoritativeState);
      assertNotNull(authoritativeState.getWriteLockOwner());
    }
    finally
    {
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      internalObserver.setSessionProtocol(originalObserverProtocol);

      if (LifecycleUtil.isActive(locker) && lockerCompany.cdoWriteLock().isLocked())
      {
        lockerCompany.cdoWriteLock().unlock();
      }

      locker.close();
      observer.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndSupersededLockStateQueryRecoversAuthoritativeBaseline() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryQuery"));
    Company company = getModel1Factory().createCompany();
    Company probeCompany = getModel1Factory().createCompany();
    setupResource.getContents().addAll(Arrays.asList(company, probeCompany));
    setupTransaction.commit();
    CDOBranch branch = setupTransaction.getBranch();
    CDOID companyID = CDOUtil.getCDOObject(company).cdoID();
    CDOID probeID = CDOUtil.getCDOObject(probeCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOObject observedObject = observerTransaction.getObject(companyID);
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerObject = lockerTransaction.getObject(companyID);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    RecoveryProtocol protocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), notificationRelease);
    protocol.snapshotResponseRelease = new CountDownLatch(1);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    AtomicReference<Throwable> refreshFailure = new AtomicReference<>();
    CountDownLatch refreshReturned = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    Thread refreshThread = null;

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The lock notification did not reach its gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      refreshThread = new Thread(() -> {
        try
        {
          observerTransaction.refreshLockStates(lockState -> {
          });
        }
        catch (Throwable ex)
        {
          refreshFailure.set(ex);
        }
        finally
        {
          refreshReturned.countDown();
        }
      }, "end-to-end-lock-state-query-recovery"); //$NON-NLS-1$

      refreshThread.start();

      assertTrue("The lock-state query did not reach the server", //$NON-NLS-1$
          protocol.queryRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNotNull(protocol.queryResult.get());
      awaitPendingLockStateQuery((CDOSessionImpl)internalObserver, protocol.queryResult.get().getLockModCount());
      Throwable sequencingFailure = null;

      try
      {
        internalObserver.awaitLockChange(protocol.queryResult.get().getLockModCount());
      }
      catch (Throwable ex)
      {
        sequencingFailure = ex;
      }

      assertNotNull(sequencingFailure);
      assertTrue("The query did not finish after snapshot supersession", //$NON-NLS-1$
          refreshReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNotNull("The superseded query must retain its sequencing outcome", refreshFailure.get()); //$NON-NLS-1$
      assertTrue(refreshFailure.get() instanceof CDOException);
      assertTrue("The query path did not initiate recovery", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      awaitSuccessfulRecovery(observerTransaction, protocol, probeID);
      assertEquals(lockerTransaction.getLockOwner(), getCachedLockState(internalObserver.getLockStateCache(), branch, companyID).getWriteLockOwner());
      assertTrue(observedObject.cdoWriteLock().isLockedByOthers());
    }
    finally
    {
      notificationRelease.countDown();
      protocol.snapshotResponseRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.close();

      if (refreshThread != null)
      {
        refreshThread.join(TimeUnit.SECONDS.toMillis(5));
      }

      if (LifecycleUtil.isActive(locker) && lockerObject.cdoWriteLock().isLocked())
      {
        lockerObject.cdoWriteLock().unlock();
      }

      locker.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testEndToEndRecoveryFailureClosesSessionAndPreservesPrimaryFailure() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOTransaction setupTransaction = setupSession.openTransaction();
    CDOResource setupResource = setupTransaction.createResource(getResourcePath("recoveryFailure"));
    Company predecessorCompany = getModel1Factory().createCompany();
    Company affectedCompany = getModel1Factory().createCompany();
    setupResource.getContents().addAll(Arrays.asList(predecessorCompany, affectedCompany));
    setupTransaction.commit();
    CDOBranch branch = setupTransaction.getBranch();
    CDOID predecessorID = CDOUtil.getCDOObject(predecessorCompany).cdoID();
    CDOID affectedID = CDOUtil.getCDOObject(affectedCompany).cdoID();
    setupSession.close();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOObject observerAffected = observerTransaction.getObject(affectedID);
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerPredecessor = lockerTransaction.getObject(predecessorID);
    RecoveryProtocol protocol = new RecoveryProtocol(((InternalCDOSession)observer).getSessionProtocol(), null);
    protocol.snapshotFailure = new CDOException("controlled snapshot recovery failure"); //$NON-NLS-1$
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    protocol.releaseNotifications = notificationRelease;
    internalObserver.setSessionProtocol(protocol);
    internalObserver.options().setLockChangeProgressTimeout(100L);

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerPredecessor), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The predecessor lock did not reach its notification gate", //$NON-NLS-1$
          notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

      Throwable primaryFailure = null;

      try
      {
        observerTransaction.lockObjects(Collections.singleton(observerAffected), LockType.WRITE, DEFAULT_TIMEOUT, false);
      }
      catch (Throwable ex)
      {
        primaryFailure = ex;
      }

      assertNotNull(primaryFailure);
      assertTrue(primaryFailure instanceof CDOException);
      assertTrue("Recovery did not request a snapshot", //$NON-NLS-1$
          protocol.snapshotRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertTrue("The affected session remained active after recovery failure", //$NON-NLS-1$
          waitUntilInactive(observer, DEFAULT_TIMEOUT));
      assertTrue("The recovery failure was not retained", //$NON-NLS-1$
          Arrays.stream(primaryFailure.getSuppressed())
              .anyMatch(ex -> ex == protocol.snapshotFailure || String.valueOf(ex.getMessage()).contains("controlled snapshot recovery failure"))); //$NON-NLS-1$
      assertEquals(1, protocol.lockCalls.get());
      assertNotNull("The server lock result was not received before local recovery failed", protocol.lockResult.get()); //$NON-NLS-1$
      assertTrue(protocol.lockResult.get().getLockModCount() > 1L);
      assertFalse(LifecycleUtil.isActive(observer));
    }
    finally
    {
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      internalObserver.setSessionProtocol(originalProtocol);
      locker.close();
      observer.close();
    }
  }

  public void testLazyLockStateQueryDefersFutureBaselineCachePopulation() throws Exception
  {
    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction();
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOResource resource = observerTransaction.createResource(getResourcePath("futureLazyLockQuery"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    observerTransaction.commit();

    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction(observerTransaction.getBranch());
    CDOObject object = CDOUtil.getCDOObject(company);
    CDOLockStateCache cache = ((InternalCDOSession)observer).getLockStateCache();
    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(object), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The real server change must reach the observer notification gate", notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertEquals(0L, getCurrentLockModCount((InternalCDOSession)observer));

      CDOLockState queriedState = object.cdoLockState();
      assertNotNull(queriedState);
      assertEquals(lockerTransaction.getLockOwner(), queriedState.getWriteLockOwner());
      assertNull("The future query result must not reach the shared cache before its carrier", //$NON-NLS-1$
          cache.getLockState(observerTransaction.getBranch(), object.cdoID()).getWriteLockOwner());

      notificationRelease.countDown();
      ((CDOSessionImpl)observer).awaitLockChange(1L);
      assertEquals(lockerTransaction.getLockOwner(), cache.getLockState(observerTransaction.getBranch(), object.cdoID()).getWriteLockOwner());
    }
    finally
    {
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      lockerTransaction.unlockObjects(Collections.singleton(object), LockType.WRITE, false);
      locker.close();
      observer.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testRevisionLockStatePrefetchDefersFutureBaselineCachePopulation() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    CDOResource resource = lockerTransaction.createResource(getResourcePath("revisionPiggybackLockState"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    lockerTransaction.commit();
    CDOObject lockerObject = CDOUtil.getCDOObject(company);

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(lockerTransaction.getBranch());
    observerTransaction.options().setLockNotificationEnabled(true);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOLockStateCache cache = internalObserver.getLockStateCache();
    CDOID objectID = lockerObject.cdoID();
    CDOBranch branch = observerTransaction.getBranch();
    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;
    SignalCounter signalCounter = new SignalCounter(((CDONet4jSession)observer).options().getNet4jProtocol());

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The real server change must reach the observer notification gate", notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertEquals(0L, getCurrentLockModCount(internalObserver));

      CDORevision revision = observer.getRevisionManager().request().lookupMode(LookupMode.CACHE_THEN_LOADER).prefetchDepth(CDORevision.DEPTH_NONE)
          .prefetchLockStates(true).getRevision(objectID, observerTransaction);
      assertNotNull("The revision response must complete while its future lock baseline is pending", revision); //$NON-NLS-1$
      assertNull("The piggyback state must not reach the shared cache before its carrier", getCachedLockState(cache, branch, objectID)); //$NON-NLS-1$
      assertEquals(0L, getCurrentLockModCount(internalObserver));

      notificationRelease.countDown();
      ((CDOSessionImpl)observer).awaitLockChange(1L);
      CDOLockState finalState = getCachedLockState(cache, branch, objectID);
      assertNotNull(finalState);
      assertEquals(lockerTransaction.getLockOwner(), finalState.getWriteLockOwner());
      assertEquals(0, signalCounter.getCountFor(LockStateSnapshotRequest.class));
    }
    finally
    {
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      signalCounter.dispose();
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      observer.close();
      locker.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testPrefetcherDefersQueryDerivedUnlockedStateUntilCarrier() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    CDOResource resource = lockerTransaction.createResource(getResourcePath("prefetchOmittedLockState"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    lockerTransaction.commit();
    CDOObject lockerObject = CDOUtil.getCDOObject(company);
    lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(lockerTransaction.getBranch());
    observerTransaction.options().setLockNotificationEnabled(true);
    new CDOLockStatePrefetcher(observerTransaction, false);

    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionImpl observerImpl = (CDOSessionImpl)observer;
    CDOLockStateCache cache = internalObserver.getLockStateCache();
    CDOID objectID = lockerObject.cdoID();
    CDOBranch branch = observerTransaction.getBranch();
    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;

    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CountDownLatch queryCaptured = new CountDownLatch(1);
    CountDownLatch releaseQuery = new CountDownLatch(1);
    DelayingLockStateQueryProtocol delayedProtocol = new DelayingLockStateQueryProtocol(originalProtocol, queryCaptured, releaseQuery);
    internalObserver.setSessionProtocol(delayedProtocol);
    ISignalProtocol<?> net4jProtocol = ((CDONet4jSession)observer).options().getNet4jProtocol();
    SignalCounter signalCounter = new SignalCounter(net4jProtocol);
    AtomicReference<Throwable> loadFailure = new AtomicReference<>();
    Thread loadThread = new Thread(() -> {
      try
      {
        observerTransaction.getResource(getResourcePath("prefetchOmittedLockState")).getContents().get(0);
      }
      catch (Throwable ex)
      {
        loadFailure.set(ex);
      }
    }, "prefetch-omitted-lock-state-load"); //$NON-NLS-1$
    loadThread.setDaemon(true);

    try
    {
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      assertTrue("The real unlock notification did not reach its gate", notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      long observerBaseline = getCurrentLockModCount(internalObserver);
      assertEquals(0L, observerBaseline);
      assertNull(getCachedLockState(cache, branch, objectID));

      loadThread.start();
      assertTrue("The prefetcher did not issue its real lock-state query", queryCaptured.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      LockStateQueryResult result = delayedProtocol.getFirstResult();
      assertNotNull(result);
      assertTrue("The query must cover the primary loaded ID", delayedProtocol.getQueryIDs().contains(objectID)); //$NON-NLS-1$
      assertEquals(1L, result.getLockModCount());
      assertTrue("The server must omit the queried unlocked ID", result.getLockStates().stream().noneMatch(state -> objectID.equals(state.getID()))); //$NON-NLS-1$
      assertEquals(1, signalCounter.getCountFor(LockStateRequest.class));

      releaseQuery.countDown();
      loadThread.join(TimeUnit.SECONDS.toMillis(5));
      assertFalse("Revision loading did not finish after the query returned", loadThread.isAlive()); //$NON-NLS-1$
      assertNull(loadFailure.get());
      assertNull("The synthesized query default must wait for the future baseline", getCachedLockState(cache, branch, objectID)); //$NON-NLS-1$
      assertEquals(observerBaseline, getCurrentLockModCount(internalObserver));

      notificationRelease.countDown();
      observerImpl.awaitLockChange(result.getLockModCount());
      assertEquals(result.getLockModCount(), getCurrentLockModCount(internalObserver));
      CDOLockState finalState = getCachedLockState(cache, branch, objectID);
      assertNotNull(finalState);
      assertNull(finalState.getWriteLockOwner());
      assertEquals(0, signalCounter.getCountFor(LockStateSnapshotRequest.class));
    }
    finally
    {
      releaseQuery.countDown();
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      signalCounter.dispose();
      internalObserver.setSessionProtocol(originalProtocol);
      loadThread.join(TimeUnit.SECONDS.toMillis(5));
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      observer.close();
      locker.close();
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testRefreshLockStatesIncludesRemoteLocksAndWaitsForBaseline() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    CDOResource resource = lockerTransaction.createResource(getResourcePath("refreshRemoteLockState"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    lockerTransaction.commit();
    CDOObject lockerObject = CDOUtil.getCDOObject(company);

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(lockerTransaction.getBranch());
    observerTransaction.options().setLockNotificationEnabled(true);
    CDOObject observedObject = observerTransaction.getObject(lockerObject.cdoID());
    lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);

    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionImpl observerImpl = (CDOSessionImpl)observer;
    CDOLockStateCache cache = internalObserver.getLockStateCache();
    CDOBranch branch = observerTransaction.getBranch();
    CDOID objectID = observedObject.cdoID();
    observerImpl.awaitLockChange(1L);
    assertEquals(lockerTransaction.getLockOwner(), getCachedLockState(cache, branch, objectID).getWriteLockOwner());

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;

    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CountDownLatch queryCaptured = new CountDownLatch(1);
    CountDownLatch releaseQuery = new CountDownLatch(1);
    DelayingLockStateQueryProtocol delayedProtocol = new DelayingLockStateQueryProtocol(originalProtocol, queryCaptured, releaseQuery);
    internalObserver.setSessionProtocol(delayedProtocol);

    CountDownLatch refreshReturned = new CountDownLatch(1);
    AtomicReference<CDOLockState> consumedLockState = new AtomicReference<>();
    AtomicReference<Throwable> refreshFailure = new AtomicReference<>();
    Thread refreshThread = new Thread(() -> {
      try
      {
        observerTransaction.refreshLockStates(lockState -> {
          if (objectID.equals(lockState.getID()))
          {
            consumedLockState.set(lockState);
          }
        });
      }
      catch (Throwable ex)
      {
        refreshFailure.set(ex);
      }
      finally
      {
        refreshReturned.countDown();
      }
    }, "refresh-remote-lock-state"); //$NON-NLS-1$

    refreshThread.setDaemon(true);
    SignalCounter signalCounter = new SignalCounter(((CDONet4jSession)observer).options().getNet4jProtocol());

    try
    {
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      assertTrue("The remote unlock notification did not reach its gate", notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$

      refreshThread.start();
      assertTrue("The refresh query did not capture its response", queryCaptured.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertEquals(branch.getID(), delayedProtocol.getQueryBranchID());
      assertTrue("The refresh query must include the remotely locked object", delayedProtocol.getQueryIDs().contains(objectID)); //$NON-NLS-1$
      assertTrue("The server must omit the now-unlocked object",
          delayedProtocol.getFirstResult().getLockStates().stream().noneMatch(state -> objectID.equals(state.getID())));

      releaseQuery.countDown();
      awaitPendingLockStateQuery(observerImpl, delayedProtocol.getFirstResult().getLockModCount());
      assertEquals("The accepted baseline action must keep refresh pending", 1L, refreshReturned.getCount()); //$NON-NLS-1$
      assertEquals(lockerTransaction.getLockOwner(), getCachedLockState(cache, branch, objectID).getWriteLockOwner());

      notificationRelease.countDown();
      assertTrue("The refresh did not finish after its baseline carrier", refreshReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertNull(refreshFailure.get());
      assertEquals(2L, getCurrentLockModCount(internalObserver));
      assertNotNull("The refresh consumer was not called", consumedLockState.get()); //$NON-NLS-1$
      assertEquals(objectID, consumedLockState.get().getID());
      assertNull(consumedLockState.get().getWriteLockOwner());
      assertNull(getCachedLockState(cache, branch, objectID).getWriteLockOwner());
      assertEquals(1, signalCounter.getCountFor(LockStateRequest.class));
    }
    finally
    {
      releaseQuery.countDown();
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      internalObserver.setSessionProtocol(originalProtocol);
      signalCounter.dispose();
      refreshThread.join(TimeUnit.SECONDS.toMillis(5));
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      observer.close();
      locker.close();
    }
  }

  public void testRefreshSelectedLockStates() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    CDOResource resource = lockerTransaction.createResource(getResourcePath("refreshSelectedLockStates")); //$NON-NLS-1$
    Company first = getModel1Factory().createCompany();
    Company second = getModel1Factory().createCompany();
    Company third = getModel1Factory().createCompany();
    Company fourth = getModel1Factory().createCompany();
    resource.getContents().addAll(Arrays.asList(first, second, third, fourth));
    lockerTransaction.commit();

    CDOObject firstObject = CDOUtil.getCDOObject(first);
    CDOObject secondObject = CDOUtil.getCDOObject(second);
    CDOID firstID = firstObject.cdoID();
    CDOID secondID = secondObject.cdoID();
    CDOID thirdID = CDOUtil.getCDOObject(third).cdoID();
    CDOID fourthID = CDOUtil.getCDOObject(fourth).cdoID();

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction();
    observerTransaction.getObject(firstID);
    observerTransaction.getObject(fourthID);
    assertTrue(observerTransaction.isObjectRegistered(firstID));
    assertTrue(observerTransaction.isObjectRegistered(fourthID));
    assertFalse(observerTransaction.isObjectRegistered(secondID));
    assertFalse(observerTransaction.isObjectRegistered(thirdID));

    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CapturingLockStateQueryProtocol protocol = new CapturingLockStateQueryProtocol(originalProtocol);
    internalObserver.setSessionProtocol(protocol);

    List<CDOID> requestedIDs = Arrays.asList(secondID, thirdID, firstID, secondID);
    List<CDOLockState> consumedStates = new ArrayList<>();
    try
    {
      lockerTransaction.lockObjects(Arrays.asList(firstObject, secondObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
      observerTransaction.refreshLockStates(requestedIDs, consumedStates::add);

      List<LockStateQueryCapture> queries = protocol.getQueries();
      assertEquals(1, queries.size());
      LockStateQueryCapture query = queries.get(0);
      assertEquals(Arrays.asList(secondID, thirdID, firstID), new ArrayList<>(query.ids));
      assertEquals(observerTransaction.getBranch().getID(), query.branchID);
      assertEquals(3, consumedStates.size());
      assertEquals(Arrays.asList(secondID, thirdID, firstID), getLockStateIDs(consumedStates));
      assertEquals(lockerTransaction.getLockOwner(), findWriteLockOwner(query, secondID));
      assertEquals(lockerTransaction.getLockOwner(), findWriteLockOwner(query, firstID));
      assertTrue(query.result.getLockStates().stream().noneMatch(state -> thirdID.equals(state.getID())));
      assertNull(consumedStates.get(1).getWriteLockOwner());

      observerTransaction.refreshLockStates(Collections.emptyList(), state -> fail("An empty selection must not invoke the consumer")); //$NON-NLS-1$
      assertEquals("An empty selection must not issue a query", 1, protocol.getQueries().size()); //$NON-NLS-1$

      lockerTransaction.unlockObjects(Collections.singleton(firstObject), LockType.WRITE, false);
      observerTransaction.refreshLockStates(Collections.singletonList(firstID), null);
      assertNull("A null consumer must still refresh the cache", //$NON-NLS-1$
          internalObserver.getLockStateCache().getLockState(observerTransaction.getBranch(), firstID).getWriteLockOwner());

      lockerTransaction.unlockObjects(Collections.singleton(secondObject), LockType.WRITE, false);
      consumedStates.clear();
      observerTransaction.refreshLockStates(requestedIDs, consumedStates::add);

      assertEquals(3, consumedStates.size());
      assertEquals(Arrays.asList(secondID, thirdID, firstID), getLockStateIDs(consumedStates));
      assertTrue("The unlocked states must be omitted by the server", //$NON-NLS-1$
          protocol.getQueries().get(2).result.getLockStates().isEmpty());
      assertTrue(consumedStates.stream().allMatch(state -> state.getWriteLockOwner() == null));
      assertNull(internalObserver.getLockStateCache().getLockState(observerTransaction.getBranch(), firstID).getWriteLockOwner());
      assertNull(internalObserver.getLockStateCache().getLockState(observerTransaction.getBranch(), secondID).getWriteLockOwner());
    }
    finally
    {
      internalObserver.setSessionProtocol(originalProtocol);
      observer.close();
      lockerTransaction.unlockObjects(Arrays.asList(firstObject, secondObject), LockType.WRITE, false);
      locker.close();
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testRefreshSelectedLockStatesOnNonMainBranch() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction mainTransaction = locker.openTransaction();
    CDOResource resource = mainTransaction.createResource(getResourcePath("refreshSelectedBranchLockState")); //$NON-NLS-1$
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    mainTransaction.commit();

    CDOBranch branch = locker.getBranchManager().getMainBranch().createBranch(getBranchName("refreshSelected")); //$NON-NLS-1$
    CDOID id = CDOUtil.getCDOObject(company).cdoID();
    CDOTransaction lockerTransaction = locker.openTransaction(branch);
    CDOObject lockerObject = lockerTransaction.getObject(id);
    lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(branch);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CapturingLockStateQueryProtocol protocol = new CapturingLockStateQueryProtocol(originalProtocol);
    internalObserver.setSessionProtocol(protocol);

    try
    {
      List<CDOLockState> consumedStates = new ArrayList<>();
      observerTransaction.refreshLockStates(Collections.singletonList(id), consumedStates::add);

      assertEquals(1, protocol.getQueries().size());
      assertEquals(branch.getID(), protocol.getQueries().get(0).branchID);
      assertEquals(Collections.singletonList(id), new ArrayList<>(protocol.getQueries().get(0).ids));
      assertEquals(lockerTransaction.getLockOwner(), consumedStates.get(0).getWriteLockOwner());
      assertEquals(lockerTransaction.getLockOwner(),
          internalObserver.getLockStateCache().getLockState(observerTransaction.getBranch(), id).getWriteLockOwner());
    }
    finally
    {
      internalObserver.setSessionProtocol(originalProtocol);
      observer.close();
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      locker.close();
    }
  }

  public void testLockStatePrefetchQueriesAdditionalRevisionsAtOneBaseline() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    lockerTransaction.options().setLockNotificationEnabled(false);
    CDOResource resource = lockerTransaction.createResource(getResourcePath("prefetchAdditionalLockStates"));
    Company company = getModel1Factory().createCompany();
    Category category = getModel1Factory().createCategory();
    company.getCategories().add(category);
    resource.getContents().add(company);
    lockerTransaction.commit();

    CDOID companyID = CDOUtil.getCDOObject(company).cdoID();
    CDOID categoryID = CDOUtil.getCDOObject(category).cdoID();
    CDOSession observer = openSession();
    ResourceSet resourceSet = new ResourceSetImpl();
    resourceSet.eAdapters().add(new AdapterImpl()
    {
      @Override
      public void notifyChanged(Notification msg)
      {
        Object newValue = msg.getNewValue();
        if (newValue instanceof CDOResource)
        {
          ((CDOResource)newValue).cdoPrefetch(CDORevision.DEPTH_INFINITE);
        }
      }
    });

    CDOTransaction observerTransaction = observer.openTransaction(resourceSet);
    observerTransaction.options().setLockNotificationEnabled(true);
    new CDOLockStatePrefetcher(observerTransaction, false);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionImpl observerImpl = (CDOSessionImpl)observer;
    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CapturingLockStateQueryProtocol capturingProtocol = new CapturingLockStateQueryProtocol(originalProtocol);
    internalObserver.setSessionProtocol(capturingProtocol);
    List<CDORevisionsLoadedEvent> revisionsLoaded = Collections.synchronizedList(new ArrayList<>());
    IListener revisionsLoadedListener = event -> {
      if (event instanceof CDORevisionsLoadedEvent)
      {
        revisionsLoaded.add((CDORevisionsLoadedEvent)event);
      }
    };
    observer.getRevisionManager().addListener(revisionsLoadedListener);

    CountDownLatch notificationBlocked = new CountDownLatch(1);
    CountDownLatch notificationRelease = new CountDownLatch(1);
    lockNotificationBlocked = notificationBlocked;
    lockNotificationRelease = notificationRelease;

    try
    {
      lockerTransaction.lockObjects(Collections.singleton(CDOUtil.getCDOObject(category)), LockType.WRITE, DEFAULT_TIMEOUT, false);
      lockerTransaction.lockObjects(Collections.singleton(CDOUtil.getCDOObject(company)), LockType.WRITE, DEFAULT_TIMEOUT, false);
      assertTrue("The first lock notification did not reach its gate", notificationBlocked.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$

      CDOObject companyFromObserver = observerTransaction.getObject(companyID);
      CDOObject categoryFromObserver = observerTransaction.getObject(categoryID);
      List<CDOID> primaryIDsForAdditionalRevisions = Collections.emptyList();

      synchronized (revisionsLoaded)
      {
        for (CDORevisionsLoadedEvent event : revisionsLoaded)
        {
          List<CDOID> additionalIDs = new ArrayList<>();

          for (CDORevision revision : event.getAdditionalLoadedRevisions())
          {
            additionalIDs.add(revision.getID());
          }

          if (additionalIDs.contains(companyID) && additionalIDs.contains(categoryID))
          {
            primaryIDsForAdditionalRevisions = new ArrayList<>();

            for (CDORevision revision : event.getPrimaryLoadedRevisions())
            {
              primaryIDsForAdditionalRevisions.add(revision.getID());
            }

            break;
          }
        }
      }

      assertFalse("The company and category must be additional revisions in one prefetch event", primaryIDsForAdditionalRevisions.isEmpty()); //$NON-NLS-1$

      List<LockStateQueryCapture> queries = capturingProtocol.getQueries();
      LockStateQueryCapture prefetchQuery = findQuery(queries, companyID, categoryID);
      assertNotNull("The server query must include and return both additional revisions", prefetchQuery); //$NON-NLS-1$
      assertTrue("The server query must include the event's primary revisions", //$NON-NLS-1$
          primaryIDsForAdditionalRevisions.stream().anyMatch(prefetchQuery.ids::contains));
      assertEquals(2L, prefetchQuery.result.getLockModCount());
      awaitPendingLockStateQuery(observerImpl, prefetchQuery.result.getLockModCount());
      assertEquals(0L, getCurrentLockModCount(internalObserver));

      CDOLockOwner lockerOwner = lockerTransaction.getLockOwner();
      assertEquals(lockerOwner, findWriteLockOwner(prefetchQuery, companyID));
      assertEquals(lockerOwner, findWriteLockOwner(prefetchQuery, categoryID));
      assertTrue(companyFromObserver.cdoWriteLock().isLockedByOthers());
      assertTrue(categoryFromObserver.cdoWriteLock().isLockedByOthers());

      notificationRelease.countDown();
      observerImpl.awaitLockChange(2L);
      CDOBranch branch = observerTransaction.getBranch();
      assertEquals(lockerOwner, internalObserver.getLockStateCache().getLockState(branch, companyID).getWriteLockOwner());
      assertEquals(lockerOwner, internalObserver.getLockStateCache().getLockState(branch, categoryID).getWriteLockOwner());
    }
    finally
    {
      notificationRelease.countDown();
      lockNotificationBlocked = null;
      lockNotificationRelease = null;
      observer.getRevisionManager().removeListener(revisionsLoadedListener);
      internalObserver.setSessionProtocol(originalProtocol);
      observerTransaction.close();
      observer.close();
      lockerTransaction.unlockObjects(Arrays.asList(CDOUtil.getCDOObject(company), CDOUtil.getCDOObject(category)), LockType.WRITE, false);
      locker.close();
    }
  }

  public void testAwaitLockStateQueryRejectsHeldViewAccess() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    InternalCDOSession internalSession = (InternalCDOSession)session;

    try (Access access = ((AbstractCDOView)transaction).access())
    {
      try
      {
        internalSession.awaitLockStateQuery(0L, new CompletableFuture<>());
        fail("Waiting for a query while holding view access must be rejected"); //$NON-NLS-1$
      }
      catch (IllegalStateException ex)
      {
        assertTrue(ex.getMessage().contains("holding view Access")); //$NON-NLS-1$
      }
    }
    finally
    {
      transaction.close();
      session.close();
    }
  }

  public void testRefreshQueryCompletesFromInstalledSnapshot() throws Exception
  {
    CDOSession session = openSession();
    InternalCDOSession internalSession = (InternalCDOSession)session;
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("refreshSnapshotSupersedesQuery"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();
    CDOID objectID = CDOUtil.getCDOObject(company).cdoID();
    CDOLockOwner snapshotOwner = CDOLockUtil.createLockOwner(session.getSessionID(), 1, "snapshot-owner"); //$NON-NLS-1$
    CDOLockState snapshotState = CDOLockUtil.createLockState(objectID);
    ((InternalCDOLockState)snapshotState).addOwner(snapshotOwner, LockType.WRITE);

    implementation.suspendLockChanges(0L);
    CDOSessionProtocol originalProtocol = internalSession.getSessionProtocol();
    CountDownLatch queryCaptured = new CountDownLatch(1);
    CountDownLatch releaseQuery = new CountDownLatch(1);
    DelayingLockStateQueryProtocol delayedProtocol = new DelayingLockStateQueryProtocol(originalProtocol, queryCaptured, releaseQuery);
    internalSession.setSessionProtocol(delayedProtocol);

    CountDownLatch refreshReturned = new CountDownLatch(1);
    AtomicReference<CDOLockState> consumedLockState = new AtomicReference<>();
    AtomicReference<Throwable> refreshFailure = new AtomicReference<>();
    Thread refreshThread = new Thread(() -> {
      try
      {
        transaction.refreshLockStates(Collections.singletonList(objectID), lockState -> {
          if (objectID.equals(lockState.getID()))
          {
            consumedLockState.set(lockState);
          }
        });
      }
      catch (Throwable ex)
      {
        refreshFailure.set(ex);
      }
      finally
      {
        refreshReturned.countDown();
      }
    }, "refresh-snapshot-superseded-query"); //$NON-NLS-1$

    refreshThread.setDaemon(true);

    try
    {
      refreshThread.start();
      assertTrue("The refresh query did not capture its response", queryCaptured.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertEquals(Collections.singletonList(objectID), new ArrayList<>(delayedProtocol.getQueryIDs()));
      releaseQuery.countDown();
      awaitPendingLockStateQuery(implementation, 0L);
      assertEquals("The accepted baseline action must keep refresh pending", 1L, refreshReturned.getCount()); //$NON-NLS-1$
      implementation.installLockStateSnapshot(new LockStateSnapshotResult(0L, Collections.singletonList(snapshotState)));

      assertTrue("Snapshot installation did not release the refresh", refreshReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertNull(refreshFailure.get());
      assertNotNull("The refresh consumer was not called for the snapshot state", consumedLockState.get()); //$NON-NLS-1$
      assertEquals(objectID, consumedLockState.get().getID());
      assertEquals(snapshotOwner, consumedLockState.get().getWriteLockOwner());
      assertEquals(snapshotOwner, internalSession.getLockStateCache().getLockState(transaction.getBranch(), objectID).getWriteLockOwner());
    }
    finally
    {
      releaseQuery.countDown();
      internalSession.setSessionProtocol(originalProtocol);
      refreshThread.join(TimeUnit.SECONDS.toMillis(5));
      transaction.close();
      session.close();
    }
  }

  public void testSessionCloseCompletesPendingLockStateQuery() throws Exception
  {
    CDOSession session = openSession();
    InternalCDOSession internalSession = (InternalCDOSession)session;
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    boolean[] actionRan = { false };
    implementation.suspendLockChanges(0L);

    assertTrue(internalSession.enqueueLockStateQuery(0L, () -> actionRan[0] = true, completion));
    session.close();

    try
    {
      assertTrue(internalSession.awaitLockStateQuery(0L, completion));
      fail("Session closure must release a pending refresh query with failure"); //$NON-NLS-1$
    }
    catch (RuntimeException ex)
    {
      assertFalse(actionRan[0]);
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testStaleLazyLockStateQueryIsRetriedBeforeReturning() throws Exception
  {
    CDOSession locker = openSession();
    CDOTransaction lockerTransaction = locker.openTransaction();
    CDOResource resource = lockerTransaction.createResource(getResourcePath("staleLazyLockQuery"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    lockerTransaction.commit();
    CDOObject lockerObject = CDOUtil.getCDOObject(company);
    lockerTransaction.lockObjects(Collections.singleton(lockerObject), LockType.WRITE, DEFAULT_TIMEOUT, false);

    CDOSession observer = openSession();
    CDOTransaction observerTransaction = observer.openTransaction(lockerTransaction.getBranch());
    observerTransaction.options().setLockNotificationEnabled(true);
    Company observedCompany = (Company)observerTransaction.getResource(getResourcePath("staleLazyLockQuery")).getContents().get(0);
    CDOObject observedObject = CDOUtil.getCDOObject(observedCompany);
    InternalCDOSession internalObserver = (InternalCDOSession)observer;
    CDOSessionImpl sessionImpl = (CDOSessionImpl)observer;
    CDOLockStateCache cache = internalObserver.getLockStateCache();
    assertEquals(0L, getCurrentLockModCount(internalObserver));

    CDOSessionProtocol originalProtocol = internalObserver.getSessionProtocol();
    CountDownLatch firstResponseCaptured = new CountDownLatch(1);
    CountDownLatch releaseFirstResponse = new CountDownLatch(1);
    DelayingLockStateQueryProtocol delayedProtocol = new DelayingLockStateQueryProtocol(originalProtocol, firstResponseCaptured, releaseFirstResponse);
    internalObserver.setSessionProtocol(delayedProtocol);

    ISignalProtocol<?> net4jProtocol = ((CDONet4jSession)observer).options().getNet4jProtocol();
    SignalCounter signalCounter = new SignalCounter(net4jProtocol);
    AtomicReference<CDOLockState> returnedState = new AtomicReference<>();
    AtomicReference<Throwable> queryFailure = new AtomicReference<>();
    CountDownLatch queryReturned = new CountDownLatch(1);
    Thread queryThread = new Thread(() -> {
      try
      {
        cache.getLockStates(observerTransaction.getBranch(), Collections.singleton(observedObject.cdoID()), true, returnedState::set);
      }
      catch (Throwable ex)
      {
        queryFailure.set(ex);
      }
      finally
      {
        queryReturned.countDown();
      }
    }, "stale-lock-state-query"); //$NON-NLS-1$
    queryThread.setDaemon(true);

    CountDownLatch notificationSubmitted = new CountDownLatch(1);
    lockNotificationSubmitted = notificationSubmitted;

    try
    {
      queryThread.start();
      assertTrue("The real server query response was not captured", firstResponseCaptured.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      LockStateQueryResult oldResult = delayedProtocol.getFirstResult();
      assertNotNull(oldResult);
      assertEquals(0L, oldResult.getLockModCount());
      assertEquals(1, oldResult.getLockStates().size());
      assertEquals(lockerTransaction.getLockOwner(), oldResult.getLockStates().get(0).getWriteLockOwner());
      assertEquals(1, signalCounter.getCountFor(LockStateRequest.class));

      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      assertTrue("The real N+1 unlock carrier was not submitted", notificationSubmitted.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      sessionImpl.awaitLockChange(1L);
      assertEquals(1L, getCurrentLockModCount(internalObserver));
      assertEquals(1L, getRepository().getSessionManager().getSession(observer.getSessionID()).getLockModCount());
      assertNull(cache.getLockState(observerTransaction.getBranch(), observedObject.cdoID()).getWriteLockOwner());
      assertEquals("The caller must remain blocked until the captured response is released", 1L, queryReturned.getCount()); //$NON-NLS-1$

      releaseFirstResponse.countDown();
      assertTrue("The stale query and its retry did not complete", queryReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertNull(queryFailure.get());
      assertNotNull(returnedState.get());
      assertNull("The stale OLD state must not escape to the caller", returnedState.get().getWriteLockOwner()); //$NON-NLS-1$
      assertEquals("The stale baseline must cause a second real LockStateRequest", 2, signalCounter.getCountFor(LockStateRequest.class)); //$NON-NLS-1$
      assertEquals(2, delayedProtocol.getQueryResults().size());
      assertEquals(0L, delayedProtocol.getQueryResults().get(0).getLockModCount());
      assertTrue(delayedProtocol.getQueryResults().get(1).getLockModCount() >= 1L);
      assertTrue(delayedProtocol.getQueryResults().get(1).getLockStates().isEmpty());
      assertNull(cache.getLockState(observerTransaction.getBranch(), observedObject.cdoID()).getWriteLockOwner());
      assertEquals(0, signalCounter.getCountFor(LockStateSnapshotRequest.class));
    }
    finally
    {
      releaseFirstResponse.countDown();
      lockNotificationSubmitted = null;
      signalCounter.dispose();
      internalObserver.setSessionProtocol(originalProtocol);
      lockerTransaction.unlockObjects(Collections.singleton(lockerObject), LockType.WRITE, false);
      observer.close();
      locker.close();
      queryThread.join(TimeUnit.SECONDS.toMillis(5));
    }
  }

  public void testServerSelectiveQueryReturnsBaselineAndOmitsUnlockedIDs() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("selectiveLockQuery"));
    Company lockedCompany = getModel1Factory().createCompany();
    Company unlockedCompany = getModel1Factory().createCompany();
    resource.getContents().add(lockedCompany);
    resource.getContents().add(unlockedCompany);
    transaction.commit();

    CDOSessionProtocol protocol = ((InternalCDOSession)session).getSessionProtocol();
    CDOBranch branch = transaction.getBranch();
    LockStateQueryResult beforeLock = protocol.getLockStates3(branch.getID(), Collections.singleton(CDOUtil.getCDOObject(lockedCompany).cdoID()),
        CDOLockState.DEPTH_NONE);
    assertEquals(0L, beforeLock.getLockModCount());
    assertTrue(beforeLock.getLockStates().isEmpty());

    transaction.lockObjects(Collections.singleton(CDOUtil.getCDOObject(lockedCompany)), LockType.WRITE, DEFAULT_TIMEOUT);
    waitForActiveLockNotifications();

    List<CDOID> ids = Arrays.asList(CDOUtil.getCDOObject(lockedCompany).cdoID(), CDOUtil.getCDOObject(unlockedCompany).cdoID());
    LockStateQueryResult afterLock = protocol.getLockStates3(branch.getID(), ids, CDOLockState.DEPTH_NONE);
    assertEquals(1L, afterLock.getLockModCount());
    assertEquals(1, afterLock.getLockStates().size());
    assertEquals(ids.get(0), afterLock.getLockStates().get(0).getID());
    assertNotNull(afterLock.getLockStates().get(0).getWriteLockOwner());

    transaction.unlockObjects(Collections.singleton(CDOUtil.getCDOObject(lockedCompany)), LockType.WRITE);
    transaction.close();
    session.close();
  }

  public void testSelectiveServerCaptureWaitsForLockChangeReservation() throws Exception
  {
    CDOSession session = openSession();
    InternalSession serverSession = getRepository().getSessionManager().getSession(session.getSessionID());
    InternalLockManager lockManager = getRepository().getLockingManager();
    CDOBranch branch = getRepository().getBranchManager().getMainBranch();
    InternalSession.LockChangeReservation reservation = serverSession.reserveLockChange(true);
    AtomicReference<InternalLockManager.LockStateQuery> result = new AtomicReference<>();
    CountDownLatch started = new CountDownLatch(1);
    Thread queryThread = new Thread(() -> {
      started.countDown();
      result.set(lockManager.snapshotLockStates(serverSession, branch, Collections.emptyList()));
    }, "selective-lock-state-query-test"); //$NON-NLS-1$
    queryThread.setDaemon(true);

    try
    {
      queryThread.start();
      assertTrue(started.await(5, TimeUnit.SECONDS));

      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      boolean waitingForQuiescence = false;

      while (!waitingForQuiescence && System.nanoTime() < deadline)
      {
        for (StackTraceElement frame : queryThread.getStackTrace())
        {
          if ("awaitLockChangesQuiescent".equals(frame.getMethodName())) //$NON-NLS-1$
          {
            waitingForQuiescence = true;
            break;
          }
        }

        Thread.yield();
      }

      assertTrue("Selective query did not wait for the pending reservation", waitingForQuiescence); //$NON-NLS-1$
      assertNull(result.get());

      CDOLockOwner owner = CDOLockUtil.createLockOwner(serverSession.getSessionID(), 1, null);
      CDOLockChangeInfo info = CDOLockUtil.createLockChangeInfo(branch.getHead(), owner, Collections.emptyList(), Collections.emptyList());
      reservation.complete(info);

      queryThread.join(TimeUnit.SECONDS.toMillis(5));
      assertFalse("Selective query did not finish after reservation completion", queryThread.isAlive()); //$NON-NLS-1$
      assertNotNull(result.get());
      assertEquals(serverSession.getLockModCount(), result.get().getLockModCount());
    }
    finally
    {
      if (!serverSession.isLockChangesQuiescent())
      {
        reservation.cancel();
      }

      queryThread.join(TimeUnit.SECONDS.toMillis(5));
      session.close();
    }
  }

  public void testClosingRecipientDoesNotLoseEarlierForceFullReservation() throws Exception
  {
    Session activeSession = new Session(getRepository().getSessionManager(), null, Integer.MAX_VALUE - 101, "reservation-A");
    Session closingSession = new Session(getRepository().getSessionManager(), null, Integer.MAX_VALUE - 102, "reservation-B");

    try
    {
      closingSession.close();
      assertTrue(closingSession.isClosed());

      InternalLockManager lockManager = getRepository().getLockingManager();
      InternalLockManager.LockChangeReservationSet reservation = lockManager.reserveLockChange(new InternalSession[] { activeSession, closingSession }, true);
      assertNotNull(reservation);

      InternalSession.LockChangeReservation laterTicket = activeSession.reserveLockChange(true);

      CDOBranch branch = getRepository().getBranchManager().getMainBranch();
      CDOLockOwner owner = CDOLockUtil.createLockOwner(activeSession.getSessionID(), 1, "durable");
      CDOLockChangeInfo info = CDOLockUtil.createLockChangeInfo(branch.getHead(), owner, Collections.emptyList(), Collections.emptyList());

      laterTicket.complete(info);
      assertEquals(0L, activeSession.getLockModCount());

      reservation.complete(info, null);

      assertEquals(2L, activeSession.getLockModCount());
      assertTrue(activeSession.isLockChangesQuiescent());
    }
    finally
    {
      activeSession.close();
      closingSession.close();
    }
  }

  public void testSynchronousLockResultFailsFastWhenCallerAlreadyHoldsAccess() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("lockAccess"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();

    CDOObject cdoCompany = CDOUtil.getCDOObject(company);
    InternalCDOSession internalSession = (InternalCDOSession)session;

    try (Access access = ((InternalCDOView)transaction).access())
    {
      try
      {
        transaction.lockObjects(Collections.singleton(cdoCompany), LockType.WRITE, DEFAULT_TIMEOUT, false);
        fail("A synchronous lock result must not wait while caller-owned Access is held");
      }
      catch (IllegalStateException ex)
      {
        assertTrue(ex.getMessage().contains("holding view Access"));
      }
    }

    CDOSessionImpl implementation = (CDOSessionImpl)session;
    implementation.awaitLockChange(1L);
    assertEquals(1L, getCurrentLockModCount(internalSession));
    transaction.unlockObjects(Collections.singleton(cdoCompany), LockType.WRITE, false);

    transaction.close();
    session.close();
  }

  public void testLockNotificationOptionGetterDoesNotWaitForViewAccess() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    transaction.options().setLockNotificationEnabled(true);
    CountDownLatch getterReturned = new CountDownLatch(1);
    AtomicBoolean getterValue = new AtomicBoolean(false);
    AtomicReference<Throwable> getterFailure = new AtomicReference<>();

    Thread getter = new Thread(() -> {
      try
      {
        getterValue.set(transaction.options().isLockNotificationEnabled());
      }
      catch (Throwable ex)
      {
        getterFailure.set(ex);
      }
      finally
      {
        getterReturned.countDown();
      }
    }, "lock-notification-option-getter"); //$NON-NLS-1$

    getter.setDaemon(true);

    try
    {
      try (Access access = ((InternalCDOView)transaction).access())
      {
        getter.start();
        assertTrue("The option getter waited for view Access", getterReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
        assertNull(getterFailure.get());
        assertTrue(getterValue.get());
      }
    }
    finally
    {
      getter.join(TimeUnit.SECONDS.toMillis(5));
      transaction.close();
      session.close();
    }

    assertFalse("The option getter worker did not stop", getter.isAlive()); //$NON-NLS-1$
  }

  public void testSynchronousLockResultWaitsBehindDelayedNotificationWithoutHoldingAccess() throws Exception
  {
    CDOSession session1 = openSession();
    CDOTransaction transaction1 = session1.openTransaction();
    transaction1.options().setLockNotificationEnabled(true);
    CDOResource resource = transaction1.createResource(getResourcePath("lockWait"));
    Company notifiedCompany = getModel1Factory().createCompany();
    Company ownCompany = getModel1Factory().createCompany();
    resource.getContents().add(notifiedCompany);
    resource.getContents().add(ownCompany);
    transaction1.commit();

    CDOSession session2 = openSession();
    CDOTransaction transaction2 = session2.openTransaction(transaction1.getBranch());
    CDOObject notifiedObject = CDOUtil.getCDOObject(notifiedCompany);
    CDOObject ownObject = CDOUtil.getCDOObject(ownCompany);
    CDOLockStateCache cache = ((InternalCDOSession)session1).getLockStateCache();
    CountDownLatch notificationSubmitted = new CountDownLatch(1);
    CountDownLatch ownOperationReturned = new CountDownLatch(1);
    CountDownLatch lockResultReceived = new CountDownLatch(1);
    CountDownLatch viewAccessAcquired = new CountDownLatch(1);
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicReference<LockObjectsResult> ownLockResult = new AtomicReference<>();
    InternalCDOSession internalSession1 = (InternalCDOSession)session1;
    CDOSessionProtocol originalProtocol = internalSession1.getSessionProtocol();
    Thread operation = null;
    Thread accessProbe = null;
    lockNotificationSubmitted = notificationSubmitted;
    internalSession1.setSessionProtocol(new DelegatingSessionProtocol(originalProtocol, null)
    {
      @Override
      public LockObjectsResult lockObjects2(List<CDORevisionKey> revisionKeys, int viewID, CDOBranch viewedBranch, LockType lockType, boolean recursive,
          long timeout) throws InterruptedException
      {
        LockObjectsResult result = super.lockObjects2(revisionKeys, viewID, viewedBranch, lockType, recursive, timeout);
        if (result.getLockModCount() > 0L)
        {
          ownLockResult.set(result);
          lockResultReceived.countDown();
        }

        return result;
      }
    });

    try
    {
      synchronized (cache)
      {
        transaction2.lockObjects(Collections.singleton(notifiedObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
        assertTrue("The earlier notification must reach the session handler", notificationSubmitted.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

        operation = new Thread(() -> {
          try
          {
            transaction1.lockObjects(Collections.singleton(ownObject), LockType.WRITE, DEFAULT_TIMEOUT, false);
          }
          catch (Throwable ex)
          {
            failure.set(ex);
          }
          finally
          {
            ownOperationReturned.countDown();
          }
        }, "lock-result-waiter"); //$NON-NLS-1$

        operation.start();

        assertTrue("The synchronous lock result was not received", lockResultReceived.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
        assertEquals(2L, ownLockResult.get().getLockModCount());

        accessProbe = new Thread(() -> {
          try (Access access = ((InternalCDOView)transaction1).access())
          {
            viewAccessAcquired.countDown();
          }
          catch (Throwable ex)
          {
            failure.compareAndSet(null, ex);
          }
        }, "lock-result-access-probe"); //$NON-NLS-1$
        accessProbe.start();

        // The decoded lock result is held behind the earlier notification; an independent view access proves the
        // operation released Access.
        // This semantic handshake avoids JVM thread-state assumptions and does not depend on how Net4j waits for signal
        // bytes.
        assertTrue("View Access remained held while the synchronous lock result waited for its earlier notification",
            viewAccessAcquired.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
        assertEquals(1L, ownOperationReturned.getCount());
        assertEquals(0L, getCurrentLockModCount((InternalCDOSession)session1));
        accessProbe.join(TimeUnit.SECONDS.toMillis(5));
        assertFalse("The view-access probe did not terminate", accessProbe.isAlive()); //$NON-NLS-1$

      }

      assertTrue(ownOperationReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNull(failure.get());
      assertEquals(2L, getCurrentLockModCount((InternalCDOSession)session1));
      assertEquals(transaction2.getLockOwner(), cache.getLockState(transaction1.getBranch(), notifiedObject.cdoID()).getWriteLockOwner());
      assertEquals(transaction1.getLockOwner(), cache.getLockState(transaction1.getBranch(), ownObject.cdoID()).getWriteLockOwner());
    }
    finally
    {
      lockNotificationSubmitted = null;
      internalSession1.setSessionProtocol(originalProtocol);
      session2.close();
      session1.close();

      if (accessProbe != null)
      {
        accessProbe.join(TimeUnit.SECONDS.toMillis(5));
      }

      if (operation != null)
      {
        operation.join(TimeUnit.SECONDS.toMillis(5));
      }
    }
  }

  public void testCommitNotificationWaitsForTimestampAndLockCountCaseA() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    List<IEvent> events = new ArrayList<>();
    session.addListener(new IListener()
    {
      @Override
      public void notifyEvent(IEvent event)
      {
        if (event instanceof CDOSessionInvalidationEvent || event instanceof CDOSessionLocksChangedEvent)
        {
          synchronized (events)
          {
            events.add(event);
          }
        }
      }
    });

    CDOBranch branch = transaction.getBranch();
    long baseTimeStamp = implementation.getLastUpdateTime();
    long predecessorTimeStamp = baseTimeStamp + 10L;
    long commitTimeStamp = predecessorTimeStamp + 10L;
    CommitNotificationInfo blockedCommit = createCommitNotificationInfo((InternalCDOSession)session, branch, commitTimeStamp, predecessorTimeStamp, 1L);
    implementation.handleCommitNotification(blockedCommit);

    CDOLockChangeInfo laterLock = CDOLockUtil.createLockChangeInfo(branch.getHead(), transaction.getLockOwner(), Collections.emptyList(),
        Collections.emptyList());
    submitLockNotification((InternalCDOSession)session, 2L, laterLock);
    assertEquals(0L, getCurrentLockModCount((InternalCDOSession)session));
    assertTrue(events.isEmpty());

    CommitNotificationInfo predecessor = createCommitNotificationInfo((InternalCDOSession)session, branch, predecessorTimeStamp, baseTimeStamp, 0L);
    implementation.handleCommitNotification(predecessor);
    implementation.awaitLockChange(2L);

    assertEquals(2L, getCurrentLockModCount((InternalCDOSession)session));
    assertEquals(3, events.size());
    assertTrue(events.get(0) instanceof CDOSessionInvalidationEvent);
    assertEquals(predecessorTimeStamp, ((CDOSessionInvalidationEvent)events.get(0)).getTimeStamp());
    assertTrue(events.get(1) instanceof CDOSessionInvalidationEvent);
    assertEquals(commitTimeStamp, ((CDOSessionInvalidationEvent)events.get(1)).getTimeStamp());
    assertEquals(1L, ((InternalCDOSessionInvalidationEvent)events.get(1)).getLockModCount());
    assertTrue(events.get(2) instanceof CDOSessionLocksChangedEvent);
    assertEquals(2L, ((CDOSessionLocksChangedEvent)events.get(2)).getLockModCount());

    transaction.close();
    session.close();
  }

  public void testCommitNotificationWaitsForLockCountCaseB() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    List<IEvent> events = new ArrayList<>();
    session.addListener(new IListener()
    {
      @Override
      public void notifyEvent(IEvent event)
      {
        if (event instanceof CDOSessionInvalidationEvent || event instanceof CDOSessionLocksChangedEvent)
        {
          synchronized (events)
          {
            events.add(event);
          }
        }
      }
    });

    CDOBranch branch = transaction.getBranch();
    long baseTimeStamp = implementation.getLastUpdateTime();
    long commitTimeStamp = baseTimeStamp + 10L;
    CommitNotificationInfo blockedCommit = createCommitNotificationInfo((InternalCDOSession)session, branch, commitTimeStamp, baseTimeStamp, 2L);
    implementation.handleCommitNotification(blockedCommit);

    assertEquals(0L, getCurrentLockModCount((InternalCDOSession)session));
    assertTrue(events.isEmpty());

    CDOLockChangeInfo earlierLock = CDOLockUtil.createLockChangeInfo(branch.getHead(), transaction.getLockOwner(), Collections.emptyList(),
        Collections.emptyList());
    submitLockNotification((InternalCDOSession)session, 1L, earlierLock);
    implementation.awaitLockChange(2L);

    assertEquals(2L, getCurrentLockModCount((InternalCDOSession)session));
    assertEquals(2, events.size());
    assertTrue(events.get(0) instanceof CDOSessionLocksChangedEvent);
    assertEquals(1L, ((CDOSessionLocksChangedEvent)events.get(0)).getLockModCount());
    assertTrue(events.get(1) instanceof CDOSessionInvalidationEvent);
    assertEquals(commitTimeStamp, ((CDOSessionInvalidationEvent)events.get(1)).getTimeStamp());
    assertEquals(2L, ((InternalCDOSessionInvalidationEvent)events.get(1)).getLockModCount());

    transaction.close();
    session.close();
  }

  public void testRepositoryWithoutPermissionManagerIsNotAuthorizing() throws Exception
  {
    skipTest(getRepository().isAuthorizing());

    CDOSession session = openSession();
    try
    {
      assertFalse("The repository has no server-side permission manager", getRepository().isAuthorizing());
      assertFalse("The session snapshot must report no server-side authorization", session.getRepositoryInfo().isAuthorizing());
    }
    finally
    {
      session.close();
    }
  }

  public void testContendedPermissionUpdateIncludesUncachedRevisionRetainedByView() throws Exception
  {
    InternalSessionManager sessionManager = getRepository().getSessionManager();
    IPermissionManager oldPermissionManager = sessionManager.getPermissionManager();

    sessionManager.setPermissionManager(new IPermissionManager()
    {
      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
      {
        return CDOPermission.WRITE;
      }

      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
      {
        return false;
      }
    });

    try
    {
      assertTrue("The repository must report its installed permission manager", getRepository().isAuthorizing());

      CDOSession session = openSession();
      assertTrue("The session opening snapshot must include authorization", session.getRepositoryInfo().isAuthorizing());
      CDOTransaction writer = session.openTransaction();
      CDOResource created = writer.createResource(getResourcePath("lockedPermissionRevision"));
      created.getContents().add(getModel1Factory().createCompany());
      writer.commit();
      writer.close();

      CDOTransaction view = session.openTransaction();
      CDOResource resource = view.getResource(getResourcePath("lockedPermissionRevision"));
      InternalCDOObject object = (InternalCDOObject)CDOUtil.getCDOObject(resource);
      InternalCDORevision retainedRevision = object.cdoRevision(true);
      CDOPermission originalPermission = retainedRevision.getPermission();
      CDOPermission newPermission = originalPermission == CDOPermission.WRITE ? CDOPermission.READ : CDOPermission.WRITE;
      ((InternalCDOSession)session).getRevisionManager().evictRevision(retainedRevision);
      assertNull("The retained revision must be absent from the manager cache",
          ((InternalCDOSession)session).getRevisionManager().getCache().getRevision(retainedRevision.getID(), view));

      AtomicBoolean retainedRevisionUpdated = new AtomicBoolean();
      CountDownLatch revisionsCollected = new CountDownLatch(1);
      CountDownLatch replaceRevision = new CountDownLatch(1);
      CountDownLatch replacementCompleted = new CountDownLatch(1);
      CountDownLatch allowPermissionMutation = new CountDownLatch(1);
      CDOPermissionUpdater originalUpdater = session.options().getPermissionUpdater();
      session.options().setPermissionUpdater(new CDOPermissionUpdater3()
      {
        @Override
        public Map<CDORevision, CDOPermission> updatePermissions(InternalCDOSession updaterSession, Map<CDOBranchPoint, Set<InternalCDORevision>> revisions,
            CDOCommitInfo commitInfo)
        {
          Map<CDORevision, CDOPermission> oldPermissions = new HashMap<>();
          for (Set<InternalCDORevision> contextRevisions : revisions.values())
          {
            for (InternalCDORevision revision : contextRevisions)
            {
              if (revision == retainedRevision)
              {
                oldPermissions.put(revision, revision.getPermission());
              }
            }
          }

          revisionsCollected.countDown();
          try
          {
            if (!allowPermissionMutation.await(10, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("The test did not release the permission updater"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
          }

          for (Set<InternalCDORevision> contextRevisions : revisions.values())
          {
            for (InternalCDORevision revision : contextRevisions)
            {
              if (revision == retainedRevision)
              {
                revision.setPermission(newPermission);
                retainedRevisionUpdated.set(true);
              }
            }
          }

          return oldPermissions;
        }
      });

      ExecutorService executor = Executors.newFixedThreadPool(2);
      CountDownLatch viewLockHeld = new CountDownLatch(1);
      AtomicReference<Future<Map<CDORevision, CDOPermission>>> updateReference = new AtomicReference<>();
      AtomicReference<InternalCDORevision> replacementRevision = new AtomicReference<>();
      Future<?> lockHolder = null;
      Future<Map<CDORevision, CDOPermission>> update = null;
      try
      {
        lockHolder = executor.submit(() -> {
          try (Access access = ((AbstractCDOView)view).access())
          {
            viewLockHeld.countDown();
            if (!revisionsCollected.await(10, TimeUnit.SECONDS))
            {
              throw new AssertionError("The permission update did not collect the retained revision"); //$NON-NLS-1$
            }

            if (!replaceRevision.await(10, TimeUnit.SECONDS))
            {
              throw new AssertionError("The test did not start the concurrent revision replacement"); //$NON-NLS-1$
            }

            new CDOObjectMerger().merge(object, new CDORevisionDeltaImpl(retainedRevision));
            replacementRevision.set(object.cdoRevision());
            replacementCompleted.countDown();
            updateReference.get().get(10, TimeUnit.SECONDS);
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The lock-holding worker was interrupted", ex); //$NON-NLS-1$
          }
          catch (Exception ex)
          {
            throw new IllegalStateException("The permission update did not complete", ex); //$NON-NLS-1$
          }
        });

        assertTrue("The lock-holding worker did not acquire the view lock", viewLockHeld.await(10, TimeUnit.SECONDS));
        update = executor.submit(() -> ((InternalCDOSession)session).updatePermissions());
        updateReference.set(update);
        assertTrue("The updater did not collect the retained revision", revisionsCollected.await(10, TimeUnit.SECONDS));
        replaceRevision.countDown();
        assertTrue("The view worker did not replace the retained revision", replacementCompleted.await(10, TimeUnit.SECONDS));
        assertNotSame("The merger must install a private successor revision", retainedRevision, replacementRevision.get());
        assertEquals("The copied revision starts with the previous permission", originalPermission, replacementRevision.get().getPermission());
        allowPermissionMutation.countDown();
        lockHolder.get(10, TimeUnit.SECONDS);
        update.get(10, TimeUnit.SECONDS);
        assertTrue("A contended view omitted its uncached retained revision", retainedRevisionUpdated.get());
        assertEquals("The retained revision must receive the new permission", newPermission, retainedRevision.getPermission());
        assertEquals("A concurrently installed revision must receive the new permission", newPermission, replacementRevision.get().getPermission());
      }
      finally
      {
        allowPermissionMutation.countDown();
        replaceRevision.countDown();
        session.options().setPermissionUpdater(originalUpdater);
        if (lockHolder != null)
        {
          lockHolder.cancel(true);
        }

        if (update != null)
        {
          update.cancel(true);
        }

        executor.shutdownNow();
        assertTrue("Permission update worker did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
        view.close();
        session.close();
      }

      assertNotSame("The fixture must exercise a real permission change", originalPermission, retainedRevision.getPermission());
    }
    finally
    {
      sessionManager.setPermissionManager(oldPermissionManager);
    }
  }

  public void testSecurityInvalidationWithObsoleteLockCountStillUpdatesPermissions() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    CDOPermissionUpdater originalUpdater = session.options().getPermissionUpdater();
    AtomicInteger permissionUpdates = new AtomicInteger();
    session.options().setPermissionUpdater(new CDOPermissionUpdater()
    {
      @Override
      public Map<CDORevision, CDOPermission> updatePermissions(InternalCDOSession updaterSession, Set<InternalCDORevision> revisions)
      {
        permissionUpdates.incrementAndGet();
        return Collections.emptyMap();
      }
    });

    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<CDORevision> load = null;
    try
    {
      implementation.enqueueLockChangeAsync(1L, () -> {
      });
      implementation.awaitLockChange(1L);

      CDOBranch branch = transaction.getBranch();
      long previousTimeStamp = implementation.getLastUpdateTime();
      CommitNotificationInfo notification = createCommitNotificationInfo((InternalCDOSession)session, branch, previousTimeStamp + 10L, previousTimeStamp, 1L);
      notification.setSecurityImpact(CommitNotificationInfo.IMPACT_PERMISSIONS);
      implementation.handleCommitNotification(notification);

      assertEquals("An obsolete sequenced action must still run its permission update", 1, permissionUpdates.get());
      CDOID missingID = createMissingID();
      load = executor.submit(() -> implementation.getRevisionManager().request().lookupLoaderOnly().getRevision(missingID, branch.getHead()));
      assertNull("A revision load must complete after the discarded action's marker closes", load.get(10, TimeUnit.SECONDS));
    }
    finally
    {
      session.options().setPermissionUpdater(originalUpdater);
      if (load != null)
      {
        load.cancel(true);
      }

      executor.shutdownNow();
      assertTrue("The revision-load worker did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
      transaction.close();
      session.close();
    }
  }

  public void testSnapshotCompletesMultipleQueuedSecurityInvalidations() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    CDOPermissionUpdater originalUpdater = session.options().getPermissionUpdater();
    AtomicInteger permissionUpdates = new AtomicInteger();
    session.options().setPermissionUpdater(new CDOPermissionUpdater()
    {
      @Override
      public Map<CDORevision, CDOPermission> updatePermissions(InternalCDOSession updaterSession, Set<InternalCDORevision> revisions)
      {
        permissionUpdates.incrementAndGet();
        return Collections.emptyMap();
      }
    });

    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<CDORevision> load = null;
    try
    {
      CDOBranch branch = transaction.getBranch();
      long baseTimeStamp = implementation.getLastUpdateTime();
      long firstTimeStamp = baseTimeStamp + 10L;
      long secondTimeStamp = firstTimeStamp + 10L;
      CommitNotificationInfo first = createCommitNotificationInfo((InternalCDOSession)session, branch, firstTimeStamp, baseTimeStamp, 2L);
      first.setSecurityImpact(CommitNotificationInfo.IMPACT_PERMISSIONS);
      implementation.handleCommitNotification(first);

      CommitNotificationInfo second = createCommitNotificationInfo((InternalCDOSession)session, branch, secondTimeStamp, firstTimeStamp, 3L);
      second.setSecurityImpact(CommitNotificationInfo.IMPACT_PERMISSIONS);
      implementation.handleCommitNotification(second);

      assertEquals("Both invalidations must retain independent permission markers", 0, permissionUpdates.get());
      implementation.installLockStateSnapshot(new LockStateSnapshotResult(3L, Collections.emptyList()));
      assertEquals("Snapshot-covered actions must perform both permission updates", 2, permissionUpdates.get());

      CDOID missingID = createMissingID();
      load = executor.submit(() -> implementation.getRevisionManager().request().lookupLoaderOnly().getRevision(missingID, branch.getHead()));
      assertNull("Revision loading must resume after every snapshot-covered marker closes", load.get(10, TimeUnit.SECONDS));
    }
    finally
    {
      session.options().setPermissionUpdater(originalUpdater);
      if (load != null)
      {
        load.cancel(true);
      }

      executor.shutdownNow();
      assertTrue("The revision-load worker did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
      transaction.close();
      session.close();
    }
  }

  public void testFailedLockSequenceCompletesQueuedSecurityInvalidation() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    CDOPermissionUpdater originalUpdater = session.options().getPermissionUpdater();
    CountDownLatch permissionUpdateCompleted = new CountDownLatch(1);
    session.options().setPermissionUpdater(new CDOPermissionUpdater()
    {
      @Override
      public Map<CDORevision, CDOPermission> updatePermissions(InternalCDOSession updaterSession, Set<InternalCDORevision> revisions)
      {
        permissionUpdateCompleted.countDown();
        return Collections.emptyMap();
      }
    });

    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<CDORevision> load = null;
    try
    {
      CDOBranch branch = transaction.getBranch();
      long previousTimeStamp = implementation.getLastUpdateTime();
      CommitNotificationInfo notification = createCommitNotificationInfo((InternalCDOSession)session, branch, previousTimeStamp + 10L, previousTimeStamp, 2L);
      notification.setSecurityImpact(CommitNotificationInfo.IMPACT_PERMISSIONS);
      implementation.handleCommitNotification(notification);

      implementation.enqueueLockChangeAsync(1L, () -> {
        throw new IllegalStateException("Injected lock-change failure"); //$NON-NLS-1$
      });

      assertEquals("A failed sequence must wait for its recovery snapshot", 1L, permissionUpdateCompleted.getCount()); //$NON-NLS-1$
      implementation.installLockStateSnapshot(new LockStateSnapshotResult(2L, Collections.emptyList()));
      assertTrue("A failed sequence must complete the queued security update", permissionUpdateCompleted.await(10, TimeUnit.SECONDS));

      CDOID missingID = createMissingID();
      load = executor.submit(() -> implementation.getRevisionManager().request().lookupLoaderOnly().getRevision(missingID, branch.getHead()));
      assertNull("Revision loading must continue after failure fallback closes its marker", load.get(10, TimeUnit.SECONDS));
    }
    finally
    {
      session.options().setPermissionUpdater(originalUpdater);
      if (load != null)
      {
        load.cancel(true);
      }

      executor.shutdownNow();
      assertTrue("The revision-load worker did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
      transaction.close();
      session.close();
    }
  }

  public void testSessionClosureReleasesLoadWaitingOnQueuedSecurityUpdate() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    session.options().setPassiveUpdateEnabled(true);
    CDOBranch branch = transaction.getBranch();
    long previousTimeStamp = implementation.getLastUpdateTime();
    CommitNotificationInfo notification = createCommitNotificationInfo((InternalCDOSession)session, branch, previousTimeStamp + 10L, previousTimeStamp, 2L);
    notification.setSecurityImpact(CommitNotificationInfo.IMPACT_PERMISSIONS);
    implementation.handleCommitNotification(notification);

    ExecutorService executor = Executors.newSingleThreadExecutor();
    CountDownLatch loadStarted = new CountDownLatch(1);
    Future<CDORevision> load = null;
    try
    {
      CDOID missingID = createMissingID();
      load = executor.submit(() -> {
        loadStarted.countDown();
        return implementation.getRevisionManager().request().lookupLoaderOnly().getRevision(missingID, branch.getHead());
      });
      assertTrue("The load worker did not start", loadStarted.await(10, TimeUnit.SECONDS));
      session.close();
      try
      {
        load.get(10, TimeUnit.SECONDS);
      }
      catch (ExecutionException expected)
      {
        // Closing the session releases a request waiting on its permission marker by deactivating the protocol.
      }
    }
    finally
    {
      if (load != null)
      {
        load.cancel(true);
      }

      executor.shutdownNow();
      assertTrue("The revision-load worker did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
      transaction.close();
      session.close();
    }
  }

  public void testInvalidationRevisionMutationSerializesWithSessionSyncExecAndLocalCommit() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOSessionImpl implementation = (CDOSessionImpl)session;
    InternalCDOSession internalSession = (InternalCDOSession)session;
    session.options().setPassiveUpdateEnabled(true);

    CDOBranch branch = transaction.getBranch();
    long previousTimeStamp = implementation.getLastUpdateTime();
    CountDownLatch revisionMutationEntered = new CountDownLatch(1);
    CountDownLatch releaseRevisionMutation = new CountDownLatch(1);
    BlockingRevision revision = new BlockingRevision(getModel1Package().getCompany(), revisionMutationEntered, releaseRevisionMutation);
    revision.setID(createMissingID());
    revision.setBranchPoint(branch.getPoint(previousTimeStamp));
    revision.setVersion(1);
    internalSession.getRevisionManager().internRevision(revision);
    revision.blockNextRevised();

    InternalCDORevision newRevision = new CDORevisionImpl(getModel1Package().getCompany());
    newRevision.setID(createMissingID());
    newRevision.setBranchPoint(branch.getPoint(previousTimeStamp + 10L));
    newRevision.setVersion(1);

    CDORevisionKey key = CDORevisionUtil.createRevisionKey(revision.getID(), branch, revision.getVersion());
    CDOCommitInfo commitInfo = internalSession.getCommitInfoManager().createCommitInfo(branch, previousTimeStamp + 10L, previousTimeStamp, "test", "test",
        new CDOCommitDataImpl(Collections.emptyList(), Collections.singletonList(newRevision), Collections.singletonList(key), Collections.emptyList()));
    InternalCDOSession.InvalidationData invalidationData = new InternalCDOSession.InvalidationData();
    invalidationData.setCommitInfo(commitInfo);

    ExecutorService executor = Executors.newFixedThreadPool(3);
    ExecutorService listenerExecutor = Executors.newSingleThreadExecutor();
    InternalCDORevisionCache cache = internalSession.getRevisionManager().getCache();
    CountDownLatch listenerSyncExecCompleted = new CountDownLatch(1);
    AtomicReference<Throwable> listenerFailure = new AtomicReference<>();
    IListener cacheListener = new IListener()
    {
      @Override
      public void notifyEvent(IEvent event)
      {
        Future<?> syncExec = listenerExecutor.submit(() -> {
          internalSession.syncExec(listenerSyncExecCompleted::countDown);
          return null;
        });

        try
        {
          syncExec.get(10, TimeUnit.SECONDS);
        }
        catch (Exception ex)
        {
          listenerFailure.set(ex);
          throw new IllegalStateException("The cache listener could not synchronize with the session", ex); //$NON-NLS-1$
        }
      }
    };
    cache.addListener(cacheListener);

    CountDownLatch syncExecAttempted = new CountDownLatch(1);
    CountDownLatch syncExecEntered = new CountDownLatch(1);
    CountDownLatch localCommitAttempted = new CountDownLatch(1);
    CountDownLatch localCommitStarted = new CountDownLatch(1);
    AtomicBoolean syncExecOverlappedRevisionMutation = new AtomicBoolean();
    AtomicReference<Object> localCommitToken = new AtomicReference<>();
    Future<?> invalidation = null;
    Future<?> syncExec = null;
    Future<Object> localCommit = null;
    try
    {
      invalidation = executor.submit(() -> internalSession.invalidate(invalidationData));
      assertTrue("The invalidation did not enter revision mutation", revisionMutationEntered.await(10, TimeUnit.SECONDS));

      syncExec = executor.submit(() -> {
        syncExecAttempted.countDown();
        internalSession.syncExec(() -> {
          syncExecOverlappedRevisionMutation.set(revision.isRevising());
          syncExecEntered.countDown();
          revision.setPermission(CDOPermission.READ);
        });
        return null;
      });

      localCommit = executor.submit(() -> {
        localCommitAttempted.countDown();
        Object token = internalSession.startLocalCommit();
        localCommitToken.set(token);
        localCommitStarted.countDown();
        return token;
      });

      assertTrue("The session sync operation did not start", syncExecAttempted.await(10, TimeUnit.SECONDS));
      assertTrue("The local commit operation did not start", localCommitAttempted.await(10, TimeUnit.SECONDS));
      assertFalse("syncExec must wait until revision mutation is complete", syncExecEntered.await(200, TimeUnit.MILLISECONDS));
      assertFalse("A local commit must not start during invalidation revision mutation", localCommitStarted.await(200, TimeUnit.MILLISECONDS));

      releaseRevisionMutation.countDown();
      invalidation.get(10, TimeUnit.SECONDS);
      syncExec.get(10, TimeUnit.SECONDS);
      Object token = localCommit.get(10, TimeUnit.SECONDS);
      internalSession.endLocalCommit(token);
      localCommitToken.set(null);

      assertFalse("Permission mutation overlapped revision mutation", syncExecOverlappedRevisionMutation.get());
      assertEquals(previousTimeStamp + 9L, revision.getRevised());
      assertEquals(CDOPermission.READ, revision.getPermission());
      assertTrue("The cache listener's sync operation did not complete", listenerSyncExecCompleted.await(10, TimeUnit.SECONDS));
      assertNull("The cache listener must run outside revision synchronization", listenerFailure.get());
    }
    finally
    {
      releaseRevisionMutation.countDown();
      cache.removeListener(cacheListener);
      executor.shutdownNow();
      assertTrue("The invalidation/synchronization workers did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS));
      listenerExecutor.shutdownNow();
      assertTrue("The cache-listener worker did not terminate", listenerExecutor.awaitTermination(10, TimeUnit.SECONDS));
      Object token = localCommitToken.getAndSet(null);
      if (token != null)
      {
        internalSession.endLocalCommit(token);
      }

      transaction.close();
      session.close();
    }
  }

  public void testCommitRunnableWaitsAfterItsOuterAccessIsReleased() throws Exception
  {
    CDOSession session1 = openSession();
    CDOTransaction transaction1 = session1.openTransaction();
    transaction1.options().setAutoReleaseLocksEnabled(false);
    transaction1.options().setLockNotificationEnabled(true);
    CDOResource resource = transaction1.createResource(getResourcePath("commitLockSequence"));
    Company notifiedCompany = getModel1Factory().createCompany();
    resource.getContents().add(notifiedCompany);
    transaction1.commit();

    CDOSession session2 = openSession();
    CDOTransaction transaction2 = session2.openTransaction(transaction1.getBranch());
    CountDownLatch notificationSubmitted = new CountDownLatch(1);
    CountDownLatch commitReturned = new CountDownLatch(1);
    CountDownLatch commitResultReceived = new CountDownLatch(1);
    CountDownLatch viewAccessAcquired = new CountDownLatch(1);
    AtomicReference<CDOCommitInfo> commitInfo = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicReference<CommitTransactionResult> result = new AtomicReference<>();
    Company newCompany = getModel1Factory().createCompany();
    CDOLockStateCache cache = ((InternalCDOSession)session1).getLockStateCache();
    InternalCDOSession internalSession1 = (InternalCDOSession)session1;
    CDOSessionProtocol originalProtocol = internalSession1.getSessionProtocol();
    Thread commitThread = null;
    Thread accessProbe = null;
    lockNotificationSubmitted = notificationSubmitted;
    internalSession1.setSessionProtocol(new DelegatingSessionProtocol(originalProtocol, null)
    {
      @Override
      public CommitTransactionResult commitTransaction(InternalCDOCommitContext context, OMMonitor monitor)
      {
        CommitTransactionResult commitResult = super.commitTransaction(context, monitor);
        if (commitResult.getLockModCount() > 0L)
        {
          result.set(commitResult);
          commitResultReceived.countDown();
        }

        return commitResult;
      }
    });

    try
    {
      synchronized (cache)
      {
        transaction2.lockObjects(Collections.singleton(CDOUtil.getCDOObject(notifiedCompany)), LockType.WRITE, DEFAULT_TIMEOUT, false);
        assertTrue("The earlier notification must reach the session handler", notificationSubmitted.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));

        commitThread = new Thread(() -> {
          try
          {
            Predicate<Long> retry = elapsed -> false;
            commitInfo.set(transaction1.commit((Runnable)() -> {
              resource.getContents().add(newCompany);
              CDOUtil.getCDOObject(newCompany).cdoWriteLock().lock();
            }, retry, null));
          }
          catch (Throwable ex)
          {
            failure.set(ex);
          }
          finally
          {
            commitReturned.countDown();
          }
        }, "nested-commit-lock-waiter"); //$NON-NLS-1$

        commitThread.start();

        assertTrue("The commit result was not received", commitResultReceived.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
        assertEquals(2L, result.get().getLockModCount());

        accessProbe = new Thread(() -> {
          try (Access access = ((InternalCDOView)transaction1).access())
          {
            viewAccessAcquired.countDown();
          }
          catch (Throwable ex)
          {
            failure.compareAndSet(null, ex);
          }
        }, "commit-access-probe"); //$NON-NLS-1$
        accessProbe.start();

        // The commit result is held behind the earlier notification; a competing Access acquisition proves the outer
        // Access was released.
        // This semantic handshake avoids JVM thread-state and stack-frame assumptions.
        assertTrue("View Access remained held while the commit waited for its earlier notification",
            viewAccessAcquired.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
        assertEquals(1L, commitReturned.getCount());
        assertEquals(0L, getCurrentLockModCount((InternalCDOSession)session1));
        accessProbe.join(TimeUnit.SECONDS.toMillis(5));
        assertFalse("The commit Access probe did not terminate", accessProbe.isAlive()); //$NON-NLS-1$
      }

      assertTrue(commitReturned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNull(failure.get());
      assertNotNull(commitInfo.get());
      assertEquals(2L, getCurrentLockModCount((InternalCDOSession)session1));
      assertEquals(transaction2.getLockOwner(),
          cache.getLockState(transaction1.getBranch(), CDOUtil.getCDOObject(notifiedCompany).cdoID()).getWriteLockOwner());
      assertEquals(transaction1.getLockOwner(), cache.getLockState(transaction1.getBranch(), CDOUtil.getCDOObject(newCompany).cdoID()).getWriteLockOwner());
    }
    finally
    {
      lockNotificationSubmitted = null;
      internalSession1.setSessionProtocol(originalProtocol);
      session2.close();
      session1.close();

      if (accessProbe != null)
      {
        accessProbe.join(TimeUnit.SECONDS.toMillis(5));
      }

      if (commitThread != null)
      {
        commitThread.join(TimeUnit.SECONDS.toMillis(5));
      }
    }
  }

  public void testLockStateHeldByDurableView() throws Exception
  {
    skipStoreWithoutDurableLocking();

    {
      CDOSession session1 = openSession();
      CDOTransaction tx1 = session1.openTransaction();
      tx1.enableDurableLocking();
      CDOResource res1 = tx1.createResource(getResourcePath("r1"));
      Company company1 = getModel1Factory().createCompany();
      res1.getContents().add(company1);
      tx1.commit();

      CDOUtil.getCDOObject(company1).cdoWriteLock().lock();
      waitForActiveLockNotifications();
      tx1.close();
      session1.close();
    }

    CDOSession session2 = openSession();
    CDOView controlView = session2.openView();
    CDOResource resource = controlView.getResource(getResourcePath("r1"));
    Company company1 = (Company)resource.getContents().get(0);
    CDOObject cdoObj = CDOUtil.getCDOObject(company1);
    assertEquals(true, cdoObj.cdoWriteLock().isLockedByOthers());
    assertEquals(true, cdoObj.cdoLockState().getWriteLockOwner().isDurableView());
    session2.close();
  }

  public void testLockStateTransientAndNew() throws Exception
  {
    Company company1 = getModel1Factory().createCompany();
    CDOObject cdoObj = CDOUtil.getCDOObject(company1);
    assertTransient(cdoObj);
    assertNull(cdoObj.cdoLockState());

    CDOSession session1 = openSession();
    CDOTransaction tx1 = session1.openTransaction();
    CDOResource res1 = tx1.createResource(getResourcePath("r1"));
    res1.getContents().add(company1);
    assertNew(cdoObj, tx1);
    assertNotNull(cdoObj.cdoLockState());

    res1.getContents().remove(company1);
    assertTransient(cdoObj);
    assertNull(cdoObj.cdoLockState());

    res1.getContents().add(company1);
    tx1.commit();
    assertClean(cdoObj, tx1);
    assertNotNull(cdoObj.cdoLockState());

    res1.getContents().remove(company1);
    assertTransient(cdoObj);
    assertNull(cdoObj.cdoLockState());

    session1.close();
  }

  public void testEventForNewObjects() throws Exception
  {
    CDOObject company = CDOUtil.getCDOObject(getModel1Factory().createCompany());
    assertTransient(company);
    assertNull(company.cdoLockState());

    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("r1"));
    resource.getContents().add(company);
    assertNew(company, transaction);

    TestListener2 listener = new TestListener2(CDOViewLocksChangedEvent.class).dump(true, false);
    transaction.addListener(listener);

    lockWrite(company);
    assertWriteLock(true, company);

    listener.waitFor(1);
    listener.clearEvents();

    unlockWrite(company);
    assertWriteLock(false, company);

    IEvent[] events = listener.waitFor(1);
    assertEquals(1, events.length);
    CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
    assertEquals(1, event.getLockDeltas().length);
    assertNotNull(event.getLockDeltas()[0]);
    assertEquals(1, event.getLockStates().length);
  }

  public void testNewObjectUnlockBookkeepingForAllLockTypes() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("newObjectUnlockBookkeeping"));

    TestListener2 listener = new TestListener2(CDOViewLocksChangedEvent.class);
    transaction.addListener(listener);

    try
    {
      for (LockType lockType : new LockType[] { LockType.READ, LockType.WRITE, LockType.OPTION })
      {
        Company company = getModel1Factory().createCompany();
        resource.getContents().add(company);

        CDOLock lock = getLock(company, lockType);
        assertTrue(lock.tryLock(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
        listener.waitFor(1);
        listener.clearEvents();

        lock.unlock();
        IEvent[] events = listener.waitFor(1);
        assertEquals(1, events.length);
        CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
        assertEquals(1, event.getLockDeltas().length);
        assertNotNull(event.getLockDeltas()[0]);
        assertEquals(1, event.getLockStates().length);
        listener.clearEvents();
      }
    }
    finally
    {
      transaction.close();
      session.close();
    }
  }

  public void testRecursiveNewObjectUnlockBookkeeping() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("recursiveNewObjectUnlockBookkeeping"));
    Company company = getModel1Factory().createCompany();
    Category parent = getModel1Factory().createCategory();
    Category child = getModel1Factory().createCategory();
    company.getCategories().add(parent);
    parent.getCategories().add(child);
    resource.getContents().add(company);
    CDOObject cdoCompany = CDOUtil.getCDOObject(company);

    TestListener2 listener = new TestListener2(CDOViewLocksChangedEvent.class);
    transaction.addListener(listener);

    try
    {
      transaction.lockObjects(Collections.singleton(cdoCompany), LockType.WRITE, DEFAULT_TIMEOUT, true);
      CDOViewLocksChangedEvent lockEvent = (CDOViewLocksChangedEvent)listener.waitFor(1)[0];
      assertEquals(3, lockEvent.getLockDeltas().length);
      assertEquals(3, lockEvent.getLockStates().length);

      listener.clearEvents();
      transaction.unlockObjects(Collections.singleton(cdoCompany), LockType.WRITE, true);
      CDOViewLocksChangedEvent unlockEvent = (CDOViewLocksChangedEvent)listener.waitFor(1)[0];
      assertEquals(3, unlockEvent.getLockDeltas().length);
      assertEquals(3, unlockEvent.getLockStates().length);
      assertNotNull(unlockEvent.getLockDeltas()[0]);
      assertNotNull(unlockEvent.getLockDeltas()[1]);
      assertNotNull(unlockEvent.getLockDeltas()[2]);
    }
    finally
    {
      transaction.close();
      session.close();
    }
  }

  public void testRepeatedNewObjectUnlockIsANoOp() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("repeatedNewObjectUnlock"));
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    CDOObject cdoCompany = CDOUtil.getCDOObject(company);

    TestListener2 listener = new TestListener2(CDOViewLocksChangedEvent.class);
    transaction.addListener(listener);

    try
    {
      transaction.lockObjects(Collections.singleton(cdoCompany), LockType.WRITE, DEFAULT_TIMEOUT, false);
      listener.waitFor(1);
      listener.clearEvents();

      transaction.unlockObjects(Collections.singleton(cdoCompany), LockType.WRITE, false);
      CDOViewLocksChangedEvent unlockEvent = (CDOViewLocksChangedEvent)listener.waitFor(1)[0];
      assertEquals(1, unlockEvent.getLockDeltas().length);
      assertEquals(1, unlockEvent.getLockStates().length);
      assertNotNull(unlockEvent.getLockDeltas()[0]);
      listener.clearEvents();

      transaction.unlockObjects(Collections.singleton(cdoCompany), LockType.WRITE, false);
      assertEquals(0, listener.getEvents().size());
    }
    finally
    {
      transaction.close();
      session.close();
    }
  }

  public void testCloseViewSameSession() throws Exception
  {
    CDOSession session1 = openSession();
    runCloseView(session1, session1);
  }

  public void testCloseViewDifferentSession() throws Exception
  {
    CDOSession session1 = openSession();
    CDOSession session2 = openSession();
    runCloseView(session1, session2);
  }

  private CommitNotificationInfo createCommitNotificationInfo(InternalCDOSession session, CDOBranch branch, long timeStamp, long previousTimeStamp,
      long lockModCount)
  {
    CommitNotificationInfo info = new CommitNotificationInfo();
    CDOCommitInfo commitInfo = session.getCommitInfoManager().createCommitInfo(branch, timeStamp, previousTimeStamp, "test", "test",
        new CDOCommitDataImpl(Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList()));
    info.setCommitInfo(commitInfo);
    info.setLockModCount(lockModCount);
    return info;
  }

  private void submitLockNotification(InternalCDOSession session, long lockModCount, CDOLockChangeInfo lockChangeInfo)
  {
    // Sequenced notifications are always submitted; the public method invokes the same handler with view notifications
    // enabled.
    session.handleLockNotification(lockModCount, lockChangeInfo, null, false);
  }

  private long getCurrentLockModCount(InternalCDOSession session) throws Exception
  {
    Method method = CDOSessionImpl.class.getDeclaredMethod("getCurrentLockModCount"); //$NON-NLS-1$
    method.setAccessible(true);
    return (long)method.invoke(session);
  }

  private void runCloseView(CDOSession session1, CDOSession session2) throws ConcurrentAccessException, CommitException, InterruptedException
  {
    CDOTransaction transaction1 = session1.openTransaction();
    CDOLockOwner lockOwner1 = transaction1.getLockOwner();
    CDOResource resource1 = transaction1.createResource(getResourcePath("r1"));

    CDOObject company1 = CDOUtil.getCDOObject(getModel1Factory().createCompany());
    resource1.getContents().add(company1);
    transaction1.commit();

    CDOView view2 = openViewWithLockNotifications(session2, transaction1.getBranch());

    @SuppressWarnings("unused")
    CDOObject company2 = view2.getObject(company1);

    TestListener2 listener2 = new TestListener2(CDOViewLocksChangedEvent.class).dump(true, false);
    view2.addListener(listener2);

    lockWrite(company1);
    listener2.waitFor(1);
    listener2.clearEvents();

    transaction1.close();
    IEvent[] events = listener2.waitFor(1);
    assertEquals(1, events.length);

    CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
    CDOLockDelta[] lockDeltas = event.getLockDeltas();
    assertEquals(1, lockDeltas.length);
    assertEquals(CDOLockDelta.Kind.REMOVED, lockDeltas[0].getKind());
    assertEquals(LockType.WRITE, lockDeltas[0].getType());
    assertEquals(lockOwner1, lockDeltas[0].getOldOwner());
    assertEquals(null, lockDeltas[0].getNewOwner());

    assertEquals(1, event.getLockStates().length);
  }

  private CDOView openViewWithLockNotifications(CDOSession session, CDOBranch branch)
  {
    CDOView view = branch != null ? session.openView(branch) : session.openView();
    view.options().setLockNotificationEnabled(true);
    return view;
  }

  private void sameBranchDifferentSession(boolean autoRelease) throws Exception
  {
    CDOSession session = openSession();
    CDOSession controlSession = openSession();
    CDOView controlView = openViewWithLockNotifications(controlSession, null);

    if (autoRelease)
    {
      withAutoRelease(session, controlView, true);
    }
    else
    {
      withoutAutoRelease(session, controlView, true);
    }

    controlSession.close();
    session.close();
  }

  private void sameBranchSameSession(boolean autoRelease) throws Exception
  {
    CDOSession session = openSession();
    CDOView controlView = openViewWithLockNotifications(session, null);

    if (autoRelease)
    {
      withAutoRelease(session, controlView, true);
    }
    else
    {
      withoutAutoRelease(session, controlView, true);
    }

    session.close();
  }

  private void differentBranchDifferentSession(boolean autoRelease) throws Exception
  {
    CDOSession session = openSession();
    CDOBranch subBranch = session.getBranchManager().getMainBranch().createBranch(getBranchName("sub1"));

    CDOSession controlSession = openSession();
    CDOView controlView = openViewWithLockNotifications(controlSession, subBranch);

    if (autoRelease)
    {
      withAutoRelease(session, controlView, false);
    }
    else
    {
      withoutAutoRelease(session, controlView, false);
    }

    controlSession.close();
    session.close();
  }

  private void differentBranchSameSession(boolean autoRelease) throws Exception
  {
    CDOSession session = openSession();
    CDOBranch subBranch = session.getBranchManager().getMainBranch().createBranch(getBranchName("sub2"));
    CDOView controlView = openViewWithLockNotifications(session, subBranch);

    if (autoRelease)
    {
      withAutoRelease(session, controlView, false);
    }
    else
    {
      withoutAutoRelease(session, controlView, false);
    }

    session.close();
  }

  private void withoutAutoRelease(CDOSession session, CDOView controlView, boolean sameBranch) throws Exception
  {
    TestListener2 controlViewListener = new TestListener2(CDOViewLocksChangedEvent.class).dump(true, false);
    controlView.addListener(controlViewListener);

    CDOTransaction transaction = session.openTransaction();
    transaction.options().setAutoReleaseLocksEnabled(false);

    CDOResource resource = transaction.getOrCreateResource(getResourcePath("r1"));
    TestListener2 transactionListener = new TestListener2(CDOViewLocksChangedEvent.class).dump(true, false);
    transaction.addListener(transactionListener);
    resource.getContents().clear();
    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();

    CDOObject cdoCompany = CDOUtil.getCDOObject(company);
    CDOObject cdoCompanyInControlView = null;
    if (sameBranch)
    {
      cdoCompanyInControlView = controlView.getObject(cdoCompany.cdoID());
    }

    /* Test write lock */

    cdoCompany.cdoWriteLock().lock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockedObject(cdoCompany, lockDeltas[0]);
      assertLockOwner(transaction, lockDeltas[0].getNewOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }
    else
    {
      sleep(100);
      assertEquals(0, controlViewListener.getEvents().size());
    }

    controlViewListener.clearEvents();
    cdoCompany.cdoWriteLock().unlock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockedObject(cdoCompany, lockDeltas[0]);
      assertLockOwner(transaction, lockDeltas[0].getOldOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }

    /* Test read lock */

    controlViewListener.clearEvents();
    cdoCompany.cdoReadLock().lock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockedObject(cdoCompany, lockDeltas[0]);
      assertLockOwner(transaction, lockDeltas[0].getNewOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }

    controlViewListener.clearEvents();
    cdoCompany.cdoReadLock().unlock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockOwner(transaction, lockDeltas[0].getOldOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }

    /* Test write option */

    controlViewListener.clearEvents();
    cdoCompany.cdoWriteOption().lock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockedObject(cdoCompany, lockDeltas[0]);
      assertLockOwner(transaction, lockDeltas[0].getNewOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }

    controlViewListener.clearEvents();
    cdoCompany.cdoWriteOption().unlock();
    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      assertEquals(1, events.length);

      CDOViewLocksChangedEvent event = (CDOViewLocksChangedEvent)events[0];
      assertLockOwner(transaction, event.getLockOwner());

      CDOLockDelta[] lockDeltas = event.getLockDeltas();
      assertEquals(1, lockDeltas.length);
      assertLockedObject(cdoCompany, lockDeltas[0]);
      assertLockOwner(transaction, lockDeltas[0].getOldOwner());
      assertEquals(cdoCompanyInControlView.cdoLockState(), event.getLockStates()[0]);
    }
  }

  private void withAutoRelease(CDOSession session, CDOView controlView, boolean sameBranch) throws Exception
  {
    TestListener2 controlViewListener = new TestListener2(CDOViewLocksChangedEvent.class).dump(true, true);
    controlView.addListener(controlViewListener);

    CDOTransaction transaction = session.openTransaction();
    transaction.options().setAutoReleaseLocksEnabled(true);

    CDOResource resource = transaction.getOrCreateResource(getResourcePath("r1"));
    resource.getContents().clear();

    Company company = getModel1Factory().createCompany();
    resource.getContents().add(company);
    transaction.commit();

    withAutoRelease(company, LockType.READ, transaction, controlViewListener, sameBranch);
    withAutoRelease(company, LockType.WRITE, transaction, controlViewListener, sameBranch);
    withAutoRelease(company, LockType.OPTION, transaction, controlViewListener, sameBranch);
  }

  private void withAutoRelease(Company company, LockType lockType, CDOTransaction transaction, TestListener2 controlViewListener, boolean sameBranch)
      throws Exception
  {
    CDOViewLocksChangedEvent event;
    CDOObject cdoCompany = CDOUtil.getCDOObject(company);
    company.setName(company.getName() + "x"); // Make object DIRTY.

    controlViewListener.clearEvents();

    switch (lockType)
    {
    case READ:
      cdoCompany.cdoReadLock().lock();
      break;

    case WRITE:
      cdoCompany.cdoWriteLock().lock();
      break;

    case OPTION:
      cdoCompany.cdoWriteOption().lock();
      break;
    }

    waitForActiveLockNotifications();

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      event = (CDOViewLocksChangedEvent)events[0];
      assertEquals(Collections.singleton(Operation.LOCK), event.getOperations());
      assertEquals(Collections.singleton(lockType), event.getLockTypes());
    }
    else
    {
      sleep(100);
      assertEquals(0, controlViewListener.getEvents().size());
    }

    controlViewListener.clearEvents();
    InternalSession transactionServerSession = serverSession(transaction.getSession());
    long lockModCount = transactionServerSession.getLockModCount();
    transaction.commit();
    assertEquals(lockModCount + 1, transactionServerSession.getLockModCount());

    if (sameBranch)
    {
      IEvent[] events = controlViewListener.waitFor(1);
      event = (CDOViewLocksChangedEvent)events[0];
      assertEquals(Collections.singleton(Operation.UNLOCK), event.getOperations());
      assertEquals(Collections.singleton(lockType), event.getLockTypes());
    }
    else
    {
      sleep(100);
      assertEquals(0, controlViewListener.getEvents().size());
    }
  }

  private void awaitSuccessfulRecovery(CDOTransaction transaction, RecoveryProtocol protocol, CDOID probeID) throws Exception
  {
    protocol.recoveryBarrierID = probeID;
    AtomicReference<Throwable> failure = new AtomicReference<>();
    CountDownLatch returned = new CountDownLatch(1);

    Thread barrier = new Thread(() -> {
      try
      {
        transaction.refreshLockStates(Collections.singleton(probeID), null);
      }
      catch (Throwable ex)
      {
        failure.set(ex);
      }
      finally
      {
        returned.countDown();
      }
    }, "lock-recovery-query-barrier"); //$NON-NLS-1$

    barrier.start();

    assertTrue("The recovery completion query did not reach the server", //$NON-NLS-1$
        protocol.recoveryBarrierQueryRequested.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
    protocol.snapshotResponseRelease.countDown();
    assertTrue("The recovery completion query did not return", returned.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
    barrier.join(TimeUnit.SECONDS.toMillis(5));
    assertFalse("The recovery completion query thread did not stop", barrier.isAlive()); //$NON-NLS-1$
    assertNull("The authoritative recovery or query failed", failure.get()); //$NON-NLS-1$
  }

  private static CDOLock getLock(Company company, LockType lockType)
  {
    switch (lockType)
    {
    case READ:
      return CDOUtil.getCDOObject(company).cdoReadLock();

    case WRITE:
      return CDOUtil.getCDOObject(company).cdoWriteLock();

    case OPTION:
      return CDOUtil.getCDOObject(company).cdoWriteOption();

    default:
      throw new IllegalArgumentException("Unsupported lock type: " + lockType); //$NON-NLS-1$
    }
  }

  private static List<CDOID> getLockStateIDs(Collection<? extends CDOLockState> lockStates)
  {
    List<CDOID> ids = new ArrayList<>(lockStates.size());

    for (CDOLockState lockState : lockStates)
    {
      ids.add(CDOIDUtil.getCDOID(lockState.getID()));
    }

    return ids;
  }

  private static LockStateQueryCapture findQuery(List<LockStateQueryCapture> queries, CDOID firstID, CDOID secondID)
  {
    for (LockStateQueryCapture query : queries)
    {
      boolean hasFirstID = false;
      boolean hasSecondID = false;

      for (CDOLockState lockState : query.result.getLockStates())
      {
        hasFirstID |= firstID.equals(lockState.getID());
        hasSecondID |= secondID.equals(lockState.getID());
      }

      if (hasFirstID && hasSecondID && query.ids.contains(firstID) && query.ids.contains(secondID))
      {
        return query;
      }
    }

    return null;
  }

  private static CDOLockState findLockState(LockStateSnapshotResult snapshot, CDOID id)
  {
    for (CDOLockState lockState : snapshot.getLockStates())
    {
      if (id.equals(lockState.getID()))
      {
        return lockState;
      }
    }

    return null;
  }

  private static CDOLockState getServerLockState(CDOSession session, CDOBranch branch, CDOID id)
  {
    LockStateQueryResult result = ((InternalCDOSession)session).getSessionProtocol().getLockStates3(branch.getID(), Collections.singleton(id), 0);

    for (CDOLockState lockState : result.getLockStates())
    {
      if (id.equals(lockState.getID()))
      {
        return lockState;
      }
    }

    return null;
  }

  private static boolean isLockDeltaFor(CDOLockDelta delta, CDOID id)
  {
    Object target = delta.getTarget();
    return id.equals(target) || target instanceof CDOIDAndBranch && id.equals(((CDOIDAndBranch)target).getID());
  }

  private static boolean waitUntilInactive(CDOSession session, long timeout) throws InterruptedException
  {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);

    while (LifecycleUtil.isActive(session) && System.nanoTime() < deadline)
    {
      Thread.yield();
    }

    return !LifecycleUtil.isActive(session);
  }

  private static CDOLockOwner findWriteLockOwner(LockStateQueryCapture query, CDOID id)
  {
    for (CDOLockState lockState : query.result.getLockStates())
    {
      if (id.equals(lockState.getID()))
      {
        return lockState.getWriteLockOwner();
      }
    }

    return null;
  }

  private static CDOLockState getCachedLockState(CDOLockStateCache cache, CDOBranch branch, CDOID id)
  {
    AtomicReference<CDOLockState> result = new AtomicReference<>();
    cache.getLockStates(branch, Collections.singleton(id), false, result::set);
    return result.get();
  }

  private static void assertNoLockOwners(CDOLockState lockState)
  {
    assertTrue("The recovered lock state must not retain READ owners", //$NON-NLS-1$
        lockState == null || lockState.getReadLockOwners().isEmpty());
    assertTrue("The recovered lock state must not retain a WRITE owner", //$NON-NLS-1$
        lockState == null || lockState.getWriteLockOwner() == null);
    assertTrue("The recovered lock state must not retain an OPTION owner", //$NON-NLS-1$
        lockState == null || lockState.getWriteOptionOwner() == null);
  }

  private static void awaitPendingLockStateQuery(CDOSessionImpl session, long baseline) throws Exception
  {
    Field sequencerField = CDOSessionImpl.class.getDeclaredField("lockChangeSequencer"); //$NON-NLS-1$
    sequencerField.setAccessible(true);
    Object sequencer = sequencerField.get(session);
    Field actionsField = sequencer.getClass().getDeclaredField("pendingBaselineActions"); //$NON-NLS-1$
    actionsField.setAccessible(true);

    synchronized (sequencer)
    {
      @SuppressWarnings("unchecked")
      Map<Long, ?> actions = (Map<Long, ?>)actionsField.get(sequencer);
      long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DEFAULT_TIMEOUT);

      while (!actions.containsKey(baseline))
      {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0L)
        {
          throw new AssertionError("Timed out waiting for accepted lock-state query baseline " + baseline); //$NON-NLS-1$
        }

        TimeUnit.NANOSECONDS.timedWait(sequencer, remaining);
      }
    }
  }

  private static CDOID createMissingID()
  {
    return CDOIDUtil.createLong(TEST_LONG_ID.getAndDecrement());
  }

  public static void assertLockedObject(CDOObject expected, CDOLockDelta actual)
  {
    Object lockedObject = actual.getTarget();
    if (lockedObject instanceof CDOIDAndBranch)
    {
      CDOIDAndBranch idAndBranch = (CDOIDAndBranch)lockedObject;
      assertEquals(expected.cdoID(), idAndBranch.getID());
      assertEquals(expected.cdoView().getBranch().getID(), idAndBranch.getBranch().getID());
    }
    else if (lockedObject instanceof CDOID)
    {
      assertEquals(expected.cdoID(), lockedObject);
    }
  }

  public static void assertLockOwner(CDOView expected, CDOLockOwner actual)
  {
    CDOLockOwner lockOwner = expected == null ? null : expected.getLockOwner();
    assertEquals(lockOwner, actual);
  }

  /**
   * @author Eike Stepper
   */
  private static final class DelayingLockStateQueryProtocol extends DelegatingSessionProtocol
  {
    private final CountDownLatch captured;

    private final CountDownLatch release;

    private final List<LockStateQueryResult> queryResults = new ArrayList<>();

    private Collection<CDOID> queryIDs;

    private int queryBranchID;

    private LockStateQueryResult firstResult;

    public DelayingLockStateQueryProtocol(CDOSessionProtocol delegate, CountDownLatch captured, CountDownLatch release)
    {
      super(delegate, null);
      this.captured = captured;
      this.release = release;
    }

    @Override
    public LockStateQueryResult getLockStates3(int branchID, Collection<CDOID> ids, int depth)
    {
      queryBranchID = branchID;
      queryIDs = new ArrayList<>(ids);
      LockStateQueryResult result = super.getLockStates3(branchID, ids, depth);

      synchronized (queryResults)
      {
        queryResults.add(result);
        if (firstResult == null)
        {
          firstResult = result;
        }
      }

      if (firstResult == result)
      {
        captured.countDown();

        try
        {
          if (!release.await(1, TimeUnit.MINUTES))
          {
            throw new IllegalStateException("The captured query response was not released"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(ex);
        }
      }

      return result;
    }

    private LockStateQueryResult getFirstResult()
    {
      return firstResult;
    }

    private List<LockStateQueryResult> getQueryResults()
    {
      synchronized (queryResults)
      {
        return new ArrayList<>(queryResults);
      }
    }

    private Collection<CDOID> getQueryIDs()
    {
      return queryIDs;
    }

    private int getQueryBranchID()
    {
      return queryBranchID;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class CapturingLockStateQueryProtocol extends DelegatingSessionProtocol
  {
    private final List<LockStateQueryCapture> queries = Collections.synchronizedList(new ArrayList<>());

    public CapturingLockStateQueryProtocol(CDOSessionProtocol delegate)
    {
      super(delegate, null);
    }

    @Override
    public LockStateQueryResult getLockStates3(int branchID, Collection<CDOID> ids, int depth)
    {
      LockStateQueryResult result = super.getLockStates3(branchID, ids, depth);
      queries.add(new LockStateQueryCapture(new ArrayList<>(ids), branchID, result));
      return result;
    }

    private List<LockStateQueryCapture> getQueries()
    {
      synchronized (queries)
      {
        return new ArrayList<>(queries);
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class LockStateQueryCapture
  {
    private final Collection<CDOID> ids;

    private final int branchID;

    private final LockStateQueryResult result;

    public LockStateQueryCapture(Collection<CDOID> ids, int branchID, LockStateQueryResult result)
    {
      this.ids = ids;
      this.branchID = branchID;
      this.result = result;
    }
  }

  /**
   * A revision that pauses one validity-boundary update for synchronization tests.
   *
   * @author Eike Stepper
   */
  private static final class BlockingRevision extends CDORevisionImpl
  {
    private final CountDownLatch entered;

    private final CountDownLatch release;

    private final AtomicBoolean blockNextRevised = new AtomicBoolean();

    private volatile boolean revising;

    public BlockingRevision(EClass eClass, CountDownLatch entered, CountDownLatch release)
    {
      super(eClass);
      this.entered = entered;
      this.release = release;
    }

    public void blockNextRevised()
    {
      blockNextRevised.set(true);
    }

    public boolean isRevising()
    {
      return revising;
    }

    @Override
    public void setRevised(long revised)
    {
      if (blockNextRevised.compareAndSet(true, false))
      {
        revising = true;
        entered.countDown();
        try
        {
          if (!release.await(10, TimeUnit.SECONDS))
          {
            throw new IllegalStateException("Revision mutation was not released"); //$NON-NLS-1$
          }

          super.setRevised(revised);
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(ex);
        }
        finally
        {
          revising = false;
        }

        return;
      }

      super.setRevised(revised);
    }
  }

  /**
   * Counts real protocol operations and exposes the authoritative snapshot boundary used by the recovery tests.
   *
   * @author Eike Stepper
   */
  private static final class RecoveryProtocol extends DelegatingSessionProtocol
  {
    private final CountDownLatch snapshotRequested = new CountDownLatch(1);

    private final CountDownLatch commitResultReceived = new CountDownLatch(1);

    private final CountDownLatch queryRequested = new CountDownLatch(1);

    private final CountDownLatch recoveryBarrierQueryRequested = new CountDownLatch(1);

    private final AtomicInteger snapshotCalls = new AtomicInteger();

    private final AtomicInteger lockCalls = new AtomicInteger();

    private final AtomicInteger unlockCalls = new AtomicInteger();

    private final AtomicInteger queryCalls = new AtomicInteger();

    private volatile CDOID recoveryBarrierID;

    private volatile CountDownLatch snapshotResponseRelease;

    private final AtomicInteger commitCalls = new AtomicInteger();

    private final AtomicReference<CommitTransactionResult> commitResult = new AtomicReference<>();

    private final AtomicReference<LockObjectsResult> lockResult = new AtomicReference<>();

    private final AtomicReference<UnlockObjectsResult> unlockResult = new AtomicReference<>();

    private final AtomicReference<LockStateQueryResult> queryResult = new AtomicReference<>();

    private volatile CountDownLatch releaseNotifications;

    private volatile RuntimeException snapshotFailure;

    public RecoveryProtocol(CDOSessionProtocol delegate, CountDownLatch releaseNotifications)
    {
      super(delegate, null);
      this.releaseNotifications = releaseNotifications;
    }

    @Override
    public LockStateSnapshotResult getLockStateSnapshot()
    {
      snapshotCalls.incrementAndGet();
      snapshotRequested.countDown();

      CountDownLatch release = releaseNotifications;
      if (release != null)
      {
        release.countDown();
      }

      CountDownLatch responseRelease = snapshotResponseRelease;
      if (responseRelease != null)
      {
        try
        {
          if (!responseRelease.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS))
          {
            throw new IllegalStateException("The test did not release the recovery snapshot response"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(ex);
        }
      }

      RuntimeException failure = snapshotFailure;
      if (failure != null)
      {
        throw failure;
      }

      return super.getLockStateSnapshot();
    }

    @Override
    public LockStateQueryResult getLockStates3(int branchID, Collection<CDOID> ids, int depth)
    {
      queryCalls.incrementAndGet();

      if (recoveryBarrierID != null && ids.contains(recoveryBarrierID))
      {
        recoveryBarrierQueryRequested.countDown();
      }

      LockStateQueryResult result = super.getLockStates3(branchID, ids, depth);
      queryResult.set(result);
      queryRequested.countDown();
      return result;
    }

    @Override
    public LockObjectsResult lockObjects2(List<CDORevisionKey> revisionKeys, int viewID, CDOBranch viewedBranch, LockType lockType, boolean recursive,
        long timeout) throws InterruptedException
    {
      lockCalls.incrementAndGet();
      LockObjectsResult result = super.lockObjects2(revisionKeys, viewID, viewedBranch, lockType, recursive, timeout);
      lockResult.set(result);
      return result;
    }

    @Override
    public UnlockObjectsResult unlockObjects2(CDOView view, Collection<CDOID> objectIDs, LockType lockType, boolean recursive)
    {
      unlockCalls.incrementAndGet();
      UnlockObjectsResult result = super.unlockObjects2(view, objectIDs, lockType, recursive);
      unlockResult.set(result);
      return result;
    }

    @Override
    public CommitTransactionResult commitTransaction(InternalCDOCommitContext context, OMMonitor monitor)
    {
      commitCalls.incrementAndGet();
      CommitTransactionResult result = super.commitTransaction(context, monitor);
      commitResult.set(result);
      commitResultReceived.countDown();
      return result;
    }
  }
}
