/*
 * Copyright (c) 2009-2016, 2018-2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 *    Simon McDuff - bug 226778
 *    Simon McDuff - bug 230832
 *    Simon McDuff - bug 233490
 *    Simon McDuff - bug 213402
 *    Victor Roldan Betancort - maintenance
 *    Christian W. Damus (CEA LIST) - bug 418454
 */
package org.eclipse.emf.internal.cdo.session;

import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.CDOCommonView;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOChangeKind;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoManager;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDGenerator;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.lob.CDOLobInfo;
import org.eclipse.emf.cdo.common.lob.CDOLobStore;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockDelta;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol.CommitNotificationInfo;
import org.eclipse.emf.cdo.common.revision.CDOCollectionLoadingConfig;
import org.eclipse.emf.cdo.common.revision.CDOCollectionLoadingConfigResolver;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDOListResolver;
import org.eclipse.emf.cdo.common.revision.CDORevisable;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOAddFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOClearFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDeltaVisitor;
import org.eclipse.emf.cdo.common.revision.delta.CDOListFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOMoveFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORemoveFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOSetFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOUnsetFeatureDelta;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.common.util.CDOCommonUtil;
import org.eclipse.emf.cdo.common.util.CDOPackageNotFoundException;
import org.eclipse.emf.cdo.common.util.RepositoryStateChangedEvent;
import org.eclipse.emf.cdo.common.util.RepositoryTypeChangedEvent;
import org.eclipse.emf.cdo.internal.common.commit.CDOChangeSetImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDOMoveFeatureDeltaImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDOSetFeatureDeltaImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDOSingleValueFeatureDeltaImpl;
import org.eclipse.emf.cdo.session.CDORepositoryInfo;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.session.CDOSessionLocksChangedEvent;
import org.eclipse.emf.cdo.session.CDOSessionPermissionsChangedEvent;
import org.eclipse.emf.cdo.session.CDOUserInfoManager;
import org.eclipse.emf.cdo.session.remote.CDORemoteSessionManager;
import org.eclipse.emf.cdo.spi.common.CDOLobStoreImpl;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranch;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager;
import org.eclipse.emf.cdo.spi.common.commit.CDORevisionAvailabilityInfo;
import org.eclipse.emf.cdo.spi.common.commit.InternalCDOCommitInfoManager;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageRegistry;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageUnit;
import org.eclipse.emf.cdo.spi.common.revision.CDOFeatureDeltaVisitorImpl;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionCache;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager;
import org.eclipse.emf.cdo.spi.common.revision.PointerCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.SyntheticCDORevision;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.view.CDOFetchRuleManager;
import org.eclipse.emf.cdo.view.CDOView;

import org.eclipse.emf.internal.cdo.analyzer.NOOPFetchRuleManager;
import org.eclipse.emf.internal.cdo.bundle.OM;
import org.eclipse.emf.internal.cdo.messages.Messages;
import org.eclipse.emf.internal.cdo.object.CDOFactoryImpl;
import org.eclipse.emf.internal.cdo.session.remote.CDORemoteSessionManagerImpl;
import org.eclipse.emf.internal.cdo.util.AbstractLocksChangedEvent;
import org.eclipse.emf.internal.cdo.util.CDOExceptionUtil;
import org.eclipse.emf.internal.cdo.util.ExtensionRegistryBootstrap;
import org.eclipse.emf.internal.cdo.view.CDOViewImpl;

import org.eclipse.net4j.util.AdapterUtil;
import org.eclipse.net4j.util.ObjectUtil;
import org.eclipse.net4j.util.ReflectUtil.ExcludeFromDump;
import org.eclipse.net4j.util.RunnableWithException;
import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.collection.Entity;
import org.eclipse.net4j.util.concurrent.ConcurrencyUtil;
import org.eclipse.net4j.util.concurrent.RunnableWithName;
import org.eclipse.net4j.util.container.ContainerElementList;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.container.IManagedContainerProvider;
import org.eclipse.net4j.util.event.Event;
import org.eclipse.net4j.util.event.EventUtil;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.event.Notifier;
import org.eclipse.net4j.util.io.IOUtil;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.OMPlatform;
import org.eclipse.net4j.util.om.log.OMLogger;
import org.eclipse.net4j.util.om.trace.ContextTracer;
import org.eclipse.net4j.util.options.OptionsEvent;
import org.eclipse.net4j.util.registry.HashMapRegistry;
import org.eclipse.net4j.util.registry.IRegistry;
import org.eclipse.net4j.util.security.IPasswordCredentialsProvider;
import org.eclipse.net4j.util.security.operations.AuthorizableOperation;

import org.eclipse.emf.common.util.ECollections;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.spi.cdo.CDOOperationAuthorizer;
import org.eclipse.emf.spi.cdo.CDOPermissionUpdater;
import org.eclipse.emf.spi.cdo.CDOPermissionUpdater2;
import org.eclipse.emf.spi.cdo.CDOPermissionUpdater3;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.LockStateSnapshotResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.MergeDataResult;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.RefreshSessionResult;
import org.eclipse.emf.spi.cdo.InternalCDOLockChangeCompletion;
import org.eclipse.emf.spi.cdo.InternalCDOLockStateCache;
import org.eclipse.emf.spi.cdo.InternalCDORemoteSessionManager;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOSessionInvalidationEvent;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOView;
import org.eclipse.emf.spi.cdo.InternalCDOView.ViewInvalidationData;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Method;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * @author Eike Stepper
 */
public abstract class CDOSessionImpl extends CDOTransactionContainerImpl implements InternalCDOSession, IManagedContainerProvider
{
  private static final ContextTracer TRACER = new ContextTracer(OM.DEBUG_SESSION, CDOSessionImpl.class);

  private static final boolean DEFAULT_GENERATED_PACKAGE_EMULATION_ENABLED = OMPlatform.INSTANCE
      .isProperty("org.eclipse.emf.internal.cdo.session.CDOSessionImpl.DEFAULT_GENERATED_PACKAGE_EMULATION_ENABLED");

  private static final boolean DEBUG_INVALIDATION = OMPlatform.INSTANCE.isProperty( //
      "org.eclipse.emf.internal.cdo.session.CDOSessionImpl.DEBUG_INVALIDATION");

  private static final boolean DISABLE_UNRELIABLE_PERMISSION_WARNING = OMPlatform.INSTANCE.isProperty( //
      "org.eclipse.emf.internal.cdo.session.CDOSessionImpl.DISABLE_UNRELIABLE_PERMISSION_WARNING");

  private ExceptionHandler exceptionHandler;

  private CDOIDGenerator idGenerator;

  private InternalCDOPackageRegistry packageRegistry;

  private InternalCDOBranchManager branchManager;

  private InternalCDORevisionManager revisionManager;

  private InternalCDOCommitInfoManager commitInfoManager;

  private CDOUserInfoManager userInfoManager;

  private InternalCDOLockStateCache lockStateCache;

  private final LockChangeSequencer lockChangeSequencer = new LockChangeSequencer();

  private final Object lockResyncLifecycleLock = new Object();

  private CDOSessionProtocol sessionProtocol;

  @ExcludeFromDump
  private IListener sessionProtocolListener = new LifecycleEventAdapter()
  {
    @Override
    protected void onDeactivated(ILifecycle lifecycle)
    {
      sessionProtocolDeactivated();
    }
  };

  private int sessionID;

  private String userID;

  @ExcludeFromDump
  private byte[] oneTimeLoginToken;

  @ExcludeFromDump
  private byte[] recoveryToken;

  private long openingTime;

  private long lastUpdateTime;

  @ExcludeFromDump
  private LastUpdateTimeLock lastUpdateTimeLock = new LastUpdateTimeLock();

  private CDOSession.Options options = createOptions();

  private final IRegistry<String, Object> properties = new HashMapRegistry.AutoCommit<>();

  private final SessionInvalidator invalidator = new SessionInvalidator();

  private CDORepositoryInfo repositoryInfo;

  /**
   * Latest repository policy snapshot for local planning; it is not consistency state.
   */
  private volatile CDOCollectionLoadingConfig repositoryCollectionLoadingConfig;

  private final CDOCollectionLoadingResolver collectionLoadingResolver = new CDOCollectionLoadingResolver(this);

  private final CDOCollectionLoadingConfigResolver collectionLoadingConfigResolver = new CDOCollectionLoadingConfigResolver();

  private CDOFetchRuleManager fetchRuleManager;

  private boolean loginPeek;

  private boolean mainBranchLocal;

  private IPasswordCredentialsProvider credentialsProvider;

  private InternalCDORemoteSessionManager remoteSessionManager;

  private SessionOperationAuthorizerRegistry operationAuthorizerRegistry;

  private Map<String, Entity> clientEntities = Collections.emptyMap();

  /**
   * A map to track for every object that was committed since this session's last refresh, onto what CDOBranchPoint it
   * was committed. (Used only for sticky transactions, see bug 290032 - Sticky views.)
   */
  private Map<CDOID, CDOBranchPoint> committedSinceLastRefresh = CDOIDUtil.createMap();

  private final IListener viewOptionsListener = new IListener()
  {
    @Override
    public void notifyEvent(IEvent event)
    {
      if (event instanceof CDOCommonView.Options.LockNotificationEvent)
      {
        recomputeViewsWithLockNotification();
      }
    }
  };

  static
  {
    ExtensionRegistryBootstrap.init();
  }

  public CDOSessionImpl()
  {
  }

  @Override
  public IManagedContainer getContainer()
  {
    return IManagedContainer.INSTANCE;
  }

  @Override
  public ExecutorService getExecutorService()
  {
    return ConcurrencyUtil.getExecutorService(sessionProtocol);
  }

  @Override
  public CDORepositoryInfo getRepositoryInfo()
  {
    return repositoryInfo;
  }

  @Override
  public void setRepositoryInfo(CDORepositoryInfo repositoryInfo)
  {
    this.repositoryInfo = repositoryInfo;
  }

  @Override
  public int getSessionID()
  {
    return sessionID;
  }

  @Override
  public void setSessionID(int sessionID)
  {
    int oldSessionID = this.sessionID;
    this.sessionID = sessionID;

    if (oldSessionID != 0 && oldSessionID != sessionID)
    {
      for (InternalCDOView view : getViews())
      {
        view.sessionIDChanged();
      }
    }
  }

  @Override
  public String getUserID()
  {
    return userID;
  }

  @Override
  public void setUserID(String userID)
  {
    this.userID = userID;
  }

  public byte[] getOneTimeLoginToken()
  {
    return oneTimeLoginToken;
  }

  @Override
  public void setOneTimeLoginToken(byte[] oneTimeLoginToken)
  {
    this.oneTimeLoginToken = oneTimeLoginToken;
  }

  /**
   * Returns the bounded bearer token used to authorize recovery of this session's server-side incarnation.
   *
   * @return the recovery token, or {@code null} before the session has been opened
   */
  public byte[] getRecoveryToken()
  {
    return recoveryToken;
  }

  /**
   * Sets the bounded bearer token used to authorize recovery of this session's server-side incarnation.
   *
   * @param recoveryToken the recovery token, or {@code null}
   */
  public void setRecoveryToken(byte[] recoveryToken)
  {
    this.recoveryToken = recoveryToken;
  }

  @Override
  public ExceptionHandler getExceptionHandler()
  {
    return exceptionHandler;
  }

  @Override
  public void setExceptionHandler(ExceptionHandler exceptionHandler)
  {
    checkInactive();
    this.exceptionHandler = exceptionHandler;
  }

  @Override
  public CDOIDGenerator getIDGenerator()
  {
    return idGenerator;
  }

  @Override
  public void setIDGenerator(CDOIDGenerator idGenerator)
  {
    checkInactive();
    this.idGenerator = idGenerator;
  }

  @Override
  public InternalCDOPackageRegistry getPackageRegistry()
  {
    return packageRegistry;
  }

  @Override
  public void setPackageRegistry(InternalCDOPackageRegistry packageRegistry)
  {
    this.packageRegistry = packageRegistry;
    collectionLoadingConfigResolver.clearModelCache();
  }

  /**
   * Returns the latest repository policy snapshot received from the server for local planning.
   *
   * @return the latest snapshot, or {@code null} before synchronization or when the repository has no policy
   */
  public CDOCollectionLoadingConfig getRepositoryCollectionLoadingConfig()
  {
    return repositoryCollectionLoadingConfig;
  }

  /**
   * Installs the latest repository policy snapshot received from the server.
   *
   * @param config the repository policy snapshot, or {@code null}
   */
  public void setRepositoryCollectionLoadingConfig(CDOCollectionLoadingConfig config)
  {
    repositoryCollectionLoadingConfig = config;
  }

  /**
   * Resolves a materialized feature using the current session policy, repository snapshot, and annotations.
   *
   * @param feature the materialized structural feature
   * @return the effective chunk configuration, or {@code null} when modern partial collection loading is disabled
   */
  public CDOCollectionLoadingConfig.ChunkConfig resolveCollectionLoadingConfig(EStructuralFeature feature)
  {
    CDOCollectionLoadingConfig sessionConfig = options().getCollectionLoadingConfig();
    return collectionLoadingConfigResolver.resolve(sessionConfig, repositoryCollectionLoadingConfig, feature);
  }

  @Override
  public InternalCDOBranchManager getBranchManager()
  {
    return branchManager;
  }

  @Override
  public void setBranchManager(InternalCDOBranchManager branchManager)
  {
    checkInactive();
    this.branchManager = branchManager;
  }

  @Override
  public InternalCDORevisionManager getRevisionManager()
  {
    return revisionManager;
  }

  @Override
  public void setRevisionManager(InternalCDORevisionManager revisionManager)
  {
    checkInactive();
    this.revisionManager = revisionManager;
  }

  @Override
  public InternalCDOCommitInfoManager getCommitInfoManager()
  {
    return commitInfoManager;
  }

  @Override
  public void setCommitInfoManager(InternalCDOCommitInfoManager commitInfoManager)
  {
    checkInactive();
    this.commitInfoManager = commitInfoManager;
  }

  @Override
  public CDOUserInfoManager getUserInfoManager()
  {
    return userInfoManager;
  }

  @Override
  public void setUserInfoManager(CDOUserInfoManager userInfoManager)
  {
    checkInactive();
    this.userInfoManager = userInfoManager;
  }

  @Override
  public InternalCDOLockStateCache getLockStateCache()
  {
    return lockStateCache;
  }

  /**
   * This method is required for reflective access from org.eclipse.emf.cdo.tests.general.LockingNotificationsTest!
   */
  long getCurrentLockModCount()
  {
    return lockChangeSequencer.getCurrentLockModCount();
  }

  @Override
  public void sequenceLockChange(long lockModCount, Runnable action, Runnable snapshotCoveredAction, boolean wait)
  {
    if (wait)
    {
      LockChangeSequencer.Completion completion = lockChangeSequencer.enqueue(lockModCount, action, snapshotCoveredAction);

      if (lockChangeSequencer.isSuspended())
      {
        getExecutorService().submit(lockChangeSequencer::drain);
        lockChangeSequencer.awaitCompletion(lockModCount, completion);
        return;
      }

      try
      {
        assertNoViewAccessHeld();
      }
      catch (IllegalStateException ex)
      {
        getExecutorService().submit(lockChangeSequencer::drain);
        throw ex;
      }

      lockChangeSequencer.awaitCompletion(lockModCount, completion);
    }
    else
    {
      lockChangeSequencer.enqueue(lockModCount, action, snapshotCoveredAction);
      lockChangeSequencer.drain();
    }
  }

  @Override
  public void enqueueLockChange(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    enqueueLockChangeWithCompletion(lockModCount, action, snapshotCoveredAction);
  }

  @Override
  public InternalCDOLockChangeCompletion enqueueLockChangeWithCompletion(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    return lockChangeSequencer.enqueue(lockModCount, action, snapshotCoveredAction);
  }

  /**
   * Enqueues a lock change and schedules the drainer on the session executor.
   * <p>
   * Called directly from tests!
   *
   * @param lockModCount the positive server lock modification count
   * @param action the cache and event update for this count
   */
  public void enqueueLockChangeAsync(long lockModCount, Runnable action)
  {
    enqueueLockChangeAsync(lockModCount, action, null);
  }

  /**
   * Enqueues a lock change and schedules its drainer on the session executor, optionally supplying an action that
   * reconciles the change after snapshot recovery has covered its modification count.
   *
   * @param lockModCount the positive server lock modification count
   * @param action the cache and event update for this count
   * @param snapshotCoveredAction the optional snapshot reconciliation action
   */
  public void enqueueLockChangeAsync(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    lockChangeSequencer.enqueue(lockModCount, action, snapshotCoveredAction);
    getExecutorService().submit(lockChangeSequencer::drain);
  }

  @Override
  public boolean enqueueLockStateQuery(long lockModCount, Runnable action)
  {
    return enqueueLockStateQuery(lockModCount, action, null);
  }

  @Override
  public boolean enqueueLockStateQuery(long lockModCount, Runnable action, CompletableFuture<Boolean> completion)
  {
    if (lockModCount == CDOSessionProtocol.UNSPECIFIED_LOCK_MOD_COUNT)
    {
      try
      {
        action.run();
        if (completion != null)
        {
          completion.complete(true);
        }
      }
      catch (RuntimeException | Error ex)
      {
        if (completion != null)
        {
          completion.completeExceptionally(ex);
        }

        throw ex;
      }

      return true;
    }

    if (lockModCount < 0)
    {
      throw new IllegalArgumentException("Invalid lock modification count: " + lockModCount); //$NON-NLS-1$
    }

    if (completion == null)
    {
      LockChangeSequencer.BaselineActionResult result = lockChangeSequencer.registerBaselineActionAndRunIfImmediatelyAdmissible(lockModCount, action);
      if (result == LockChangeSequencer.BaselineActionResult.REJECTED)
      {
        return false;
      }
    }
    else if (!lockChangeSequencer.registerBaselineAction(lockModCount, action, completion))
    {
      return false;
    }

    if (lockChangeSequencer.needsDrain())
    {
      getExecutorService().submit(lockChangeSequencer::drain);
    }

    return true;
  }

  /**
   * Waits for an accepted lock-state query while coordinating the progress required by its baseline.
   *
   * @param lockModCount the baseline reported by the query
   * @param completion the query completion
   * @return {@code true} if the query action ran, or {@code false} if a snapshot superseded it
   */
  @Override
  public boolean awaitLockStateQuery(long lockModCount, CompletableFuture<Boolean> completion)
  {
    assertNoViewAccessHeld();
    lockChangeSequencer.awaitBaselineProgress(lockModCount, completion);

    try
    {
      return completion.get();
    }
    catch (InterruptedException ex)
    {
      Thread.currentThread().interrupt();
      throw WrappedException.wrap(ex);
    }
    catch (ExecutionException ex)
    {
      Throwable cause = ex.getCause();
      if (cause instanceof Error)
      {
        throw (Error)cause;
      }

      if (cause instanceof RuntimeException)
      {
        throw (RuntimeException)cause;
      }

      throw WrappedException.wrap(cause instanceof Exception ? (Exception)cause : new Exception(cause));
    }
  }

  @Override
  public void applyLockStateQuery(long lockModCount, CDOBranch branch, Collection<? extends CDOLockState> lockStates)
  {
    if (lockModCount == CDOSessionProtocol.UNSPECIFIED_LOCK_MOD_COUNT)
    {
      lockStateCache.addLockStates(branch, lockStates, null);
      return;
    }

    lockStateCache.addLockStatesStrict(branch, lockStates);
  }

  /**
   * Drains and waits until the given lock change has completed.
   *
   * @param lockModCount the positive server lock modification count
   */
  @Override
  public void awaitLockChange(long lockModCount)
  {
    try
    {
      assertNoViewAccessHeld();
    }
    catch (IllegalStateException ex)
    {
      getExecutorService().submit(lockChangeSequencer::drain);
      throw ex;
    }

    lockChangeSequencer.await(lockModCount);
  }

  public void suspendLockChanges(long staleCutoff)
  {
    lockChangeSequencer.suspend(staleCutoff);
  }

  public void installLockStateSnapshot(LockStateSnapshotResult snapshot)
  {
    List<Runnable> snapshotCoveredActions;

    synchronized (lockResyncLifecycleLock)
    {
      if (isClosed())
      {
        return;
      }

      snapshotCoveredActions = lockChangeSequencer.installSnapshotAndCollect(snapshot.getLockModCount(),
          () -> lockStateCache.replaceSnapshot(snapshot.getLockStates()));
    }

    lockChangeSequencer.completeSnapshotRecovery(snapshotCoveredActions);

    synchronized (lockResyncLifecycleLock)
    {
      if (!isClosed())
      {
        getExecutorService().submit(lockChangeSequencer::drain);
      }
    }
  }

  private void scheduleLockStateResynchronization(Throwable cause)
  {
    if (!lockChangeSequencer.tryScheduleRecovery())
    {
      return;
    }

    try
    {
      getExecutorService().submit(() -> {
        try
        {
          LockStateSnapshotResult snapshot = getSessionProtocol().getLockStateSnapshot();
          installLockStateSnapshot(snapshot);
        }
        catch (Throwable ex)
        {
          CDOExceptionUtil.addSuppressedIfDistinct(cause, ex);

          try
          {
            close();
          }
          catch (Throwable closeFailure)
          {
            CDOExceptionUtil.addSuppressedIfDistinct(cause, closeFailure);
          }
        }
      });
    }
    catch (RuntimeException ex)
    {
      CDOExceptionUtil.addSuppressedIfDistinct(cause, ex);
      lockChangeSequencer.close(cause);

      try
      {
        close();
      }
      catch (Throwable closeFailure)
      {
        CDOExceptionUtil.addSuppressedIfDistinct(cause, closeFailure);
      }
    }
  }

  private void assertNoViewAccessHeld()
  {
    for (InternalCDOView view : getViews())
    {
      if (view.isAccessHeldByCurrentThread())
      {
        throw new IllegalStateException("Cannot wait for a lock change while holding view Access: " + view); //$NON-NLS-1$
      }
    }
  }

  @Override
  public CDOSessionProtocol getSessionProtocol()
  {
    return sessionProtocol;
  }

  @Override
  public void setSessionProtocol(CDOSessionProtocol sessionProtocol)
  {
    if (exceptionHandler == null)
    {
      this.sessionProtocol = sessionProtocol;
    }
    else
    {
      if (this.sessionProtocol instanceof DelegatingSessionProtocol)
      {
        ((DelegatingSessionProtocol)this.sessionProtocol).setDelegate(sessionProtocol);
      }
      else
      {
        this.sessionProtocol = new DelegatingSessionProtocol(sessionProtocol, exceptionHandler);
      }
    }
  }

  /**
   * @since 3.0
   */
  @Override
  public CDOFetchRuleManager getFetchRuleManager()
  {
    return fetchRuleManager;
  }

  /**
   * @since 3.0
   */
  @Override
  public void setFetchRuleManager(CDOFetchRuleManager fetchRuleManager)
  {
    if (fetchRuleManager == null)
    {
      fetchRuleManager = new NOOPFetchRuleManager()
      {
        @Override
        @Deprecated
        public org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy getCollectionLoadingPolicy()
        {
          return options().getCollectionLoadingPolicy();
        }
      };
    }

    this.fetchRuleManager = fetchRuleManager;
  }

  @Override
  public IPasswordCredentialsProvider getCredentialsProvider()
  {
    return credentialsProvider;
  }

  @Override
  public void setCredentialsProvider(IPasswordCredentialsProvider credentialsProvider)
  {
    this.credentialsProvider = credentialsProvider;
  }

  public boolean isLoginPeek()
  {
    return loginPeek;
  }

  @Override
  public void setLoginPeek(boolean loginPeek)
  {
    this.loginPeek = loginPeek;
  }

  public boolean isMainBranchLocal()
  {
    return mainBranchLocal;
  }

  @Override
  public void setMainBranchLocal(boolean mainBranchLocal)
  {
    this.mainBranchLocal = mainBranchLocal;
  }

  @Override
  public InternalCDORemoteSessionManager getRemoteSessionManager()
  {
    return remoteSessionManager;
  }

  @Override
  public void setRemoteSessionManager(InternalCDORemoteSessionManager remoteSessionManager)
  {
    this.remoteSessionManager = remoteSessionManager;
  }

  @Override
  public Map<String, Entity> clientEntities()
  {
    return clientEntities;
  }

  public void setClientEntities(Entity[] clientEntities)
  {
    if (clientEntities != null)
    {
      Map<String, Entity> map = new HashMap<>();

      for (Entity entity : clientEntities)
      {
        map.put(entity.id(), entity);
      }

      this.clientEntities = Collections.unmodifiableMap(map);
    }
  }

  @Override
  public Map<String, Entity> requestEntities(String namespace, String... names)
  {
    return sessionProtocol.requestEntities(namespace, names);
  }

  @Override
  public CDOClob newClob(Reader contents) throws IOException
  {
    return new CDOClob(contents, getLobStore());
  }

  @Override
  public CDOClob newClob(String contents) throws IOException
  {
    return new CDOClob(contents, getLobStore());
  }

  @Override
  public CDOBlob newBlob(InputStream contents) throws IOException
  {
    return new CDOBlob(contents, getLobStore());
  }

  @Override
  public CDOBlob newBlob(byte[] contents) throws IOException
  {
    return new CDOBlob(contents, getLobStore());
  }

  @Override
  public CDOLobStore getLobStore()
  {
    final CDOLobStore cache = options().getLobCache();
    return new CDOLobStore.Delegating()
    {
      @Override
      public InputStream getBinary(final CDOLobInfo info) throws IOException
      {
        for (;;)
        {
          try
          {
            return super.getBinary(info);
          }
          catch (FileNotFoundException couldNotBeRead)
          {
            try
            {
              loadBinary(info);
            }
            catch (FileNotFoundException couldNotBeCreated)
            {
              // Try to read again
            }
          }
        }
      }

      @Override
      public Reader getCharacter(CDOLobInfo info) throws IOException
      {
        for (;;)
        {
          try
          {
            return super.getCharacter(info);
          }
          catch (FileNotFoundException couldNotBeRead)
          {
            try
            {
              loadCharacter(info);
            }
            catch (FileNotFoundException couldNotBeCreated)
            {
              // Try to read again
            }
          }
        }
      }

      private void loadBinary(final CDOLobInfo info) throws IOException
      {
        File file = getDelegate().getBinaryFile(info.getID());
        FileOutputStream out = new FileOutputStream(file);
        loadLobAsync(info, file, out);
      }

      private void loadCharacter(final CDOLobInfo info) throws IOException
      {
        File file = getDelegate().getCharacterFile(info.getID());
        FileWriter out = new FileWriter(file);
        loadLobAsync(info, file, out);
      }

      @Override
      protected CDOLobStore getDelegate()
      {
        return cache;
      }
    };
  }

  protected void loadLobAsync(final CDOLobInfo info, final File file, final Object outputStreamOrWriter)
  {
    ConcurrencyUtil.execute(this, new RunnableWithName()
    {
      @Override
      public String getName()
      {
        return "CDOLobLoader-" + info.getIDString();
      }

      @Override
      protected void doRun()
      {
        try
        {
          loadLob(info, outputStreamOrWriter);
        }
        catch (Throwable t)
        {
          OM.LOG.error(t);
          IOUtil.delete(file);
        }
      }
    });
  }

  @Override
  public void loadLob(CDOLobInfo info, Object outputStreamOrWriter) throws IOException
  {
    CDOSessionProtocol sessionProtocol = getSessionProtocol();
    sessionProtocol.loadLob(info, outputStreamOrWriter);
  }

  @Override
  public void close()
  {
    synchronized (lockResyncLifecycleLock)
    {
      LifecycleUtil.deactivate(this, OMLogger.Level.DEBUG);
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public boolean isClosed()
  {
    return !isActive();
  }

  /**
   * @since 2.0
   */
  @Override
  public CDOSession.Options options()
  {
    return options;
  }

  @Override
  public int getEffectiveLegacyCollectionLoadingInitialChunkSize()
  {
    return getEffectiveLegacyCollectionLoadingStrategy().getInitialChunkSize(null, null);
  }

  LegacyCollectionLoadingStrategy getEffectiveLegacyCollectionLoadingStrategy()
  {
    return ((OptionsImpl)options).getEffectiveLegacyCollectionLoadingStrategy();
  }

  @Override
  public IRegistry<String, Object> properties()
  {
    return properties;
  }

  /**
   * @since 2.0
   */
  protected CDOSession.Options createOptions()
  {
    return new OptionsImpl();
  }

  @Override
  public String[] authorizeOperations(AuthorizableOperation... operations)
  {
    int count = operations.length;
    String[] vetoes = new String[count];
    AuthorizableOperation[] remoteOperations = null;

    for (int i = 0; i < operations.length; i++)
    {
      Object result = operationAuthorizerRegistry.authorizeOperation(operations[i]);
      if (result == CDOOperationAuthorizer.GRANTED)
      {
        vetoes[i] = null;
      }
      else if (result instanceof String)
      {
        vetoes[i] = (String)result;
      }
      else if (result instanceof AuthorizableOperation)
      {
        if (remoteOperations == null)
        {
          remoteOperations = new AuthorizableOperation[count];
        }

        remoteOperations[i] = (AuthorizableOperation)result;
      }
    }

    if (remoteOperations != null)
    {
      authorizeOperationsRemote(remoteOperations, vetoes);
    }

    return vetoes;
  }

  protected abstract void authorizeOperationsRemote(AuthorizableOperation[] operations, String[] vetoes);

  @Override
  public Object processPackage(Object value)
  {
    CDOFactoryImpl.prepareDynamicEPackage(value);
    return value;
  }

  @Override
  public EPackage[] loadPackages(CDOPackageUnit packageUnit)
  {
    if (packageUnit.getOriginalType().isGenerated())
    {
      if (!options().isGeneratedPackageEmulationEnabled())
      {
        throw new CDOPackageNotFoundException(packageUnit.getID());
      }
    }

    return getSessionProtocol().loadPackages(packageUnit);
  }

  @Override
  protected void initViewUnsynced(InternalCDOView view)
  {
    view.setSession(this);
    view.setLastUpdateTime(getLastUpdateTime());
  }

  @Override
  protected CDOBranch getMainBranch()
  {
    return getBranchManager().getMainBranch();
  }

  @Override
  public Map<CDORevision, CDOPermission> updatePermissions()
  {
    revisionManager.beginPermissionUpdate();
    Map<CDORevision, CDOPermission> oldPermissions;

    try
    {
      revisionManager.enterPermissionUpdater();

      try
      {
        oldPermissions = updatePermissions(null);
      }
      finally
      {
        revisionManager.exitPermissionUpdater();
      }
    }
    finally
    {
      revisionManager.endPermissionUpdate();
    }

    if (!ObjectUtil.isEmpty(oldPermissions))
    {
      fireEvent(new SessionPermissionsChangedEvent(oldPermissions));

      for (InternalCDOView view : getViews())
      {
        ((CDOViewImpl)view).firePermissionsChangedEvent(oldPermissions);
      }
    }

    return oldPermissions;
  }

  protected Map<CDORevision, CDOPermission> updatePermissions(CDOCommitInfo commitInfo)
  {
    CDOPermissionUpdater permissionUpdater = options().getPermissionUpdater();
    if (permissionUpdater != null)
    {
      if (permissionUpdater instanceof CDOPermissionUpdater3)
      {
        Map<CDOBranchPoint, Set<InternalCDORevision>> revisionsBySecurityContext = new HashMap<>();
        Map<CDORevision, CDOBranchPoint> securityContextsByRevisions = new HashMap<>();
        Map<InternalCDOView, Map<CDOID, InternalCDORevision>> revisionsByView = new HashMap<>();

        for (InternalCDOView view : getViews())
        {
          CDOBranchPoint securityContext = CDOBranchUtil.copyBranchPoint(view);
          Set<InternalCDORevision> revisions = revisionsBySecurityContext.computeIfAbsent(securityContext, k -> new HashSet<>());

          Map<CDOID, InternalCDORevision> viewedRevisions = CDOIDUtil.createMap();
          boolean collected = view.tryCollectViewedRevisions(viewedRevisions);
          if (!collected)
          {
            collectCachedRevisions(securityContext, viewedRevisions);
          }

          revisionsByView.put(view, viewedRevisions);

          for (InternalCDORevision viewedRevision : viewedRevisions.values())
          {
            CDOBranchPoint existingSecurityContext = securityContextsByRevisions.putIfAbsent(viewedRevision, securityContext);
            if (existingSecurityContext == null || existingSecurityContext.equals(securityContext))
            {
              revisions.add(viewedRevision);
            }
            else
            {
              if (!DISABLE_UNRELIABLE_PERMISSION_WARNING)
              {
                OM.LOG.warn("Permissions are potentially not reliable when a revision is used by views with different target branch points: " + viewedRevision);
              }
            }
          }
        }

        Set<CDORevision> revisionsToRetain = securityContextsByRevisions.keySet();
        retainRevisions(revisionsToRetain);

        Map<CDORevision, CDOPermission> oldPermissions = null;

        try
        {
          oldPermissions = ((CDOPermissionUpdater3)permissionUpdater).updatePermissions(CDOSessionImpl.this, revisionsBySecurityContext, commitInfo);
        }
        finally
        {
          Map<CDORevision, CDOPermission> propagatedPermissions = new HashMap<>();

          for (Map.Entry<InternalCDOView, Map<CDOID, InternalCDORevision>> entry : revisionsByView.entrySet())
          {
            CDOBranchPoint securityContext = CDOBranchUtil.copyBranchPoint(entry.getKey());

            Set<InternalCDORevision> updatedRevisions = revisionsBySecurityContext.get(securityContext);
            if (updatedRevisions != null)
            {
              Map<CDOID, InternalCDORevision> sourceRevisions = CDOIDUtil.createMap();

              for (InternalCDORevision revision : entry.getValue().values())
              {
                if (updatedRevisions.contains(revision))
                {
                  sourceRevisions.put(revision.getID(), revision);
                }
              }

              propagatedPermissions.putAll(entry.getKey().synchronizeTrackedViewedRevisions(sourceRevisions));
            }
          }

          if (!propagatedPermissions.isEmpty())
          {
            Map<CDORevision, CDOPermission> combinedPermissions = oldPermissions == null ? new HashMap<>() : new HashMap<>(oldPermissions);
            combinedPermissions.putAll(propagatedPermissions);
            oldPermissions = combinedPermissions;
          }
        }

        return oldPermissions;
      }

      Set<InternalCDORevision> revisions = new HashSet<>();

      InternalCDORevisionCache revisionCache = revisionManager.getCache();
      revisionCache.forEachCurrentRevision(r -> {
        if (!(r instanceof SyntheticCDORevision))
        {
          revisions.add((InternalCDORevision)r);
        }
      });

      if (permissionUpdater instanceof CDOPermissionUpdater2)
      {
        return ((CDOPermissionUpdater2)permissionUpdater).updatePermissions(CDOSessionImpl.this, revisions, commitInfo);
      }

      return permissionUpdater.updatePermissions(CDOSessionImpl.this, revisions);
    }

    return null;
  }

  private void collectCachedRevisions(CDOBranchPoint branchPoint, Map<CDOID, InternalCDORevision> revisions)
  {
    InternalCDORevisionCache revisionCache = revisionManager.getCache();
    CDOBranchPoint effectivePoint = branchPoint;

    for (;;)
    {
      for (CDORevision revision : revisionCache.getRevisions(effectivePoint))
      {
        revisions.putIfAbsent(revision.getID(), (InternalCDORevision)revision);
      }

      CDOBranch branch = effectivePoint.getBranch();
      if (branch.isMainBranch())
      {
        return;
      }

      effectivePoint = branch.getBase();
    }
  }

  private void retainRevisions(Set<CDORevision> revisionsToRetain)
  {
    List<CDORevision> revisionsToRemove = new ArrayList<>();

    InternalCDORevisionCache revisionCache = revisionManager.getCache();
    revisionCache.forEachRevision(revision -> {
      if (!(revision instanceof SyntheticCDORevision || revisionsToRetain.contains(revision)))
      {
        revisionsToRemove.add(revision);
      }
    });

    for (CDORevision revisionToRemove : revisionsToRemove)
    {
      revisionManager.evictRevision(revisionToRemove);
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public long refresh()
  {
    checkActive();
    if (options().isPassiveUpdateEnabled())
    {
      return CDOBranchPoint.UNSPECIFIED_DATE;
    }

    return refresh(false);
  }

  @Override
  public long refresh(RefreshSessionResult.Provider provider)
  {
    Map<CDOBranch, List<InternalCDOView>> views = new HashMap<>();
    Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions = new HashMap<>();
    collectViewedRevisions(views, viewedRevisions);
    cleanupRevisionCache(viewedRevisions);

    RefreshSessionResult result = provider.getRefreshSessionResult(views, viewedRevisions);

    setLastUpdateTime(result.getLastUpdateTime());
    registerPackageUnits(result.getPackageUnits());

    for (Map.Entry<CDOBranch, List<InternalCDOView>> entry : views.entrySet())
    {
      CDOBranch branch = entry.getKey();
      List<InternalCDOView> branchViews = entry.getValue();
      processRefreshSessionResult(result, branch, branchViews, viewedRevisions);
    }

    return result.getLastUpdateTime();
  }

  protected final long refresh(final boolean enablePassiveUpdates)
  {
    return refresh(new RefreshSessionResult.Provider()
    {
      @Override
      public RefreshSessionResult getRefreshSessionResult(Map<CDOBranch, List<InternalCDOView>> views,
          Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions)
      {
        CDOSessionProtocol sessionProtocol = getSessionProtocol();
        long lastUpdateTime = getLastUpdateTime();
        int initialChunkSize = getEffectiveLegacyCollectionLoadingStrategy().getInitialChunkSize(null, null);

        return sessionProtocol.refresh(lastUpdateTime, viewedRevisions, initialChunkSize, enablePassiveUpdates);
      }
    });
  }

  @Override
  public void processRefreshSessionResult(RefreshSessionResult result, CDOBranch branch, List<InternalCDOView> branchViews,
      Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions)
  {
    Map<CDOID, InternalCDORevision> oldRevisions = viewedRevisions.get(branch);

    InternalCDORevisionManager revisionManager = getRevisionManager();
    List<CDORevisionKey> changedObjects = new ArrayList<>();
    List<InternalCDORevision> newRevisions = result.getChangedObjects(branch);

    for (InternalCDORevision newRevision : newRevisions)
    {
      newRevision = (InternalCDORevision)revisionManager.internRevision(newRevision);

      CDOID id = newRevision.getID();
      InternalCDORevision oldRevision = oldRevisions.get(id);
      InternalCDORevisionDelta delta = result.getChangedObjectDelta(branch, id);
      if (delta == null && !result.hasChangedObjectDelta(branch, id))
      {
        delta = newRevision.compare(oldRevision);
      }

      changedObjects.add(delta == null ? newRevision : delta);
    }

    List<CDOIDAndVersion> detachedObjects = result.getDetachedObjects(branch);
    long lastUpdateTime = result.getLastUpdateTime();

    for (CDOIDAndVersion detachedObject : detachedObjects)
    {
      CDOID id = detachedObject.getID();
      revisionManager.reviseDetached(id, branch.getVersion(detachedObject.getVersion()), lastUpdateTime);
    }

    for (InternalCDOView view : branchViews)
    {
      ViewInvalidationData invalidationData = new ViewInvalidationData();
      invalidationData.setBranch(view.getBranch());
      invalidationData.setLastUpdateTime(lastUpdateTime);
      invalidationData.setAllChangedObjects(changedObjects);
      invalidationData.setAllDetachedObjects(detachedObjects);
      invalidationData.setOldRevisions(oldRevisions);
      invalidationData.setClearResourcePathCache(true);

      view.invalidate(invalidationData);
    }
  }

  private void collectViewedRevisions(Map<CDOBranch, List<InternalCDOView>> views, Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions)
  {
    for (InternalCDOView view : getViews())
    {
      if (view.getTimeStamp() == CDOView.UNSPECIFIED_DATE)
      {
        CDOBranch branch = view.getBranch();
        Map<CDOID, InternalCDORevision> revisions = viewedRevisions.get(branch);
        boolean needNewMap = revisions == null;
        if (needNewMap)
        {
          revisions = CDOIDUtil.createMap();
        }

        view.collectViewedRevisions(revisions);
        if (!revisions.isEmpty())
        {
          List<InternalCDOView> list = views.get(branch);
          if (list == null)
          {
            list = new ArrayList<>();
            views.put(branch, list);
          }

          list.add(view);

          if (needNewMap)
          {
            viewedRevisions.put(branch, revisions);
          }
        }
      }
    }
  }

  private void cleanupRevisionCache(Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions)
  {
    Set<InternalCDORevision> set = new HashSet<>();
    for (Map<CDOID, InternalCDORevision> revisions : viewedRevisions.values())
    {
      for (InternalCDORevision revision : revisions.values())
      {
        set.add(revision);
      }
    }

    InternalCDORevisionManager revisionManager = getRevisionManager();
    InternalCDORevisionCache cache = revisionManager.getCache();
    List<CDORevision> currentRevisions = cache.getCurrentRevisions();

    for (CDORevision revision : currentRevisions)
    {
      if (!set.contains(revision))
      {
        revisionManager.evictRevision(revision);
      }
    }
  }

  @Override
  public long getOpeningTime()
  {
    return openingTime;
  }

  public void setOpeningTime(long openingTime)
  {
    this.openingTime = openingTime;
  }

  @Override
  public long getLastUpdateTime()
  {
    synchronized (lastUpdateTimeLock)
    {
      return lastUpdateTime;
    }
  }

  @Override
  public void setLastUpdateTime(long lastUpdateTime)
  {
    synchronized (lastUpdateTimeLock)
    {
      if (this.lastUpdateTime < lastUpdateTime)
      {
        this.lastUpdateTime = lastUpdateTime;
      }

      lastUpdateTimeLock.notifyAll();
    }
  }

  @Override
  public void waitForUpdate(long updateTime)
  {
    waitForUpdate(updateTime, NO_TIMEOUT);
  }

  @Override
  public boolean waitForUpdate(long updateTime, long timeoutMillis)
  {
    long end = timeoutMillis == NO_TIMEOUT ? Long.MAX_VALUE : System.currentTimeMillis() + timeoutMillis;
    InternalCDOView views[] = getViews();
    if (views.length > 0)
    {
      for (CDOView view : views)
      {
        long viewTimeoutMillis = timeoutMillis == NO_TIMEOUT ? NO_TIMEOUT : end - System.currentTimeMillis();
        boolean ok = view.waitForUpdate(updateTime, viewTimeoutMillis);
        if (!ok)
        {
          return false;
        }
      }

      return true;
    }

    // Session without views
    for (;;)
    {
      synchronized (lastUpdateTimeLock)
      {
        if (lastUpdateTime >= updateTime)
        {
          return true;
        }

        long now = System.currentTimeMillis();
        if (now >= end)
        {
          return false;
        }

        try
        {
          lastUpdateTimeLock.wait(end - now);
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw WrappedException.wrap(ex);
        }
      }
    }
  }

  @Override
  public boolean runAfterUpdate(final long updateTime, final Runnable runnable)
  {
    synchronized (lastUpdateTimeLock)
    {
      if (lastUpdateTime < updateTime)
      {
        addListener(new IListener()
        {
          @Override
          public void notifyEvent(IEvent event)
          {
            if (event instanceof CDOSessionInvalidationEvent)
            {
              CDOSessionInvalidationEvent e = (CDOSessionInvalidationEvent)event;
              if (e.getTimeStamp() >= updateTime)
              {
                removeListener(this);
                runnable.run();
              }
            }
          }
        });

        return false;
      }
    }

    runnable.run();
    return true;
  }

  /**
   * @since 3.0
   */
  @Override
  public Object resolveElementProxy(CDORevision revision, EStructuralFeature feature, int accessIndex, int serverIndex)
  {
    if (!((InternalCDORevision)revision).isUnchunked())
    {
      return collectionLoadingResolver.resolveProxy(revision, feature, accessIndex, serverIndex);
    }

    return revision.data().get(feature, accessIndex);
  }

  /**
   * @since 4.0
   */
  @Override
  public void resolveAllElementProxies(CDORevision revision)
  {
    InternalCDORevision internalRevision = (InternalCDORevision)revision;
    if (!internalRevision.isUnchunked())
    {
      for (EStructuralFeature feature : internalRevision.getClassInfo().getAllPersistentFeatures())
      {
        if (feature.isMany())
        {
          CDOList list = internalRevision.getListOrNull(feature);
          if (list != null)
          {
            for (int i = 0; i < list.size(); i++)
            {
              if (!list.isLoadedAt(i))
              {
                collectionLoadingResolver.resolveAllProxies(internalRevision, feature);
                break;
              }
            }
          }
        }
      }
    }
  }

  @Override
  public void ensureChunks(InternalCDORevision revision, int chunkSize)
  {
    resolveAllElementProxies(revision);
  }

  @Override
  public void handleRepositoryTypeChanged(CDOCommonRepository.Type oldType, CDOCommonRepository.Type newType)
  {
    fireEvent(new RepositoryTypeChangedEvent(this, oldType, newType));
  }

  @Override
  public void handleRepositoryStateChanged(CDOCommonRepository.State oldState, CDOCommonRepository.State newState)
  {
    fireEvent(new RepositoryStateChangedEvent(this, oldState, newState));
  }

  @Override
  public void handleCommitNotification(CommitNotificationInfo info)
  {
    try
    {
      CDOCommitInfo commitInfo = info.getCommitInfo();
      registerPackageUnits(commitInfo.getNewPackageUnits());

      InvalidationData sessionInvalidationData = new InvalidationData();
      sessionInvalidationData.setCommitInfo(commitInfo);
      sessionInvalidationData.setSender(null);
      sessionInvalidationData.setClearResourcePathCache(info.isClearResourcePathCache());
      sessionInvalidationData.setSecurityImpact(info.getSecurityImpact());
      sessionInvalidationData.setNewPermissions(info.getNewPermissions());
      sessionInvalidationData.setLockChangeInfo(info.getLockChangeInfo());
      sessionInvalidationData.setLockModCount(info.getLockModCount());

      invalidate(sessionInvalidationData);
    }
    catch (RuntimeException ex)
    {
      if (isActive())
      {
        OM.LOG.error(ex);
      }
      else
      {
        OM.LOG.info(Messages.getString("CDOSessionImpl.2")); //$NON-NLS-1$
      }
    }
  }

  @Override
  public void handleViewClosed(int viewID)
  {
    InternalCDOView view = getView(viewID);
    if (view != null)
    {
      view.inverseClose();
    }
  }

  @Override
  @SuppressWarnings("deprecation")
  public void handleLockNotification(CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean async)
  {
    handleLockNotification(0L, lockChangeInfo, sender, async);
  }

  @Override
  public void handleLockNotification(long lockModCount, CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean async)
  {
    if (lockModCount <= 0L && lockChangeSequencer.isSuspended())
    {
      return;
    }

    if (lockModCount > 0L)
    {
      ExecutorService executorService = getExecutorService();
      executorService.submit(() -> doHandleLockNotification(lockModCount, lockChangeInfo, sender, true));
      return;
    }

    if (async)
    {
      ExecutorService executorService = getExecutorService();
      executorService.submit(() -> doHandleLockNotification(lockModCount, lockChangeInfo, sender, true));
    }
    else
    {
      doHandleLockNotification(lockModCount, lockChangeInfo, sender, true);
    }
  }

  @Override
  public void handleLockOwnerRemappedNotification(long lockModCount, CDOBranch branch, CDOLockOwner oldOwner, CDOLockOwner newOwner)
  {
    if (lockModCount <= 0L && lockChangeSequencer.isSuspended())
    {
      return;
    }

    Runnable action = () -> getLockStateCache().remapOwner(branch, oldOwner, newOwner);
    if (lockModCount > 0L)
    {
      enqueueLockChangeAsync(lockModCount, action, () -> {
        // The snapshot already contains the authoritative owner mapping.
      });
    }
    else
    {
      action.run();
    }
  }

  protected void doHandleLockNotification(CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean notifyViews)
  {
    doHandleLockNotification(0L, lockChangeInfo, sender, notifyViews);
  }

  protected void doHandleLockNotification(long lockModCount, CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean notifyViews)
  {
    processLockNotification(lockModCount, lockChangeInfo, sender, notifyViews);
  }

  private void processLockNotification(long lockModCount, CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean notifyViews)
  {
    if (lockModCount > 0L)
    {
      if (lockChangeSequencer.isExecuting(lockModCount))
      {
        if (lockChangeInfo != null)
        {
          applyLockNotification(lockModCount, lockChangeInfo, sender, notifyViews);
        }

        return;
      }

      sequenceLockChange(lockModCount, //
          () -> {
            if (lockChangeInfo != null)
            {
              applyLockNotification(lockModCount, lockChangeInfo, sender, notifyViews);
            }
          }, //
          () -> {
            // The snapshot is authoritative. Historical remote notifications must not be replayed after recovery.
          }, //
          false);
    }
    else
    {
      if (lockChangeInfo != null)
      {
        applyLockNotification(lockModCount, lockChangeInfo, sender, notifyViews);
      }
    }
  }

  private void applyLockNotification(long lockModCount, CDOLockChangeInfo lockChangeInfo, InternalCDOView sender, boolean notifyViews)
  {
    // Only update the lockStateCache if the changes come from remote, i.e., either from commit notifications or
    // from lock notifications. Then the sender is null. Local senders have updated the lockStateCache already.
    if (sender == null)
    {
      CDOBranch branch = lockChangeInfo.getBranch();

      if (lockChangeInfo.isInvalidateAll())
      {
        lockStateCache.removeLockStates(branch);
      }
      else
      {
        List<CDOLockDelta> lockDeltas = Arrays.asList(lockChangeInfo.getLockDeltas());
        List<CDOLockState> lockStates = Arrays.asList(lockChangeInfo.getLockStates());
        lockStateCache.updateLockStates(branch, lockDeltas, lockStates, null);
      }
    }

    fireEvent(new SessionLocksChangedEvent(sender, lockChangeInfo, lockModCount));

    if (notifyViews)
    {
      for (InternalCDOView view : getViews())
      {
        if (view != sender)
        {
          try
          {
            if (view.isActive())
            {
              view.handleLockNotification(sender, lockChangeInfo);
            }
          }
          catch (Exception ex)
          {
            if (view.isActive())
            {
              OM.LOG.error(ex);
            }
          }
        }
      }
    }
  }

  private void registerPackageUnits(List<CDOPackageUnit> packageUnits)
  {
    InternalCDOPackageRegistry packageRegistry = getPackageRegistry();

    for (CDOPackageUnit newPackageUnit : packageUnits)
    {
      packageRegistry.putPackageUnit((InternalCDOPackageUnit)newPackageUnit);
    }

    collectionLoadingConfigResolver.clearModelCache();
  }

  /**
   * Computes/adjusts CDOMoveFeatureDelta.value, CDORemoveFeatureDelta.value and CDOSetFeatureDelta.oldValue.
   * <p>
   * Implicitly adjusts the underlying CDORevisionDelta.
   */
  private void addOldValuesToDelta(final CDORevision oldRevision, CDORevisionDelta revisionDelta)
  {
    CDOFeatureDeltaVisitor visitor = new CDOFeatureDeltaVisitorImpl()
    {
      private List<Object> workList;

      @Override
      public void visit(CDOAddFeatureDelta delta)
      {
        workList.add(delta.getIndex(), delta.getValue());
      }

      @Override
      public void visit(CDOClearFeatureDelta delta)
      {
        workList.clear();
      }

      @Override
      public void visit(CDOListFeatureDelta deltas)
      {
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>)((InternalCDORevision)oldRevision).getValue(deltas.getFeature());
        if (list != null)
        {
          workList = new ArrayList<>(list);
          super.visit(deltas);
        }
      }

      @Override
      public void visit(CDOMoveFeatureDelta delta)
      {
        Object value = workList.get(delta.getOldPosition());
        ((CDOMoveFeatureDeltaImpl)delta).setValue(value); // Adjust delta
        ECollections.move(workList, delta.getNewPosition(), delta.getOldPosition());
      }

      @Override
      public void visit(CDORemoveFeatureDelta delta)
      {
        Object oldValue = workList.remove(delta.getIndex());
        ((CDOSingleValueFeatureDeltaImpl)delta).setValue(oldValue); // Adjust delta
      }

      @Override
      public void visit(CDOSetFeatureDelta delta)
      {
        EStructuralFeature feature = delta.getFeature();
        Object value = null;
        if (feature.isMany())
        {
          value = workList.set(delta.getIndex(), delta.getValue());
        }
        else
        {
          value = ((InternalCDORevision)oldRevision).getValue(feature);
        }

        ((CDOSetFeatureDeltaImpl)delta).setOldValue(value); // Adjust delta
      }
    };

    for (CDOFeatureDelta featureDelta : revisionDelta.getFeatureDeltas())
    {
      featureDelta.accept(visitor);
    }
  }

  private OldValueRequirements collectOldValueRequirements(CDORevisionDelta revisionDelta)
  {
    OldValueRequirements requirements = new OldValueRequirements();
    revisionDelta.accept(new CDOFeatureDeltaVisitorImpl()
    {
      @Override
      public void visit(CDORemoveFeatureDelta delta)
      {
        requirements.addPosition(delta);
      }

      @Override
      public void visit(CDOSetFeatureDelta delta)
      {
        if (delta.getFeature().isMany())
        {
          requirements.addPosition(delta);
        }
        else
        {
          requirements.addScalar(delta.getFeature());
        }
      }

      @Override
      public void visit(CDOMoveFeatureDelta delta)
      {
        requirements.addPosition(delta);
      }

      @Override
      public void visit(CDOClearFeatureDelta delta)
      {
        requirements.addFullFeature(delta.getFeature());
      }

      @Override
      public void visit(CDOUnsetFeatureDelta delta)
      {
        if (delta.getFeature().isMany())
        {
          requirements.addFullFeature(delta.getFeature());
        }
        else
        {
          requirements.addScalar(delta.getFeature());
        }
      }
    });

    return requirements;
  }

  private void fulfillOldValueRequirements(InternalCDORevision oldRevision, CDORevisionDelta revisionDelta, OldValueRequirements requirements)
  {
    for (EStructuralFeature feature : requirements.fullFeatures)
    {
      CDOList list = oldRevision.getListOrNull(feature);
      if (list != null && !list.isFullyLoaded())
      {
        collectionLoadingResolver.resolveAllProxies(oldRevision, feature);
      }
    }

    revisionDelta.accept(new CDOFeatureDeltaVisitorImpl()
    {
      private List<Integer> sourceIndexes;

      @Override
      public void visit(CDOListFeatureDelta deltas)
      {
        EStructuralFeature feature = deltas.getFeature();
        CDOList list = oldRevision.getListOrNull(feature);
        if (list != null)
        {
          sourceIndexes = new ArrayList<>(list.size());
          for (int i = 0; i < list.size(); i++)
          {
            sourceIndexes.add(i);
          }

          super.visit(deltas);
        }
      }

      @Override
      public void visit(CDOAddFeatureDelta delta)
      {
        sourceIndexes.add(delta.getIndex(), -1);
      }

      @Override
      public void visit(CDORemoveFeatureDelta delta)
      {
        int sourceIndex = sourceIndexes.remove(delta.getIndex());
        if (requirements.positionDeltas.contains(delta))
        {
          loadPosition(oldRevision, delta.getFeature(), sourceIndex);
        }
      }

      @Override
      public void visit(CDOSetFeatureDelta delta)
      {
        if (delta.getFeature().isMany())
        {
          int sourceIndex = sourceIndexes.get(delta.getIndex());
          if (requirements.positionDeltas.contains(delta))
          {
            loadPosition(oldRevision, delta.getFeature(), sourceIndex);
          }

          sourceIndexes.set(delta.getIndex(), -1);
        }
      }

      @Override
      public void visit(CDOMoveFeatureDelta delta)
      {
        int sourceIndex = sourceIndexes.get(delta.getOldPosition());
        if (requirements.positionDeltas.contains(delta))
        {
          loadPosition(oldRevision, delta.getFeature(), sourceIndex);
        }

        ECollections.move(sourceIndexes, delta.getNewPosition(), delta.getOldPosition());
      }

      @Override
      public void visit(CDOClearFeatureDelta delta)
      {
        sourceIndexes.clear();
      }
    });
  }

  private void loadPosition(InternalCDORevision revision, EStructuralFeature feature, int sourceIndex)
  {
    if (sourceIndex >= 0)
    {
      CDOList list = revision.getListOrNull(feature);
      if (list != null && !list.isLoadedAt(sourceIndex))
      {
        resolveElementProxy(revision, feature, sourceIndex, sourceIndex);
      }
    }
  }

  @Override
  public void syncExec(RunnableWithException runnable) throws Exception
  {
    invalidator.syncExec(runnable);
  }

  @Override
  public Object startLocalCommit()
  {
    return invalidator.startLocalCommit();
  }

  @Override
  public void endLocalCommit(Object token)
  {
    invalidator.endLocalCommit(token);
  }

  @Override
  public void invalidate(InvalidationData invalidationData)
  {
    invalidate(invalidationData, null);
  }

  /**
   * Schedules a local commit invalidation whose lock cache update belongs to the same sequenced action.
   *
   * @param invalidationData the commit invalidation data
   * @param lockCacheUpdate the shared lock cache update for the commit result
   */
  @Override
  public void invalidate(InvalidationData invalidationData, Runnable lockCacheUpdate)
  {
    invalidator.scheduleInvalidationAndProcess(invalidationData, lockCacheUpdate);
  }

  @Override
  @SuppressWarnings({ "unchecked", "rawtypes" })
  public Object getAdapter(Class adapter)
  {
    return AdapterUtil.adapt(this, adapter, false);
  }

  @Override
  public String toString()
  {
    String name = repositoryInfo == null ? "?" : repositoryInfo.getName(); //$NON-NLS-1$
    if (userID != null && userID.length() != 0)
    {
      name = userID + "@" + name;
    }

    return MessageFormat.format("Session{0} [{1}]", sessionID, name); //$NON-NLS-1$
  }

  @Override
  public CDOBranchPoint getCommittedSinceLastRefresh(CDOID id)
  {
    if (isSticky())
    {
      return committedSinceLastRefresh.get(id);
    }

    return null;
  }

  @Override
  public void setCommittedSinceLastRefresh(CDOID id, CDOBranchPoint branchPoint)
  {
    if (isSticky())
    {
      committedSinceLastRefresh.put(id, branchPoint);
    }
  }

  @Override
  public void clearCommittedSinceLastRefresh()
  {
    if (isSticky())
    {
      committedSinceLastRefresh.clear();
    }
  }

  @Override
  public boolean isSticky()
  {
    return !options().isPassiveUpdateEnabled() && getRepositoryInfo().isSupportingAudits();
  }

  @Override
  public CDOChangeSetData compareRevisions(CDOBranchPoint source, CDOBranchPoint target)
  {
    long now = getLastUpdateTime();

    if (target.getTimeStamp() == CDOBranchPoint.UNSPECIFIED_DATE)
    {
      target = target.getBranch().getPoint(now);
    }

    if (source.getTimeStamp() == CDOBranchPoint.UNSPECIFIED_DATE)
    {
      source = source.getBranch().getPoint(now);
    }

    CDORevisionAvailabilityInfo targetInfo = createRevisionAvailabilityInfo2(target);
    CDORevisionAvailabilityInfo sourceInfo = createRevisionAvailabilityInfo2(source);

    MergeDataResult result = sessionProtocol.loadMergeData2(targetInfo, sourceInfo, null, null);
    Set<CDOID> ids = result.getIDs();

    cacheRevisions2(targetInfo);
    cacheRevisions2(sourceInfo);

    return createChangeSetData(ids, sourceInfo, targetInfo);
  }

  @Override
  public MergeData getMergeData(CDOBranchPoint target, CDOBranchPoint source, CDOBranchPoint sourceBase, boolean computeChangeSets)
  {
    return getMergeData(target, source, null, sourceBase, computeChangeSets);
  }

  @Override
  public MergeData getMergeData(CDOBranchPoint target, CDOBranchPoint source, CDOBranchPoint targetBase, CDOBranchPoint sourceBase, boolean computeChangeSets)
  {
    boolean auto;
    if (sourceBase == CDOBranchUtil.AUTO_BRANCH_POINT)
    {
      auto = true;
      targetBase = CDOBranchUtil.AUTO_BRANCH_POINT;
    }
    else
    {
      auto = false;
      CDOBranchPoint ancestor = null;

      if (sourceBase == null)
      {
        ancestor = CDOBranchUtil.getAncestor(target, source);
        sourceBase = ancestor;
      }

      if (targetBase == null)
      {
        if (ancestor == null)
        {
          ancestor = CDOBranchUtil.getAncestor(target, source);
        }

        targetBase = ancestor;
      }
    }

    boolean sameBase = sourceBase.equals(targetBase);

    CDORevisionAvailabilityInfo targetInfo = createRevisionAvailabilityInfo2(target);
    CDORevisionAvailabilityInfo sourceInfo = createRevisionAvailabilityInfo2(source);
    CDORevisionAvailabilityInfo targetBaseInfo = createRevisionAvailabilityInfo2(targetBase);
    CDORevisionAvailabilityInfo sourceBaseInfo = sameBase && !auto ? null : createRevisionAvailabilityInfo2(sourceBase);

    MergeDataResult result = sessionProtocol.loadMergeData2(targetInfo, sourceInfo, targetBaseInfo, sourceBaseInfo);

    if (auto)
    {
      sourceBase = sourceBaseInfo.getBranchPoint();
      targetBase = targetBaseInfo.getBranchPoint();
      sameBase = sourceBase.equals(targetBase);
    }

    cacheRevisions2(targetInfo);
    cacheRevisions2(sourceInfo);
    cacheRevisions2(targetBaseInfo);

    if (sameBase)
    {
      sourceBaseInfo = targetBaseInfo;
    }
    else
    {
      cacheRevisions2(sourceBaseInfo);
    }

    CDOChangeSet targetChanges = null;
    CDOChangeSet sourceChanges = null;
    if (computeChangeSets)
    {
      targetChanges = createChangeSet(result.getTargetIDs(), targetBaseInfo, targetInfo);
      sourceChanges = createChangeSet(result.getSourceIDs(), sourceBaseInfo, sourceInfo);
    }

    return new MergeData(target, targetInfo, targetBase, targetBaseInfo, result.getTargetIDs(), targetChanges, source, sourceInfo, sourceBase, sourceBaseInfo,
        result.getSourceIDs(), sourceChanges, result.getResultBase());
  }

  private CDORevisionAvailabilityInfo createRevisionAvailabilityInfo2(CDOBranchPoint branchPoint)
  {
    InternalCDORevisionManager revisionManager = getRevisionManager();
    CDORevisionAvailabilityInfo info = new CDORevisionAvailabilityInfo(branchPoint, revisionManager);

    if (branchPoint != CDOBranchUtil.AUTO_BRANCH_POINT)
    {
      InternalCDORevisionCache cache = revisionManager.getCache();

      List<CDORevision> revisions = cache.getRevisions(branchPoint);
      for (CDORevision revision : revisions)
      {
        if (revision instanceof PointerCDORevision)
        {
          PointerCDORevision pointer = (PointerCDORevision)revision;
          CDOBranchVersion target = pointer.getTarget();
          if (target != null)
          {
            revision = cache.getRevisionByVersion(pointer.getID(), target);
          }
        }
        else if (revision instanceof DetachedCDORevision)
        {
          revision = null;
        }

        if (revision != null && ((InternalCDORevision)revision).isUnchunked())
        {
          info.addRevision(revision);
        }
      }
    }

    return info;
  }

  private void cacheRevisions2(CDORevisionAvailabilityInfo info)
  {
    InternalCDORevisionManager revisionManager = getRevisionManager();
    CDOBranch branch = info.getBranchPoint().getBranch();
    for (CDORevisionKey key : info.getAvailableRevisions().values())
    {
      CDORevision revision = (CDORevision)key;
      revision = revisionManager.internRevision(revision);

      if (revision.getBranch() != branch)
      {
        CDOID id = revision.getID();
        CDORevision firstRevision = revisionManager.getCache().getRevisionByVersion(id, branch.getVersion(CDOBranchVersion.FIRST_VERSION));
        if (firstRevision != null)
        {
          long revised = firstRevision.getTimeStamp() - 1L;
          CDOBranchVersion target = CDOBranchUtil.copyBranchVersion(revision);
          PointerCDORevision pointer = new PointerCDORevision(revision.getEClass(), id, branch, revised, target);
          revisionManager.internRevision(pointer);
        }
      }
    }
  }

  private CDOChangeSet createChangeSet(Set<CDOID> ids, CDORevisionAvailabilityInfo startInfo, CDORevisionAvailabilityInfo endInfo)
  {
    CDOChangeSetData data = createChangeSetData(ids, startInfo, endInfo);
    return new CDOChangeSetImpl(startInfo.getBranchPoint(), endInfo.getBranchPoint(), data, startInfo);
  }

  private CDOChangeSetData createChangeSetData(Set<CDOID> ids, CDORevisionProvider startProvider, CDORevisionProvider endProvider)
  {
    CDORevisionProvider startProviderWithMaterialization = id -> prepareRevisionForComparison(startProvider.getRevision(id));
    CDORevisionProvider endProviderWithMaterialization = id -> prepareRevisionForComparison(endProvider.getRevision(id));
    return CDORevisionUtil.createChangeSetData(ids, startProviderWithMaterialization, endProviderWithMaterialization);
  }

  private CDORevision prepareRevisionForComparison(CDORevision revision)
  {
    if (revision instanceof InternalCDORevision)
    {
      resolveAllElementProxies(revision);
    }

    return revision;
  }

  @Override
  protected void doActivate() throws Exception
  {
    super.doActivate();

    lockChangeSequencer.setProgressTimeoutSupplier(() -> options().getLockChangeProgressTimeout());
    lockChangeSequencer.setFailureHandler(this::scheduleLockStateResynchronization);

    Runnable runnable = SessionUtil.getTestDelayInSessionActivation();
    if (runnable != null)
    {
      runnable.run();
    }

    InternalCDORemoteSessionManager remoteSessionManager = new CDORemoteSessionManagerImpl();
    remoteSessionManager.setLocalSession(this);
    setRemoteSessionManager(remoteSessionManager);
    remoteSessionManager.activate();

    operationAuthorizerRegistry = new SessionOperationAuthorizerRegistry();
    LifecycleUtil.activate(operationAuthorizerRegistry);

    checkState(sessionProtocol, "sessionProtocol"); //$NON-NLS-1$
    checkState(remoteSessionManager, "remoteSessionManager"); //$NON-NLS-1$

    CDOSessionRegistryImpl.INSTANCE.register(this);
  }

  protected void doActivateAfterBranchManager() throws Exception
  {
    lockStateCache = new CDOLockStateCacheImpl(this);
  }

  @Override
  protected void doDeactivate() throws Exception
  {
    CDOSessionRegistryImpl.INSTANCE.deregister(this);

    invalidator.close();
    lockChangeSequencer.close(null);

    super.doDeactivate();

    unhookSessionProtocol();

    LifecycleUtil.deactivate(operationAuthorizerRegistry);

    CDORemoteSessionManager remoteSessionManager = getRemoteSessionManager();
    setRemoteSessionManager(null);
    LifecycleUtil.deactivate(remoteSessionManager);

    CDOSessionProtocol sessionProtocol = getSessionProtocol();
    LifecycleUtil.deactivate(sessionProtocol);
    setSessionProtocol(null);
  }

  /**
   * Makes this session start listening to its protocol
   */
  protected CDOSessionProtocol hookSessionProtocol()
  {
    EventUtil.addListener(sessionProtocol, sessionProtocolListener);
    return sessionProtocol;
  }

  /**
   * Makes this session stop listening to its protocol
   */
  protected void unhookSessionProtocol()
  {
    EventUtil.removeListener(sessionProtocol, sessionProtocolListener);
  }

  protected void sessionProtocolDeactivated()
  {
    deactivate();
  }

  @Override
  protected void initView(InternalCDOView view, ResourceSet resourceSet)
  {
    super.initView(view, resourceSet);
    EventUtil.addListener(view.options(), viewOptionsListener);
  }

  @Override
  public void viewDetached(InternalCDOView view)
  {
    EventUtil.removeListener(view.options(), viewOptionsListener);
    super.viewDetached(view);

    if (isActive())
    {
      // Recompute after view has been removed in viewDetached().
      recomputeViewsWithLockNotification();
    }
  }

  private void recomputeViewsWithLockNotification()
  {
    int viewsWithLockNotification = 0;

    for (InternalCDOView view : getViews())
    {
      if (view.options().isLockNotificationEnabled())
      {
        ++viewsWithLockNotification;
      }
    }

    ((OptionsImpl)options).setViewsWithLockNotification(viewsWithLockNotification);
  }

  /**
   * A separate class for better monitor debugging.
   *
   * @author Eike Stepper
   */
  private static final class LastUpdateTimeLock
  {
  }

  /**
   * @author Eike Stepper
   * @since 2.0
   */
  protected class OptionsImpl extends Notifier implements Options
  {
    private volatile boolean generatedPackageEmulationEnabled = DEFAULT_GENERATED_PACKAGE_EMULATION_ENABLED;

    private volatile boolean passiveUpdateEnabled = true;

    private volatile PassiveUpdateMode passiveUpdateMode = PassiveUpdateMode.INVALIDATIONS;

    private int viewsWithLockNotification;

    private volatile boolean lockNotificationEnabled;

    private volatile LockNotificationMode lockNotificationMode = LockNotificationMode.IF_REQUIRED_BY_VIEWS;

    @SuppressWarnings("deprecation")
    private volatile org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy collectionLoadingPolicy;

    private volatile CDOCollectionLoadingConfig collectionLoadingConfig;

    private volatile LegacyCollectionLoadingStrategy effectiveLegacyCollectionLoadingStrategy = LegacyCollectionLoadingStrategies.FULLY_UNCHUNKED;

    private volatile CDOLobStore lobCache = CDOLobStoreImpl.INSTANCE;

    private volatile CDOPermissionUpdater permissionUpdater = CDOPermissionUpdater3.SERVER;

    private volatile boolean delegableViewLockEnabled;

    private volatile int prefetchSendMaxRevisionKeys = OMPlatform.INSTANCE.getProperty("PREFETCH_SEND_MAX_REVISION_KEYS", 100);

    private volatile long lockChangeProgressTimeout = validateLockChangeProgressTimeout(
        OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.LockChangeProgressTimeout", DEFAULT_LOCK_CHANGE_PROGRESS_TIMEOUT));

    private long validateLockChangeProgressTimeout(long timeout)
    {
      if (timeout < -1L)
      {
        throw new IllegalArgumentException("The lock-change progress timeout must be non-negative or -1: " + timeout); //$NON-NLS-1$
      }

      return timeout;
    }

    public OptionsImpl()
    {
    }

    @Override
    public CDOSession getContainer()
    {
      return CDOSessionImpl.this;
    }

    @Override
    public boolean isGeneratedPackageEmulationEnabled()
    {
      return generatedPackageEmulationEnabled;
    }

    @Override
    public void setGeneratedPackageEmulationEnabled(boolean generatedPackageEmulationEnabled)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        this.generatedPackageEmulationEnabled = generatedPackageEmulationEnabled;
        if (this.generatedPackageEmulationEnabled != generatedPackageEmulationEnabled)
        {
          this.generatedPackageEmulationEnabled = generatedPackageEmulationEnabled;
          // TODO Check inconsistent state if switching off?

          if (listeners.length != 0)
          {
            event = new GeneratedPackageEmulationEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public boolean isPassiveUpdateEnabled()
    {
      return passiveUpdateEnabled;
    }

    @Override
    public void setPassiveUpdateEnabled(boolean passiveUpdateEnabled)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.passiveUpdateEnabled != passiveUpdateEnabled)
        {
          this.passiveUpdateEnabled = passiveUpdateEnabled;

          CDOSessionProtocol protocol = getSessionProtocol();
          if (protocol != null)
          {
            if (passiveUpdateEnabled)
            {
              refresh(true);
            }
            else
            {
              protocol.disablePassiveUpdate();
            }

            if (listeners.length != 0)
            {
              event = new PassiveUpdateEventImpl(!passiveUpdateEnabled, passiveUpdateEnabled, passiveUpdateMode, passiveUpdateMode);
            }
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public PassiveUpdateMode getPassiveUpdateMode()
    {
      return passiveUpdateMode;
    }

    @Override
    public void setPassiveUpdateMode(PassiveUpdateMode passiveUpdateMode)
    {
      checkArg(passiveUpdateMode, "passiveUpdateMode"); //$NON-NLS-1$

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.passiveUpdateMode != passiveUpdateMode)
        {
          PassiveUpdateMode oldMode = this.passiveUpdateMode;
          this.passiveUpdateMode = passiveUpdateMode;

          CDOSessionProtocol protocol = getSessionProtocol();
          if (protocol != null)
          {
            protocol.setPassiveUpdateMode(passiveUpdateMode);

            if (listeners.length != 0)
            {
              event = new PassiveUpdateEventImpl(passiveUpdateEnabled, passiveUpdateEnabled, oldMode, passiveUpdateMode);
            }
          }
        }
      }
      fireEvent(event, listeners);
    }

    private boolean computeLockNotificationEnabled()
    {
      switch (lockNotificationMode)
      {
      case OFF:
        return false;

      case ALWAYS:
        return true;

      case IF_REQUIRED_BY_VIEWS:
        return viewsWithLockNotification != 0;

      default:
        throw new IllegalStateException("Invalid lock notification mode: " + lockNotificationMode);
      }
    }

    private void setViewsWithLockNotification(int viewsWithLockNotification)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.viewsWithLockNotification != viewsWithLockNotification)
        {
          this.viewsWithLockNotification = viewsWithLockNotification;

          if (lockNotificationMode == LockNotificationMode.IF_REQUIRED_BY_VIEWS)
          {
            boolean oldEnabled = lockNotificationEnabled;
            lockNotificationEnabled = computeLockNotificationEnabled();

            if (listeners.length != 0 && oldEnabled != lockNotificationEnabled)
            {
              event = new LockNotificationEventImpl(oldEnabled, lockNotificationEnabled, lockNotificationMode, lockNotificationMode);
            }
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public boolean isLockNotificationEnabled()
    {
      return lockNotificationEnabled;
    }

    @Override
    public void setLockNotificationEnabled(boolean enabled)
    {
      setLockNotificationMode(enabled ? LockNotificationMode.ALWAYS : LockNotificationMode.OFF);
    }

    @Override
    public LockNotificationMode getLockNotificationMode()
    {
      return lockNotificationMode;
    }

    @Override
    public void setLockNotificationMode(LockNotificationMode lockNotificationMode)
    {
      checkArg(lockNotificationMode, "lockNotificationMode"); //$NON-NLS-1$

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.lockNotificationMode != lockNotificationMode)
        {
          LockNotificationMode oldMode = this.lockNotificationMode;
          this.lockNotificationMode = lockNotificationMode;

          boolean oldEnabled = lockNotificationEnabled;
          lockNotificationEnabled = computeLockNotificationEnabled();

          CDOSessionProtocol protocol = getSessionProtocol();
          if (protocol != null)
          {
            protocol.setLockNotificationMode(lockNotificationMode);
          }

          if (listeners.length != 0)
          {
            event = new LockNotificationEventImpl(oldEnabled, lockNotificationEnabled, oldMode, lockNotificationMode);
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    @Deprecated
    public org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy getCollectionLoadingPolicy()
    {
      return collectionLoadingPolicy;
    }

    @Override
    @Deprecated
    public void setCollectionLoadingPolicy(org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy policy)
    {
      if (policy != null)
      {
        validateLegacyPolicy(policy);

        CDOSession oldSession = policy.getSession();
        if (oldSession != null && oldSession != CDOSessionImpl.this)
        {
          throw new IllegalArgumentException("Policy is already associated with " + oldSession);
        }
      }

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (collectionLoadingPolicy != policy)
        {
          if (collectionLoadingPolicy != null)
          {
            collectionLoadingPolicy.setSession(null);
          }

          collectionLoadingPolicy = policy;

          effectiveLegacyCollectionLoadingStrategy = policy == null ? LegacyCollectionLoadingStrategies.FULLY_UNCHUNKED
              : new CDOLegacyCollectionLoadingPolicyAdapter(policy);

          if (policy != null)
          {
            policy.setSession(CDOSessionImpl.this);
          }

          if (listeners.length != 0)
          {
            event = new CollectionLoadingPolicyEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public CDOCollectionLoadingConfig getCollectionLoadingConfig()
    {
      return collectionLoadingConfig;
    }

    @Override
    public void setCollectionLoadingConfig(CDOCollectionLoadingConfig config)
    {
      CDOCollectionLoadingConfig snapshot = config == null ? null : new CDOCollectionLoadingConfig(config.getDefaultChunkConfig(), config.getOverrides());

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        CDOCollectionLoadingConfig repositoryConfig = null;

        CDOSessionProtocol protocol = getSessionProtocol();
        if (protocol != null)
        {
          repositoryConfig = protocol.setCollectionLoadingConfig(snapshot);
        }

        collectionLoadingConfig = snapshot;

        setRepositoryCollectionLoadingConfig(protocol == null || snapshot == null ? null : repositoryConfig);

        if (listeners.length != 0)
        {
          event = new CollectionLoadingConfigEventImpl();
        }
      }

      fireEvent(event, listeners);
    }

    @SuppressWarnings("deprecation")
    private void validateLegacyPolicy(org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy policy)
    {
      try
      {
        if (isCustomExecutionOverride(policy, "resolveProxy", CDORevision.class, EStructuralFeature.class, int.class, int.class) || //
            isCustomExecutionOverride(policy, "resolveAllProxies", CDORevision.class, EStructuralFeature.class))
        {
          throw new IllegalArgumentException("Custom legacy collection loading execution is no longer supported; use collection loading configuration");
        }
      }
      catch (NoSuchMethodException ex)
      {
        throw new IllegalArgumentException("Unable to validate legacy collection loading policy", ex);
      }
    }

    @SuppressWarnings("deprecation")
    private boolean isCustomExecutionOverride(org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy policy, String name, Class<?>... parameterTypes)
        throws NoSuchMethodException
    {
      Method method = policy.getClass().getMethod(name, parameterTypes);
      return method.getDeclaringClass() != org.eclipse.emf.cdo.session.CDOCollectionLoadingPolicy.class //
          && method.getDeclaringClass() != CDOListResolver.class;
    }

    LegacyCollectionLoadingStrategy getEffectiveLegacyCollectionLoadingStrategy()
    {
      return effectiveLegacyCollectionLoadingStrategy;
    }

    @Override
    public CDOLobStore getLobCache()
    {
      return lobCache;
    }

    @Override
    public void setLobCache(CDOLobStore cache)
    {
      if (cache == null)
      {
        cache = CDOLobStoreImpl.INSTANCE;
      }

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (lobCache != cache)
        {
          lobCache = cache;

          if (listeners.length != 0)
          {
            event = new LobCacheEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public CDOPermissionUpdater getPermissionUpdater()
    {
      return permissionUpdater;
    }

    @Override
    public void setPermissionUpdater(CDOPermissionUpdater permissionUpdater)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.permissionUpdater != permissionUpdater)
        {
          this.permissionUpdater = permissionUpdater;

          if (listeners.length != 0)
          {
            event = new PermissionUpdaterEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public boolean isDelegableViewLockEnabled()
    {
      return delegableViewLockEnabled;
    }

    @Override
    public void setDelegableViewLockEnabled(boolean delegableViewLockEnabled)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.delegableViewLockEnabled != delegableViewLockEnabled)
        {
          this.delegableViewLockEnabled = delegableViewLockEnabled;

          if (listeners.length != 0)
          {
            event = new DelegableViewLockEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    @Override
    public int getPrefetchSendMaxRevisionKeys()
    {
      return prefetchSendMaxRevisionKeys;
    }

    @Override
    public void setPrefetchSendMaxRevisionKeys(int prefetchSendMaxRevisionKeys)
    {
      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.prefetchSendMaxRevisionKeys != prefetchSendMaxRevisionKeys)
        {
          this.prefetchSendMaxRevisionKeys = prefetchSendMaxRevisionKeys;

          if (listeners.length != 0)
          {
            event = new PrefetchSendMaxRevisionKeysEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    /**
     * Returns the maximum caller-driven lock-change progress timeout.
     *
     * @return the timeout in milliseconds, or {@code -1} when disabled
     */
    @Override
    public long getLockChangeProgressTimeout()
    {
      return lockChangeProgressTimeout;
    }

    /**
     * Sets the maximum caller-driven lock-change progress timeout.
     *
     * @param lockChangeProgressTimeout the timeout in milliseconds, or {@code -1} to disable it
     */
    @Override
    public void setLockChangeProgressTimeout(long lockChangeProgressTimeout)
    {
      lockChangeProgressTimeout = validateLockChangeProgressTimeout(lockChangeProgressTimeout);

      IEvent event = null;
      IListener[] listeners = getListeners();

      synchronized (this)
      {
        if (this.lockChangeProgressTimeout != lockChangeProgressTimeout)
        {
          this.lockChangeProgressTimeout = lockChangeProgressTimeout;
          if (listeners.length != 0)
          {
            event = new LockChangeProgressTimeoutEventImpl();
          }
        }
      }

      fireEvent(event, listeners);
    }

    /**
     * @author Eike Stepper
     */
    private final class GeneratedPackageEmulationEventImpl extends OptionsEvent implements GeneratedPackageEmulationEvent
    {
      private static final long serialVersionUID = 1L;

      public GeneratedPackageEmulationEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class PassiveUpdateEventImpl extends OptionsEvent implements PassiveUpdateEvent
    {
      private static final long serialVersionUID = 1L;

      private final boolean oldEnabled;

      private final boolean newEnabled;

      private final PassiveUpdateMode oldMode;

      private final PassiveUpdateMode newMode;

      public PassiveUpdateEventImpl(boolean oldEnabled, boolean newEnabled, PassiveUpdateMode oldMode, PassiveUpdateMode newMode)
      {
        super(OptionsImpl.this);
        this.oldEnabled = oldEnabled;
        this.newEnabled = newEnabled;
        this.oldMode = oldMode;
        this.newMode = newMode;
      }

      @Override
      public boolean getOldEnabled()
      {
        return oldEnabled;
      }

      @Override
      public boolean getNewEnabled()
      {
        return newEnabled;
      }

      @Override
      public PassiveUpdateMode getOldMode()
      {
        return oldMode;
      }

      @Override
      public PassiveUpdateMode getNewMode()
      {
        return newMode;
      }
    }

    /**
     * @author Caspar De Groot
     */
    private final class LockNotificationEventImpl extends OptionsEvent implements LockNotificationEvent
    {
      private static final long serialVersionUID = 1L;

      private final boolean oldEnabled;

      private final boolean newEnabled;

      private final LockNotificationMode oldMode;

      private final LockNotificationMode newMode;

      public LockNotificationEventImpl(boolean oldEnabled, boolean newEnabled, LockNotificationMode oldMode, LockNotificationMode newMode)
      {
        super(OptionsImpl.this);
        this.oldEnabled = oldEnabled;
        this.newEnabled = newEnabled;
        this.oldMode = oldMode;
        this.newMode = newMode;
      }

      @Override
      public boolean getOldEnabled()
      {
        return oldEnabled;
      }

      @Override
      public boolean getNewEnabled()
      {
        return newEnabled;
      }

      @Override
      public LockNotificationMode getOldMode()
      {
        return oldMode;
      }

      @Override
      public LockNotificationMode getNewMode()
      {
        return newMode;
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class CollectionLoadingPolicyEventImpl extends OptionsEvent implements CollectionLoadingPolicyEvent
    {
      private static final long serialVersionUID = 1L;

      public CollectionLoadingPolicyEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class CollectionLoadingConfigEventImpl extends OptionsEvent implements CollectionLoadingConfigEvent
    {
      private static final long serialVersionUID = 1L;

      public CollectionLoadingConfigEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class LobCacheEventImpl extends OptionsEvent implements LobCacheEvent
    {
      private static final long serialVersionUID = 1L;

      public LobCacheEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class PermissionUpdaterEventImpl extends OptionsEvent implements PermissionUpdaterEvent
    {
      private static final long serialVersionUID = 1L;

      public PermissionUpdaterEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class DelegableViewLockEventImpl extends OptionsEvent implements DelegableViewLockEvent
    {
      private static final long serialVersionUID = 1L;

      public DelegableViewLockEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class PrefetchSendMaxRevisionKeysEventImpl extends OptionsEvent implements PrefetchSendMaxRevisionKeysEvent
    {
      private static final long serialVersionUID = 1L;

      public PrefetchSendMaxRevisionKeysEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class LockChangeProgressTimeoutEventImpl extends OptionsEvent implements LockChangeProgressTimeoutEvent
    {
      private static final long serialVersionUID = 1L;

      public LockChangeProgressTimeoutEventImpl()
      {
        super(OptionsImpl.this);
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class SessionOperationAuthorizerRegistry extends ContainerElementList<CDOOperationAuthorizer>
  {
    private final Supplier<Entity> userInfoSupplier = new Supplier<>()
    {
      private final Entity NO_USER_INFO = Entity.builder(SessionOperationAuthorizerRegistry.class.getSimpleName(), "NO_USER_INFO").build();

      private Entity userInfo = NO_USER_INFO;

      @Override
      public Entity get()
      {
        if (userInfo == NO_USER_INFO)
        {
          if (userInfoManager != null && userID != null)
          {
            userInfo = userInfoManager.getUserInfo(userID);
          }
          else
          {
            userInfo = null;
          }
        }

        return userInfo;
      }
    };

    public SessionOperationAuthorizerRegistry()
    {
      super(CDOOperationAuthorizer.class, CDOSessionImpl.this.getContainer());
      initContainerElements(CDOOperationAuthorizer.PRODUCT_GROUP);
    }

    /**
     * @see org.eclipse.emf.spi.cdo.CDOOperationAuthorizer#authorizeOperation(CDOSession, Supplier, AuthorizableOperation)
     */
    public Object authorizeOperation(AuthorizableOperation operation)
    {
      for (CDOOperationAuthorizer authorizer : getElements())
      {
        Object result = authorizer.authorizeOperation(CDOSessionImpl.this, userInfoSupplier, operation);
        if (result != null)
        {
          return result;
        }
      }

      return operation.stripParameters();
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class SessionInvalidator
  {
    private final Set<Object> unfinishedLocalCommits = new HashSet<>();

    private final Set<PermissionUpdateMarker> permissionUpdateMarkers = ConcurrentHashMap.newKeySet();

    private boolean closed;

    private boolean processingInvalidation;

    private boolean processingRevisionUpdate;

    private Thread processingInvalidationThread;

    private Thread revisionMutationThread;

    private int revisionMutationDepth;

    private long revisionMutationGeneration;

    private final List<SessionInvalidation> invalidationQueue = new ArrayList<>();

    private final Queue<Runnable> postInvalidationQueue = new ConcurrentLinkedQueue<>();

    private int lastCommitNumber;

    public SessionInvalidator()
    {
    }

    public void syncExec(RunnableWithException runnable) throws Exception
    {
      enterRevisionMutation();

      try
      {
        runnable.run();
      }
      finally
      {
        synchronized (this)
        {
          ++revisionMutationGeneration;
        }

        exitRevisionMutation();
      }
    }

    public synchronized Object startLocalCommit()
    {
      awaitLocalCommitBarrier();

      if (!isActive())
      {
        return null;
      }

      CommitToken token = new CommitToken(++lastCommitNumber, Thread.currentThread().getName());

      if (DEBUG_INVALIDATION)
      {
        IOUtil.OUT().println(CDOSessionImpl.this + " [" + getLastUpdateTime() % 10000 + "] startLocalCommit: " + token);
      }

      unfinishedLocalCommits.add(token);
      return token;
    }

    public synchronized void endLocalCommit(Object token)
    {
      awaitLocalCommitBarrier();

      if (DEBUG_INVALIDATION)
      {
        IOUtil.OUT().println(CDOSessionImpl.this + " [" + getLastUpdateTime() % 10000 + "] endLocalCommit: " + token);
      }

      unfinishedLocalCommits.remove(token);
    }

    public void scheduleInvalidationAndProcess(InvalidationData invalidationData, Runnable lockCacheUpdate)
    {
      SessionInvalidation invalidation = new SessionInvalidation(invalidationData, lockCacheUpdate);
      scheduleInvalidation(invalidation); // Synchronized.

      while (isActive())
      {
        if (!processInvalidation()) // Synchronized.
        {
          break;
        }

        Throwable failure = null;

        try
        {
          Runnable postInvalidationRunnable;

          while ((postInvalidationRunnable = postInvalidationQueue.poll()) != null)
          {
            try
            {
              postInvalidationRunnable.run();
            }
            catch (RuntimeException | Error ex)
            {
              if (failure == null)
              {
                failure = ex;
              }
            }
          }

          if (failure instanceof Error)
          {
            throw (Error)failure;
          }

          if (failure instanceof RuntimeException)
          {
            throw (RuntimeException)failure;
          }
        }
        finally
        {
          finishProcessingInvalidation();
        }
      }
    }

    private synchronized void scheduleInvalidation(SessionInvalidation invalidation)
    {
      invalidationQueue.add(invalidation);
      Collections.sort(invalidationQueue);

      if (DEBUG_INVALIDATION)
      {
        IOUtil.OUT().println(CDOSessionImpl.this + " [" + getLastUpdateTime() % 10000 + "] " + invalidation.getPreviousTimeStamp() % 10000 + " --> "
            + invalidation.getTimeStamp() % 10000 + "    reorderQueue=" + invalidationQueue + "    unfinishedLocalCommits=" + unfinishedLocalCommits);
      }
    }

    private boolean processInvalidation()
    {
      SessionInvalidation invalidation;
      PermissionUpdateMarker marker;

      synchronized (this)
      {
        if (closed || processingInvalidation || invalidationQueue.isEmpty())
        {
          return false;
        }

        if (closed || !canProcess(invalidationQueue.get(0)))
        {
          return false;
        }

        processingInvalidation = true;
        processingInvalidationThread = Thread.currentThread();
        invalidation = invalidationQueue.remove(0);
        marker = null;
      }

      try
      {
        enterRevisionMutation();

        try
        {
          synchronized (this)
          {
            processingRevisionUpdate = true;
            marker = invalidation.requiresPermissionUpdate() ? beginPermissionUpdate() : null;
          }
        }
        finally
        {
          exitRevisionMutation();
        }

        boolean cacheEventsDeferred = false;
        Runnable postInvalidationRunnable;

        try
        {
          revisionManager.beginCacheEventDeferral();
          cacheEventsDeferred = true;
          postInvalidationRunnable = invalidation.process(marker);
        }
        finally
        {
          finishRevisionUpdate();

          if (cacheEventsDeferred)
          {
            revisionManager.endCacheEventDeferral();
          }
        }

        boolean closeMarker;

        synchronized (this)
        {
          closeMarker = closed || postInvalidationRunnable == null;
          if (!closeMarker)
          {
            postInvalidationQueue.add(postInvalidationRunnable);
          }
        }

        if (closeMarker && marker != null)
        {
          marker.close();
        }
      }
      catch (RuntimeException | Error ex)
      {
        if (marker != null)
        {
          marker.close();
        }

        finishProcessingInvalidation();
        throw ex;
      }

      return true;
    }

    private synchronized void finishProcessingInvalidation()
    {
      processingInvalidation = false;
      processingRevisionUpdate = false;
      processingInvalidationThread = null;
      notifyAll();
    }

    private synchronized void finishRevisionUpdate()
    {
      processingRevisionUpdate = false;
      notifyAll();
    }

    public void close()
    {
      List<PermissionUpdateMarker> markers;

      synchronized (this)
      {
        closed = true;
        markers = new ArrayList<>(permissionUpdateMarkers);
        postInvalidationQueue.clear();
      }

      Throwable failure = null;

      for (PermissionUpdateMarker marker : markers)
      {
        try
        {
          marker.close();
        }
        catch (RuntimeException | Error ex)
        {
          if (failure == null)
          {
            failure = ex;
          }
          else
          {
            failure.addSuppressed(ex);
          }
        }
      }

      boolean interrupted = false;

      synchronized (this)
      {
        while (processingInvalidation && processingInvalidationThread != Thread.currentThread()
            || revisionMutationThread != null && revisionMutationThread != Thread.currentThread())
        {
          try
          {
            wait();
          }
          catch (InterruptedException ex)
          {
            interrupted = true;
          }
        }
      }

      if (interrupted)
      {
        Thread.currentThread().interrupt();
      }

      if (failure != null)
      {
        OM.LOG.error(failure);
      }
    }

    private void enterRevisionMutation()
    {
      synchronized (this)
      {
        awaitRevisionMutation();
        revisionMutationThread = Thread.currentThread();
        ++revisionMutationDepth;
      }
    }

    private void exitRevisionMutation()
    {
      synchronized (this)
      {
        if (revisionMutationThread != Thread.currentThread() || revisionMutationDepth <= 0)
        {
          throw new IllegalStateException("Revision mutation must be exited by its starting thread"); //$NON-NLS-1$
        }

        if (--revisionMutationDepth == 0)
        {
          revisionMutationThread = null;
          notifyAll();
        }
      }
    }

    private void awaitRevisionMutation()
    {
      boolean interrupted = false;
      while (revisionMutationThread != null && revisionMutationThread != Thread.currentThread() //
          || processingRevisionUpdate && processingInvalidationThread != Thread.currentThread())
      {
        try
        {
          wait();
        }
        catch (InterruptedException ex)
        {
          interrupted = true;
        }
      }

      if (interrupted)
      {
        Thread.currentThread().interrupt();
      }
    }

    private void awaitLocalCommitBarrier()
    {
      boolean interrupted = false;

      while (processingRevisionUpdate && processingInvalidationThread != Thread.currentThread() //
          || revisionMutationThread != null && revisionMutationThread != Thread.currentThread())
      {
        try
        {
          wait();
        }
        catch (InterruptedException ex)
        {
          interrupted = true;
        }
      }

      if (interrupted)
      {
        Thread.currentThread().interrupt();
      }
    }

    private synchronized long getRevisionMutationGeneration()
    {
      return revisionMutationGeneration;
    }

    private PermissionUpdateMarker beginPermissionUpdate()
    {
      revisionManager.beginPermissionUpdate();
      PermissionUpdateMarker marker = new PermissionUpdateMarker();
      permissionUpdateMarkers.add(marker);
      return marker;
    }

    private boolean canProcess(SessionInvalidation invalidation)
    {
      if (options().isPassiveUpdateEnabled())
      {
        long previousTimeStamp = invalidation.getPreviousTimeStamp();
        long lastUpdateTime = getLastUpdateTime();
        return previousTimeStamp <= lastUpdateTime; // Can be smaller in replication scenarios
      }

      return unfinishedLocalCommits.size() == 1; // Ourselves
    }

    /**
     * Coordinates one permission update across invalidation scheduling and its possibly deferred callback.
     *
     * @author Eike Stepper
     */
    private final class PermissionUpdateMarker
    {
      private final AtomicBoolean closed = new AtomicBoolean();

      public PermissionUpdateMarker()
      {
      }

      public void enterUpdater()
      {
        if (closed.get())
        {
          throw new IllegalStateException("Permission update marker is closed"); //$NON-NLS-1$
        }

        revisionManager.enterPermissionUpdater();
      }

      public void exitUpdater()
      {
        revisionManager.exitPermissionUpdater();
      }

      public void close()
      {
        if (closed.compareAndSet(false, true))
        {
          permissionUpdateMarkers.remove(this);
          revisionManager.endPermissionUpdate();
        }
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class SessionInvalidation implements Comparable<SessionInvalidation>
  {
    private final InvalidationData invalidationData;

    private final Runnable lockCacheUpdate;

    private final CDOCommitInfo commitInfo;

    public SessionInvalidation(InvalidationData invalidationData, Runnable lockCacheUpdate)
    {
      this.invalidationData = invalidationData;
      this.lockCacheUpdate = lockCacheUpdate;
      commitInfo = invalidationData.getCommitInfo();
    }

    public long getTimeStamp()
    {
      return commitInfo.getTimeStamp();
    }

    public long getPreviousTimeStamp()
    {
      return commitInfo.getPreviousTimeStamp();
    }

    public boolean requiresPermissionUpdate()
    {
      return commitInfo.getBranch() != null && invalidationData.getSecurityImpact() != CommitNotificationInfo.IMPACT_NONE;
    }

    @Override
    public int compareTo(SessionInvalidation o)
    {
      return CDOCommonUtil.compareTimeStamps(getTimeStamp(), o.getTimeStamp());
    }

    @Override
    public String toString()
    {
      return Long.toString(getTimeStamp() % 10000);
    }

    public Runnable process(SessionInvalidator.PermissionUpdateMarker permissionUpdateMarker)
    {
      long timeStamp = getTimeStamp();

      if (DEBUG_INVALIDATION)
      {
        IOUtil.OUT().println(CDOSessionImpl.this + " [" + getLastUpdateTime() % 10000 + "] " + timeStamp % 10000 + "    INVALIDATE");
      }

      try
      {
        InternalCDOView[] views = getViews();
        Map<CDOID, InternalCDORevision> oldRevisions = null;

        CDOBranch branch = commitInfo.getBranch();
        boolean success = branch != null;
        if (success)
        {
          oldRevisions = reviseRevisions();
          commitInfoManager.setLastCommitOfBranch(branch, timeStamp);
        }

        if (options.isPassiveUpdateEnabled()/* || sender != null */)
        {
          setLastUpdateTime(timeStamp);
        }

        Map<CDOID, InternalCDORevision> oldRevisionsFinal = oldRevisions;

        Consumer<Boolean> processInvalidation = lockCoveredBySnapshot -> {
          Map<CDORevision, CDOPermission> oldPermissions = null;
          CDOLockChangeInfo lockChangeInfo = invalidationData.getLockChangeInfo();
          InternalCDOTransaction sender = invalidationData.getSender();

          if (success)
          {
            if (!lockCoveredBySnapshot && lockCacheUpdate != null)
            {
              lockCacheUpdate.run();
            }

            if (invalidationData.getSecurityImpact() != CommitNotificationInfo.IMPACT_NONE)
            {
              permissionUpdateMarker.enterUpdater();

              try
              {
                oldPermissions = updatePermissions(commitInfo);
              }
              finally
              {
                permissionUpdateMarker.exitUpdater();
              }
            }

            if (!lockCoveredBySnapshot && lockChangeInfo != null)
            {
              // Do not notify views because that will happen in invalidateView() below.
              doHandleLockNotification(invalidationData.getLockModCount(), lockChangeInfo, sender, false);
            }

            fireEvent(
                new SessionInvalidationEvent(sender, commitInfo, invalidationData.getSecurityImpact(), oldPermissions, invalidationData.getLockModCount()));
            commitInfoManager.notifyCommitInfoHandlers(commitInfo);
          }

          boolean clearResourcePathCache = invalidationData.isClearResourcePathCache();

          for (InternalCDOView view : views)
          {
            // The sender (committing view) is already valid, just the timestamp must be set "in sequence".
            // Setting the sender's timestamp synchronously can lead to deadlock.
            invalidateView(commitInfo, view, sender, oldRevisionsFinal, clearResourcePathCache, lockCoveredBySnapshot ? null : lockChangeInfo, oldPermissions);
          }
        };

        Runnable invalidationRunnable = () -> {
          try
          {
            processInvalidation.accept(false);
          }
          finally
          {
            if (permissionUpdateMarker != null)
            {
              permissionUpdateMarker.close();
            }
          }
        };

        Runnable snapshotCoveredInvalidationRunnable = () -> {
          try
          {
            processInvalidation.accept(true);
          }
          finally
          {
            if (permissionUpdateMarker != null)
            {
              permissionUpdateMarker.close();
            }
          }
        };

        return () -> {
          try
          {
            long lockModCount = invalidationData.getLockModCount();
            if (lockModCount > 0L)
            {
              enqueueLockChangeAsync(lockModCount, invalidationRunnable, snapshotCoveredInvalidationRunnable);
            }
            else
            {
              invalidationRunnable.run();
            }
          }
          catch (RuntimeException | Error ex)
          {
            if (permissionUpdateMarker != null)
            {
              permissionUpdateMarker.close();
            }

            throw ex;
          }
        };
      }
      catch (RuntimeException ex)
      {
        if (isActive())
        {
          throw ex;
        }

        if (TRACER.isEnabled())
        {
          TRACER.trace(Messages.getString("CDOSessionImpl.2")); //$NON-NLS-1$
        }
      }

      return null;
    }

    private Map<CDOID, InternalCDORevision> reviseRevisions()
    {
      Map<CDOID, InternalCDORevision> oldRevisions = null;
      CDOBranch newBranch = commitInfo.getBranch();
      long timeStamp = getTimeStamp();

      // Cache new revisions
      List<CDOIDAndVersion> newObjects = commitInfo.getNewObjects();
      for (CDOIDAndVersion key : newObjects)
      {
        if (key instanceof InternalCDORevision)
        {
          InternalCDORevision newRevision = (InternalCDORevision)key;
          invalidator.enterRevisionMutation();

          try
          {
            addNewRevision(newRevision);
          }
          finally
          {
            invalidator.exitRevisionMutation();
          }
        }
      }

      // Apply deltas and cache the resulting new revisions, if possible...
      for (CDORevisionKey key : commitInfo.getChangedObjects())
      {
        CDOID id = key.getID();
        if (key instanceof CDORevisionDelta)
        {
          CDORevisionDelta revisionDelta = (CDORevisionDelta)key;

          OldValueRequirements requirements = collectOldValueRequirements(revisionDelta);
          InternalCDORevision oldRevision;
          InternalCDORevision workingRevision;
          long mutationGeneration;
          invalidator.enterRevisionMutation();

          try
          {
            oldRevision = (InternalCDORevision)revisionManager.request().lookupCacheOnly().getRevisionByVersion(id, revisionDelta);
            workingRevision = oldRevision == null ? null : oldRevision.copy();
            mutationGeneration = invalidator.getRevisionMutationGeneration();
          }
          finally
          {
            invalidator.exitRevisionMutation();
          }

          if (oldRevision != null)
          {
            for (;;)
            {
              fulfillOldValueRequirements(workingRevision, revisionDelta, requirements);
              addOldValuesToDelta(workingRevision, revisionDelta);

              boolean retry = false;
              invalidator.enterRevisionMutation();

              try
              {
                long currentMutationGeneration = invalidator.getRevisionMutationGeneration();
                if (currentMutationGeneration != mutationGeneration)
                {
                  workingRevision = oldRevision.copy();
                  mutationGeneration = currentMutationGeneration;
                  retry = true;
                }
                else
                {
                  InternalCDORevision newRevision = workingRevision.copy();
                  newRevision.adjustForCommit(newBranch, timeStamp);

                  CDORevisable target = revisionDelta.getTarget();
                  if (target != null)
                  {
                    newRevision.setVersion(target.getVersion());
                  }

                  boolean bypassPermissionChecks = newRevision.bypassPermissionChecks(true);

                  try
                  {
                    revisionDelta.applyTo(newRevision);
                    newRevision.setPermission(oldRevision.getPermission());
                  }
                  finally
                  {
                    newRevision.bypassPermissionChecks(bypassPermissionChecks);
                    newRevision.freeze();
                  }

                  addNewRevision(newRevision);

                  if (oldRevisions == null)
                  {
                    oldRevisions = CDOIDUtil.createMap();
                  }

                  oldRevisions.put(id, oldRevision);
                }
              }
              finally
              {
                invalidator.exitRevisionMutation();
              }

              if (!retry)
              {
                break;
              }
            }
          }
        }
        else
        {
          // ... otherwise try to revise old revision if it is in the same branch
          if (key.getBranch() == newBranch)
          {
            invalidator.enterRevisionMutation();

            try
            {
              revisionManager.reviseVersion(id, key, timeStamp);
            }
            finally
            {
              invalidator.exitRevisionMutation();
            }
          }
        }
      }

      // Revise old revisions
      for (CDOIDAndVersion key : commitInfo.getDetachedObjects())
      {
        CDOID id = key.getID();
        invalidator.enterRevisionMutation();

        try
        {
          revisionManager.reviseDetached(id, newBranch.getVersion(key.getVersion()), timeStamp);
        }
        finally
        {
          invalidator.exitRevisionMutation();
        }
      }

      return oldRevisions;
    }

    private CDORevision addNewRevision(InternalCDORevision newRevision)
    {
      newRevision = (InternalCDORevision)revisionManager.internRevision(newRevision);
      Map<CDOID, CDOPermission> newPermissions = invalidationData.getNewPermissions();
      if (newPermissions != null)
      {
        CDOPermission newPermission = newPermissions.get(newRevision.getID());
        if (newPermission != null)
        {
          newRevision.setPermission(newPermission);
        }
      }

      return newRevision;
    }

    private void invalidateView(CDOCommitInfo commitInfo, InternalCDOView view, InternalCDOTransaction sender, Map<CDOID, InternalCDORevision> oldRevisions,
        boolean clearResourcePathCache, CDOLockChangeInfo lockChangeInfo, Map<CDORevision, CDOPermission> oldPermissions)
    {
      try
      {
        byte securityImpact = invalidationData.getSecurityImpact();

        ViewInvalidationData invalidationData = new ViewInvalidationData();
        invalidationData.setLastUpdateTime(getTimeStamp());
        invalidationData.setSecurityImpact(securityImpact);
        invalidationData.setAsync(true);

        // The committing view (sender) is already valid, just the timestamp must be set "in sequence".
        // Setting the sender's timestamp synchronously can lead to deadlock
        if (view != sender)
        {
          invalidationData.setBranch(commitInfo.getBranch());
          invalidationData.setAllChangedObjects(commitInfo.getChangedObjects());
          invalidationData.setAllDetachedObjects(commitInfo.getDetachedObjects());
          invalidationData.setOldRevisions(oldRevisions);
          invalidationData.setClearResourcePathCache(clearResourcePathCache);
          invalidationData.setLockChangeInfo(lockChangeInfo);
          invalidationData.setOldPermissions(oldPermissions);
        }

        view.invalidate(invalidationData);
      }
      catch (RuntimeException ex)
      {
        if (view.isActive())
        {
          OM.LOG.error(ex);
        }
        else
        {
          if (TRACER.isEnabled())
          {
            TRACER.trace(Messages.getString("CDOSessionImpl.1")); //$NON-NLS-1$
          }
        }
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class SessionInvalidationEvent extends SessionPermissionsChangedEvent implements InternalCDOSessionInvalidationEvent
  {
    private static final long serialVersionUID = 1L;

    private final InternalCDOTransaction sender;

    private final CDOCommitInfo commitInfo;

    private final byte securityImpact;

    private final long lockModCount;

    public SessionInvalidationEvent(InternalCDOTransaction sender, CDOCommitInfo commitInfo, byte securityImpact,
        Map<CDORevision, CDOPermission> oldPermissions, long lockModCount)
    {
      super(oldPermissions);
      this.sender = sender;
      this.commitInfo = commitInfo;
      this.securityImpact = securityImpact;
      this.lockModCount = lockModCount;
    }

    @Override
    public CDOCommitInfoManager getCommitInfoManager()
    {
      return commitInfo.getCommitInfoManager();
    }

    @Override
    public CDOTransaction getLocalTransaction()
    {
      return sender;
    }

    @Override
    @Deprecated
    public InternalCDOView getView()
    {
      return sender;
    }

    @Override
    public boolean isRemote()
    {
      return sender == null;
    }

    @Override
    public long getLockModCount()
    {
      return lockModCount;
    }

    @Override
    public CDOBranch getBranch()
    {
      return commitInfo.getBranch();
    }

    @Override
    public long getTimeStamp()
    {
      return commitInfo.getTimeStamp();
    }

    @Override
    public long getPreviousTimeStamp()
    {
      return commitInfo.getPreviousTimeStamp();
    }

    @Override
    public CDOCommitInfo getPreviousCommitInfo()
    {
      return commitInfo.getPreviousCommitInfo();
    }

    @Override
    public String getUserID()
    {
      return commitInfo.getUserID();
    }

    @Override
    public String getComment()
    {
      return commitInfo.getComment();
    }

    @Override
    public CDOBranchPoint getMergeSource()
    {
      return commitInfo.getMergeSource();
    }

    @Override
    public CDOCommitInfo getMergedCommitInfo()
    {
      CDOBranchPoint mergeSource = getMergeSource();
      return mergeSource == null ? null : commitInfoManager.getCommitInfo(mergeSource.getBranch(), mergeSource.getTimeStamp(), false);
    }

    @Override
    public boolean isEmpty()
    {
      return false;
    }

    @Override
    public boolean isInitialCommit()
    {
      return commitInfo.isInitialCommit();
    }

    @Override
    public boolean isCommitDataLoaded()
    {
      return commitInfo.isCommitDataLoaded();
    }

    @Override
    public CDOChangeSetData copy()
    {
      return commitInfo.copy();
    }

    @Override
    public void merge(CDOChangeSetData changeSetData)
    {
      commitInfo.merge(changeSetData);
    }

    @Override
    public List<CDOPackageUnit> getNewPackageUnits()
    {
      return commitInfo.getNewPackageUnits();
    }

    @Override
    public List<CDOIDAndVersion> getNewObjects()
    {
      return commitInfo.getNewObjects();
    }

    @Override
    public List<CDORevisionKey> getChangedObjects()
    {
      return commitInfo.getChangedObjects();
    }

    @Override
    public List<CDOIDAndVersion> getDetachedObjects()
    {
      return commitInfo.getDetachedObjects();
    }

    @Override
    public List<CDOID> getAffectedIDs()
    {
      return commitInfo.getAffectedIDs();
    }

    @Override
    public Map<CDOID, CDOChangeKind> getChangeKinds()
    {
      return commitInfo.getChangeKinds();
    }

    @Override
    public CDOChangeKind getChangeKind(CDOID id)
    {
      return commitInfo.getChangeKind(id);
    }

    @Override
    public byte getSecurityImpact()
    {
      return securityImpact;
    }

    @Override
    public String toString()
    {
      return "CDOSessionInvalidationEvent[" + commitInfo + "]"; //$NON-NLS-1$ //$NON-NLS-2$
    }
  }

  /**
   * @author Eike Stepper
   */
  private class SessionPermissionsChangedEvent extends Event implements CDOSessionPermissionsChangedEvent
  {
    private static final long serialVersionUID = 1L;

    private final Map<CDORevision, CDOPermission> oldPermissions;

    public SessionPermissionsChangedEvent(Map<CDORevision, CDOPermission> oldPermissions)
    {
      super(CDOSessionImpl.this);
      this.oldPermissions = oldPermissions;
    }

    @Override
    public CDOSession getSource()
    {
      return (CDOSession)super.getSource();
    }

    @Override
    public Map<CDORevision, CDOPermission> getOldPermissions()
    {
      return oldPermissions;
    }

    @Override
    public String toString()
    {
      return "CDOSessionPermissionsChangedEvent[" + oldPermissions + "]"; //$NON-NLS-1$ //$NON-NLS-2$
    }
  }

  /**
   * @author Caspar De Groot
   * @since 4.1
   */
  private final class SessionLocksChangedEvent extends AbstractLocksChangedEvent implements CDOSessionLocksChangedEvent
  {
    private static final long serialVersionUID = 1L;

    private final long lockModCount;

    public SessionLocksChangedEvent(InternalCDOView sender, CDOLockChangeInfo lockChangeInfo, long lockModCount)
    {
      super(CDOSessionImpl.this, sender, lockChangeInfo);
      this.lockModCount = lockModCount;
    }

    @Override
    public CDOSession getSource()
    {
      return (CDOSession)super.getSource();
    }

    @Override
    public long getLockModCount()
    {
      return lockModCount;
    }

    @Override
    protected InternalCDOSession getSession()
    {
      return (InternalCDOSession)getSource();
    }

    @Override
    protected String formatEventName()
    {
      return "CDOSessionLocksChangedEvent";
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class OldValueRequirements
  {
    private final Set<EStructuralFeature> scalarFeatures = new HashSet<>();

    private final Set<EStructuralFeature> fullFeatures = new HashSet<>();

    private final Set<CDOFeatureDelta> positionDeltas = new HashSet<>();

    private void addScalar(EStructuralFeature feature)
    {
      if (!fullFeatures.contains(feature))
      {
        scalarFeatures.add(feature);
      }
    }

    private void addFullFeature(EStructuralFeature feature)
    {
      fullFeatures.add(feature);
      scalarFeatures.remove(feature);
      positionDeltas.removeIf(delta -> delta.getFeature() == feature);
    }

    private void addPosition(CDOFeatureDelta delta)
    {
      if (!fullFeatures.contains(delta.getFeature()))
      {
        positionDeltas.add(delta);
      }
    }
  }

  @Override
  @Deprecated
  public void sequenceLockChange(long lockModCount, Runnable action, boolean wait)
  {
    sequenceLockChange(lockModCount, action, null, wait);
  }

  @Override
  @Deprecated
  public void enqueueLockChange(long lockModCount, Runnable action)
  {
    enqueueLockChange(lockModCount, action, null);
  }

  @Override
  @Deprecated
  public boolean awaitLockStateQuery(CompletableFuture<Boolean> completion)
  {
    return awaitLockStateQuery(getCurrentLockModCount(), completion);
  }

  @Override
  @Deprecated
  public org.eclipse.emf.cdo.common.protocol.CDOAuthenticator getAuthenticator()
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void setAuthenticator(org.eclipse.emf.cdo.common.protocol.CDOAuthenticator authenticator)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void handleBranchNotification(InternalCDOBranch branch)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void handleCommitNotification(CDOCommitInfo commitInfo)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void handleCommitNotification(CDOCommitInfo commitInfo, boolean clearResourcePathCache)
  {
    throw new UnsupportedOperationException();
  }

  @Deprecated
  @Override
  public void handleLockNotification(CDOLockChangeInfo lockChangeInfo, InternalCDOView sender)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void invalidate(CDOCommitInfo commitInfo, InternalCDOTransaction sender)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void invalidate(CDOCommitInfo commitInfo, InternalCDOTransaction sender, boolean clearResourcePathCache)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void invalidate(CDOCommitInfo commitInfo, InternalCDOTransaction sender, boolean clearResourcePathCache, byte securityImpact,
      Map<CDOID, CDOPermission> newPermissions)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public CDORevisionAvailabilityInfo createRevisionAvailabilityInfo(CDOBranchPoint branchPoint)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void cacheRevisions(CDORevisionAvailabilityInfo info)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void acquireAtomicRequestLock(Object key)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void releaseAtomicRequestLock(Object key)
  {
    throw new UnsupportedOperationException();
  }
}
