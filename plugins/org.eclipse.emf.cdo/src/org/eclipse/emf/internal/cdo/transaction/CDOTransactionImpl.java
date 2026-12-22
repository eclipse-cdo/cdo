/*
 * Copyright (c) 2009-2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 *    Simon McDuff - maintenance
 *    Victor Roldan Betancort - maintenance
 *    Gonzague Reydet - bug 298334
 *    Andre Dietisheim - bug 256649
 *    Caspar De Groot - bug 290032 (Sticky views)
 */
package org.eclipse.emf.internal.cdo.transaction;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.CDOObjectReference;
import org.eclipse.emf.cdo.CDOState;
import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchManager;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchPointRange;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOChangeSet;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoManager;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDGenerator;
import org.eclipse.emf.cdo.common.id.CDOIDProvider;
import org.eclipse.emf.cdo.common.id.CDOIDReference;
import org.eclipse.emf.cdo.common.id.CDOIDTemp;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.id.CDOIdentifiable;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.common.lob.CDOLobStore;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockDelta;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.lock.CDOLockUtil;
import org.eclipse.emf.cdo.common.model.CDOPackageRegistry;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol.CommitData;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDOListFactory;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.common.revision.CDORevisionFactory;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config.LookupMode;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOListFeatureDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOOriginSizeProvider;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.common.revision.delta.CDOSetFeatureDelta;
import org.eclipse.emf.cdo.common.util.CDOException;
import org.eclipse.emf.cdo.common.util.CDOResourceNodeNotFoundException;
import org.eclipse.emf.cdo.eresource.CDOBinaryResource;
import org.eclipse.emf.cdo.eresource.CDOFileResource;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceFolder;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
import org.eclipse.emf.cdo.eresource.CDOTextResource;
import org.eclipse.emf.cdo.eresource.EresourceFactory;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.eresource.impl.CDOResourceImpl;
import org.eclipse.emf.cdo.eresource.impl.CDOResourceNodeImpl;
import org.eclipse.emf.cdo.internal.common.commit.CDOChangeSetDataImpl;
import org.eclipse.emf.cdo.internal.common.commit.CDOChangeSetImpl;
import org.eclipse.emf.cdo.internal.common.commit.DelegatingCommitInfo;
import org.eclipse.emf.cdo.internal.common.commit.FailureCommitInfo;
import org.eclipse.emf.cdo.internal.common.revision.CDOListWithElementProxiesImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDORevisionDeltaImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDOSetFeatureDeltaImpl;
import org.eclipse.emf.cdo.internal.common.revision.delta.CDOUnsetFeatureDeltaImpl;
import org.eclipse.emf.cdo.session.CDORepositoryInfo;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.branch.CDOBranchUtil;
import org.eclipse.emf.cdo.spi.common.commit.CDOCommitInfoUtil;
import org.eclipse.emf.cdo.spi.common.commit.InternalCDOCommitInfoManager;
import org.eclipse.emf.cdo.spi.common.lock.InternalCDOLockState;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOClassInfo;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageUnit;
import org.eclipse.emf.cdo.spi.common.protocol.CDODataInputImpl;
import org.eclipse.emf.cdo.spi.common.protocol.CDODataOutputImpl;
import org.eclipse.emf.cdo.spi.common.revision.CDOIDMapper;
import org.eclipse.emf.cdo.spi.common.revision.CDORevisionProviderWithSynthetics;
import org.eclipse.emf.cdo.spi.common.revision.CDORevisionUnchunker;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager;
import org.eclipse.emf.cdo.spi.common.revision.ManagedRevisionProvider;
import org.eclipse.emf.cdo.spi.common.revision.SyntheticCDORevision;
import org.eclipse.emf.cdo.transaction.CDOCommitContext;
import org.eclipse.emf.cdo.transaction.CDOConflictResolver;
import org.eclipse.emf.cdo.transaction.CDOConflictResolver2;
import org.eclipse.emf.cdo.transaction.CDOConflictResolver3;
import org.eclipse.emf.cdo.transaction.CDODefaultTransactionHandler1;
import org.eclipse.emf.cdo.transaction.CDOMerger;
import org.eclipse.emf.cdo.transaction.CDOMergerBaseAware;
import org.eclipse.emf.cdo.transaction.CDONestedTransaction;
import org.eclipse.emf.cdo.transaction.CDOSavepoint;
import org.eclipse.emf.cdo.transaction.CDOStaleReferenceCleaner;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.transaction.CDOTransaction.Options.AutoReleaseLocksEvent.AutoReleaseLocksEnabledEvent;
import org.eclipse.emf.cdo.transaction.CDOTransaction.Options.AutoReleaseLocksEvent.AutoReleaseLocksExemptionsEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionConflictChangedEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionConflictRemovedEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionFinishedEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler1;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler2;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandler3;
import org.eclipse.emf.cdo.transaction.CDOTransactionHandlerBase;
import org.eclipse.emf.cdo.transaction.CDOTransactionScope;
import org.eclipse.emf.cdo.transaction.CDOTransactionScopeClosedEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionScopeOpenedEvent;
import org.eclipse.emf.cdo.transaction.CDOTransactionStartedEvent;
import org.eclipse.emf.cdo.transaction.CDOUndoDetector;
import org.eclipse.emf.cdo.util.CDOURIUtil;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.ConcurrentAccessException;
import org.eclipse.emf.cdo.util.DanglingIntegrityException;
import org.eclipse.emf.cdo.util.DanglingReferenceException;
import org.eclipse.emf.cdo.util.LocalCommitConflictException;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.cdo.view.CDOQuery;

import org.eclipse.emf.internal.cdo.CDOObjectImpl;
import org.eclipse.emf.internal.cdo.bundle.OM;
import org.eclipse.emf.internal.cdo.messages.Messages;
import org.eclipse.emf.internal.cdo.object.CDONotificationBuilder;
import org.eclipse.emf.internal.cdo.object.CDOObjectMerger;
import org.eclipse.emf.internal.cdo.object.CDOObjectReferenceImpl;
import org.eclipse.emf.internal.cdo.object.CDOObjectWrapper;
import org.eclipse.emf.internal.cdo.query.CDOQueryImpl;
import org.eclipse.emf.internal.cdo.session.CDOCollectionLoadingResolver;
import org.eclipse.emf.internal.cdo.util.CDOExceptionUtil;
import org.eclipse.emf.internal.cdo.util.CDORevisionTransitionUtil;
import org.eclipse.emf.internal.cdo.util.CommitIntegrityCheck;
import org.eclipse.emf.internal.cdo.util.CompletePackageClosure;
import org.eclipse.emf.internal.cdo.util.IPackageClosure;
import org.eclipse.emf.internal.cdo.view.CDOStateMachine;
import org.eclipse.emf.internal.cdo.view.CDOViewImpl;

import org.eclipse.net4j.util.ObjectUtil;
import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.collection.AbstractCloseableIterator;
import org.eclipse.net4j.util.collection.ByteArrayWrapper;
import org.eclipse.net4j.util.collection.CloseableIterator;
import org.eclipse.net4j.util.collection.ComposedIterator;
import org.eclipse.net4j.util.collection.ConcurrentArray;
import org.eclipse.net4j.util.collection.DelegatingCloseableIterator;
import org.eclipse.net4j.util.collection.Pair;
import org.eclipse.net4j.util.concurrent.Access;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.net4j.util.concurrent.TimeoutRuntimeException;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.io.ExtendedDataInputStream;
import org.eclipse.net4j.util.io.ExtendedDataOutputStream;
import org.eclipse.net4j.util.io.RemoteException;
import org.eclipse.net4j.util.om.OMPlatform;
import org.eclipse.net4j.util.om.monitor.MonitorCanceledException;
import org.eclipse.net4j.util.om.trace.ContextTracer;
import org.eclipse.net4j.util.options.OptionsEvent;
import org.eclipse.net4j.util.transaction.TransactionException;

import org.eclipse.emf.common.notify.NotificationChain;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.impl.EClassImpl;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EContentsEList;
import org.eclipse.emf.ecore.util.ECrossReferenceEList;
import org.eclipse.emf.spi.cdo.CDOLockStateCache;
import org.eclipse.emf.spi.cdo.CDORevisionChangeUtil;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.CDOSessionProtocol.CommitTransactionResult;
import org.eclipse.emf.spi.cdo.CDOTransactionStrategy;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;
import org.eclipse.emf.spi.cdo.FSMUtil;
import org.eclipse.emf.spi.cdo.InternalCDOLockChangeCompletion;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOSavepoint;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOSession.CommitToken;
import org.eclipse.emf.spi.cdo.InternalCDOSession.InvalidationData;
import org.eclipse.emf.spi.cdo.InternalCDOSession.MergeData;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOUserSavepoint;
import org.eclipse.emf.spi.cdo.InternalCDOViewSet;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.SubMonitor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.MessageFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * @author Eike Stepper
 */
public class CDOTransactionImpl extends CDOViewImpl implements InternalCDOTransaction, TransactionHistory
{
  private static final ContextTracer TRACER = new ContextTracer(OM.DEBUG_TRANSACTION, CDOTransactionImpl.class);

  private static final boolean X_COMPRESSION = OMPlatform.INSTANCE.isProperty("org.eclipse.emf.cdo.transaction.X_COMPRESSION");

  private static final Config UNCHUNKED_LOADING_CONFIG = new Config(LookupMode.CACHE_THEN_LOADER, CDORevision.DEPTH_NONE, false, CDORevision.UNCHUNKED);

  private static final Config NO_CHUNKS_LOADING_CONFIG = new Config(LookupMode.CACHE_THEN_LOADER, CDORevision.DEPTH_NONE, false, 0);

  private static final LockType[] ALL_LOCK_TYPES = LockType.values();

  private static final CDOCommitInfo CONTINUE = new DelegatingCommitInfo()
  {
    @Override
    protected CDOCommitInfo getDelegate()
    {
      throw new UnsupportedOperationException();
    }
  };

  private final Object transactionHandlersLock = new Object();

  private final ConcurrentArray<CDOTransactionHandler1> transactionHandlers1 = new ConcurrentArray<>()
  {
    @Override
    protected CDOTransactionHandler1[] newArray(int length)
    {
      return new CDOTransactionHandler1[length];
    }
  };

  private final ConcurrentArray<CDOTransactionHandler2> transactionHandlers2 = new ConcurrentArray<>()
  {
    @Override
    protected CDOTransactionHandler2[] newArray(int length)
    {
      return new CDOTransactionHandler2[length];
    }
  };

  private TransactionBoundary currentBoundary = createBoundary(null);

  private InternalCDOSavepoint lastSavepoint = createSavepoint(null, currentBoundary);

  private InternalCDOSavepoint firstSavepoint = lastSavepoint;

  /**
   * Open closed-nesting scopes, ordered from outermost to innermost. Each scope begins at an invisible structural
   * boundary in the same repository commit epoch. Scope commit releases the active stack entry without merging or
   * relinking history; scope rollback restores to that begin boundary.
   */
  private final List<CDOTransactionScopeImpl> scopes = new ArrayList<>();

  private final ArrayDeque<IEvent> scopeEvents = new ArrayDeque<>();

  private boolean dispatchingScopeEvents;

  /**
   * Distinguishes a rollback requested by a retained public savepoint from the
   * root transaction rollback operation. Both operations use the transaction
   * strategy to restore state, but only the latter completes the root
   * transaction lifecycle.
   */
  private boolean rollingBackToSavepoint;

  private boolean dirty;

  private int conflict;

  private CDOTransactionStrategy transactionStrategy;

  private CDOIDGenerator idGenerator;

  private volatile long lastCommitTime = UNSPECIFIED_DATE;

  private long pendingLockChangeCount;

  private final List<InternalCDOLockChangeCompletion> pendingLockChangeCompletions = new ArrayList<>();

  private final Object pendingLockChangeLock = new Object();

  private final Object pendingLockChangeProcessingLock = new Object();

  private final ThreadLocal<Boolean> deferLockChangeWait = ThreadLocal.withInitial(() -> Boolean.FALSE);

  private String commitComment;

  private final Map<String, String> commitProperties = new HashMap<>();

  private CommitToken commitToken;

  private CDOBranchPoint commitMergeSource;

  // Bug 283985 (Re-attachment)
  private final ThreadLocal<Boolean> providingCDOID = new InheritableThreadLocal<>()
  {
    @Override
    protected Boolean initialValue()
    {
      return false;
    }
  };

  /**
   * An optional set to specify which objects in this TX are to be committed by {@link #commit()}
   */
  private Set<? extends EObject> committables;

  /**
   * Transaction-wide original revisions for persistent objects that have been modified, detached,
   * or otherwise need their pre-transaction baseline. This registry supports delta construction,
   * commit processing, and transient-object lookups; segment-local lifecycle rollback state is
   * deliberately held by {@link #lifecycleBeforeImages} instead.
   */
  private final Map<InternalCDOObject, InternalCDORevision> cleanRevisions = new CleanRevisionsMap();

  /**
   * The state that a lifecycle transition must be able to restore when its owning savepoint is rolled back.
   *
   * @see #detachObject(InternalCDOObject)
   */
  private final Map<TransactionBoundary, Map<InternalCDOObject, LifecycleBeforeImage>> lifecycleBeforeImages = new IdentityHashMap<>();

  private final Map<CDOObject, InternalCDOLockState> lockStatesOfNewObjects = new HashMap<>();

  public CDOTransactionImpl(CDOSession session, CDOBranch branch)
  {
    super(session, branch, UNSPECIFIED_DATE);
  }

  public CDOTransactionImpl(CDOSession session, String durableLockingID)
  {
    super(session, durableLockingID);
  }

  /**
   * @since 2.0
   */
  @Override
  public OptionsImpl options()
  {
    return (OptionsImpl)super.options();
  }

  /**
   * @since 2.0
   */
  @Override
  protected OptionsImpl createOptions()
  {
    return new OptionsImpl();
  }

  @Override
  public boolean isReadOnly()
  {
    return false;
  }

  @Override
  public boolean setBranchPoint(CDOBranchPoint branchPoint)
  {
    try (Access access = access())
    {
      if (branchPoint.getTimeStamp() != UNSPECIFIED_DATE)
      {
        throw new IllegalArgumentException("Changing the target time is not supported by transactions");
      }

      if (isDirty() && !getBranch().equals(branchPoint.getBranch()))
      {
        throw new IllegalStateException("Changing the target branch is impossible while transaction is dirty");
      }

      return super.setBranchPoint(branchPoint);
    }
  }

  @Override
  public void addTransactionHandler(CDOTransactionHandlerBase handler)
  {
    synchronized (transactionHandlersLock)
    {
      if (handler instanceof CDOTransactionHandler1)
      {
        transactionHandlers1.add((CDOTransactionHandler1)handler);
      }

      if (handler instanceof CDOTransactionHandler2)
      {
        transactionHandlers2.add((CDOTransactionHandler2)handler);
      }
    }
  }

  @Override
  public void removeTransactionHandler(CDOTransactionHandlerBase handler)
  {
    synchronized (transactionHandlersLock)
    {
      if (handler instanceof CDOTransactionHandler1)
      {
        transactionHandlers1.remove((CDOTransactionHandler1)handler);
      }

      if (handler instanceof CDOTransactionHandler2)
      {
        transactionHandlers2.remove((CDOTransactionHandler2)handler);
      }
    }
  }

  @Override
  public CDOTransactionHandler[] getTransactionHandlers()
  {
    Set<CDOTransactionHandler> result = new HashSet<>();
    synchronized (transactionHandlersLock)
    {
      CDOTransactionHandler1[] handlers1 = transactionHandlers1.get();
      if (handlers1 != null)
      {
        for (CDOTransactionHandler1 handler : handlers1)
        {
          if (handler instanceof CDOTransactionHandler)
          {
            result.add((CDOTransactionHandler)handler);
          }
        }
      }

      CDOTransactionHandler2[] handlers2 = transactionHandlers2.get();
      if (handlers2 != null)
      {
        for (CDOTransactionHandler2 handler : handlers2)
        {
          if (handler instanceof CDOTransactionHandler)
          {
            result.add((CDOTransactionHandler)handler);
          }
        }
      }
    }

    return result.toArray(new CDOTransactionHandler[result.size()]);
  }

  @Override
  public CDOTransactionHandler1[] getTransactionHandlers1()
  {
    synchronized (transactionHandlersLock)
    {
      return transactionHandlers1.get();
    }
  }

  @Override
  public CDOTransactionHandler2[] getTransactionHandlers2()
  {
    synchronized (transactionHandlersLock)
    {
      return transactionHandlers2.get();
    }
  }

  @Override
  public boolean isDirty()
  {
    if (isClosed())
    {
      return false;
    }

    return dirty;
  }

  @Override
  public void setDirty(boolean dirty)
  {
    if (this.dirty != dirty)
    {
      this.dirty = dirty;

      IListener[] listeners = getListeners();
      if (listeners.length != 0)
      {
        IEvent event = dirty ? new StartedEvent() : new FinishedEvent(false);
        fireEvent(event, listeners);
      }
    }
  }

  @Override
  public boolean hasConflict()
  {
    checkActive();
    return conflict > 0;
  }

  @Override
  public void setConflict(InternalCDOObject object)
  {
    IEvent event = null;

    try (Access access = access())
    {
      ++conflict;
      event = new ConflictAddedEvent(object, conflict);

    }

    fireEvent(event);
  }

  @Override
  public void removeConflict(InternalCDOObject object)
  {
    IEvent event = null;

    try (Access access = access())
    {
      if (conflict > 0)
      {
        --conflict;
        event = new ConflictRemovedEvent(object, conflict);
      }
    }

    fireEvent(event);
  }

  /**
   * @since 2.0
   */
  @Override
  public Set<CDOObject> getConflicts()
  {
    Set<CDOObject> conflicts = new HashSet<>();

    try (Access access = access())
    {
      for (CDOObject object : getDirtyObjects().values())
      {
        if (object.cdoConflict())
        {
          conflicts.add(object);
        }
      }

      for (CDOObject object : getDetachedObjects().values())
      {
        if (object.cdoConflict())
        {
          conflicts.add(object);
        }
      }
    }

    return conflicts;
  }

  @Override
  public CDOChangeSetData getChangeSetData()
  {
    checkActive();

    try (Access access = access())
    {
      return createCurrentChangeSetData();
    }
  }

  @Override
  public CDOChangeSetData revertTo(CDOBranchPoint branchPoint)
  {
    try (Access access = access())
    {
      List<CDORevision> cache = null;

      try
      {
        if (isDirty())
        {
          throw new IllegalStateException("Reverting dirty transactions not yet supported");
        }

        CDOBranchPoint startPoint = CDOBranchUtil.copyBranchPoint(this);
        CDOBranchPoint endPoint = CDOBranchUtil.copyBranchPoint(adjustBranchPoint(branchPoint));

        if (!CDOBranchUtil.isContainedBy(endPoint, startPoint))
        {
          throw new IllegalArgumentException("Can not revert to " + endPoint);
        }

        InternalCDOSession session = getSession();
        InternalCDORevisionManager revisionManager = session.getRevisionManager();

        CDOBranchPointRange range = CDOBranchUtil.createRange(startPoint, endPoint);
        CDOChangeSetData changeSetData = session.getSessionProtocol().loadChangeSets(range)[0];

        // Load and cache missing revisions.
        List<CDOID> ids = changeSetData.getAffectedIDs();
        cache = revisionManager.getRevisions(ids, startPoint, UNCHUNKED_LOADING_CONFIG);

        CDORevisionProvider startProvider = new ManagedRevisionProvider(revisionManager, startPoint).withSynthetics();
        CDORevisionProvider endProvider = new ManagedRevisionProvider(revisionManager, endPoint);

        return applyChangeSet(changeSetData, startProvider, endProvider, null, false).getChangeSetData();
      }
      finally
      {
        if (cache != null)
        {
          cache.clear();
        }
      }
    }
  }

  @Override
  public CDOChangeSetData merge(CDOBranch source, CDOMerger merger)
  {
    return merge(source.getHead(), merger);
  }

  @Override
  public CDOChangeSetData merge(CDOBranchPoint source, CDOMerger merger)
  {
    return merge(source, CDOBranchUtil.AUTO_BRANCH_POINT, merger);
  }

  @Override
  public CDOChangeSetData merge(CDOBranchPoint source, CDOBranchPoint sourceBase, CDOMerger merger)
  {
    return merge(source, sourceBase, null, merger);
  }

  @Override
  public CDOChangeSetData merge(CDOBranchPoint source, CDOBranchPoint sourceBase, CDOBranchPoint targetBase, CDOMerger merger)
  {
    try (Access access = access())
    {
      if (isDirty())
      {
        throw new IllegalStateException("Merging into dirty transactions not yet supported");
      }

      long now = getLastUpdateTime();
      CDOBranchPoint target = getBranch().getPoint(now);

      CDOBranchPoint effectiveSource = source.getTimeStamp() == UNSPECIFIED_DATE ? source.getBranch().getPoint(now) : source;

      if (CDOBranchUtil.isContainedBy(effectiveSource, target))
      {
        throw new IllegalArgumentException("Source is already contained in " + target);
      }

      if (sourceBase != CDOBranchUtil.AUTO_BRANCH_POINT)
      {
        if (sourceBase != null && !CDOBranchUtil.isContainedBy(sourceBase, effectiveSource))
        {
          throw new IllegalArgumentException("Source base is not contained in " + effectiveSource);
        }

        if (targetBase != null && !CDOBranchUtil.isContainedBy(targetBase, target))
        {
          throw new IllegalArgumentException("Target base is not contained in " + target);
        }
      }

      InternalCDOSession session = getSession();
      MergeData mergeData = session.getMergeData(target, effectiveSource, targetBase, sourceBase, true);

      CDOChangeSet sourceChanges = mergeData.getSourceChanges();
      CDOChangeSet targetChanges = mergeData.getTargetChanges();

      Map<CDOID, Set<EStructuralFeature>> semanticListFeatures = merger instanceof DefaultCDOMerger.PerFeature.ManyValued //
          ? collectSemanticListFeatures(targetChanges, sourceChanges) //
          : new HashMap<>();
      collectCoordinateChangingFeatures(semanticListFeatures, targetChanges);
      collectCoordinateChangingFeatures(semanticListFeatures, sourceChanges);

      if (!semanticListFeatures.isEmpty())
      {
        targetChanges = scopeSemanticListMaterialization(targetChanges, semanticListFeatures);
        sourceChanges = scopeSemanticListMaterialization(sourceChanges, semanticListFeatures);
      }

      CDORevisionProvider resultBaseProvider = mergeData.getTargetBaseInfo();
      CDORevisionProvider targetProvider = mergeData.getTargetInfo();
      boolean asymmetricBases = !mergeData.getTargetBase().equals(mergeData.getSourceBase());

      CDOBranchPoint resultBase = mergeData.getResultBase();
      CDOChangeSetData result;

      if (asymmetricBases && merger instanceof CDOMergerBaseAware)
      {
        // Automatic remerge can select different source and target bases. Preserve the original causal change sets and
        // supply the exact causal base states retained by MergeData so the semantic list merger can distinguish
        // unobserved occurrences from removals without losing the delta histories' original coordinate systems.
        CDORevisionProvider targetBaseProvider = mergeData.getTargetBaseInfo();
        CDORevisionProvider sourceBaseProvider = mergeData.getSourceBaseInfo();
        if (resultBase != null)
        {
          CDORevisionManager revisionManager = session.getRevisionManager();

          // Use a full result-base provider: a partial MergeData map may omit an affected ID needed to establish
          // semantic list identity or to classify a result-base-relative goal.
          resultBaseProvider = new ManagedRevisionProvider(revisionManager, resultBase).withSynthetics();
        }

        if (!semanticListFeatures.isEmpty())
        {
          targetBaseProvider = scopeSemanticListMaterialization(targetBaseProvider, semanticListFeatures);
          sourceBaseProvider = scopeSemanticListMaterialization(sourceBaseProvider, semanticListFeatures);
          resultBaseProvider = scopeSemanticListMaterialization(resultBaseProvider, semanticListFeatures);
        }

        result = ((CDOMergerBaseAware)merger).merge(targetChanges, sourceChanges, targetBaseProvider, sourceBaseProvider, resultBaseProvider);
      }
      else
      {
        // Preserve the established common-base CDOMerger contract. In particular, this keeps common-base per-feature
        // dispatch on the historic three-parameter ancestor hook.
        result = merger.merge(targetChanges, sourceChanges);
      }

      if (result == null)
      {
        return null;
      }

      ApplyChangeSetResult changeSetResult = applyChangeSet(result, resultBaseProvider, targetProvider, effectiveSource, false);
      commitMergeSource = effectiveSource;
      return changeSetResult.getChangeSetData();
    }
  }

  public CDOChangeSetData remerge(CDOBranchPoint source, CDOMerger merger)
  {
    return merge(source, CDOBranchUtil.AUTO_BRANCH_POINT, merger);
  }

  private Map<CDOID, Set<EStructuralFeature>> collectSemanticListFeatures(CDOChangeSet targetChanges, CDOChangeSet sourceChanges)
  {
    Map<CDOID, Set<EStructuralFeature>> result = new HashMap<>();
    collectSemanticListFeatures(result, targetChanges);
    collectSemanticListFeatures(result, sourceChanges);
    return result;
  }

  private void collectSemanticListFeatures(Map<CDOID, Set<EStructuralFeature>> features, CDOChangeSet changeSet)
  {
    if (changeSet == null)
    {
      return;
    }

    for (CDORevisionKey key : changeSet.getChangedObjects())
    {
      if (key instanceof CDORevisionDelta)
      {
        CDORevisionDelta delta = (CDORevisionDelta)key;
        for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
        {
          if (featureDelta instanceof CDOListFeatureDelta)
          {
            features.computeIfAbsent(delta.getID(), id -> new HashSet<>()).add(featureDelta.getFeature());
          }
        }
      }
    }
  }

  private void collectCoordinateChangingFeatures(Map<CDOID, Set<EStructuralFeature>> features, CDOChangeSet changeSet)
  {
    if (changeSet == null)
    {
      return;
    }

    for (CDORevisionKey key : changeSet.getChangedObjects())
    {
      if (key instanceof CDORevisionDelta)
      {
        Set<EStructuralFeature> coordinateChangingFeatures = CDORevisionTransitionUtil.getCoordinateChangingFeatures((CDORevisionDelta)key);
        if (!coordinateChangingFeatures.isEmpty())
        {
          features.computeIfAbsent(key.getID(), id -> new HashSet<>()).addAll(coordinateChangingFeatures);
        }
      }
    }
  }

  private CDOChangeSet scopeSemanticListMaterialization(CDOChangeSet changeSet, Map<CDOID, Set<EStructuralFeature>> features)
  {
    if (changeSet == null)
    {
      return null;
    }

    return new CDOChangeSetImpl(changeSet.getStartPoint(), changeSet.getEndPoint(), changeSet,
        scopeSemanticListMaterialization(changeSet.getStartRevisionProvider(), features));
  }

  private CDORevisionProvider scopeSemanticListMaterialization(CDORevisionProvider provider, Map<CDOID, Set<EStructuralFeature>> features)
  {
    if (provider == null || features.isEmpty())
    {
      return provider;
    }

    return id -> {
      CDORevision revision = provider.getRevision(id);
      if (revision instanceof InternalCDORevision)
      {
        Set<EStructuralFeature> requiredFeatures = features.get(id);
        if (requiredFeatures != null)
        {
          ensureFeaturesFullyLoaded((InternalCDORevision)revision, requiredFeatures);
        }
      }

      return revision;
    };
  }

  private void ensureFeaturesFullyLoaded(InternalCDORevision revision, Set<EStructuralFeature> features)
  {
    CDORevisionTransitionUtil.ensureFeaturesFullyLoaded(revision, features, getSession());
  }

  @Override
  @Deprecated
  public Pair<CDOChangeSetData, Pair<Map<CDOID, CDOID>, List<CDOID>>> applyChangeSetData(CDOChangeSetData changeSetData, CDORevisionProvider resultBaseProvider,
      CDORevisionProvider targetProvider, CDOBranchPoint source)
  {
    throw new UnsupportedOperationException();
  }

  /**
   * Applies a goal change set whose NEW/CHANGED/DETACHED classifications are relative to {@code resultBaseProvider}
   * and returns the actual changes relative to this transaction's current target state.
   * <p>
   * The complete application is planned and validated before the transaction is mutated. Local-branch ID remapping and
   * delta normalization are performed on a private copy of {@code changeSetData}.
   */
  @Override
  public ApplyChangeSetResult applyChangeSet(CDOChangeSetData changeSetData, CDORevisionProvider resultBaseProvider, CDORevisionProvider targetProvider,
      CDOBranchPoint source, boolean keepVersions) throws ChangeSetOutdatedException
  {
    try (Access access = access())
    {
      if (isDirty())
      {
        throw new IllegalStateException("Applying change sets to dirty transactions is not supported");
      }

      // This is an internal recovery checkpoint. It intentionally has no
      // public savepoint handle and therefore cannot leak into savepoint
      // navigation after a failed application.
      ApplyChangeSetPlan plan = new ApplyChangeSetPlan(createBoundary());

      try
      {
        prepareApplyChangeSetPlan(plan, changeSetData, resultBaseProvider, targetProvider, source, keepVersions);
        materializeApplyChangeSetPlan(plan);
      }
      catch (RuntimeException | Error ex)
      {
        abortApplyChangeSetPlan(plan, ex);
        throw ex;
      }

      // Notifications are deliberately outside the rollback-protected materialization. Listener side effects cannot be
      // undone, so by the time notification dispatch starts the transaction state is already complete and stable.
      sendApplyChangeSetNotifications(plan);
      return plan.result;
    }
  }

  /**
   * Builds a complete, target-relative application plan without changing transaction/savepoint state.
   */
  private void prepareApplyChangeSetPlan(ApplyChangeSetPlan plan, CDOChangeSetData changeSetData, CDORevisionProvider resultBaseProvider,
      CDORevisionProvider targetProvider, CDOBranchPoint source, boolean keepVersions) throws ChangeSetOutdatedException
  {
    CDOChangeSetData applicationData = changeSetData.copy();

    // Merges from local offline branches may require additional ID mappings: localID -> tempID. Work on the private
    // change-set copy so a failed application never leaves its caller's merger result normalized only halfway.
    if (source != null && source.getBranch().isLocal()
        && getSession().getRepositoryInfo().getIDGenerationLocation() == CDOCommonRepository.IDGenerationLocation.STORE)
    {
      applyLocalIDMapping(applicationData, plan.result);
    }

    planNewObjects(plan, applicationData.getNewObjects(), resultBaseProvider, targetProvider, keepVersions);
    planDetachedObjects(plan, applicationData.getDetachedObjects());
    planChangedObjects(plan, applicationData.getChangedObjects(), resultBaseProvider, targetProvider, keepVersions);
  }

  private void planNewObjects(ApplyChangeSetPlan plan, List<CDOIDAndVersion> newObjects, CDORevisionProvider resultBaseProvider,
      CDORevisionProvider targetProvider, boolean keepVersions) throws ChangeSetOutdatedException
  {
    for (CDOIDAndVersion key : newObjects)
    {
      InternalCDORevision goalRevision = ((InternalCDORevision)key).copy();
      CDOID id = goalRevision.getID();
      plan.claim(id, "NEW");

      InternalCDOObject object = getObjectIfExists(id);
      if (object == null)
      {
        prepareNewGoalRevision(goalRevision, resultBaseProvider);

        // Constructing and initializing an otherwise unreachable object is safe during planning. Registration and all
        // lifecycle callbacks are deliberately deferred until materialization.
        object = newInstance(goalRevision.getEClass());
        object.cdoInternalSetView(this);
        object.cdoInternalSetRevision(goalRevision);
        object.cdoInternalSetState(CDOState.NEW);

        plan.newObjects.add(new PlannedNewObject(object));
        plan.result.getChangeSetData().getNewObjects().add(goalRevision);
      }
      else
      {
        planGoalRevision(plan, object, goalRevision, null, targetProvider, keepVersions, null);
      }
    }
  }

  private void planDetachedObjects(ApplyChangeSetPlan plan, List<CDOIDAndVersion> detachedObjects)
  {
    for (CDOIDAndVersion key : detachedObjects)
    {
      CDOID id = key.getID();
      plan.claim(id, "DETACHED");

      InternalCDOObject object = getObjectIfExists(id);
      if (object != null && !plan.detachedIDs.contains(id))
      {
        collectDetachClosure(plan, object);
        plan.detachedRoots.add(object);
        plan.result.getChangeSetData().getDetachedObjects().add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
      }
    }
  }

  /**
   * Mirrors the read-only part of CDOStateMachine.DetachTransition. Apart from validating all involved object states,
   * this forces containment traversal/lazy loading to happen before the first detach mutation.
   */
  private void collectDetachClosure(ApplyChangeSetPlan plan, InternalCDOObject object)
  {
    CDOID id = object.cdoID();
    if (id == null || !plan.detachedIDs.add(id))
    {
      return;
    }

    switch (object.cdoState())
    {
    case NEW:
    case CLEAN:
    case DIRTY:
    case PROXY:
    case CONFLICT:
      break;

    case TRANSIENT:
      return;

    default:
      throw new IllegalStateException("Object " + id + " can not be detached from state " + object.cdoState());
    }

    InternalCDORevision cleanRevision = object.cdoRevision();
    if (cleanRevision == null)
    {
      cleanRevision = getRevision(id, true);
      if (cleanRevision == null)
      {
        throw new IllegalStateException("DETACHED object has no current revision: " + id);
      }
    }

    plan.rememberOriginalState(object);
    plan.detachClosure.add(new PlannedDetachedObject(id, object, cleanRevision));

    boolean resource = object instanceof Resource;

    for (EObject contentObject : object.eContents())
    {
      InternalEObject content = (InternalEObject)contentObject;
      boolean directlyConnected = resource && content.eDirectResource() == object;
      if (directlyConnected || content.eDirectResource() == null)
      {
        InternalCDOObject adapted = FSMUtil.adapt(content, this);
        if (adapted != null)
        {
          collectDetachClosure(plan, adapted);
        }
      }
    }
  }

  private void planChangedObjects(ApplyChangeSetPlan plan, List<CDORevisionKey> changedObjects, CDORevisionProvider resultBaseProvider,
      CDORevisionProvider targetProvider, boolean keepVersions) throws ChangeSetOutdatedException
  {
    for (CDORevisionKey key : changedObjects)
    {
      InternalCDORevisionDelta resultBaseGoalDelta = (InternalCDORevisionDelta)((InternalCDORevisionDelta)key).copy();
      resultBaseGoalDelta.setTarget(null);

      CDOID id = resultBaseGoalDelta.getID();
      plan.claim(id, "CHANGED");

      InternalCDORevision resultBaseRevision = (InternalCDORevision)resultBaseProvider.getRevision(id);
      if (resultBaseRevision == null)
      {
        throw new IllegalStateException("CHANGED goal has no result-base revision: " + id);
      }

      InternalCDOSession session = getSession();
      CDORevisionTransitionUtil.ensureCoordinateChangingFeaturesFullyLoaded(resultBaseRevision, resultBaseGoalDelta, session);

      InternalCDORevision goalRevision = CDORevisionChangeUtil.createGoalRevision(resultBaseRevision, resultBaseGoalDelta, this);

      // A changed object that is in the detach closure is detached first and then reattached. This is the normal
      // representation of a moved child in a branch merge; during planning the original object is still present.
      InternalCDOObject object = getObjectIfExists(id);
      if (plan.detachedIDs.contains(id) || object == null)
      {
        planReattachedGoalObject(plan, goalRevision, resultBaseRevision, getFeatures(resultBaseGoalDelta));
      }
      else
      {
        planGoalRevision(plan, object, goalRevision, resultBaseRevision, targetProvider, keepVersions, getFeatures(resultBaseGoalDelta));
      }
    }
  }

  private void planGoalRevision(ApplyChangeSetPlan plan, InternalCDOObject object, InternalCDORevision goalRevision, InternalCDORevision resultBaseRevision,
      CDORevisionProvider targetProvider, boolean keepVersions, Set<EStructuralFeature> changedFeatures) throws ChangeSetOutdatedException
  {
    CDOID id = goalRevision.getID();
    plan.rememberOriginalState(object);

    InternalCDORevision targetRevision = object.cdoRevision();
    boolean installTargetRevision = targetRevision == null;
    if (installTargetRevision)
    {
      targetRevision = (InternalCDORevision)targetProvider.getRevision(id);
      if (targetRevision == null)
      {
        throw new IllegalStateException("Present target object has no target revision: " + id);
      }
    }

    plan.oldRevisions.put(id, targetRevision);

    goalRevision.setBranchPoint(this);

    if (!keepVersions)
    {
      goalRevision.setVersion(targetRevision.getVersion());
    }

    goalRevision.setRevised(UNSPECIFIED_DATE);

    if (changedFeatures == null)
    {
      changedFeatures = getAllPersistentFeatures(goalRevision);
    }

    InternalCDOSession session = getSession();
    InternalCDORevisionDelta targetGoalDelta = CDORevisionTransitionUtil.compareFeatures(targetRevision, goalRevision, changedFeatures, session);
    targetGoalDelta.setTarget(null);

    if (!targetGoalDelta.isEmpty() && keepVersions && resultBaseRevision != null && targetGoalDelta.getVersion() != resultBaseRevision.getVersion())
    {
      throw new ChangeSetOutdatedException();
    }

    if (!targetGoalDelta.isEmpty())
    {
      plan.result.getChangeSetData().getChangedObjects().add(targetGoalDelta);
    }

    if (installTargetRevision || !targetGoalDelta.isEmpty())
    {
      plan.goalObjects.add(new PlannedGoalObject(object, targetRevision, goalRevision, targetGoalDelta, installTargetRevision, null, changedFeatures));
    }
  }

  private void planReattachedGoalObject(ApplyChangeSetPlan plan, InternalCDORevision goalRevision, InternalCDORevision resultBaseRevision,
      Set<EStructuralFeature> changedFeatures)
  {
    CDOID id = goalRevision.getID();
    SyntheticCDORevision[] synthetics = new SyntheticCDORevision[1];

    InternalCDOSession session = getSession();
    InternalCDORevisionManager revisionManager = session.getRevisionManager();
    Request.Config config = new Request.Config(LookupMode.CACHE_THEN_LOADER, CDORevision.DEPTH_NONE, false,
        session.getEffectiveLegacyCollectionLoadingInitialChunkSize());
    revisionManager.getRevision(id, this, config, synthetics);
    InternalCDORevision cleanRevision = synthetics[0] != null ? synthetics[0] : resultBaseRevision;

    InternalCDOObject object = newInstance(goalRevision);

    // internalReattach() constructs a revision with the clean lineage/version and the goal object's values. Compute the
    // resulting delta now so the returned ApplyChangeSetResult is complete before materialization starts.
    InternalCDORevision effectiveGoalRevision = goalRevision.copy();
    effectiveGoalRevision.setBranchPoint(cleanRevision.getBranch().getHead());
    effectiveGoalRevision.setVersion(cleanRevision.getVersion());
    effectiveGoalRevision.setRevised(UNSPECIFIED_DATE);

    InternalCDORevisionDelta targetGoalDelta = CDORevisionTransitionUtil.compareFeatures(cleanRevision, effectiveGoalRevision, changedFeatures, session);
    targetGoalDelta.setTarget(null);
    if (!targetGoalDelta.isEmpty())
    {
      plan.result.getChangeSetData().getChangedObjects().add(targetGoalDelta);
    }

    plan.goalObjects.add(new PlannedGoalObject(object, null, goalRevision, targetGoalDelta, false, cleanRevision, changedFeatures));
  }

  /**
   * Applies a fully validated plan. Before invoking callbacks/state-machine code, every affected object is first made
   * visible to the normal rollback machinery. Consequently an unexpected RuntimeException during this short phase can
   * be aborted back to the clean entry state.
   */
  private void materializeApplyChangeSetPlan(ApplyChangeSetPlan plan)
  {
    TransactionSegment segment = currentSegment();

    // Make all target-relative NEW objects rollback-visible before registration or post-load callbacks can fail.
    Map<CDOID, CDOObject> newObjects = segment.getNewObjects();
    for (PlannedNewObject application : plan.newObjects)
    {
      registerNew(newObjects, application.object);
    }

    // Register all NEW IDs before post-loading any NEW object. This preserves mutual NEW-object reference resolution.
    for (PlannedNewObject application : plan.newObjects)
    {
      registerObject(application.object);
    }

    // Pre-stage the complete detach closure. CDOStateMachine.detach() normally records these entries later, but doing
    // it up front means failures in postDetach() or detachingObject() are still recoverable.
    Map<CDOID, CDOObject> detachedObjects = segment.getDetachedObjects();
    for (PlannedDetachedObject application : plan.detachClosure)
    {
      if (!cleanRevisions.containsKey(application.object))
      {
        cleanRevisions.put(application.object, application.cleanRevision);
      }

      detachedObjects.put(application.id, application.object);
    }

    for (InternalCDOObject object : plan.detachedRoots)
    {
      CDOStateMachine.INSTANCE.detach(object);
      plan.detachedSet.add(object);
    }

    if (!plan.detachClosure.isEmpty())
    {
      setDirty(true);
    }

    // Preserve CHANGED input order, including reattachments.
    for (PlannedGoalObject application : plan.goalObjects)
    {
      if (application.cleanRevision != null)
      {
        materializeReattachedGoal(application);
      }
      else
      {
        materializeGoalRevision(application);
      }
    }

    // All NEW objects are already registered and rollback-visible. Only now expose their loaded state and run the
    // historical attachment callbacks. registerAttached(..., false) runs the handler without registering NEW twice.
    for (PlannedNewObject application : plan.newObjects)
    {
      InternalCDOObject object = application.object;
      object.cdoInternalPostLoad();
      registerNewPackage(object.eClass().getEPackage());
      registerAttached(object, false);
    }
  }

  private void sendApplyChangeSetNotifications(ApplyChangeSetPlan plan)
  {
    Collection<CDORevisionDelta> notificationDeltas = currentSegment().getRevisionDeltas().values();
    if (!notificationDeltas.isEmpty() || !plan.detachedSet.isEmpty())
    {
      sendDeltaNotifications(notificationDeltas, plan.detachedSet, plan.oldRevisions);
    }
  }

  private void materializeGoalRevision(PlannedGoalObject application)
  {
    InternalCDOObject object = application.object;
    CDOID id = application.goalRevision.getID();
    boolean revisionChanged = application.installTargetRevision;

    if (application.installTargetRevision)
    {
      object.cdoInternalSetRevision(application.targetRevision);
    }

    if (!application.targetGoalDelta.isEmpty())
    {
      // The direct state assignments are deterministic and do not invoke user code. Stage rollback metadata before the
      // first callback (setDirty/postLoad), but only after the object has reached the state expected by normal
      // rollback.
      object.cdoInternalSetRevision(application.goalRevision);
      object.cdoInternalSetState(CDOState.DIRTY);

      TransactionSegment segment = currentSegment();
      segment.getRevisionDeltas().put(id, application.targetGoalDelta);
      segment.getDirtyObjects().put(id, object);

      revisionChanged = true;
      setDirty(true);
    }

    if (revisionChanged)
    {
      object.cdoInternalPostLoad();
    }
  }

  private void materializeReattachedGoal(PlannedGoalObject application)
  {
    InternalCDOObject object = application.object;
    CDOID id = application.goalRevision.getID();

    // Pre-register the reattachment so rollbackCompletely() can remove the newly materialized instance even if
    // internalReattach() fails before it reaches its own savepoint bookkeeping.
    cleanRevisions.put(object, application.cleanRevision);

    TransactionSegment segment = currentSegment();
    segment.getReattachedObjects().put(id, object);

    // A persistent detach keeps the old object in the view register until normal invalidation/cleanup. The reattached
    // object must replace that stale registration before it can be registered under the same ID.
    removeObject(id);
    registerObject(object);
    CDOStateMachine.INSTANCE.internalReattach(object, this, application.changedFeatures);
  }

  private void abortApplyChangeSetPlan(ApplyChangeSetPlan plan, Throwable failure)
  {
    try
    {
      restoreToBoundary(plan.applicationBoundary, false);
    }
    catch (RuntimeException | Error rollbackFailure)
    {
      // A rollback callback can fail, too. Keep the original application failure primary and continue with the
      // structural restoration below instead of abandoning the abort halfway through.
      failure.addSuppressed(rollbackFailure);
    }

    try
    {
      // applyChangeSet() starts from a clean transaction. The private
      // boundary has already discarded all staged segment state.

      cleanRevisions.clear();
      cleanRevisions.putAll(plan.cleanRevisionsBefore);

      Map<CDOID, CDORevision> attachedRevisions = options().getAttachedRevisionsMap();
      if (attachedRevisions != null)
      {
        attachedRevisions.clear();

        if (plan.attachedRevisionsBefore != null)
        {
          attachedRevisions.putAll(plan.attachedRevisionsBefore);
        }
      }

      lockStatesOfNewObjects.clear();
      lockStatesOfNewObjects.putAll(plan.lockStatesOfNewObjectsBefore);
      dirty = false;
      conflict = plan.conflictBefore;

      // rollbackCompletely() handles the normal path. The explicit snapshots cover failures that happened inside a
      // lifecycle callback before the state machine had completed its own bookkeeping.
      for (OriginalObjectState state : plan.originalObjectStates.values())
      {
        InternalCDOObject object = state.object;
        object.cdoInternalSetView(this);
        object.cdoInternalSetID(state.id);
        object.cdoInternalSetRevision(state.revision);
        object.cdoInternalSetState(state.state);

        if (super.getObject(state.id, false) == null)
        {
          registerObject(object);
        }

        if (state.revision != null)
        {
          object.cdoInternalPostLoad();
        }
      }
    }
    catch (RuntimeException | Error restorationFailure)
    {
      failure.addSuppressed(restorationFailure);
    }
  }

  private void applyLocalIDMapping(CDOChangeSetData changeSetData, ApplyChangeSetResult result)
  {
    Map<CDOID, CDOID> idMappings = result.getIDMappings();

    // Collect needed ID mappings
    for (CDOIDAndVersion key : changeSetData.getNewObjects())
    {
      InternalCDORevision revision = (InternalCDORevision)key;
      if (revision.getBranch().isLocal())
      {
        CDOID oldID = revision.getID();
        CDOID newID = createIDForNewObject(null);
        idMappings.put(oldID, newID);

        revision.setID(newID);
        revision.setVersion(0);
      }
    }

    if (!idMappings.isEmpty())
    {
      // Apply collected ID mappings
      CDOIDMapper idMapper = new CDOIDMapper(idMappings);
      idMapper.setAllowUnmappedTempIDs(true);

      for (CDOIDAndVersion key : changeSetData.getNewObjects())
      {
        InternalCDORevision revision = (InternalCDORevision)key;
        revision.adjustReferences(idMapper);
      }

      for (CDORevisionKey key : changeSetData.getChangedObjects())
      {
        InternalCDORevisionDelta revisionDelta = (InternalCDORevisionDelta)key;
        if (revisionDelta.adjustReferences(idMapper))
        {
          result.getAdjustedObjects().add(revisionDelta.getID());
        }
      }
    }
  }

  /**
   * Normalizes a complete goal revision for attachment through the target-relative NEW lifecycle. If the CDOID was
   * detached on the actual target branch, its synthetic marker supplies the predecessor version so the commit creates
   * the next revision instead of colliding with the detached one.
   */
  private void prepareNewGoalRevision(InternalCDORevision revision, CDORevisionProvider resultBaseProvider)
  {
    revision.setBranchPoint(getBranchPoint());

    int version = 0;
    CDORevision detachedRevision = getDetachedRevision(this, revision.getID());
    if (detachedRevision != null)
    {
      // Resurrection continues the version lineage on the actual target branch. The result base can be on another
      // branch and therefore cannot supply the version that adjustForCommit() must increment for this transaction.
      version = detachedRevision.getVersion();
    }
    else if (resultBaseProvider instanceof CDORevisionProviderWithSynthetics)
    {
      SyntheticCDORevision synthetic = ((CDORevisionProviderWithSynthetics)resultBaseProvider).getSynthetic(revision.getID());
      if (synthetic != null)
      {
        version = synthetic.getVersion();
      }
    }

    revision.setVersion(version);
    revision.setRevised(UNSPECIFIED_DATE);
  }

  private InternalCDOObject getObjectIfExists(CDOID id)
  {
    try
    {
      return getObject(id);
    }
    catch (ObjectNotFoundException ex)
    {
      return null;
    }
  }

  /*
   * Synchronized through InvalidationRunnable.run()
   */
  @Override
  protected void handleConflicts(long lastUpdateTime, Map<CDOObject, Pair<CDORevision, CDORevisionDelta>> conflicts, List<CDORevisionDelta> deltas)
  {
    List<CDOObject> resolvedObjects = new ArrayList<>(0);
    int oldConflicts;

    try (Access access = access())
    {
      CDOConflictResolver[] resolvers = options().getConflictResolvers();
      if (resolvers.length == 0)
      {
        oldConflicts = -1;
      }
      else if (conflicts == null)
      {
        for (CDOConflictResolver resolver : resolvers)
        {
          if (resolver instanceof CDOConflictResolver.NonConflictAware)
          {
            ((CDOConflictResolver.NonConflictAware)resolver).handleNonConflict(lastUpdateTime);
          }
        }

        oldConflicts = -1;
      }
      else
      {
        // Remember original state to be able to restore it after an exception
        List<CDOState> states = new ArrayList<>(conflicts.size());
        List<CDORevision> revisions = new ArrayList<>(conflicts.size());
        for (CDOObject conflict : conflicts.keySet())
        {
          states.add(conflict.cdoState());
          revisions.add(conflict.cdoRevision());
        }

        int rememberConflicts = conflict;

        try
        {
          Map<CDOObject, Pair<CDORevision, CDORevisionDelta>> remaining = new HashMap<>(conflicts);
          for (CDOConflictResolver resolver : resolvers)
          {
            if (resolver instanceof CDOConflictResolver2)
            {
              ((CDOConflictResolver2)resolver).resolveConflicts(Collections.unmodifiableMap(remaining), deltas);
            }
            else
            {
              resolver.resolveConflicts(Collections.unmodifiableSet(remaining.keySet()));
            }

            for (Iterator<CDOObject> it = remaining.keySet().iterator(); it.hasNext();)
            {
              CDOObject object = it.next();
              if (!object.cdoConflict())
              {
                resolvedObjects.add(object);
                it.remove();
              }
            }
          }
        }
        catch (Exception ex)
        {
          // Restore original state
          Iterator<CDOState> state = states.iterator();
          Iterator<CDORevision> revision = revisions.iterator();
          for (CDOObject object : conflicts.keySet())
          {
            ((InternalCDOObject)object).cdoInternalSetRevision(revision.next());
            ((InternalCDOObject)object).cdoInternalSetState(state.next());
          }

          throw WrappedException.wrap(ex);
        }

        conflict -= resolvedObjects.size();

        Map<CDOID, CDOObject> dirtyObjects = getDirtyObjects();
        setDirty(!dirtyObjects.isEmpty());

        oldConflicts = rememberConflicts;
      }
    }

    if (!resolvedObjects.isEmpty())
    {
      IListener[] listeners = getListeners();
      if (listeners.length != 0)
      {
        for (CDOObject resolvedObject : resolvedObjects)
        {
          --oldConflicts;
          fireEvent(new ConflictRemovedEvent(resolvedObject, oldConflicts), listeners);
        }
      }
    }
  }

  /**
   * @deprecated {@link #createIDForNewObject(EObject object)} is called since 4.1.
   */
  @Override
  @Deprecated
  public CDOIDTemp getNextTemporaryID()
  {
    throw new UnsupportedOperationException();
  }

  @Override
  public CDOID createIDForNewObject(EObject object)
  {
    return idGenerator.generateCDOID(object);
  }

  @Override
  public CDOResourceFolder createResourceFolder(String path) throws CDOResourceNodeNotFoundException
  {
    String effectivePath = path.endsWith(CDOURIUtil.SEGMENT_SEPARATOR) ? path.substring(0, path.length() - 1) : path;

    try (Access access = access())
    {
      CDOResourceFolder folder = EresourceFactory.eINSTANCE.createCDOResourceFolder();

      int pos = effectivePath.lastIndexOf(CDOURIUtil.SEGMENT_SEPARATOR_CHAR);
      if (pos <= 0)
      {
        String name = effectivePath.substring(pos == 0 ? 1 : 0);
        folder.setName(name);

        getRootResource().getContents().add(folder);
      }
      else
      {
        String name = effectivePath.substring(pos + 1);
        folder.setName(name);

        String parentPath = effectivePath.substring(0, pos);
        CDOResourceNode parent = null;

        try
        {
          parent = getResourceNode(parentPath);
        }
        catch (Exception ex)
        {
          parent = createResourceFolder(parentPath);
        }

        if (parent instanceof CDOResourceFolder)
        {
          ((CDOResourceFolder)parent).getNodes().add(folder);
        }
        else
        {
          throw new CDOException("Parent is not a folder: " + parent);
        }
      }

      return folder;
    }
  }

  @Override
  public CDOResource createResource(String path)
  {
    checkActive();

    try (Access access = access())
    {
      URI uri = CDOURIUtil.createResourceURI(this, path);
      return (CDOResource)getResourceSet().createResource(uri);
    }
  }

  @Override
  public CDOResource getOrCreateResource(String path)
  {
    checkActive();

    try (Access access = access())
    {
      try
      {
        CDOID id = getResourceNodeID(path);
        if (!CDOIDUtil.isNull(id))
        {
          return (CDOResource)getObject(id);
        }
      }
      catch (CDOResourceNodeNotFoundException ignore)
      {
        // Just create the missing resource.
      }

      return createResource(path);
    }
  }

  @Override
  public CDOTextResource createTextResource(String path)
  {
    try (Access access = access())
    {
      CDOTextResource resource = EresourceFactory.eINSTANCE.createCDOTextResource();
      createFileResource(path, resource);
      return resource;
    }
  }

  @Override
  public CDOTextResource getOrCreateTextResource(String path)
  {
    try (Access access = access())
    {
      try
      {
        CDOID id = getResourceNodeID(path);
        if (!CDOIDUtil.isNull(id))
        {
          return (CDOTextResource)getObject(id);
        }
      }
      catch (CDOResourceNodeNotFoundException ignore)
      {
        // Just create the missing resource.
      }

      return createTextResource(path);
    }
  }

  @Override
  public CDOBinaryResource createBinaryResource(String path)
  {
    try (Access access = access())
    {
      CDOBinaryResource resource = EresourceFactory.eINSTANCE.createCDOBinaryResource();
      createFileResource(path, resource);
      return resource;
    }
  }

  @Override
  public CDOBinaryResource getOrCreateBinaryResource(String path)
  {
    try (Access access = access())
    {
      try
      {
        CDOID id = getResourceNodeID(path);
        if (!CDOIDUtil.isNull(id))
        {
          return (CDOBinaryResource)getObject(id);
        }
      }
      catch (CDOResourceNodeNotFoundException ignore)
      {
        // Just create the missing resource
      }

      return createBinaryResource(path);
    }
  }

  private void createFileResource(String path, CDOFileResource<?> resource)
  {
    int lastSlash = path.lastIndexOf('/');
    if (lastSlash == -1)
    {
      resource.setName(path);
      getRootResource().getContents().add(resource);
    }
    else
    {
      resource.setName(path.substring(lastSlash + 1));

      CDOResourceFolder folder = getOrCreateResourceFolder(path.substring(0, lastSlash));
      folder.getNodes().add(resource);
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public void attachResource(CDOResourceImpl resource)
  {
    try (Access access = access())
    {
      if (resource.isExisting())
      {
        super.attachResource(resource);
      }
      else
      {
        // ResourceSet.createResource(uri) was called!!
        attachNewResource(resource);
      }
    }
  }

  private void attachNewResource(CDOResourceImpl resource)
  {
    URI uri = resource.getURI();
    List<String> names = CDOURIUtil.analyzePath(uri);
    String resourceName = names.isEmpty() ? null : names.remove(names.size() - 1);

    CDOResourceFolder folder = getOrCreateResourceFolder(names);
    attachNewResourceNode(folder, resourceName, resource);
  }

  @Override
  public CDOResourceFolder getOrCreateResourceFolder(String path)
  {
    checkActive();

    try (Access access = access())
    {
      try
      {
        CDOID id = getResourceNodeID(path);
        if (!CDOIDUtil.isNull(id))
        {
          return (CDOResourceFolder)getObject(id);
        }
      }
      catch (CDOResourceNodeNotFoundException ignore)
      {
        // Just create the missing resource.
      }

      return createResourceFolder(path);
    }
  }

  /**
   * @return never <code>null</code>;
   * @since 2.0
   */
  @Override
  public CDOResourceFolder getOrCreateResourceFolder(List<String> names)
  {
    try (Access access = access())
    {
      CDOResourceFolder folder = null;

      for (String name : names)
      {
        CDOResourceNode node;

        try
        {
          CDOID folderID = folder == null ? null : folder.cdoID();
          node = getResourceNode(folderID, name);
        }
        catch (CDOResourceNodeNotFoundException ex)
        {
          node = EresourceFactory.eINSTANCE.createCDOResourceFolder();
          attachNewResourceNode(folder, name, node);
        }

        if (node instanceof CDOResourceFolder)
        {
          folder = (CDOResourceFolder)node;
        }
        else
        {
          throw new CDOException(MessageFormat.format(Messages.getString("CDOTransactionImpl.0"), node)); //$NON-NLS-1$
        }
      }

      return folder;
    }
  }

  private void attachNewResourceNode(CDOResourceFolder folder, String name, CDOResourceNode newNode)
  {
    CDOResourceNodeImpl node = (CDOResourceNodeImpl)newNode;
    node.basicSetName(name, false);

    if (folder == null)
    {
      if (node.isRoot())
      {
        CDOStateMachine.INSTANCE.attach(node, this);
      }
      else
      {
        getRootResource().getContents().add(node);
      }
    }
    else
    {
      node.basicSetFolder(folder, false);
    }
  }

  /**
   * @since 4.1
   */
  @Override
  public InternalCDOSavepoint getFirstSavepoint()
  {
    return firstSavepoint;
  }

  /**
   * @since 2.0
   */
  @Override
  public InternalCDOSavepoint getLastSavepoint()
  {
    checkActive();
    return lastSavepoint;
  }

  @Override
  public CDOTransactionScope openScope()
  {
    CDOTransactionScope scope;

    try (Access access = access())
    {
      scope = openScope(null);
    }

    dispatchScopeEvents();
    return scope;
  }

  private CDOTransactionScopeImpl openScope(CDOTransactionScopeImpl outerScope)
  {
    if (outerScope != null && (!outerScope.open || getInnermostScope() != outerScope))
    {
      throw new IllegalStateException("A scope can only open directly inside the current innermost open scope");
    }

    if (outerScope == null && !scopes.isEmpty())
    {
      outerScope = scopes.get(scopes.size() - 1);
    }

    TransactionBoundary boundary = createBoundary();
    CDOTransactionScopeImpl scope = new CDOTransactionScopeImpl(outerScope, boundary, scopes.size() + 1);
    scopes.add(scope);
    scopeEvents.add(new ScopeOpenedEvent(scope));

    TransactionHistory.Diagnostics.checkInvariants(this);
    return scope;
  }

  @Override
  public CDOTransactionScope getOutermostScope()
  {
    try (Access access = access())
    {
      return scopes.isEmpty() ? null : scopes.get(0);
    }
  }

  @Override
  public CDOTransactionScope getInnermostScope()
  {
    try (Access access = access())
    {
      return scopes.isEmpty() ? null : scopes.get(scopes.size() - 1);
    }
  }

  @Override
  public List<CDOTransactionScope> getScopes()
  {
    try (Access access = access())
    {
      return Collections.unmodifiableList(new ArrayList<CDOTransactionScope>(scopes));
    }
  }

  private void closeScope(CDOTransactionScopeImpl scope, CDOTransactionScopeClosedEvent.Cause cause)
  {
    // Scope commit is a structural release only. Its segments remain in the current repository epoch and become part
    // of the enclosing transaction simply by remaining on the shared history chain.
    if (scopes.isEmpty() || scopes.get(scopes.size() - 1) != scope)
    {
      throw new IllegalStateException("Only the innermost open scope can be committed");
    }

    scopes.remove(scopes.size() - 1);
    scope.open = false;
    scopeEvents.add(new ScopeClosedEvent(scope, cause));

    TransactionHistory.Diagnostics.checkInvariants(this);
  }

  private void rollbackScope(CDOTransactionScopeImpl scope)
  {
    int index = scopes.indexOf(scope);
    if (index < 0 || !scope.open)
    {
      throw new IllegalStateException("The transaction scope is already closed");
    }

    // Restore the shared transaction graph before publishing post-state close events.
    restoreToBoundary(scope.boundary, false);

    for (int i = scopes.size() - 1; i >= index; --i)
    {
      CDOTransactionScopeImpl closed = scopes.remove(i);
      closed.open = false;
      scopeEvents.add(new ScopeClosedEvent(closed, CDOTransactionScopeClosedEvent.Cause.ROLLED_BACK));
    }

    TransactionHistory.Diagnostics.checkInvariants(this);
  }

  private void dispatchScopeEvents()
  {
    /*
     * Claim the drain under transaction synchronization. A reentrant listener, or another thread completing a scope
     * while this drain is active, only appends to the queue and leaves the original drainer responsible for delivery.
     * Polling is synchronized one event at a time, but callbacks are deliberately made outside sync.
     */
    boolean start;

    try (Access access = access())
    {
      if (dispatchingScopeEvents)
      {
        start = false;
      }
      else
      {
        dispatchingScopeEvents = true;
        start = true;
      }
    }

    if (!start)
    {
      return;
    }

    boolean relinquished = false;

    try
    {
      for (;;)
      {
        IEvent event;
        boolean finished;

        try (Access access = access())
        {
          event = scopeEvents.pollFirst();
          if (event == null)
          {
            /*
             * Empty-queue observation and relinquishing ownership must be one transaction-synchronized operation. A
             * concurrent producer can therefore either enqueue before this point (and be drained), or enqueue
             * afterwards and become the next drainer itself.
             */
            dispatchingScopeEvents = false;
            finished = true;
          }
          else
          {
            finished = false;
          }
        }

        if (finished)
        {
          relinquished = true;
          break;
        }

        fireEvent(event);
      }
    }
    finally
    {
      if (!relinquished)
      {
        try (Access access = access())
        {
          dispatchingScopeEvents = false;
        }
      }
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public CDOTransactionStrategy getTransactionStrategy()
  {
    try (Access access = access())
    {
      if (transactionStrategy == null)
      {
        transactionStrategy = CDOTransactionStrategy.DEFAULT;
        transactionStrategy.setTarget(this);
      }

      return transactionStrategy;
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public void setTransactionStrategy(CDOTransactionStrategy transactionStrategy)
  {
    try (Access access = access())
    {
      if (this.transactionStrategy != null)
      {
        this.transactionStrategy.unsetTarget(this);
      }

      this.transactionStrategy = transactionStrategy;

      if (this.transactionStrategy != null)
      {
        this.transactionStrategy.setTarget(this);
      }
    }
  }

  /**
   * @since 2.0
   */
  @Override
  protected CDOID getRootOrTopLevelResourceNodeID(String name) throws CDOResourceNodeNotFoundException
  {
    try (Access access = access())
    {
      if (dirty)
      {
        CDOResourceNode node = getRootResourceNode(name, getDirtyObjects().values());
        if (node != null)
        {
          return node.cdoID();
        }

        node = getRootResourceNode(name, getNewObjects().values());
        if (node != null)
        {
          return node.cdoID();
        }
      }

      CDOID id = super.getRootOrTopLevelResourceNodeID(name);
      if (isObjectDetached(id) || isObjectDirty(id))
      {
        throw new CDOException(MessageFormat.format(Messages.getString("CDOTransactionImpl.1"), name)); //$NON-NLS-1$
      }

      return id;
    }
  }

  private CDOResourceNode getRootResourceNode(String name, Collection<? extends CDOObject> objects)
  {
    for (CDOObject object : objects)
    {
      if (object instanceof CDOResourceNode)
      {
        CDOResourceNode node = (CDOResourceNode)object;
        if (node.getFolder() == null && ObjectUtil.equals(name, node.getName()))
        {
          return node;
        }
      }
    }

    return null;
  }

  @Override
  protected InternalCDOObject getObjectUnsynced(CDOID id, boolean loadOnDemand)
  {
    if (isObjectNew(id) && isObjectDetached(id) || !getModifiableObjects().containsKey(id) && isCancelledNewObject(id))
    {
      throw new ObjectNotFoundException(id, this);
    }

    return super.getObjectUnsynced(id, loadOnDemand);
  }

  private boolean isCancelledNewObject(CDOID id)
  {
    if (!id.isTemporary())
    {
      return false;
    }

    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      Map<InternalCDOObject, LifecycleBeforeImage> beforeImages = lifecycleBeforeImages.get(boundary);
      if (beforeImages != null)
      {
        for (LifecycleBeforeImage beforeImage : beforeImages.values())
        {
          if (beforeImage.state == CDOState.NEW && id.equals(beforeImage.id))
          {
            return true;
          }
        }
      }
    }

    return false;
  }

  @Override
  public boolean isObjectNew(CDOID id)
  {
    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      TransactionSegment segment = boundary.getSegment();

      CDOObject object = segment.getReattachedObjects().get(id);
      if (object != null)
      {
        return wasNewBeforeDetach(object, boundary);
      }

      if (segment.getDetachedObjects().containsKey(id))
      {
        return false;
      }

      if (segment.getNewObjects().containsKey(id))
      {
        return true;
      }
    }

    return false;
  }

  @Override
  public boolean isObjectDirty(CDOID id)
  {
    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      if (boundary.getSegment().getDirtyObjects().containsKey(id))
      {
        return true;
      }
    }

    return false;
  }

  @Override
  public boolean isObjectDetached(CDOID id)
  {
    if (isObjectNew(id))
    {
      return false;
    }

    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      TransactionSegment segment = boundary.getSegment();

      if (segment.getReattachedObjects().containsKey(id))
      {
        return false;
      }

      CDOObject object = segment.getDetachedObjects().get(id);
      if (object != null)
      {
        return !wasNewBeforeDetach(object, boundary);
      }
    }

    return false;
  }

  /**
   * @since 2.0
   */
  @Override
  public InternalCDOCommitContext createCommitContext()
  {
    try (Access access = access())
    {
      return new CDOCommitContextImpl(this);
    }
  }

  @Override
  public CDOCommitInfo commit() throws CommitException
  {
    return commit(null);
  }

  /**
   * @since 2.0
   */
  @Override
  public CDOCommitInfo commit(IProgressMonitor monitor) throws CommitException
  {
    if (getInnermostScope() != null)
    {
      throw new IllegalStateException("The root transaction cannot commit while a transaction scope is open");
    }

    if (!deferLockChangeWait.get())
    {
      awaitPendingLockChange();
    }

    CDOCommitInfo info = commitAfterResolveConflicts(monitor);

    if (!deferLockChangeWait.get())
    {
      awaitPendingLockChange();

      if (info != null)
      {
        waitForCommitInfo(info.getTimeStamp());
      }
    }

    return info;
  }

  @Override
  public CDOCommitInfo commitAndClose(IProgressMonitor monitor, boolean keepOpenAfterCommitProblem) throws CommitException
  {
    CDOCommitInfo info;

    try
    {
      info = commit(monitor);
    }
    catch (Error | RuntimeException | CommitException ex)
    {
      if (!keepOpenAfterCommitProblem)
      {
        try
        {
          close();
        }
        catch (Exception ex1)
        {
          if (isActive())
          {
            OM.LOG.error(ex1);
          }
        }
      }

      throw ex;
    }

    close();
    return info;
  }

  /**
   * Closes this transaction after applying any lock change results deferred from transaction handler callbacks.
   */
  @Override
  public void close()
  {
    awaitPendingLockChange();
    super.close();
  }

  private CDOCommitInfo commitAfterResolveConflicts(IProgressMonitor monitor) throws CommitException
  {
    CDOConflictResolver[] conflictResolvers = options().getConflictResolvers();
    if (conflictResolvers.length != 0)
    {
      try
      {
        checkActive();

        // Reach out to conflict resolvers before synchronizing on this transaction to avoid deadlocks in UI thread.
        for (CDOConflictResolver resolver : conflictResolvers)
        {
          if (resolver instanceof CDOConflictResolver3)
          {
            if (!((CDOConflictResolver3)resolver).preCommit())
            {
              return null;
            }
          }
        }
      }
      catch (Exception ex)
      {
        throw new CommitException(ex);
      }
    }

    return commitSynced(monitor);
  }

  private void waitForCommitInfo(long timeStamp)
  {
    long timeout = options().getCommitInfoTimeout();
    if (!waitForUpdate(timeStamp, timeout))
    {
      throw new TimeoutRuntimeException("Did not receive an update: " + this);
    }
  }

  private void awaitPendingLockChange()
  {
    synchronized (pendingLockChangeProcessingLock)
    {
      awaitPendingLockChangeBatch();
    }
  }

  private void awaitPendingLockChangeBatch()
  {
    long lockModCount;
    List<InternalCDOLockChangeCompletion> completions;

    synchronized (pendingLockChangeLock)
    {
      lockModCount = pendingLockChangeCount;
      pendingLockChangeCount = 0L;
      completions = new ArrayList<>(pendingLockChangeCompletions);
      pendingLockChangeCompletions.clear();
    }

    if (lockModCount > 0L)
    {
      try
      {
        getSession().awaitLockChange(lockModCount);

        for (InternalCDOLockChangeCompletion completion : completions)
        {
          completion.awaitUninterruptibly();
        }
      }
      catch (RuntimeException | Error ex)
      {
        // A server-side commit or lock operation may already have succeeded. Do not route this failure through a
        // transaction rollback path or leave the transaction available for a duplicate operation. Terminally close
        // the local view while preserving the original sequencing failure for the caller.
        try
        {
          super.close();
        }
        catch (RuntimeException | Error closeFailure)
        {
          CDOExceptionUtil.addSuppressedIfDistinct(ex, closeFailure);
        }

        throw ex;
      }
    }
  }

  public boolean deferLockChangeWait(long lockModCount, Runnable action)
  {
    return deferLockChangeWait(lockModCount, action, null);
  }

  /**
   * Defers a lock-change action until the transaction's current callback boundary has completed and supplies an
   * optional reconciliation action for snapshot supersession.
   *
   * @param lockModCount the positive server lock modification count
   * @param action the normal cache and event update for this count
   * @param snapshotCoveredAction the optional post-snapshot reconciliation action
   * @return {@code true} if the action was deferred
   */
  public boolean deferLockChangeWait(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    if (!deferLockChangeWait.get())
    {
      return false;
    }

    InternalCDOLockChangeCompletion completion = getSession().enqueueLockChangeWithCompletion(lockModCount, action, snapshotCoveredAction);
    registerPendingLockChange(lockModCount, completion);
    return true;
  }

  private void registerPendingLockChange(long lockModCount, InternalCDOLockChangeCompletion completion)
  {
    synchronized (pendingLockChangeLock)
    {
      pendingLockChangeCompletions.add(completion);
      pendingLockChangeCount = Math.max(pendingLockChangeCount, lockModCount);
    }
  }

  private void recordPendingLockChangeCount(long lockModCount)
  {
    synchronized (pendingLockChangeLock)
    {
      pendingLockChangeCount = Math.max(pendingLockChangeCount, lockModCount);
    }
  }

  private void enqueueLockChange(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    InternalCDOLockChangeCompletion completion = getSession().enqueueLockChangeWithCompletion(lockModCount, action, snapshotCoveredAction);
    registerPendingLockChange(lockModCount, completion);
  }

  /**
   * Overridden by Bugzilla_547640_Test to resume the repository's commit notification sending.
   */
  protected void waitForBaseline(long timeStamp)
  {
    waitForCommitInfo(timeStamp);
  }

  private CDOCommitInfo commitSynced(IProgressMonitor progressMonitor) throws DanglingIntegrityException, CommitException
  {
    try (Access access = access())
    {
      InternalCDOSession session = getSession();

      try
      {
        checkActive();

        if (!scopes.isEmpty())
        {
          throw new IllegalStateException("The root transaction cannot commit while a transaction scope is open");
        }

        if (hasConflict())
        {
          throw new LocalCommitConflictException(Messages.getString("CDOTransactionImpl.2")); //$NON-NLS-1$
        }

        commitToken = (CommitToken)session.startLocalCommit();

        CDOTransactionStrategy strategy = getTransactionStrategy();
        CDOCommitInfo info = strategy.commit(this, progressMonitor);
        if (info != null)
        {
          lastCommitTime = info.getTimeStamp();
        }

        return info;
      }
      catch (DanglingReferenceException ex)
      {
        throw new DanglingIntegrityException(ex);
      }
      catch (CommitException ex)
      {
        throw ex;
      }
      catch (Throwable t)
      {
        try
        {
          // The commit may have succeeded on the server, but after that network problems or timeouts have hit us.
          // Let's see if we can recover...
          CDOCommitInfo info = session.getSessionProtocol().resetTransaction(getViewID(), commitToken.getCommitNumber());
          if (info != null)
          {
            lastCommitTime = info.getTimeStamp();

            InvalidationData invalidationData = new InvalidationData();
            invalidationData.setCommitInfo(info);
            invalidationData.setSender(this);
            invalidationData.setClearResourcePathCache(true);
            invalidationData.setSecurityImpact(CDOProtocol.CommitNotificationInfo.IMPACT_NONE);
            invalidationData.setNewPermissions(null);
            invalidationData.setLockChangeInfo(null);

            session.invalidate(invalidationData);

            // At this point the session (invalidator) is recovered.
            // Continue to rethrow the exception and let the client call rollback()...
          }
        }
        catch (Throwable ex)
        {
          if (TRACER.isEnabled())
          {
            TRACER.trace(ex);
          }
        }

        if (t instanceof RemoteException)
        {
          RemoteException remoteException = (RemoteException)t;
          List<String> exceptionNames = remoteException.getExceptionNames();
          if (exceptionNames.size() >= 1 && exceptionNames.get(0).equals(MonitorCanceledException.class.getName()))
          {
            if (exceptionNames.size() < 2 || !exceptionNames.get(1).equals(TimeoutRuntimeException.class.getName()))
            {
              throw new OperationCanceledException(Messages.getString("CDOTransactionImpl.7"));//$NON-NLS-1$
            }
          }
        }

        Throwable cause = t.getCause();
        if (cause instanceof MonitorCanceledException)
        {
          if (!(cause.getCause() instanceof TimeoutRuntimeException))
          {
            throw new OperationCanceledException(Messages.getString("CDOTransactionImpl.7"));//$NON-NLS-1$
          }
        }

        throw new CommitException(t);
      }
      finally
      {
        session.endLocalCommit(commitToken);
        commitToken = null;

        clearResourcePathCacheIfNecessary(null);
      }
    }
  }

  @Override
  @Deprecated
  public <T> CommitResult<T> commit(final Callable<T> callable, org.eclipse.net4j.util.Predicate<Long> retry, IProgressMonitor monitor)
      throws ConcurrentAccessException, CommitException, Exception
  {
    return commit(callable, org.eclipse.net4j.util.Predicates.toJava8(retry), monitor);
  }

  @Override
  public <T> CommitResult<T> commit(Callable<T> callable, java.util.function.Predicate<Long> retry, IProgressMonitor monitor)
      throws ConcurrentAccessException, CommitException, Exception
  {
    final Object[] result = { null };
    final Exception[] exception = { null };

    Runnable runnable = new Runnable()
    {
      @Override
      public void run()
      {
        try
        {
          result[0] = callable.call();
        }
        catch (Exception ex)
        {
          exception[0] = ex;
        }
      }
    };

    CDOCommitInfo info = commit(runnable, retry, monitor);
    if (exception[0] != null)
    {
      throw exception[0];
    }

    if (info == null)
    {
      return null;
    }

    @SuppressWarnings("unchecked")
    T r = (T)result[0];
    return new CommitResult<>(r, info);
  }

  @Override
  public <T> CommitResult<T> commit(Callable<T> callable, int attempts, IProgressMonitor monitor) throws ConcurrentAccessException, CommitException, Exception
  {
    return commit(callable, new CountedRetryPredicate(attempts), monitor);
  }

  @Override
  @Deprecated
  public CDOCommitInfo commit(Runnable runnable, org.eclipse.net4j.util.Predicate<Long> retry, IProgressMonitor monitor)
      throws ConcurrentAccessException, CommitException
  {
    return commit(runnable, org.eclipse.net4j.util.Predicates.toJava8(retry), monitor);
  }

  @Override
  public CDOCommitInfo commit(Runnable runnable, java.util.function.Predicate<Long> retry, IProgressMonitor monitor)
      throws ConcurrentAccessException, CommitException
  {
    long start = System.currentTimeMillis();
    SubMonitor subMonitor = SubMonitor.convert(monitor);

    for (;;)
    {
      subMonitor.setWorkRemaining(100);

      try
      {
        CDOCommitInfo result;

        try (Access access = access())
        {
          boolean oldDeferWait = deferLockChangeWait.get();
          deferLockChangeWait.set(Boolean.TRUE);

          try
          {
            runnable.run();

            try
            {
              result = commit(subMonitor.split(1));
            }
            catch (ConcurrentAccessException ex)
            {
              if (retry.test(System.currentTimeMillis() - start))
              {
                rollback();
                result = CONTINUE;
              }
              else
              {
                throw ex;
              }
            }
          }
          finally
          {
            deferLockChangeWait.set(oldDeferWait);
          }
        }

        if (result != CONTINUE)
        {
          awaitPendingLockChange();

          if (result != null)
          {
            waitForCommitInfo(result.getTimeStamp());
          }

          return result;
        }
      }
      catch (CommitException ex)
      {
        throw ex;
      }
    }
  }

  @Override
  public CDOCommitInfo commit(Runnable runnable, int attempts, IProgressMonitor monitor) throws ConcurrentAccessException, CommitException
  {
    return commit(runnable, new CountedRetryPredicate(attempts), monitor);
  }

  @Override
  public CommitToken getCommitToken()
  {
    return commitToken;
  }

  /**
   * @since 2.0
   */
  @Override
  public void rollback()
  {
    checkActive();

    boolean oldDeferLockChangeWait = deferLockChangeWait.get();
    deferLockChangeWait.set(Boolean.TRUE);
    try
    {
      try (Access access = access())
      {
        while (!scopes.isEmpty())
        {
          rollbackScope(scopes.get(0));
        }

        CDOTransactionStrategy strategy = getTransactionStrategy();
        strategy.rollback(this, firstSavepoint);

        cleanUp(null);
      }
    }
    finally
    {
      deferLockChangeWait.set(oldDeferLockChangeWait);
    }

    if (!oldDeferLockChangeWait)
    {
      awaitPendingLockChange();
    }

    dispatchScopeEvents();
  }

  private void removeObject(CDOID id, final CDOObject object)
  {
    removeObject(id);

    if (object instanceof CDOResource)
    {
      InternalCDOViewSet viewSet = getViewSet();
      viewSet.executeWithoutNotificationHandling(new Callable<Boolean>()
      {
        @Override
        public Boolean call() throws Exception
        {
          EList<Resource> resources = getResourceSet().getResources();
          resources.remove(object);
          return true;
        }
      });
    }
  }

  /**
   * {@inheritDoc}
   */
  @Override
  public void registerObject(InternalCDOObject object)
  {
    super.registerObject(object);

    // https://github.com/eclipse-cdo/cdo/issues/72
    remapLockStateOfNewObject(object);
  }

  private void remapLockStateOfNewObject(InternalCDOObject object)
  {
    InternalCDOLockState lockState = lockStatesOfNewObjects.get(object);
    if (lockState != null)
    {
      lockState.remapID(object.cdoID());
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public void detachObject(InternalCDOObject object)
  {
    try (Access access = access())
    {
      captureLifecycleBeforeImage(object);

      CDOTransactionHandler1[] handlers = getTransactionHandlers1();
      for (int i = 0; i < handlers.length; i++)
      {
        CDOTransactionHandler1 handler = handlers[i];
        handler.detachingObject(this, object);
      }

      // deregister object
      CDOID id = object.cdoID();
      TransactionSegment segment = currentSegment();

      if (object.cdoState() == CDOState.NEW)
      {
        clearRevisionDeltaAndDirty(id);

        // Determine if we added object
        Map<CDOID, CDOObject> map = segment.getNewObjects();
        if (!map.keySet().remove(id))
        {
          segment.getDetachedObjects().put(id, object);
        }

        // deregister object
        deregisterObject(object);
      }
      else
      {
        if (!cleanRevisions.containsKey(object))
        {
          cleanRevisions.put(object, object.cdoRevision());
        }

        segment.getDetachedObjects().put(id, object);

        // Object may have been reattached previously, in which case it must
        // here be removed from the collection of reattached objects
        segment.getReattachedObjects().remove(id);
      }

      getUnitManager().removeObject(object);

      if (object.cdoState() == CDOState.NEW //
          && aggregateCurrentNewObjects().isEmpty() //
          && aggregateCurrentDirtyObjects().isEmpty() //
          && aggregateCurrentDetachedObjects().isEmpty() //
          && aggregateCurrentRevisionDeltas().isEmpty())
      {
        setDirty(false);
      }
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public void handleRollback(InternalCDOSavepoint savepoint)
  {
    handleRollback(savepoint, !rollingBackToSavepoint);
  }

  /**
   * Restores this transaction to a retained public savepoint without reporting
   * that the root transaction itself has been rolled back. The transaction
   * strategy remains responsible for strategy-specific restore behavior.
   */
  @Override
  public void rollbackToSavepoint(InternalCDOUserSavepoint savepoint)
  {
    rollbackToSavepoint(savepoint, getTransactionStrategy(), true);
  }

  @Override
  public void rollbackToSavepoint(InternalCDOUserSavepoint savepoint, CDOTransactionStrategy strategy)
  {
    rollbackToSavepoint(savepoint, strategy, false);
  }

  private void rollbackToSavepoint(InternalCDOUserSavepoint savepoint, CDOTransactionStrategy strategy, boolean suppressRootRollbackLifecycle)
  {
    boolean oldDeferLockChangeWait = deferLockChangeWait.get();
    deferLockChangeWait.set(Boolean.TRUE);

    try
    {
      try (Access access = access())
      {
        if (suppressRootRollbackLifecycle)
        {
          boolean previous = rollingBackToSavepoint;
          rollingBackToSavepoint = true;

          try
          {
            strategy.rollback(this, savepoint);
          }
          finally
          {
            rollingBackToSavepoint = previous;
          }
        }
        else
        {
          strategy.rollback(this, savepoint);
        }
      }

      if (!oldDeferLockChangeWait)
      {
        awaitPendingLockChange();
      }
    }
    finally
    {
      deferLockChangeWait.set(oldDeferLockChangeWait);
    }
  }

  /**
   * Restores model and transaction state to a savepoint. Scope rollback uses this operation without publishing the
   * root transaction rollback lifecycle. A retained public savepoint also restores state without finishing the root
   * transaction; {@link #rollback()} is the operation that publishes that lifecycle.
   */
  private void handleRollback(InternalCDOSavepoint savepoint, boolean publishRootRollbackLifecycle)
  {
    if (savepoint == null)
    {
      throw new IllegalArgumentException(Messages.getString("CDOTransactionImpl.3")); //$NON-NLS-1$
    }

    if (savepoint.getTransaction() != this)
    {
      throw new IllegalArgumentException(MessageFormat.format(Messages.getString("CDOTransactionImpl.4"), savepoint)); //$NON-NLS-1$
    }

    if (!savepoint.isValid())
    {
      throw new IllegalArgumentException(MessageFormat.format(Messages.getString("CDOTransactionImpl.6"), savepoint)); //$NON-NLS-1$
    }

    if (TRACER.isEnabled())
    {
      TRACER.trace("handleRollback()"); //$NON-NLS-1$
    }

    TransactionBoundary boundary = getBoundary(savepoint);
    restoreToBoundary(boundary, publishRootRollbackLifecycle);
  }

  /**
   * Restores all transaction state to an internal history boundary. Public
   * savepoints and scopes both layer on this operation; only root rollback
   * publishes the root lifecycle.
   */
  private void restoreToBoundary(TransactionBoundary boundary, boolean publishRootRollbackLifecycle)
  {
    try (Access access = access())
    {
      try
      {
        // Remember current revisions
        Map<CDOObject, CDORevision> oldRevisions = new HashMap<>();
        collectRevisions(oldRevisions, getDirtyObjects());
        collectRevisions(oldRevisions, getNewObjects());

        // A conflict may cause rollbackCompletely() to restore the current remote revision rather than the local
        // transaction boundary. Remember this before the state machine clears the conflict state.
        Set<CDOObject> conflictedObjects = Collections.newSetFromMap(new IdentityHashMap<>());

        for (CDOObject object : oldRevisions.keySet())
        {
          if (object.cdoConflict())
          {
            conflictedObjects.add(object);
          }
        }

        // Keep the semantic information that is already present in the transaction history. In particular, a scalar
        // SET retains its before-image, so its rollback notification must not be reconstructed by comparing complete
        // revisions (which would materialize unrelated partial features).
        Map<CDOObject, CDORevisionDelta> knownRollbackDeltas = deriveKnownRollbackDeltas(boundary, oldRevisions);

        // Rollback objects
        Map<CDOObject, CDORevision> newRevisions = new HashMap<>();
        Set<CDOID> idsOfNewObjectWithDeltas = rollbackCompletely(boundary, newRevisions);

        removeLifecycleBeforeImagesThrough(boundary);
        truncateHistoryAfter(boundary);
        closeScopesAfterBoundary(boundary);

        setCurrentBoundary(boundary);
        boundary.getSegment().clear();
        boundary.restoreModifiedResources(this);

        // Load from first savepoint up to current savepoint
        loadBoundary(boundary, idsOfNewObjectWithDeltas);

        if (boundary == getBoundary(firstSavepoint) && options().isAutoReleaseLocksEnabled())
        {
          CDORepositoryInfo repositoryInfo = getSession().getRepositoryInfo();
          if (isDurableView() && repositoryInfo.getState() == CDOCommonRepository.State.ONLINE || repositoryInfo.getType() == CDOCommonRepository.Type.MASTER)
          {
            // Unlock all objects
            unlockObjects(null, null);
          }
        }

        // Send notifications.
        for (Map.Entry<CDOObject, CDORevision> entry : oldRevisions.entrySet())
        {
          InternalCDOObject object = (InternalCDOObject)entry.getKey();
          InternalCDORevision oldRevision = (InternalCDORevision)entry.getValue();

          InternalCDORevision newRevision = object.cdoRevision();
          if (newRevision == null)
          {
            newRevision = (InternalCDORevision)newRevisions.get(object);
          }

          if (newRevision == null && !FSMUtil.isTransient(object))
          {
            // This can happen for example for conflicting objects which have been set to PROXY in rollbackCompletely().
            CDOID id = oldRevision.getID();
            newRevision = getRevision(id, true);
            object.cdoInternalSetRevision(newRevision);
            object.cdoInternalSetState(CDOState.CLEAN);
          }

          if (newRevision != null)
          {
            InternalCDORevisionDelta delta = conflictedObjects.contains(object) ? null : (InternalCDORevisionDelta)knownRollbackDeltas.get(object);
            if (delta == null)
            {
              // The remaining cases (notably list REMOVE/CLEAR and lifecycle transitions) do not always retain the
              // complete old value in their delta representation. Preserve their established generic comparison
              // semantics, but confine this materialization to the objects whose notification cannot be derived.
              getSession().resolveAllElementProxies(oldRevision);
              getSession().resolveAllElementProxies(newRevision);
              delta = newRevision.compare(oldRevision);
            }

            if (!delta.isEmpty())
            {
              Set<CDOObject> detachedObjects = Collections.emptySet();

              CDONotificationBuilder builder = new CDONotificationBuilder(this);
              NotificationChain notification = builder.buildNotification(object, oldRevision, delta, detachedObjects);
              if (notification != null)
              {
                notification.dispatch();
              }
            }
          }
        }

        if (publishRootRollbackLifecycle)
        {
          IListener[] listeners = getListeners();
          if (listeners.length != 0)
          {
            fireEvent(new FinishedEvent(true), listeners);
          }

          CDOTransactionHandler2[] handlers = getTransactionHandlers2();
          for (int i = 0; i < handlers.length; i++)
          {
            CDOTransactionHandler2 handler = handlers[i];

            try
            {
              handler.rolledBackTransaction(this);
            }
            catch (RuntimeException ex)
            {
              OM.LOG.error(ex);
            }
          }
        }
      }
      catch (RuntimeException ex)
      {
        throw ex;
      }
      catch (Exception ex)
      {
        throw new TransactionException(ex);
      }
    }
  }

  /**
   * Derives rollback notification deltas for the subset of transaction changes whose inverse is fully represented by
   * the retained history. The returned deltas describe the transition from the current state to the selected boundary.
   *
   * @param boundary the rollback target.
   * @param oldRevisions the revisions captured before restoration.
   * @return known rollback deltas, keyed by object identity.
   */
  private Map<CDOObject, CDORevisionDelta> deriveKnownRollbackDeltas(TransactionBoundary boundary, Map<CDOObject, CDORevision> oldRevisions)
  {
    Map<CDOObject, InternalCDORevisionDelta> deltas = new HashMap<>();
    Map<CDOObject, Map<EStructuralFeature, CDOFeatureDelta>> inverseFeatures = new HashMap<>();
    Set<CDOObject> unsupported = Collections.newSetFromMap(new IdentityHashMap<>());
    Map<CDOID, CDOObject> currentNewObjects = aggregateCurrentNewObjects();

    for (TransactionBoundary itrBoundary = currentBoundary; itrBoundary != null; itrBoundary = itrBoundary.getPrevious())
    {
      for (CDORevisionDelta forward : itrBoundary.getSegment().getRevisionDeltas().values())
      {
        if (currentNewObjects.containsKey(forward.getID()))
        {
          // Object lifecycle rollback has its own notification and bookkeeping contract. Do not let a feature-only
          // inverse bypass the established NEW-object restoration path.
          continue;
        }

        for (CDOFeatureDelta featureDelta : forward.getFeatureDeltas())
        {
          CDOObject object = findObjectForRollbackDelta(oldRevisions, forward.getID());
          if (object == null || unsupported.contains(object))
          {
            continue;
          }

          EStructuralFeature feature = featureDelta.getFeature();
          if (feature.isMany() || !(featureDelta instanceof CDOSetFeatureDelta))
          {
            unsupported.add(object);
            inverseFeatures.remove(object);
            continue;
          }

          CDOSetFeatureDelta setDelta = (CDOSetFeatureDelta)featureDelta;
          Object oldValue = setDelta.getOldValue();
          if (oldValue == CDOFeatureDelta.UNKNOWN_VALUE)
          {
            unsupported.add(object);
            inverseFeatures.remove(object);
            continue;
          }

          // Walking history backwards means the first value encountered is the value at the rollback boundary. Do
          // not overwrite it with a later segment's before-image.
          Map<EStructuralFeature, CDOFeatureDelta> features = inverseFeatures.computeIfAbsent(object, key -> new HashMap<>());
          if (!features.containsKey(feature))
          {
            CDOFeatureDelta inverse = oldValue == null ? new CDOUnsetFeatureDeltaImpl(feature)
                : new CDOSetFeatureDeltaImpl(feature, setDelta.getIndex(), oldValue, CDOFeatureDelta.UNKNOWN_VALUE);
            features.put(feature, inverse);
          }
        }
      }

      if (itrBoundary == boundary)
      {
        break;
      }
    }

    for (Map.Entry<CDOObject, Map<EStructuralFeature, CDOFeatureDelta>> entry : inverseFeatures.entrySet())
    {
      if (!unsupported.contains(entry.getKey()))
      {
        InternalCDORevisionDelta delta = (InternalCDORevisionDelta)CDORevisionUtil.createDelta(oldRevisions.get(entry.getKey()));
        for (CDOFeatureDelta featureDelta : entry.getValue().values())
        {
          delta.addFeatureDelta(featureDelta, null);
        }

        deltas.put(entry.getKey(), delta);
      }
    }

    return new HashMap<>(deltas);
  }

  private CDOObject findObjectForRollbackDelta(Map<CDOObject, CDORevision> oldRevisions, CDOID id)
  {
    for (CDOObject object : oldRevisions.keySet())
    {
      if (id.equals(object.cdoID()))
      {
        return object;
      }
    }

    return null;
  }

  private Set<CDOID> rollbackCompletely(TransactionBoundary boundary, Map<CDOObject, CDORevision> newRevisions)
  {
    Set<CDOID> idsOfNewObjectsWithDeltas = new HashSet<>();
    Set<InternalCDOObject> newObjects = new HashSet<>();
    Map<CDOID, CDOObject> currentNewObjects = aggregateCurrentNewObjects();

    // Start at the current boundary and walk the internal history backwards.
    for (TransactionBoundary itrBoundary = currentBoundary; itrBoundary != null; itrBoundary = itrBoundary.getPrevious())
    {
      TransactionSegment segment = itrBoundary.getSegment();
      Set<Object> toBeDetached = new HashSet<>();

      // Rollback new objects attached after the save point
      Map<CDOID, CDOObject> newObjectsMap = segment.getNewObjects();
      for (CDOID id : newObjectsMap.keySet())
      {
        InternalCDOObject object = (InternalCDOObject)newObjectsMap.get(id);

        toBeDetached.add(id);
        toBeDetached.add(object);
        toBeDetached.add(object.cdoInternalInstance());
        removeObject(id, object);
        newObjects.add(object);
      }

      // Rollback new objects re-attached after the save point
      Map<CDOID, CDOObject> reattachedObjectsMap = segment.getReattachedObjects();
      Set<CDOID> detachedIDs = segment.getDetachedObjects().keySet();
      for (CDOObject reattachedObject : reattachedObjectsMap.values())
      {
        CDOID id = reattachedObject.cdoID();
        if (!detachedIDs.contains(id))
        {
          InternalCDOObject internal = (InternalCDOObject)reattachedObject;

          toBeDetached.add(id);
          toBeDetached.add(internal);
          toBeDetached.add(internal.cdoInternalInstance());
          removeObject(id, internal);

          internal.cdoInternalSetView(null);
          internal.cdoInternalSetID(null);
          internal.cdoInternalSetState(CDOState.TRANSIENT);
        }
      }

      Map<CDOID, CDORevision> attachedRevisions = options().getAttachedRevisionsMap();
      for (Object idOrObject : toBeDetached)
      {
        InternalCDORevision revision = null;

        if (idOrObject instanceof InternalCDOObject)
        {
          InternalCDOObject object = (InternalCDOObject)idOrObject;
          CDOID id = object.cdoID();

          if (attachedRevisions != null)
          {
            revision = (InternalCDORevision)attachedRevisions.get(id);
          }

          if (revision == null)
          {
            revision = object.cdoRevision();
            if (revision != null)
            {
              // Copy the revision, so that the revision modifications below don't apply to the oldRevisions,
              // which have been remembered in handleRollback() for the computation of delta notifications.
              revision = revision.copy();
            }
          }

          if (revision != null)
          {
            newRevisions.put((CDOObject)idOrObject, revision);
          }

          Resource.Internal directResource = object.eDirectResource();
          EObject container = object.eContainer();
          boolean topLevel = !toBeDetached.contains(directResource) && !toBeDetached.contains(container);
          if (topLevel)
          {
            if (revision != null)
            {
              // Unset direct resource and container in the revision.
              // Later cdoInternalPostDetach() will migrate these values into the EObject.
              // See CDOStateMachine.RollbackTransition.execute().
              revision.setResourceID(null);
              revision.setContainerID(null);
              revision.setContainerFeatureID(0);
            }
          }

          if (idOrObject instanceof CDOObjectImpl)
          {
            CDOObjectImpl impl = (CDOObjectImpl)idOrObject;

            if (revision != null)
            {
              impl.cdoInternalSetRevision(revision);
            }
            else if (topLevel)
            {
              // Unset direct resource and eContainer in the EObject.
              impl.cdoInternalSetResource(null);
            }
          }
          else if (idOrObject instanceof CDOObjectWrapper)
          {
            CDOObjectWrapper wrapper = (CDOObjectWrapper)idOrObject;

            if (revision != null)
            {
              wrapper.cdoInternalRollback(revision);
            }

            if (topLevel)
            {
              wrapper.setInstanceResource(null);
              wrapper.setInstanceContainer(null, 0);
            }
          }
        }
      }

      Map<CDOID, CDORevisionDelta> revisionDeltas = segment.getRevisionDeltas();
      if (!revisionDeltas.isEmpty())
      {
        for (CDORevisionDelta dirtyObject : revisionDeltas.values())
        {
          CDOID id = dirtyObject.getID();
          if (currentNewObjects.containsKey(id))
          {
            idsOfNewObjectsWithDeltas.add(id);
          }
        }
      }

      // Rollback all detached objects.
      Map<CDOID, CDOObject> detachedObjectsMap = segment.getDetachedObjects();
      if (!detachedObjectsMap.isEmpty())
      {
        for (Map.Entry<CDOID, CDOObject> detachedObjectEntry : detachedObjectsMap.entrySet())
        {
          CDOID id = detachedObjectEntry.getKey();
          if (currentNewObjects.containsKey(id))
          {
            InternalCDOObject detachedObject = (InternalCDOObject)detachedObjectEntry.getValue();
            LifecycleBeforeImage beforeImage = getLifecycleBeforeImage(itrBoundary, detachedObject);
            idsOfNewObjectsWithDeltas.add(beforeImage != null && beforeImage.state == CDOState.NEW ? beforeImage.id : id);
          }
          else
          {
            InternalCDOObject detachedObject = (InternalCDOObject)detachedObjectEntry.getValue();
            InternalCDORevision cleanRev = cleanRevisions.get(detachedObject);
            if (cleanRev == null)
            {
              LifecycleBeforeImage beforeImage = getLifecycleBeforeImage(itrBoundary, detachedObject);
              if (beforeImage != null)
              {
                cleanRev = beforeImage.revision;
              }
            }

            if (cleanRev != null && detachedObject instanceof CDOObjectWrapper)
            {
              // Native objects keep partial collections in their store and resolve values on demand. A legacy
              // wrapper copies every collection slot into the generated EObject during post-load, so it cannot
              // represent UNLOADED as an application value. Materialize only for that restoration boundary.
              getSession().resolveAllElementProxies(cleanRev);
            }

            cleanObject(detachedObject, cleanRev);
          }
        }
      }

      // Rollback dirty objects.
      for (Map.Entry<CDOID, CDOObject> entryDirtyObject : segment.getDirtyObjects().entrySet())
      {
        CDOID id = entryDirtyObject.getKey();
        if (!currentNewObjects.containsKey(id))
        {
          InternalCDOObject internalDirtyObject = (InternalCDOObject)entryDirtyObject.getValue();

          // Bug 283985 (Re-attachment): Skip objects that were reattached, because
          // they were already reset to TRANSIENT earlier in this method
          if (!reattachedObjectsMap.values().contains(internalDirtyObject))
          {
            CDOStateMachine.INSTANCE.rollback(internalDirtyObject, this);
          }
        }
      }

      if (boundary == itrBoundary)
      {
        break;
      }
    }

    // Rollback new objects.
    for (InternalCDOObject internalCDOObject : newObjects)
    {
      if (FSMUtil.isNew(internalCDOObject))
      {
        CDOStateMachine.INSTANCE.rollback(internalCDOObject, this);
        internalCDOObject.cdoInternalSetID(null);
        internalCDOObject.cdoInternalSetView(null);
      }
    }

    return idsOfNewObjectsWithDeltas;
  }

  private void loadBoundary(TransactionBoundary boundary, Set<CDOID> idsOfNewObjectWithDeltas)
  {
    Map<CDOID, CDOObject> dirtyObjects = getDirtyObjects();
    Map<CDOID, CDOObject> newObjMaps = getNewObjects();
    Map<CDOID, CDORevision> newBaseRevision = getBaseNewObjects();
    Map<CDOID, CDOObject> detachedObjects = getDetachedObjects();

    // Reload the objects (NEW) with their base.
    for (CDOID id : idsOfNewObjectWithDeltas)
    {
      if (detachedObjects.containsKey(id))
      {
        continue;
      }

      InternalCDOObject object = (InternalCDOObject)newObjMaps.get(id);
      CDORevision revision = newBaseRevision.get(id);
      if (revision != null)
      {
        object.cdoInternalSetID(id);
        object.cdoInternalSetRevision(revision.copy());
        object.cdoInternalSetView(this);
        object.cdoInternalSetState(CDOState.NEW);

        // Load the object from revision to EObject
        object.cdoInternalPostLoad();
        if (super.getObject(object.cdoID(), false) == null)
        {
          registerObject(object);
        }
      }
    }

    // We need to register back new objects that are not removed anymore there.
    for (Map.Entry<CDOID, CDOObject> entryNewObject : newObjMaps.entrySet())
    {
      InternalCDOObject object = (InternalCDOObject)entryNewObject.getValue();

      // Go back to the previous state
      object.cdoInternalSetID(entryNewObject.getKey());
      cleanObject(object, object.cdoRevision());
      object.cdoInternalSetState(CDOState.NEW);
    }

    for (Map.Entry<CDOID, CDOObject> entryDirtyObject : dirtyObjects.entrySet())
    {
      if (detachedObjects.containsKey(entryDirtyObject.getKey()))
      {
        continue;
      }

      // Rollback every persisted objects
      InternalCDOObject internalDirtyObject = (InternalCDOObject)entryDirtyObject.getValue();
      cleanObject(internalDirtyObject, getRevision(entryDirtyObject.getKey(), true));
    }

    CDOObjectMerger merger = new CDOObjectMerger();
    Map<CDOID, CDOObject> currentNewObjects = aggregateCurrentNewObjects();

    for (TransactionBoundary itrBoundary = getBoundary(firstSavepoint); itrBoundary != boundary; itrBoundary = itrBoundary.getNext())
    {
      for (CDORevisionDelta delta : itrBoundary.getSegment().getRevisionDeltas().values())
      {
        CDOID id = delta.getID();
        boolean isNew = currentNewObjects.containsKey(id);
        if (isNew && !idsOfNewObjectWithDeltas.contains(id) || detachedObjects.containsKey(id))
        {
          continue;
        }

        Map<CDOID, CDOObject> map = isNew ? newObjMaps : dirtyObjects;
        InternalCDOObject object = (InternalCDOObject)map.get(id);

        // Change state of the objects
        merger.merge(object, delta);

        // Load the object from revision to EObject
        object.cdoInternalPostLoad();
      }
    }

    dirty = boundary.wasDirty();
  }

  private void collectRevisions(Map<CDOObject, CDORevision> revisions, Map<CDOID, CDOObject> objects)
  {
    for (CDOObject object : objects.values())
    {
      CDORevision oldRevision = object.cdoRevision();
      if (oldRevision != null)
      {
        revisions.put(object, oldRevision);
      }
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public InternalCDOSavepoint handleSetSavepoint()
  {
    try (Access access = access())
    {
      addToBase(currentSegment().getNewObjects());

      TransactionBoundary boundary = createBoundary();
      lastSavepoint = createSavepoint(lastSavepoint, boundary);
      return lastSavepoint;
    }
  }

  private CDOSavepointImpl createSavepoint(InternalCDOSavepoint lastSavepoint, TransactionBoundary boundary)
  {
    return new CDOSavepointImpl(this, lastSavepoint, boundary);
  }

  /**
   * @since 2.0
   */
  @Override
  public InternalCDOSavepoint setSavepoint()
  {
    checkActive();
    try (Access access = access())
    {
      return (InternalCDOSavepoint)getTransactionStrategy().setSavepoint(this);
    }
  }

  @Override
  public boolean hasMultipleSavepoints()
  {
    return lastSavepoint != firstSavepoint;
  }

  private void addToBase(Map<CDOID, CDOObject> objects)
  {
    Map<CDOID, CDORevision> baseNewObjects = currentSegment().getBaseNewObjects();

    for (CDOObject object : objects.values())
    {
      // Load instance to revision
      ((InternalCDOObject)object).cdoInternalPreCommit();
      baseNewObjects.put(object.cdoID(), object.cdoRevision().copy());
    }
  }

  @Override
  protected String getClassName()
  {
    return "CDOTransaction"; //$NON-NLS-1$
  }

  @Override
  public void registerAttached(InternalCDOObject object, boolean isNew)
  {
    if (TRACER.isEnabled())
    {
      TRACER.format("Registering new object {0}", object); //$NON-NLS-1$
    }

    try (Access access = access())
    {
      if (isNew)
      {
        registerNewPackage(object.eClass().getEPackage());
      }

      CDOTransactionHandler1[] handlers = getTransactionHandlers1();
      for (int i = 0; i < handlers.length; i++)
      {
        CDOTransactionHandler1 handler = handlers[i];
        handler.attachingObject(this, object);
      }

      if (isNew)
      {
        Map<CDOID, CDOObject> newObjects = currentSegment().getNewObjects();
        registerNew(newObjects, object);
      }
    }
  }

  private void registerNewPackage(EPackage ePackage)
  {
    CDOPackageRegistry packageRegistry = getSession().getPackageRegistry();
    if (!packageRegistry.containsKey(ePackage.getNsURI()))
    {
      packageRegistry.putEPackage(ePackage);
    }
  }

  private CDOOriginSizeProvider getOriginSizeProvider(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision)
  {
    EStructuralFeature feature = featureDelta.getFeature();
    if (feature.isMany())
    {
      if (cleanRevision == null)
      {
        cleanRevision = cleanRevisions.get(object);
        if (cleanRevision == null)
        {
          cleanRevision = object.cdoRevision();
        }
      }

      CDOList list = cleanRevision.getListOrNull(feature);
      final int originSize = list == null ? 0 : list.size();

      return new CDOOriginSizeProvider()
      {
        @Override
        public int getOriginSize()
        {
          return originSize;
        }
      };
    }

    return null;
  }

  /**
   * Receives notification for new and dirty objects
   */
  @Override
  public void registerFeatureDelta(InternalCDOObject object, CDOFeatureDelta featureDelta)
  {
    try (Access access = access())
    {
      registerFeatureDeltaUnsynced(object, featureDelta, null);
    }
  }

  /**
   * Clears the resource path cache for a revision delta recorded by a transaction segment.
   * The owning transaction lock must already be held.
   */
  final void clearResourcePathCacheFromSegmentUnsynced(CDORevisionDelta delta)
  {
    clearResourcePathCacheIfNecessaryUnsynced(delta);
  }

  @Override
  public void registerFeatureDelta(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision)
  {
    try (Access access = access())
    {
      registerFeatureDeltaUnsynced(object, featureDelta, cleanRevision);
    }
  }

  @Override
  public final void registerFeatureDeltaUnsynced(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision)
  {
    registerFeatureDeltaOnlyUnsynced(object, featureDelta, cleanRevision);
    notifyModifyingObjectUnsynced(object, featureDelta);
  }

  /**
   * Registers a feature delta without notifying transaction handlers. The owning transaction/view lock must already
   * be held. This is used after a modifying-object notification has completed and the corresponding revision change
   * is ready to be published.
   */
  @Override
  public final void registerFeatureDeltaOnlyUnsynced(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision)
  {
    CDOID id = object.cdoID();
    boolean needToSaveFeatureDelta = true;

    if (object.cdoState() == CDOState.NEW)
    {
      // Register Delta for new objects only if objectA doesn't belong to this savepoint
      if (lastSavepoint.getPreviousSavepoint() == null || featureDelta == null)
      {
        needToSaveFeatureDelta = false;
      }
      else
      {
        Map<CDOID, CDOObject> map = currentSegment().getNewObjects();
        needToSaveFeatureDelta = !map.containsKey(id);
      }
    }

    if (needToSaveFeatureDelta)
    {
      Map<CDOID, CDORevisionDelta> revisionDeltas = currentSegment().getRevisionDeltas();
      InternalCDORevisionDelta revisionDelta = (InternalCDORevisionDelta)revisionDeltas.get(id);
      if (revisionDelta == null)
      {
        InternalCDORevision revision = object.cdoRevision();

        revisionDelta = (InternalCDORevisionDelta)CDORevisionUtil.createDelta(revision);
        revisionDeltas.put(id, revisionDelta);
      }

      CDOOriginSizeProvider originSizeProvider = getOriginSizeProvider(object, featureDelta, cleanRevision);
      revisionDelta.addFeatureDelta(featureDelta, originSizeProvider);
    }
  }

  /**
   * Notifies transaction handlers that an object is about to be modified without changing transaction bookkeeping.
   * The owning transaction/view lock must already be held.
   */
  @Override
  public final void notifyModifyingObjectUnsynced(InternalCDOObject object, CDOFeatureDelta featureDelta)
  {
    CDOTransactionHandler1[] handlers = getTransactionHandlers1();
    boolean oldDeferLockChangeWait = deferLockChangeWait.get();
    deferLockChangeWait.set(Boolean.TRUE);

    try
    {
      for (int i = 0; i < handlers.length; i++)
      {
        CDOTransactionHandler1 handler = handlers[i];
        handler.modifyingObject(this, object, featureDelta);
      }
    }
    finally
    {
      deferLockChangeWait.set(oldDeferLockChangeWait);
    }
  }

  /**
   * Registers the first dirty transition of a persistent object without reacquiring the owning transaction lock.
   * This operation is intended for the built-in state-machine path after it has established that lock ownership.
   * It stores the clean revision, replaces the object's revision, registers the feature delta, and registers the
   * object as dirty. The modifying-object handlers must already have been notified successfully.
   * <p>
   * The owning transaction/view lock must already be held for the entire operation.
   *
   * @param object the persistent object making its first transition to the dirty state
   * @param featureDelta the feature change to register, or {@code null} if the transition has no feature change
   * @param cleanRevision the revision of the object before the transition
   * @param revision the replacement revision containing the change
   */
  @Override
  public final void registerFirstDirtyUnsynced(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision,
      InternalCDORevision revision)
  {
    cleanRevisions.put(object, cleanRevision);
    object.cdoInternalSetRevision(revision);

    if (TRACER.isEnabled())
    {
      TRACER.format("Registering dirty object {0}", object); //$NON-NLS-1$
    }

    if (featureDelta != null)
    {
      registerFeatureDeltaOnlyUnsynced(object, featureDelta, cleanRevision);
    }

    registerDirtyObject(object);
  }

  @Override
  public void registerRevisionDelta(CDORevisionDelta revisionDelta)
  {
    try (Access access = access())
    {
      Map<CDOID, CDORevisionDelta> revisionDeltas = currentSegment().getRevisionDeltas();
      CDOID id = revisionDelta.getID();
      if (!revisionDeltas.containsKey(id))
      {
        revisionDeltas.put(id, revisionDelta);
      }
    }
  }

  @Override
  public void registerDirty(InternalCDOObject object, CDOFeatureDelta featureDelta)
  {
    registerDirty(object, featureDelta, null);
  }

  @Override
  public void registerDirty(InternalCDOObject object, CDOFeatureDelta featureDelta, InternalCDORevision cleanRevision)
  {
    if (TRACER.isEnabled())
    {
      TRACER.format("Registering dirty object {0}", object); //$NON-NLS-1$
    }

    if (featureDelta != null)
    {
      registerFeatureDelta(object, featureDelta, cleanRevision);
    }

    registerDirtyObject(object);
  }

  private void registerDirtyObject(InternalCDOObject object)
  {
    Map<CDOID, CDOObject> dirtyObjects = currentSegment().getDirtyObjects();
    registerNew(dirtyObjects, object);
  }

  @SuppressWarnings({ "rawtypes", "unchecked" })
  private void registerNew(Map map, InternalCDOObject object)
  {
    Object old = map.put(object.cdoID(), object);
    if (old != null)
    {
      throw new IllegalStateException(MessageFormat.format(Messages.getString("CDOTransactionImpl.10"), object)); //$NON-NLS-1$
    }

    setDirty(true);
  }

  public List<CDOPackageUnit> analyzeNewPackages()
  {
    try (Access access = access())
    {
      CDOPackageRegistry packageRegistry = getSession().getPackageRegistry();
      Set<EPackage> usedPackages = new HashSet<>();
      Set<EPackage> usedNewPackages = new HashSet<>();

      for (CDOObject object : getNewObjects().values())
      {
        EPackage ePackage = object.eClass().getEPackage();
        if (usedPackages.add(ePackage))
        {
          EPackage topLevelPackage = EMFUtil.getTopLevelPackage(ePackage);
          if (ePackage == topLevelPackage || usedPackages.add(topLevelPackage))
          {
            // if (!CDOModelUtil.isSystemPackage(topLevelPackage))
            {
              CDOPackageUnit packageUnit = packageRegistry.getPackageUnit(topLevelPackage);
              if (packageUnit.getState() == CDOPackageUnit.State.NEW)
              {
                usedNewPackages.add(topLevelPackage);
              }
            }
          }
        }
      }

      if (usedNewPackages.size() > 0)
      {
        Set<CDOPackageUnit> result = new HashSet<>();
        for (EPackage usedNewPackage : analyzeNewPackages(usedNewPackages, packageRegistry))
        {
          CDOPackageUnit packageUnit = packageRegistry.getPackageUnit(usedNewPackage);
          result.add(packageUnit);
        }

        return new ArrayList<>(result);
      }

      return Collections.emptyList();
    }
  }

  private void cleanUp(CDOCommitContext commitContext)
  {
    if (commitContext == null || !commitContext.isPartialCommit())
    {
      lastSavepoint = firstSavepoint;

      TransactionBoundary epochBoundary = getBoundary(firstSavepoint);
      epochBoundary.setPrevious(null);
      epochBoundary.setNext(null);
      epochBoundary.getSegment().clear();
      setCurrentBoundary(epochBoundary);

      firstSavepoint.clear();
      firstSavepoint.setNextSavepoint(null);

      cleanRevisions.clear();
      lifecycleBeforeImages.clear();

      Map<CDOID, CDORevision> attachedRevisions = options().getAttachedRevisionsMap();
      if (attachedRevisions != null)
      {
        attachedRevisions.clear();
      }

      dirty = false;
      conflict = 0;
      idGenerator.reset();
    }
    else
    {
      collapseSavepoints(commitContext);

      for (CDOObject object : commitContext.getDetachedObjects().values())
      {
        cleanRevisions.remove(object);
        // cleanUpLockState(lockStates, object);
      }

      for (CDOObject object : commitContext.getDirtyObjects().values())
      {
        cleanRevisions.remove(object);
      }
    }

    // Reset partial-commit filter
    committables = null;
  }

  private void collapseSavepoints(CDOCommitContext commitContext)
  {
    TransactionBoundary newBoundary = createBoundary(null);
    InternalCDOSavepoint newSavepoint = createSavepoint(null, newBoundary);

    copyUncommitted(aggregateCurrentNewObjects(), commitContext.getNewObjects(), newSavepoint.getNewObjects());
    copyUncommitted(aggregateCurrentDirtyObjects(), commitContext.getDirtyObjects(), newSavepoint.getDirtyObjects());
    copyUncommitted(aggregateCurrentRevisionDeltas(), commitContext.getRevisionDeltas(), newSavepoint.getRevisionDeltas2());
    copyUncommitted(aggregateCurrentDetachedObjects(), commitContext.getDetachedObjects(), newSavepoint.getDetachedObjects());

    lastSavepoint = newSavepoint;
    firstSavepoint = lastSavepoint;
    setCurrentBoundary(getBoundary(newSavepoint));

    Map<InternalCDOObject, LifecycleBeforeImage> retainedBeforeImages = new IdentityHashMap<>();
    for (Map<InternalCDOObject, LifecycleBeforeImage> beforeImages : lifecycleBeforeImages.values())
    {
      for (Map.Entry<InternalCDOObject, LifecycleBeforeImage> entry : beforeImages.entrySet())
      {
        InternalCDOObject object = entry.getKey();
        if (newSavepoint.getDetachedObjects().containsValue(object) || newSavepoint.getNewObjects().containsValue(object))
        {
          retainedBeforeImages.put(object, entry.getValue());
        }
      }
    }

    lifecycleBeforeImages.clear();

    if (!retainedBeforeImages.isEmpty())
    {
      lifecycleBeforeImages.put(getBoundary(newSavepoint), retainedBeforeImages);
    }
  }

  private void captureLifecycleBeforeImage(InternalCDOObject object)
  {
    Map<InternalCDOObject, LifecycleBeforeImage> beforeImages = lifecycleBeforeImages.computeIfAbsent(currentBoundary, key -> new IdentityHashMap<>());
    beforeImages.computeIfAbsent(object, LifecycleBeforeImage::new);
  }

  private LifecycleBeforeImage getLifecycleBeforeImage(TransactionBoundary boundary, InternalCDOObject object)
  {
    Map<InternalCDOObject, LifecycleBeforeImage> beforeImages = lifecycleBeforeImages.get(boundary);
    return beforeImages == null ? null : beforeImages.get(object);
  }

  @Override
  public CDOID getLifecycleBeforeImageID(InternalCDOObject object)
  {
    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      LifecycleBeforeImage beforeImage = getLifecycleBeforeImage(boundary, object);
      if (beforeImage != null)
      {
        return beforeImage.id;
      }
    }

    return null;
  }

  @Override
  public InternalCDORevision getLifecycleBeforeImageRevision(InternalCDOObject object)
  {
    for (TransactionBoundary boundary = currentBoundary; boundary != null; boundary = boundary.getPrevious())
    {
      LifecycleBeforeImage beforeImage = getLifecycleBeforeImage(boundary, object);
      if (beforeImage != null)
      {
        return copyLifecycleBeforeImageRevision(beforeImage.revision);
      }
    }

    return null;
  }

  private void removeLifecycleBeforeImagesThrough(TransactionBoundary boundary)
  {
    for (TransactionBoundary itrBoundary = currentBoundary; itrBoundary != null; itrBoundary = itrBoundary.getPrevious())
    {
      lifecycleBeforeImages.remove(itrBoundary);

      if (itrBoundary == boundary)
      {
        break;
      }
    }
  }

  private <T> void copyUncommitted(Map<CDOID, T> oldSavepointMap, Map<CDOID, T> commitContextMap, Map<CDOID, T> newSavepointMap)
  {
    for (Map.Entry<CDOID, T> entry : oldSavepointMap.entrySet())
    {
      if (!commitContextMap.containsKey(entry.getKey()))
      {
        newSavepointMap.put(entry.getKey(), entry.getValue());
      }
    }
  }

  @Override
  public CDOSavepoint[] exportChanges(OutputStream stream) throws IOException
  {
    try (Access access = access())
    {
      @SuppressWarnings("all")
      CDODataOutput out = new CDODataOutputImpl(new ExtendedDataOutputStream(stream))
      {
        @Override
        public InternalCDOSession getSession()
        {
          return CDOTransactionImpl.this.getSession();
        }

        @Override
        public CDOIDProvider getIDProvider()
        {
          return CDOTransactionImpl.this;
        }

        @Override
        public CDOPackageRegistry getPackageRegistry()
        {
          return getSession().getPackageRegistry();
        }

        @Override
        public CDORevisionUnchunker getRevisionUnchunker()
        {
          return getSession();
        }

        @Override
        protected boolean isXCompression()
        {
          return X_COMPRESSION;
        }
      };

      List<CDOSavepoint> savepoints = new ArrayList<>();
      List<ExportChanges> changes = new ArrayList<>();
      TransactionBoundary previousBoundary = null;
      InternalCDOSavepoint savepoint = firstSavepoint;

      while (savepoint != null)
      {
        ExportChanges exportChanges = collectExportChanges(previousBoundary, getBoundary(savepoint));
        if (!exportChanges.isEmpty())
        {
          savepoints.add(savepoint);
          changes.add(exportChanges);
        }

        previousBoundary = getBoundary(savepoint);
        savepoint = savepoint.getNextSavepoint();
      }

      if (previousBoundary != currentBoundary)
      {
        ExportChanges trailingChanges = collectExportChanges(previousBoundary, currentBoundary);
        if (!trailingChanges.isEmpty())
        {
          if (changes.isEmpty())
          {
            savepoints.add(lastSavepoint);
            changes.add(trailingChanges);
          }
          else
          {
            mergeExportChanges(changes.get(changes.size() - 1), trailingChanges);
          }
        }
      }

      int totalNewObjects = 0;
      for (ExportChanges exportChanges : changes)
      {
        totalNewObjects += exportChanges.newObjects.size();
      }

      out.writeXInt(totalNewObjects);

      for (ExportChanges exportChanges : changes)
      {
        out.writeBoolean(true);

        out.writeXInt(exportChanges.newObjects.size());
        for (CDOObject newObject : exportChanges.newObjects.values())
        {
          out.writeCDORevision(newObject.cdoRevision(), CDORevision.UNCHUNKED);
        }

        out.writeXInt(exportChanges.revisionDeltas.size());
        for (CDORevisionDelta revisionDelta : exportChanges.revisionDeltas.values())
        {
          out.writeCDORevisionDelta(revisionDelta);
        }
      }

      out.writeBoolean(false);
      return savepoints.toArray(new CDOSavepoint[savepoints.size()]);
    }
  }

  private ExportChanges collectExportChanges(TransactionBoundary start, TransactionBoundary end)
  {
    ExportChanges result = new ExportChanges();

    for (TransactionBoundary boundary = start == null ? end : start.getNext(); boundary != null; boundary = boundary.getNext())
    {
      TransactionSegment segment = boundary.getSegment();
      result.newObjects.putAll(segment.getNewObjects());
      result.newObjects.keySet().removeAll(segment.getDetachedObjects().keySet());

      for (CDORevisionDelta delta : segment.getRevisionDeltas().values())
      {
        mergeExportRevisionDelta(result.revisionDeltas, delta);
      }

      if (boundary == end)
      {
        break;
      }
    }

    return result;
  }

  private void mergeExportChanges(ExportChanges target, ExportChanges source)
  {
    target.newObjects.putAll(source.newObjects);
    for (CDORevisionDelta delta : source.revisionDeltas.values())
    {
      mergeExportRevisionDelta(target.revisionDeltas, delta);
    }
  }

  private void mergeExportRevisionDelta(Map<CDOID, CDORevisionDelta> target, CDORevisionDelta delta)
  {
    CDORevisionDeltaImpl old = (CDORevisionDeltaImpl)target.get(delta.getID());
    if (old == null)
    {
      target.put(delta.getID(), delta.copy());
    }
    else
    {
      for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
      {
        old.addFeatureDelta(featureDelta.copy(), null);
      }
    }
  }

  @Override
  public CDOSavepoint[] importChanges(InputStream stream, boolean reconstructSavepoints) throws IOException
  {
    try (Access access = access())
    {
      List<CDOSavepoint> savepoints = new ArrayList<>();
      if (stream.available() > 0)
      {
        CDODataInput in = new CDODataInputImpl(new ExtendedDataInputStream(stream))
        {
          @Override
          public InternalCDOSession getSession()
          {
            return CDOTransactionImpl.this.getSession();
          }

          @Override
          public CDOPackageRegistry getPackageRegistry()
          {
            return getSession().getPackageRegistry();
          }

          @Override
          protected CDOBranchManager getBranchManager()
          {
            return getSession().getBranchManager();
          }

          @Override
          protected CDOCommitInfoManager getCommitInfoManager()
          {
            return getSession().getCommitInfoManager();
          }

          @Override
          protected CDORevisionFactory getRevisionFactory()
          {
            return getSession().getRevisionManager().getFactory();
          }

          @Override
          protected CDOLobStore getLobStore()
          {
            return getSession().getLobStore();
          }

          @Override
          protected CDOListFactory getListFactory()
          {
            return CDOListWithElementProxiesImpl.FACTORY;
          }

          @Override
          protected boolean isXCompression()
          {
            return X_COMPRESSION;
          }
        };

        // Increase the internal tempID counter to prevent ID collisions during mapping
        int totalNewObjects = in.readXInt();
        for (int i = 0; i < totalNewObjects; i++)
        {
          createIDForNewObject(null);
        }

        Map<CDOID, CDOID> idMappings = CDOIDUtil.createMap();
        while (in.readBoolean())
        {
          if (reconstructSavepoints)
          {
            InternalCDOSavepoint savepoint = setSavepoint();
            savepoints.add(savepoint);
          }

          // Import revisions and deltas
          List<InternalCDORevision> revisions = new ArrayList<>();
          importNewRevisions(in, revisions, idMappings);
          List<InternalCDORevisionDelta> revisionDeltas = importRevisionDeltas(in);

          if (!idMappings.isEmpty())
          {
            // Re-map temp IDs
            CDOIDMapper idMapper = new CDOIDMapper(idMappings);
            for (InternalCDORevision revision : revisions)
            {
              revision.adjustReferences(idMapper);
            }

            for (InternalCDORevisionDelta delta : revisionDeltas)
            {
              delta.adjustReferences(idMapper);
            }
          }

          if (!revisions.isEmpty())
          {
            // Create new objects
            List<InternalCDOObject> newObjects = new ArrayList<>();
            for (InternalCDORevision revision : revisions)
            {
              InternalCDOObject object = newInstance(revision);
              registerObject(object);
              registerAttached(object, true);

              newObjects.add(object);
            }

            // Post-load new objects (important for legacy objects!)
            for (InternalCDOObject object : newObjects)
            {
              object.cdoInternalPostLoad();
            }
          }

          // Apply deltas
          CDOObjectMerger merger = new CDOObjectMerger();
          for (InternalCDORevisionDelta delta : revisionDeltas)
          {
            InternalCDOObject object = getObject(delta.getID());
            int oldVersion = object.cdoRevision().getVersion();

            merger.merge(object, delta);
            registerRevisionDelta(delta);
            registerDirty(object, null);

            if (delta.getVersion() < oldVersion)
            {
              setConflict(object);
            }
          }
        }
      }

      return savepoints.toArray(new CDOSavepoint[savepoints.size()]);
    }
  }

  private void importNewRevisions(CDODataInput in, List<InternalCDORevision> revisions, Map<CDOID, CDOID> idMappings) throws IOException
  {
    int size = in.readXInt();
    for (int i = 0; i < size; i++)
    {
      InternalCDORevision revision = (InternalCDORevision)in.readCDORevision(false);

      CDOID oldID = revision.getID();
      if (oldID.isTemporary())
      {
        CDOID newID = createIDForNewObject(null);
        idMappings.put(oldID, newID);
        revision.setID(newID);
      }

      revisions.add(revision);
    }
  }

  private List<InternalCDORevisionDelta> importRevisionDeltas(CDODataInput in) throws IOException
  {
    int size = in.readXInt();
    List<InternalCDORevisionDelta> deltas = new ArrayList<>(size);
    for (int i = 0; i < size; i++)
    {
      InternalCDORevisionDelta delta = (InternalCDORevisionDelta)in.readCDORevisionDelta();
      deltas.add(delta);
    }

    return deltas;
  }

  private InternalCDOObject newInstance(InternalCDORevision revision)
  {
    InternalCDOObject object = newInstance(revision.getEClass());
    object.cdoInternalSetRevision(revision);
    object.cdoInternalSetView(this);
    object.cdoInternalSetState(CDOState.NEW);
    return object;
  }

  @Override
  public Map<CDOID, CDOObject> getDirtyObjects()
  {
    checkActive();

    try (Access access = access())
    {
      return aggregateCurrentDirtyObjects();
    }
  }

  @Override
  public Map<CDOID, CDOObject> getNewObjects()
  {
    checkActive();

    try (Access access = access())
    {
      return aggregateCurrentNewObjects();
    }
  }

  /**
   * @since 2.0
   */
  public Map<CDOID, CDORevision> getBaseNewObjects()
  {
    checkActive();

    try (Access access = access())
    {
      return aggregateCurrentBaseNewObjects();
    }
  }

  @Override
  public Map<CDOID, CDORevisionDelta> getRevisionDeltas()
  {
    checkActive();

    try (Access access = access())
    {
      return aggregateCurrentRevisionDeltas();
    }
  }

  /**
   * @since 2.0
   */
  @Override
  public Map<CDOID, CDOObject> getDetachedObjects()
  {
    checkActive();

    try (Access access = access())
    {
      return aggregateCurrentDetachedObjects();
    }
  }

  @Override
  protected CloseableIterator<CDOResourceNode> queryResourcesUnsynced(CDOResourceFolder folder, final String name, final boolean exactMatch)
  {
    if (!isDirty())
    {
      return super.queryResourcesUnsynced(folder, name, exactMatch);
    }

    CDOState state;
    CDOList list = null;

    if (folder == null)
    {
      CDOResource rootResource = getRootResource();
      state = rootResource.cdoState();
      if (state.isLocal())
      {
        InternalCDORevision revision = (InternalCDORevision)rootResource.cdoRevision();
        if (revision != null)
        {
          list = revision.getListOrNull(EresourcePackage.Literals.CDO_RESOURCE__CONTENTS);
        }
      }
    }
    else
    {
      state = folder.cdoState();
      if (state == CDOState.TRANSIENT)
      {
        throw new CDOException("Folder " + folder + " is transient");
      }

      if (state.isLocal())
      {
        InternalCDORevision revision = (InternalCDORevision)folder.cdoRevision();
        if (revision != null)
        {
          list = revision.getListOrNull(EresourcePackage.Literals.CDO_RESOURCE_FOLDER__NODES);
        }
      }
    }

    if (state.isRemote())
    {
      Set<CDOID> validIDs = null;
      List<CDOResourceNode> addedNodes = null;

      if (list != null)
      {
        for (Object element : list)
        {
          if (element instanceof CDOResourceNode)
          {
            CDOResourceNode node = (CDOResourceNode)element;

            if (addedNodes == null)
            {
              addedNodes = new ArrayList<>();
            }

            addedNodes.add(node);
          }
          else
          {
            CDOID id = (CDOID)element;
            if (isObjectNew(id))
            {
              CDOResourceNode node = (CDOResourceNode)getObject(id);
              addedNodes.add(node);
            }
            else
            {
              if (validIDs == null)
              {
                validIDs = new HashSet<>();
              }

              validIDs.add(id);
            }
          }
        }
      }

      final Set<CDOID> finalValidIDs = validIDs;
      final List<CDOResourceNode> finalAddedNodes = addedNodes;
      final CloseableIterator<CDOResourceNode> delegate = super.queryResourcesUnsynced(folder, name, exactMatch);

      return new AbstractCloseableIterator<>()
      {
        private Iterator<CDOResourceNode> addedNodesIterator = finalAddedNodes == null ? null : finalAddedNodes.iterator();

        @Override
        protected Object computeNextElement()
        {
          if (addedNodesIterator != null)
          {
            if (isClosed())
            {
              return END_OF_DATA;
            }

            while (addedNodesIterator.hasNext())
            {
              CDOResourceNode node = addedNodesIterator.next();

              // Locally added node is not matched by the server; match it now.
              if (isResourceMatch(node.getName(), name, exactMatch))
              {
                return node;
              }
            }

            addedNodesIterator = null;
          }

          if (finalValidIDs != null)
          {
            while (delegate.hasNext())
            {
              CDOResourceNode node = delegate.next();
              if (finalValidIDs.contains(node.cdoID()))
              {
                if (node.cdoState().isLocal())
                {
                  // Locally changed node is not matched by the server; match it now.
                  if (isResourceMatch(node.getName(), name, exactMatch))
                  {
                    return node;
                  }
                }
                else
                {
                  // Locally unchanged node is matched by the server already; just return it.
                  return node;
                }
              }
            }
          }

          return END_OF_DATA;
        }

        @Override
        public void close()
        {
          delegate.close();
        }

        @Override
        public boolean isClosed()
        {
          return delegate.isClosed();
        }
      };
    }

    final CDOList finalList = list;

    return new AbstractCloseableIterator<>()
    {

      private Iterator<Object> listIterator = finalList == null ? null : finalList.iterator();

      @Override
      protected Object computeNextElement()
      {
        if (listIterator != null)
        {
          while (listIterator.hasNext())
          {
            Object element = listIterator.next();
            CDOResourceNode node = getResourceNode(element);

            // Locally added node is not matched by the server; match it now.
            if (isResourceMatch(node.getName(), name, exactMatch))
            {
              return node;
            }
          }

          listIterator = null;
        }

        return END_OF_DATA;
      }

      private CDOResourceNode getResourceNode(Object element)
      {
        if (element instanceof CDOResourceNode)
        {
          return (CDOResourceNode)element;
        }

        return (CDOResourceNode)getObject((CDOID)element);
      }

      @Override
      public void close()
      {
        listIterator = null;
      }

      @Override
      public boolean isClosed()
      {
        return listIterator == null;
      }
    };
  }

  @Override
  protected <T extends EObject> CloseableIterator<T> queryInstancesUnsynced(final EClass type, final boolean exact)
  {
    if (!isDirty())
    {
      return super.queryInstancesUnsynced(type, exact);
    }

    Map<CDOID, CDOObject> newObjects = aggregateCurrentNewObjects();
    CloseableIterator<T> delegate = super.queryInstancesUnsynced(type, exact);

    return new AbstractCloseableIterator<>()
    {
      private Iterator<CDOObject> newObjectsIterator = newObjects.isEmpty() ? null : newObjects.values().iterator();

      @Override
      protected Object computeNextElement()
      {
        if (newObjectsIterator != null)
        {
          if (isClosed())
          {
            return END_OF_DATA;
          }

          while (newObjectsIterator.hasNext())
          {
            EObject newObject = CDOUtil.getEObject(newObjectsIterator.next());

            // Locally added node is not matched by the server; match it now.
            if (exact ? type == newObject.eClass() : type.isInstance(newObject))
            {
              return newObject;
            }
          }

          newObjectsIterator = null;
        }

        while (delegate.hasNext())
        {
          T object = delegate.next();
          CDOObject cdoObject = CDOUtil.getCDOObject(object);

          if (!FSMUtil.isTransient(cdoObject))
          {
            return object;
          }
        }

        return END_OF_DATA;
      }

      @Override
      public void close()
      {
        delegate.close();
      }

      @Override
      public boolean isClosed()
      {
        return delegate.isClosed();
      }
    };
  }

  @Override
  protected CloseableIterator<CDOObjectReference> queryXRefsUnsynced(Set<CDOObject> targetObjects, EReference... sourceReferences)
  {
    if (!isDirty())
    {
      return super.queryXRefsUnsynced(targetObjects, sourceReferences);
    }

    final Set<CDOID> targetIDs = new HashSet<>();
    final Set<EReference> relevantReferences = toSet(sourceReferences);
    final CDOQuery query = createXRefsQuery(false, targetIDs, targetObjects, sourceReferences);

    if (query.getQueryString() != null)
    {
      final Set<CDOID> localIDs = new HashSet<>();
      final List<CDOObjectReference> localXRefs = queryXRefsLocal(localIDs, targetIDs, relevantReferences);
      final CloseableIterator<CDOObjectReference> delegate = query.getResultAsync(CDOObjectReference.class);

      return new AbstractCloseableIterator<>()
      {
        private Iterator<CDOObjectReference> localXRefsIterator = localXRefs == null ? null : localXRefs.iterator();

        @Override
        protected Object computeNextElement()
        {
          if (localXRefsIterator != null)
          {
            if (isClosed())
            {
              return END_OF_DATA;
            }

            if (localXRefsIterator.hasNext())
            {
              return localXRefsIterator.next();
            }

            localXRefsIterator = null;
          }

          while (delegate.hasNext())
          {
            CDOObjectReference ref = delegate.next();
            if (!localIDs.contains(ref.getSourceID()))
            {
              return ref;
            }
          }

          return END_OF_DATA;
        }

        @Override
        public void close()
        {
          delegate.close();
        }

        @Override
        public boolean isClosed()
        {
          return delegate.isClosed();
        }
      };
    }

    List<CDOObjectReference> localXRefs = queryXRefsLocal(null, targetIDs, relevantReferences);
    if (localXRefs != null)
    {
      return new DelegatingCloseableIterator<>(localXRefs.iterator());
    }

    return AbstractCloseableIterator.emptyCloseable();
  }

  private List<CDOObjectReference> queryXRefsLocal(Set<CDOID> localIDs, Set<CDOID> targetIDs, Set<EReference> relevantReferences)
  {
    List<CDOObjectReference> refs = null;

    Map<CDOID, CDOObject> newObjects = aggregateCurrentNewObjects();
    Map<CDOID, CDOObject> dirtyObjects = aggregateCurrentDirtyObjects();

    if (localIDs != null)
    {
      localIDs.addAll(newObjects.keySet());
      localIDs.addAll(dirtyObjects.keySet());
      localIDs.addAll(aggregateCurrentDetachedObjects().keySet());
    }

    Iterator<CDOObject> it = new ComposedIterator<>( //
        newObjects.values().iterator(), //
        dirtyObjects.values().iterator());

    while (it.hasNext())
    {
      CDOObject object = it.next();
      InternalCDORevision revision = (InternalCDORevision)object.cdoRevision();

      for (EReference reference : revision.getClassInfo().getAllPersistentReferences())
      {
        if (!reference.isContainer() && !reference.isContainment() && (relevantReferences == null || relevantReferences.contains(reference)))
        {
          if (reference.isMany())
          {
            CDOList list = revision.getListOrNull(reference);
            if (list != null && !list.isFullyLoaded())
            {
              new CDOCollectionLoadingResolver(getSession()).resolveAllProxies(revision, reference);
            }

            if (list != null)
            {
              int index = 0;
              for (Object value : list)
              {
                refs = addXRefLocal(refs, targetIDs, object, reference, index, value);
                ++index;
              }
            }
          }
          else
          {
            Object value = revision.getValue(reference);
            refs = addXRefLocal(refs, targetIDs, object, reference, 0, value);
          }
        }
      }
    }

    return refs;
  }

  private List<CDOObjectReference> addXRefLocal(List<CDOObjectReference> refs, Set<CDOID> targetIDs, CDOObject object, EReference reference, int index,
      Object value)
  {
    if (value != null && value != CDORevisionData.NIL)
    {
      CDOID targetID = value instanceof CDOID ? (CDOID)value : getXRefID(CDOUtil.getCDOObject((EObject)value));
      if (!CDOIDUtil.isNull(targetID) && targetIDs.contains(targetID))
      {
        CDOIDReference delegateRef = new CDOIDReference(targetID, object.cdoID(), reference, index);
        CDOObjectReference ref = new CDOObjectReferenceImpl(this, delegateRef);

        if (refs == null)
        {
          refs = new ArrayList<>();
        }

        refs.add(ref);
      }
    }

    return refs;
  }

  private CDOID getXRefID(CDOObject object)
  {
    CDOID id = object.cdoID();
    if (id == null)
    {
      CDORevisionKey key = cleanRevisions.get(object);
      if (key != null)
      {
        id = key.getID();
      }
    }

    return id;
  }

  @Override
  protected CDOID getXRefTargetID(CDOObject target)
  {
    CDORevisionKey key = cleanRevisions.get(target);
    if (key != null)
    {
      return key.getID();
    }

    return super.getXRefTargetID(target);
  }

  @Override
  protected CDOID getIDUnsynced(InternalCDOObject object, boolean onlyPersistedID)
  {
    CDOID id = super.getIDUnsynced(object, onlyPersistedID);
    if (id != null)
    {
      return id;
    }

    // Don't perform the trickery that follows later in this method, if we are being called
    // indirectly through provideCDOID. This occurs when deltas or revisions are
    // being written out to a stream; in which case null must be returned (for transients) so that
    // the caller will detect a dangling reference
    if (providingCDOID.get() == Boolean.TRUE)
    {
      return null;
    }

    // The super implementation returns null for a transient (unattached) object;
    // but in a transaction, a transient object may have been attached previously.
    // So we consult the cleanRevisions if that's the case.
    CDORevisionKey revisionKey = cleanRevisions.get(object);
    if (revisionKey != null)
    {
      CDOID revisionID = revisionKey.getID();
      if (isObjectDetached(revisionID))
      {
        return revisionID;
      }
    }

    return null;
  }

  @Override
  public CDOID provideCDOID(Object idOrObject)
  {
    try (Access access = access())
    {
      try
      {
        providingCDOID.set(Boolean.TRUE);
        return super.provideCDOID(idOrObject);
      }
      finally
      {
        providingCDOID.remove();
      }
    }
  }

  @Override
  public CDOQueryImpl createQuery(String language, String queryString, Object context)
  {
    return createQuery(language, queryString, context, false);
  }

  @Override
  public CDOQueryImpl createQuery(String language, String queryString, boolean considerDirtyState)
  {
    return createQuery(language, queryString, null, considerDirtyState);
  }

  @Override
  public CDOQueryImpl createQuery(String language, String queryString, Object context, boolean considerDirtyState)
  {
    try (Access access = access())
    {
      CDOQueryImpl query = super.createQuery(language, queryString, context);
      if (considerDirtyState && isDirty())
      {
        query.setChangeSetData(getChangeSetData());
      }

      return query;
    }
  }

  @Override
  protected void doActivate() throws Exception
  {
    super.doActivate();

    InternalCDOSession session = getSession();
    if (session.getRepositoryInfo().getIDGenerationLocation() == CDOCommonRepository.IDGenerationLocation.STORE)
    {
      idGenerator = new TempIDGenerator();
    }
    else
    {
      idGenerator = session.getIDGenerator();
      if (idGenerator == null)
      {
        idGenerator = CDOIDGenerator.UUID;
      }
    }
  }

  /**
   * @since 2.0
   */
  @Override
  protected void doDeactivate() throws Exception
  {
    try (Access access = access())
    {
      for (CDOTransactionScopeImpl scope : scopes)
      {
        scope.open = false;
      }

      scopes.clear();
      scopeEvents.clear();
      dispatchingScopeEvents = false;
    }

    providingCDOID.remove();
    options().disposeConflictResolvers();
    lastSavepoint = null;
    firstSavepoint = null;
    currentBoundary = null;
    transactionStrategy = null;
    idGenerator = null;

    super.doDeactivate();
  }

  /**
   * Bug 298561: This override removes references to remotely detached objects that are present in any DIRTY or NEW
   * objects.
   *
   * @since 3.0
   */
  @Override
  protected Map<CDOObject, Pair<CDORevision, CDORevisionDelta>> invalidate( //
      List<CDORevisionKey> allChangedObjects, //
      List<CDOIDAndVersion> allDetachedObjects, //
      List<CDORevisionDelta> deltas, //
      Map<CDOObject, CDORevisionDelta> revisionDeltas, //
      Set<CDOObject> detachedObjects, //
      Map<CDOID, InternalCDORevision> oldRevisions)
  {
    if (!allDetachedObjects.isEmpty())
    {
      // Remove stale references from locally changed or new objects to remotely detached objects
      Set<CDOObject> remotelyDetachedObjects = getIdentifiedObjects(allDetachedObjects);
      removeCrossReferences(remotelyDetachedObjects, getDirtyObjects().values());
      removeCrossReferences(remotelyDetachedObjects, getNewObjects().values());
      invalidateNewChildrenOfRemotelyDetached(remotelyDetachedObjects);
    }

    // Bug 290032 - Sticky views
    InternalCDOSession session = getSession();
    if (session.isSticky())
    {
      session.clearCommittedSinceLastRefresh();
    }

    Map<CDOObject, Pair<CDORevision, CDORevisionDelta>> conflicts = super.invalidate( //
        allChangedObjects, //
        allDetachedObjects, //
        deltas, //
        revisionDeltas, //
        detachedObjects, //
        oldRevisions);

    if (!allChangedObjects.isEmpty())
    {
      // Remove stale references from remotely changed objects to locally detached objects
      Set<CDOObject> remotelyChangedObjects = getIdentifiedObjects(allChangedObjects);
      removeCrossReferences(getDetachedObjects().values(), remotelyChangedObjects);
    }

    return conflicts;
  }

  private void invalidateNewChildrenOfRemotelyDetached(Set<CDOObject> remotelyDetachedObjects)
  {
    // Test EObject.eInternalContainer()/eDirectResource() implicit references to have them return null in legacy for
    // objects in NEW state whose a direct/indirect parent has been remotely detached
    for (CDOObject referencer : getNewObjects().values())
    {

      if (CDOUtil.isLegacyObject(referencer))
      {
        InternalEObject referencerInternalEObject = (InternalEObject)referencer;
        InternalEObject eContainer = referencerInternalEObject.eInternalContainer();
        if (eContainer != null)
        {
          CDOObject containerCDOObject = CDOUtil.getCDOObject(eContainer);
          if (remotelyDetachedObjects.contains(containerCDOObject))
          {
            CDOStateMachine.INSTANCE.invalidate((InternalCDOObject)referencer, referencer.cdoRevision());
          }
        }

        Resource.Internal eDirectResource = referencerInternalEObject.eDirectResource();
        if (eDirectResource instanceof CDOResource)
        {
          CDOObject cdoResource = (CDOObject)eDirectResource;
          if (remotelyDetachedObjects.contains(cdoResource))
          {
            CDOStateMachine.INSTANCE.invalidate((InternalCDOObject)referencer, referencer.cdoRevision());
          }
        }
      }
    }
  }

  @Override
  protected Map<String, CDOResourceNode> collectNewResourceNodes()
  {
    Map<String, CDOResourceNode> result = new HashMap<>();

    for (CDOObject object : getNewObjects().values())
    {
      if (object instanceof CDOResourceNode)
      {
        CDOResourceNode node = (CDOResourceNode)object;
        String path = node.getPath();
        result.put(path, node);
      }
    }

    return result;
  }

  private Set<CDOObject> getIdentifiedObjects(Collection<? extends CDOIdentifiable> identifiables)
  {
    Set<CDOObject> result = new HashSet<>();
    for (CDOIdentifiable identifiable : identifiables)
    {
      CDOID id = identifiable.getID();
      InternalCDOObject object = getObject(id, false);
      if (object != null)
      {
        result.add(object);
      }
    }

    return result;
  }

  private void removeCrossReferences(Collection<CDOObject> possibleTargets, Collection<CDOObject> referencers)
  {
    CDOStaleReferenceCleaner staleReferenceCleaner = options().getStaleReferenceCleaner();
    Collection<Pair<EStructuralFeature.Setting, EObject>> staleReferencesToClean = new LinkedList<>();

    for (CDOObject referencer : referencers)
    {
      InternalCDOObject internalReferencer = (InternalCDOObject)referencer;
      InternalCDOClassInfo referencerClassInfo = internalReferencer.cdoClassInfo();

      EContentsEList.FeatureIterator<EObject> it = getChangeableCrossReferences(referencer);
      while (it.hasNext())
      {
        EObject referencedObject = it.next();
        CDOObject referencedCDOObject = CDOUtil.getCDOObject(referencedObject);

        if (possibleTargets.contains(referencedCDOObject))
        {
          EReference reference = (EReference)it.feature();

          // In the case of DIRTY, we must investigate further: Is the referencer dirty
          // because a reference to the referencedObject was added? Only in this case
          // should we remove it. If this is not the case (i.e. it is dirty in a different
          // way), we skip it. (If the reference is not persistent, then this exception
          // doesn't apply: it must be removed for sure.)
          if (referencer.cdoState() == CDOState.DIRTY && referencerClassInfo.isPersistent(reference))
          {
            InternalCDORevision cleanRevision = cleanRevisions.get(referencer);
            boolean wasPresentInCleanRevision = false;

            if (reference.isMany())
            {
              // Clean-revision lookup does not materialize collections. This comparison consumes all original values
              // of this reference, so load this feature only; unrelated many-valued features remain partial.
              CDOList list = cleanRevision.getListOrNull(reference);
              if (list != null)
              {
                if (!list.isFullyLoaded())
                {
                  new CDOCollectionLoadingResolver(getSession()).resolveAllProxies(cleanRevision, reference);
                }

                for (Object value : list)
                {
                  if (isSameReferenceValue(value, referencedCDOObject, referencedObject))
                  {
                    wasPresentInCleanRevision = true;
                    continue;
                  }
                }
              }
            }
            else
            {
              Object value = cleanRevision.getValue(reference);
              wasPresentInCleanRevision = isSameReferenceValue(value, referencedCDOObject, referencedObject);
            }

            if (wasPresentInCleanRevision)
            {
              continue;
            }
          }

          EStructuralFeature.Setting setting = internalReferencer.eSetting(reference);
          staleReferencesToClean.add(Pair.create(setting, referencedObject));
        }
      }
    }

    if (!staleReferencesToClean.isEmpty())
    {
      staleReferenceCleaner.cleanStaleReferences(staleReferencesToClean);
    }
  }

  private static boolean isSameReferenceValue(Object value, CDOObject referencedCDOObject, EObject referencedObject)
  {
    if (value == referencedObject)
    {
      return true;
    }

    if (value instanceof CDOID)
    {
      return CDOIDUtil.equals((CDOID)value, referencedCDOObject.cdoID());
    }

    if (value instanceof EObject)
    {
      return CDOUtil.getCDOObject((EObject)value) == referencedCDOObject;
    }

    return false;
  }

  private EContentsEList.FeatureIterator<EObject> getChangeableCrossReferences(EObject object)
  {
    EClassImpl.FeatureSubsetSupplier features = (EClassImpl.FeatureSubsetSupplier)object.eClass().getEAllStructuralFeatures();

    EStructuralFeature[] crossReferences = features.crossReferences();
    if (crossReferences != null)
    {
      List<EStructuralFeature> changeableReferences = new ArrayList<>();
      for (int i = 0; i < crossReferences.length; i++)
      {
        EStructuralFeature reference = crossReferences[i];

        // Filter out derived references
        if (reference.isDerived())
        {
          continue;
        }

        // Filter out unchangeable references
        if (!reference.isChangeable())
        {
          continue;
        }

        changeableReferences.add(reference);
      }

      if (!changeableReferences.isEmpty())
      {
        EStructuralFeature[] collectedStructuralFeatures = changeableReferences.toArray(new EStructuralFeature[changeableReferences.size()]);
        return new EContentsEList.ResolvingFeatureIteratorImpl<>(object, collectedStructuralFeatures);
      }
    }

    return (EContentsEList.FeatureIterator<EObject>)ECrossReferenceEList.<EObject> emptyContentsEList().iterator();
  }

  @Override
  public long getLastCommitTime()
  {
    try (Access access = access())
    {
      return lastCommitTime;
    }
  }

  @Override
  public String getCommitComment()
  {
    try (Access access = access())
    {
      return commitComment;
    }
  }

  @Override
  public void setCommitComment(String comment)
  {
    try (Access access = access())
    {
      commitComment = comment;
    }
  }

  @Override
  public Map<String, String> getCommitProperties()
  {
    try (Access access = access())
    {
      return new HashMap<>(commitProperties);
    }
  }

  @Override
  public void setCommitProperties(Map<String, String> properties)
  {
    try (Access access = access())
    {
      commitProperties.clear();

      if (properties != null)
      {
        commitProperties.putAll(properties);
      }
    }
  }

  @Override
  public String getCommitProperty(String key)
  {
    try (Access access = access())
    {
      return commitProperties.get(key);
    }
  }

  @Override
  public String setCommitProperty(String key, String value)
  {
    try (Access access = access())
    {
      return commitProperties.put(key, value);
    }
  }

  @Override
  public CDOBranchPoint getCommitMergeSource()
  {
    try (Access access = access())
    {
      return commitMergeSource;
    }
  }

  @Override
  public void setCommitMergeSource(CDOBranchPoint mergeSource)
  {
    try (Access access = access())
    {
      commitMergeSource = mergeSource;
    }
  }

  @Override
  public void setCommittables(Set<? extends EObject> committables)
  {
    try (Access access = access())
    {
      this.committables = committables;
    }
  }

  @Override
  public Set<? extends EObject> getCommittables()
  {
    try (Access access = access())
    {
      return committables;
    }
  }

  @Override
  public Map<InternalCDOObject, InternalCDORevision> getCleanRevisions()
  {
    try (Access access = access())
    {
      return getCleanRevisionsUnsynced();
    }
  }

  @Override
  public final Map<InternalCDOObject, InternalCDORevision> getCleanRevisionsUnsynced()
  {
    return cleanRevisions;
  }

  @Override
  protected InternalCDORevision getViewedRevision(InternalCDOObject object)
  {
    InternalCDORevision rev = super.getViewedRevision(object);

    // Bug 336590: If we have a clean revision for this object, return that instead
    if (rev != null)
    {
      InternalCDORevision cleanRev = cleanRevisions.get(object);
      if (cleanRev != null)
      {
        return cleanRev;
      }
    }

    return rev;
  }

  @Override
  protected InternalCDORevision getRevision(CDOObject object)
  {
    if (object.cdoState() == CDOState.TRANSIENT)
    {
      InternalCDORevision revision = cleanRevisions.get(object);
      if (revision == null)
      {
        throw new IllegalStateException("No revision for transient object " + object);
      }

      return revision;
    }

    return super.getRevision(object);
  }

  @Override
  protected InternalCDOObject remapObjectUnsynced(CDOID oldID)
  {
    InternalCDOObject object = super.remapObjectUnsynced(oldID);

    InternalCDOLockState lockState = lockStatesOfNewObjects.get(object);
    if (lockState != null)
    {
      lockState.remapID(object.cdoID());
    }

    return object;
  }

  @Override
  protected CDOLockStateCache forEachLockState(CDOBranch branch, BiConsumer<CDOObject, CDOLockState> consumer)
  {
    CDOLockStateCache lockStateCache = super.forEachLockState(branch, consumer);
    lockStatesOfNewObjects.forEach(consumer);
    return lockStateCache;
  }

  // @Override
  // protected Collection<CDOID> collectLockStatesAndReturnMissingIDs(Collection<CDOID> ids, boolean loadOnDemand,
  // List<CDOLockState> result)
  // {
  // if (ObjectUtil.isEmpty(ids))
  // {
  // for (InternalCDOObject object : getModifiableObjects().values())
  // {
  // if (FSMUtil.isNew(object))
  // {
  // addLockStateOfNewObject(object, result);
  // }
  // }
  //
  // return Collections.emptySet();
  // }
  //
  // // Filter out ids that are of new objects or that are duplicate.
  // List<CDOID> missingIDs = new ArrayList<>();
  // Set<CDOID> visited = new HashSet<>();
  //
  // for (CDOID id : ids)
  // {
  // if (visited.add(id))
  // {
  // InternalCDOObject object = getObject(id, false);
  // if (object != null && FSMUtil.isNew(object))
  // {
  // addLockStateOfNewObject(object, result);
  // }
  // else
  // {
  // missingIDs.add(id);
  // }
  // }
  // }
  //
  // return missingIDs;
  // }
  //
  // private void addLockStateOfNewObject(CDOObject object, List<CDOLockState> result)
  // {
  // CDOLockState lockStateOfNewObject = getLockStateOfNewObject(object);
  // result.add(lockStateOfNewObject);
  // }

  /**
   * The caller must have checked FSMUtil.isNew(object) == true.
   */
  @Override
  protected InternalCDOLockState getLockStateOfNewObject(CDOObject object)
  {
    InternalCDOLockState lockStateOfNewObject = lockStatesOfNewObjects.get(object);
    if (lockStateOfNewObject == null)
    {
      Object lockTarget = getLockTarget(object.cdoID());
      lockStateOfNewObject = (InternalCDOLockState)CDOLockUtil.createLockState(lockTarget);
      lockStatesOfNewObjects.put(object, lockStateOfNewObject);
    }

    return lockStateOfNewObject;
  }

  @Override
  protected boolean updateLockStateOfNewObject(CDOObject object, LockType lockType, boolean on, List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates)
  {
    if (!FSMUtil.isNew(object))
    {
      return false;
    }

    InternalCDOLockState lockState = getLockStateOfNewObject(object);
    CDOLockOwner lockOwner = getLockOwner();

    CDOLockDelta lockDelta = on ? lockState.addOwner(lockOwner, lockType) : lockState.removeOwner(lockOwner, lockType);

    if (lockDelta != null)
    {
      lockDeltas.add(lockDelta);
      lockStates.add(lockState);
    }

    return true;
  }

  @Override
  protected void unlockAllNewObjects(List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates)
  {
    for (Map.Entry<CDOObject, InternalCDOLockState> entry : lockStatesOfNewObjects.entrySet())
    {
      CDOObject object = entry.getKey();

      for (LockType lockType : ALL_LOCK_TYPES)
      {
        updateLockStateOfNewObject(object, lockType, false, lockDeltas, lockStates);
      }
    }
  }

  @Override
  protected void adjustLockOwner()
  {
    adjustLockOwner(0L);
  }

  @Override
  protected void adjustLockOwner(long lockModCount)
  {
    super.adjustLockOwner(lockModCount);
  }

  @Override
  protected Runnable prepareLockOwnerRemap(long lockModCount)
  {
    CDOLockOwner oldOwner = getLockOwner();
    Runnable action = super.prepareLockOwnerRemap(lockModCount);
    CDOLockOwner newOwner = getLockOwner();

    if (newOwner != oldOwner)
    {
      for (InternalCDOLockState lockState : lockStatesOfNewObjects.values())
      {
        lockState.remapOwner(oldOwner, newOwner);
      }
    }

    return action;
  }

  /**
   * Returns the active history boundary for internal diagnostics. The result
   * is intentionally not part of the transaction API.
   *
   * @return the current boundary.
   */
  @Override
  public TransactionBoundary getCurrentBoundaryForDiagnostics()
  {
    return currentBoundary;
  }

  @Override
  public int getCleanRevisionCountForDiagnostics()
  {
    return cleanRevisions.size();
  }

  @Override
  public int getLifecycleBeforeImageCountForDiagnostics()
  {
    int count = 0;

    for (Map<InternalCDOObject, LifecycleBeforeImage> beforeImages : lifecycleBeforeImages.values())
    {
      count += beforeImages.size();
    }

    return count;
  }

  @Override
  public int getActiveScopeDepthForDiagnostics(TransactionBoundary boundary)
  {
    if (scopes == null)
    {
      return 0;
    }

    for (int i = 0; i < scopes.size(); i++)
    {
      if (scopes.get(i).boundary == boundary)
      {
        return i + 1;
      }
    }

    return 0;
  }

  @Override
  public void checkScopeInvariantsForDiagnostics()
  {
    if (scopes == null)
    {
      return;
    }

    TransactionBoundary previousBoundary = null;

    for (int i = 0; i < scopes.size(); i++)
    {
      CDOTransactionScopeImpl scope = scopes.get(i);
      if (!scope.open)
      {
        throw new IllegalStateException("[CDO-DIAG][INVARIANT] closed scope remains on active scope stack");
      }

      if (scope.depth != i + 1)
      {
        throw new IllegalStateException("[CDO-DIAG][INVARIANT] scope depth/order mismatch");
      }

      if (scope.outerScope != (i == 0 ? null : scopes.get(i - 1)))
      {
        throw new IllegalStateException("[CDO-DIAG][INVARIANT] scope parent/stack mismatch");
      }

      if (scope.boundary == null || !isAtOrAfter(currentBoundary, scope.boundary))
      {
        throw new IllegalStateException("[CDO-DIAG][INVARIANT] active scope boundary is not in current history");
      }

      if (previousBoundary != null && !isAfter(scope.boundary, previousBoundary))
      {
        throw new IllegalStateException("[CDO-DIAG][INVARIANT] scope boundaries are not strictly nested");
      }

      previousBoundary = scope.boundary;
    }
  }

  @Override
  public Map<CDOID, CDOObject> aggregateNewObjects(TransactionBoundary boundary, boolean includeEnd)
  {
    List<TransactionBoundary> boundaries = historyBoundaries(boundary, includeEnd);
    return aggregateNewObjects(boundary, includeEnd, boundaries);
  }

  private Map<CDOID, CDOObject> aggregateNewObjects(TransactionBoundary boundary, boolean includeEnd, List<TransactionBoundary> boundaries)
  {
    Map<CDOID, CDOObject> result = CDOIDUtil.createMap();

    for (TransactionBoundary historyBoundary : boundaries)
    {
      TransactionSegment segment = historyBoundary.getSegment();
      result.putAll(segment.getNewObjects());
      result.keySet().removeAll(segment.getDetachedObjects().keySet());

      for (Map.Entry<CDOID, CDOObject> entry : segment.getReattachedObjects().entrySet())
      {
        if (wasNewBeforeDetach(entry.getValue(), historyBoundary))
        {
          result.put(entry.getKey(), entry.getValue());
        }
      }
    }

    return result;
  }

  @Override
  public Map<CDOID, CDOObject> aggregateDirtyObjects(TransactionBoundary boundary, boolean includeEnd)
  {
    Map<CDOID, CDOObject> result = CDOIDUtil.createMap();
    List<TransactionBoundary> boundaries = historyBoundaries(boundary, includeEnd);

    for (TransactionBoundary historyBoundary : boundaries)
    {
      result.putAll(historyBoundary.getSegment().getDirtyObjects());
    }

    return result;
  }

  @Override
  public Map<CDOID, CDORevision> aggregateBaseNewObjects(TransactionBoundary boundary, boolean includeEnd)
  {
    Map<CDOID, CDORevision> result = CDOIDUtil.createMap();

    for (TransactionBoundary historyBoundary : historyBoundaries(boundary, includeEnd))
    {
      result.putAll(historyBoundary.getSegment().getBaseNewObjects());
    }

    return result;
  }

  @Override
  public Map<CDOID, CDOObject> aggregateDetachedObjects(TransactionBoundary boundary, boolean includeEnd)
  {
    Map<CDOID, CDOObject> result = CDOIDUtil.createMap();
    List<TransactionBoundary> boundaries = historyBoundaries(boundary, includeEnd);
    Map<CDOID, CDOObject> newObjects = aggregateNewObjects(boundary, includeEnd, boundaries);

    for (TransactionBoundary historyBoundary : boundaries)
    {
      TransactionSegment segment = historyBoundary.getSegment();

      for (Map.Entry<CDOID, CDOObject> entry : segment.getDetachedObjects().entrySet())
      {
        if (!newObjects.containsKey(entry.getKey()) && !wasNewBeforeDetach(entry.getValue(), historyBoundary))
        {
          result.put(entry.getKey(), entry.getValue());
        }
      }

      result.keySet().removeAll(segment.getReattachedObjects().keySet());
    }

    return result;
  }

  @Override
  public Map<CDOID, CDORevisionDelta> aggregateRevisionDeltas(TransactionBoundary boundary, boolean includeEnd)
  {
    Map<CDOID, CDORevisionDelta> result = CDOIDUtil.createMap();
    List<TransactionBoundary> boundaries = historyBoundaries(boundary, includeEnd);
    Map<CDOID, CDOObject> newObjects = aggregateNewObjects(boundary, includeEnd, boundaries);

    for (TransactionBoundary historyBoundary : boundaries)
    {
      TransactionSegment segment = historyBoundary.getSegment();
      for (CDORevisionDelta delta : segment.getRevisionDeltas().values())
      {
        if (newObjects.containsKey(delta.getID()))
        {
          continue;
        }

        CDORevisionDeltaImpl old = (CDORevisionDeltaImpl)result.get(delta.getID());
        if (old == null)
        {
          result.put(delta.getID(), delta.copy());
        }
        else
        {
          for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
          {
            old.addFeatureDelta(featureDelta.copy(), null);
          }
        }
      }

      for (CDOID detachedID : segment.getDetachedObjects().keySet())
      {
        if (!segment.getReattachedObjects().containsKey(detachedID))
        {
          result.remove(detachedID);
        }
      }
    }

    return result;
  }

  @Override
  public Map<CDOID, CDOObject> aggregateCurrentNewObjects()
  {
    return aggregateNewObjects(currentBoundary, true);
  }

  @Override
  public Map<CDOID, CDOObject> aggregateCurrentDirtyObjects()
  {
    return aggregateDirtyObjects(currentBoundary, true);
  }

  @Override
  public Map<CDOID, CDORevision> aggregateCurrentBaseNewObjects()
  {
    return aggregateBaseNewObjects(currentBoundary, true);
  }

  @Override
  public Map<CDOID, CDORevisionDelta> aggregateCurrentRevisionDeltas()
  {
    return aggregateRevisionDeltas(currentBoundary, true);
  }

  @Override
  public Map<CDOID, CDOObject> aggregateCurrentDetachedObjects()
  {
    return aggregateDetachedObjects(currentBoundary, true);
  }

  /**
   * Emits the compact active history dump and validates the active chain when
   * {@code -Dcdo.diagnostic=true} is enabled. This is an internal diagnostic
   * hook and has no effect when diagnostics are disabled.
   */
  @Override
  public void dumpHistoryDiagnostics()
  {
    TransactionHistory.Diagnostics.dump(this);
    TransactionHistory.Diagnostics.checkInvariants(this);
  }

  /**
   * Removes the revision delta and dirty marker for an object from every history segment.
   *
   * @param id the object identity to clear.
   */
  @Override
  public void clearRevisionDeltaAndDirty(CDOID id)
  {
    for (TransactionBoundary boundary : historyBoundaries(currentBoundary, true))
    {
      TransactionSegment segment = boundary.getSegment();
      segment.getRevisionDeltas().remove(id);
      segment.getDirtyObjects().remove(id);
    }
  }

  /**
   * Replaces the revision delta and dirty marker for an object in every history segment.
   *
   * @param id the object identity.
   * @param delta the replacement revision delta.
   * @param object the dirty object instance.
   */
  @Override
  public void setRevisionDeltaAndDirty(CDOID id, CDORevisionDelta delta, CDOObject object)
  {
    for (TransactionBoundary boundary : historyBoundaries(currentBoundary, true))
    {
      TransactionSegment segment = boundary.getSegment();
      segment.getRevisionDeltas().put(id, delta);
      segment.getDirtyObjects().put(id, object);
    }
  }

  /**
   * Returns the mutable maps of the actual current history segment.
   *
   * @return the current history segment maps.
   */
  @Override
  public TransactionSegment getCurrentSegment()
  {
    return currentSegment();
  }

  /**
   * Returns whether the transaction was dirty at the current history boundary.
   *
   * @return {@code true} if the current boundary captured a dirty transaction.
   */
  public boolean wasCurrentBoundaryDirty()
  {
    return currentBoundary.wasDirty();
  }

  /**
   * Returns the mutable segment at the current end of the linear transaction
   * history. All callers execute while holding {@link #sync} when they mutate
   * the returned maps.
   */
  private TransactionSegment currentSegment()
  {
    return currentBoundary.getSegment();
  }

  private void setCurrentBoundary(TransactionBoundary boundary)
  {
    currentBoundary = boundary;
    TransactionHistory.Diagnostics.checkInvariants(this);
  }

  /**
   * Closes the current mutable segment and opens the next internal history segment. Creating this boundary never
   * creates a public savepoint or a repository epoch boundary. Scope begin uses this same mechanism for an invisible
   * rollback marker.
   */
  private TransactionBoundary createBoundary(TransactionBoundary previous)
  {
    TransactionBoundary boundary = new TransactionBoundary(this, previous);
    if (previous != null)
    {
      previous.setNext(boundary);
    }

    return boundary;
  }

  private TransactionBoundary createBoundary()
  {
    TransactionBoundary boundary = createBoundary(currentBoundary);
    setCurrentBoundary(boundary);
    return boundary;
  }

  private void truncateHistoryAfter(TransactionBoundary boundary)
  {
    boundary.setNext(null);

    while (lastSavepoint != firstSavepoint && isAfter(getBoundary(lastSavepoint), boundary))
    {
      lastSavepoint = lastSavepoint.getPreviousSavepoint();
    }

    lastSavepoint.setNextSavepoint(null);
  }

  private void closeScopesAfterBoundary(TransactionBoundary boundary)
  {
    for (int i = scopes.size() - 1; i >= 0; --i)
    {
      CDOTransactionScopeImpl scope = scopes.get(i);
      if (scope.open && isAfter(scope.boundary, boundary))
      {
        scopes.remove(i);
        scope.open = false;

        scopeEvents.add(new ScopeClosedEvent(scope, CDOTransactionScopeClosedEvent.Cause.ROLLED_BACK));
      }
    }
  }

  private List<TransactionBoundary> historyBoundaries(TransactionBoundary end, boolean includeEnd)
  {
    List<TransactionBoundary> result = new ArrayList<>();

    for (TransactionBoundary boundary = includeEnd ? end : end == null ? null : end.getPrevious(); boundary != null; boundary = boundary.getPrevious())
    {
      result.add(boundary);
    }

    Collections.reverse(result);
    return result;
  }

  private boolean wasNewBeforeDetach(CDOObject object, TransactionBoundary boundary)
  {
    InternalCDOObject internalObject = (InternalCDOObject)object;

    for (TransactionBoundary itrBoundary = boundary; itrBoundary != null; itrBoundary = itrBoundary.getPrevious())
    {
      LifecycleBeforeImage beforeImage = getLifecycleBeforeImage(itrBoundary, internalObject);
      if (beforeImage != null)
      {
        return beforeImage.state == CDOState.NEW;
      }
    }

    return false;
  }

  private CDOChangeSetData createCurrentChangeSetData()
  {
    Map<CDOID, CDOObject> newObjects = aggregateCurrentNewObjects();
    Map<CDOID, CDORevisionDelta> revisionDeltas = aggregateCurrentRevisionDeltas();
    Map<CDOID, CDOObject> detachedObjects = aggregateCurrentDetachedObjects();

    List<CDOIDAndVersion> newList = new ArrayList<>(newObjects.size());
    for (CDOObject object : newObjects.values())
    {
      newList.add(object.cdoRevision());
    }

    List<CDORevisionKey> changedList = new ArrayList<>(revisionDeltas.size());
    changedList.addAll(revisionDeltas.values());

    List<CDOIDAndVersion> detachedList = new ArrayList<>(detachedObjects.size());
    for (CDOID id : detachedObjects.keySet())
    {
      detachedList.add(CDOIDUtil.createIDAndVersion(id, CDOBranchVersion.UNSPECIFIED_VERSION));
    }

    return new CDOChangeSetDataImpl(newList, changedList, detachedList);
  }

  private static Set<EStructuralFeature> getFeatures(CDORevisionDelta delta)
  {
    Set<EStructuralFeature> result = new HashSet<>();

    for (CDOFeatureDelta featureDelta : delta.getFeatureDeltas())
    {
      if (featureDelta.getFeature() != null)
      {
        result.add(featureDelta.getFeature());
      }
    }

    return result;
  }

  private static Set<EStructuralFeature> getAllPersistentFeatures(InternalCDORevision revision)
  {
    Set<EStructuralFeature> result = new HashSet<>();

    for (EStructuralFeature feature : revision.getClassInfo().getAllPersistentFeatures())
    {
      result.add(feature);
    }

    return result;
  }

  private static TransactionBoundary getBoundary(InternalCDOSavepoint savepoint)
  {
    return ((CDOSavepointImpl)savepoint).getBoundary();
  }

  private static List<EPackage> analyzeNewPackages(Collection<EPackage> usedTopLevelPackages, CDOPackageRegistry packageRegistry)
  {
    // Determine which of the corresponding EPackages are new
    List<EPackage> newPackages = new ArrayList<>();

    IPackageClosure closure = new CompletePackageClosure();
    usedTopLevelPackages = closure.calculate(usedTopLevelPackages);

    for (EPackage usedPackage : usedTopLevelPackages)
    {
      CDOPackageUnit packageUnit = packageRegistry.getPackageUnit(usedPackage);
      if (packageUnit == null)
      {
        throw new CDOException(MessageFormat.format(Messages.getString("CDOTransactionImpl.11"), usedPackage)); //$NON-NLS-1$
      }

      if (packageUnit.getState() == CDOPackageUnit.State.NEW)
      {
        newPackages.add(usedPackage);
      }
    }

    return newPackages;
  }

  private static InternalCDORevision copyLifecycleBeforeImageRevision(InternalCDORevision revision)
  {
    return revision == null || !revision.isReadable() ? revision : revision.copy();
  }

  private static boolean isAtOrAfter(TransactionBoundary boundary, TransactionBoundary reference)
  {
    return boundary == reference || isAfter(boundary, reference);
  }

  private static boolean isAfter(TransactionBoundary boundary, TransactionBoundary reference)
  {
    for (TransactionBoundary candidate = boundary; candidate != null; candidate = candidate.getPrevious())
    {
      if (candidate == reference)
      {
        return boundary != reference;
      }
    }

    return false;
  }

  private static CDORevision getDetachedRevision(InternalCDOTransaction transaction, CDOID id)
  {
    SyntheticCDORevision[] synthetics = new SyntheticCDORevision[1];
    InternalCDORevisionManager revisionManager = transaction.getSession().getRevisionManager();

    InternalCDORevision result = revisionManager.getRevision(id, transaction, NO_CHUNKS_LOADING_CONFIG, synthetics);
    if (result != null)
    {
      throw new IllegalStateException("An object with the same id already exists on this branch");
    }

    return synthetics[0];
  }

  @SafeVarargs
  private static <T> Set<T> toSet(T... objects)
  {
    Set<T> result = null;
    if (objects.length != 0)
    {
      result = new HashSet<>();
      for (T object : objects)
      {
        result.add(object);
      }
    }

    return result;
  }

  public static boolean isResourceMatch(String nodeName, String name, boolean exactMatch)
  {
    boolean useEquals = exactMatch || nodeName == null || name == null;
    return useEquals ? ObjectUtil.equals(nodeName, name) : nodeName.startsWith(name);
  }

  /**
   * Remaps a newly materialized object to an existing persistent identity for CDO resurrection. The object must be in
   * {@link CDOState#NEW}; its temporary identity is replaced with {@code id} and it intentionally remains in the
   * transaction's NEW-object lifecycle. When the target branch has a detached synthetic revision, commit uses that
   * revision's version as predecessor and creates the next revision for the persistent identity. This is resurrection,
   * not conversion into an ordinary CHANGED/revision-delta object.
   *
   * @param object the new transaction object to remap
   * @param id the persistent identity being resurrected
   */
  public static void resurrectObject(CDOObject object, CDOID id)
  {
    if (object.cdoState() != CDOState.NEW)
    {
      throw new IllegalStateException("Object is not new: " + object);
    }

    CDOID oldID = object.cdoID();
    if (oldID == id)
    {
      return;
    }

    InternalCDORevision revision = (InternalCDORevision)object.cdoRevision(false);
    revision.setID(id);

    InternalCDOTransaction transaction = (InternalCDOTransaction)object.cdoView();
    transaction.remapObject(oldID);

    Map<CDOID, CDOObject> newObjects = ((TransactionHistory)transaction).getCurrentSegment().getNewObjects();
    newObjects.remove(oldID);
    newObjects.put(id, object);

    CDORevision detachedRevision = getDetachedRevision(transaction, id);
    if (detachedRevision != null)
    {
      revision.setVersion(detachedRevision.getVersion());
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class ExportChanges
  {
    private final Map<CDOID, CDOObject> newObjects = CDOIDUtil.createMap();

    private final Map<CDOID, CDORevisionDelta> revisionDeltas = CDOIDUtil.createMap();

    private boolean isEmpty()
    {
      return newObjects.isEmpty() && revisionDeltas.isEmpty();
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class CleanRevisionsMap extends HashMap<InternalCDOObject, InternalCDORevision>
  {
    private static final long serialVersionUID = 1L;

    public CleanRevisionsMap()
    {
    }

    @Override
    public InternalCDORevision get(Object key)
    {
      if (key instanceof EObject)
      {
        CDOObject cdoObject = CDOUtil.getCDOObject((EObject)key);
        return super.get(cdoObject);
      }

      return null;
    }

    @Override
    public InternalCDORevision remove(Object key)
    {
      if (key instanceof EObject)
      {
        CDOObject cdoObject = CDOUtil.getCDOObject((EObject)key);
        return super.remove(cdoObject);
      }

      return null;
    }

    @Override
    public boolean containsKey(Object key)
    {
      if (key instanceof EObject)
      {
        CDOObject cdoObject = CDOUtil.getCDOObject((EObject)key);
        return super.containsKey(cdoObject);
      }

      return false;
    }

    @Override
    public Set<InternalCDOObject> keySet()
    {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * Generates {@link CDOIDTemp temporary} ID values.
   *
   * @author Eike Stepper
   */
  private static final class TempIDGenerator implements CDOIDGenerator
  {
    private AtomicInteger lastTemporaryID = new AtomicInteger();

    public TempIDGenerator()
    {
    }

    @Override
    public CDOID generateCDOID(EObject object)
    {
      return CDOIDUtil.createTempObject(lastTemporaryID.incrementAndGet());
    }

    @Override
    public void reset()
    {
      lastTemporaryID.set(0);
    }
  }

  /**
   * @author Simon McDuff
   */
  private final class CDOCommitContextImpl implements InternalCDOCommitContext
  {
    private InternalCDOTransaction transaction;

    /**
     * Tracks whether this commit is *actually* partial or not. (Having tx.committables != null does not in itself mean
     * that the commit will be partial, because the committables could cover all dirty/new/detached objects. But this
     * boolean gets set to reflect whether the commit will really commit less than all dirty/new/detached objects.)
     */
    private boolean isPartialCommit;

    private CDOCommitData commitData;

    private Map<CDOID, CDOObject> newObjects;

    private Map<CDOID, CDOObject> detachedObjects;

    private Map<CDOID, CDORevisionDelta> revisionDeltas;

    private Map<CDOID, CDOObject> dirtyObjects;

    private Map<ByteArrayWrapper, CDOLob<?>> lobs = new HashMap<>();

    private List<CDOLockState> locksOnNewObjects = new ArrayList<>();

    private List<CDOID> idsToUnlock = new ArrayList<>();

    public CDOCommitContextImpl(InternalCDOTransaction transaction)
    {
      this.transaction = transaction;
      calculateCommitData();
    }

    private void calculateCommitData()
    {
      CDOBranch branch = getBranch();
      OptionsImpl options = (OptionsImpl)transaction.options();

      List<CDOPackageUnit> newPackageUnits = analyzeNewPackages();

      newObjects = filterCommittables(transaction.getNewObjects());
      revisionDeltas = filterCommittables(transaction.getRevisionDeltas());
      detachedObjects = filterCommittables(transaction.getDetachedObjects());
      dirtyObjects = filterCommittables(transaction.getDirtyObjects());

      List<CDOIDAndVersion> revisions = new ArrayList<>(newObjects.size());
      List<CDORevisionKey> deltas = new ArrayList<>(revisionDeltas.size());
      List<CDOIDAndVersion> detached = new ArrayList<>(detachedObjects.size());

      for (CDOObject newObject : newObjects.values())
      {
        revisions.add(newObject.cdoRevision());

        CDOLockState lockState = lockStatesOfNewObjects.get(newObject);
        if (lockState != null)
        {
          if (!options.isEffectiveAutoReleaseLock(newObject))
          {
            locksOnNewObjects.add(lockState);
          }
        }
      }

      for (CDORevisionDelta delta : revisionDeltas.values())
      {
        deltas.add(delta);
      }

      for (Map.Entry<CDOID, CDOObject> entry : detachedObjects.entrySet())
      {
        CDOObject object = entry.getValue();
        InternalCDORevision cleanRevision = cleanRevisions.get(object);
        if (cleanRevision == null)
        {
          // Can happen after merged detachments
          CDORevision revision = object.cdoRevision();
          if (revision != null)
          {
            detached.add(CDOIDUtil.createIDAndVersion(revision));
          }
        }
        else if (cleanRevision.getBranch() == branch)
        {
          detached.add(CDOIDUtil.createIDAndVersion(cleanRevision));
        }
        else
        {
          detached.add(cleanRevision);
        }
      }

      CDOLockOwner lockOwner = getLockOwner();
      CDOLockStateCache lockStateCache = getSession().getLockStateCache();

      lockStateCache.forEachLockState(branch, lockOwner, lockState -> {
        CDOID id = lockState.getID();

        InternalCDOObject lockedObject = getObject(id, false);
        if (lockedObject == null)
        {
          return;
        }

        if (FSMUtil.isTransient(lockedObject))
        {
          return;
        }

        if (!options.isEffectiveAutoReleaseLock(lockedObject))
        {
          return;
        }

        idsToUnlock.add(id);
      });

      commitData = CDOCommitInfoUtil.createCommitData(newPackageUnits, revisions, deltas, detached);
    }

    private <T> Map<CDOID, T> filterCommittables(Map<CDOID, T> map)
    {
      if (committables == null)
      {
        // No partial commit filter -- nothing to do
        return map;
      }

      Map<CDOID, T> newMap = CDOIDUtil.createMap();
      for (Map.Entry<CDOID, T> entry : map.entrySet())
      {
        CDOID id = entry.getKey();
        CDOObject o = getObject(id);
        if (committables.contains(o))
        {
          newMap.put(id, entry.getValue());
        }
        else
        {
          isPartialCommit = true;
        }
      }

      return newMap;
    }

    @Override
    public String getUserID()
    {
      return transaction.getSession().getUserID();
    }

    @Override
    public int getViewID()
    {
      return transaction.getViewID();
    }

    @Override
    public CDOBranch getBranch()
    {
      return transaction.getBranch();
    }

    @Override
    public InternalCDOTransaction getTransaction()
    {
      return transaction;
    }

    @Override
    public boolean isPartialCommit()
    {
      return isPartialCommit;
    }

    @Override
    public String getCommitComment()
    {
      return transaction.getCommitComment();
    }

    @Override
    public Map<String, String> getCommitProperties()
    {
      return transaction.getCommitProperties();
    }

    @Override
    public CDOBranchPoint getCommitMergeSource()
    {
      return transaction.getCommitMergeSource();
    }

    @Override
    public CDOCommitData getCommitData()
    {
      return commitData;
    }

    @Override
    public Map<CDOID, CDOObject> getDirtyObjects()
    {
      return dirtyObjects;
    }

    @Override
    public Map<CDOID, CDOObject> getNewObjects()
    {
      return newObjects;
    }

    @Override
    public List<CDOPackageUnit> getNewPackageUnits()
    {
      return commitData.getNewPackageUnits();
    }

    @Override
    public Map<CDOID, CDOObject> getDetachedObjects()
    {
      return detachedObjects;
    }

    @Override
    public Map<CDOID, CDORevisionDelta> getRevisionDeltas()
    {
      return revisionDeltas;
    }

    @Override
    public Collection<CDOLob<?>> getLobs()
    {
      List<CDOLob<?>> sortedLobs = new ArrayList<>(lobs.values());
      sortedLobs.sort((first, second) -> Arrays.compareUnsigned(first.getID(), second.getID()));
      return sortedLobs;
    }

    @Override
    @Deprecated
    public boolean isAutoReleaseLocks()
    {
      return transaction.options().isAutoReleaseLocksEnabled();
    }

    @Override
    public Collection<CDOLockState> getLocksOnNewObjects()
    {
      return locksOnNewObjects;
    }

    @Override
    public List<CDOID> getIDsToUnlock()
    {
      return idsToUnlock;
    }

    @Override
    public void preCommit()
    {
      if (isDirty())
      {
        if (TRACER.isEnabled())
        {
          TRACER.trace("commit()"); //$NON-NLS-1$
        }

        CDOTransactionHandler2[] handlers = getTransactionHandlers2();
        if (handlers.length != 0)
        {
          final boolean[] modifiedAgain = { false };
          CDOTransactionHandler1 modifiedAgainHandler = new CDODefaultTransactionHandler1()
          {
            @Override
            public void modifyingObject(CDOTransaction transaction, CDOObject object, CDOFeatureDelta featureChange)
            {
              modifiedAgain[0] = true;
            }
          };

          addTransactionHandler(modifiedAgainHandler);

          try
          {
            for (int i = 0; i < handlers.length; i++)
            {
              modifiedAgain[0] = false;
              CDOTransactionHandler2 handler = handlers[i];
              handler.committingTransaction(getTransaction(), this);
              if (modifiedAgain[0])
              {
                calculateCommitData();
              }
            }
          }
          finally
          {
            removeTransactionHandler(modifiedAgainHandler);
          }
        }

        try
        {
          // TODO (CD) It might be wise to always do the checks, instead of only for partial commits
          if (isPartialCommit)
          {
            new CommitIntegrityCheck(this, CommitIntegrityCheck.Style.EXCEPTION_FAST).check();
          }

          preCommit(getNewObjects(), lobs);
          preCommit(getDirtyObjects(), lobs);

          if (!lobs.isEmpty())
          {
            CDOSessionProtocol sessionProtocol = getSession().getSessionProtocol();
            List<byte[]> alreadyKnown = sessionProtocol.queryLobs(ByteArrayWrapper.toByteArray(lobs.keySet()));

            for (byte[] id : alreadyKnown)
            {
              lobs.remove(new ByteArrayWrapper(id));
            }
          }
        }
        catch (RuntimeException ex)
        {
          throw ex;
        }
        catch (Exception ex)
        {
          throw new TransactionException(ex);
        }
      }
    }

    @Override
    public void postCommit(CommitTransactionResult result)
    {
      try
      {
        InternalCDOSession session = getSession();
        long timeStamp = result.getTimeStamp();
        long previousTimeStamp = result.getPreviousTimeStamp();
        long resultLockModCount = result.getLockModCount();
        boolean clearResourcePathCache = result.isClearResourcePathCache();

        if (result.getRollbackMessage() != null)
        {
          InternalCDOCommitInfoManager commitInfoManager = session.getCommitInfoManager();
          CDOCommitInfo commitInfo = new FailureCommitInfo(commitInfoManager, timeStamp, previousTimeStamp);

          InvalidationData invalidationData = new InvalidationData();
          invalidationData.setCommitInfo(commitInfo);
          invalidationData.setSender(transaction);
          invalidationData.setClearResourcePathCache(clearResourcePathCache);
          invalidationData.setSecurityImpact(CDOProtocol.CommitNotificationInfo.IMPACT_NONE);
          invalidationData.setNewPermissions(null);
          invalidationData.setLockChangeInfo(null);
          invalidationData.setLockModCount(resultLockModCount);
          recordPendingLockChangeCount(resultLockModCount);

          session.invalidate(invalidationData);
          return;
        }

        CDOBranch oldBranch = getBranch();
        CDOBranch newBranch = result.getBranch();

        boolean branchChanged = newBranch != oldBranch;
        if (branchChanged)
        {
          basicSetBranchPoint(newBranch.getHead());
        }

        for (CDOPackageUnit newPackageUnit : getNewPackageUnits())
        {
          ((InternalCDOPackageUnit)newPackageUnit).setState(CDOPackageUnit.State.LOADED);
        }

        Set<CDOID> detachedObjectIDs = getDetachedObjects().keySet();
        long lockModCount = resultLockModCount;

        recordPendingLockChangeCount(lockModCount);

        boolean sequenceCommitLockEvent = lockModCount > 0L;
        LockChangeData lockChangeData = processLocks(result, oldBranch, newBranch, detachedObjectIDs);
        CDOLockChangeInfo unlockChangeInfo = lockChangeData.lockChangeInfo;

        Runnable lockCacheUpdate = () -> {
          lockChangeData.cacheUpdate.run();

          if (sequenceCommitLockEvent && unlockChangeInfo != null && isActive())
          {
            fireLocksChangedEvent(CDOTransactionImpl.this, unlockChangeInfo);
          }
        };

        CDOCommitInfo commitInfo = null;

        CommitData newCommitData = result.getNewCommitData();
        if (newCommitData == null)
        {
          Map<CDOID, CDOObject> newObjects = getNewObjects();
          postCommit(newObjects, result);

          Map<CDOID, CDOObject> dirtyObjects = getDirtyObjects();
          postCommit(dirtyObjects, result);

          for (CDORevisionDelta delta : getRevisionDeltas().values())
          {
            ((InternalCDORevisionDelta)delta).adjustReferences(result.getReferenceAdjuster());
          }

          for (CDOID id : detachedObjectIDs)
          {
            removeObject(id);
          }

          commitInfo = makeCommitInfo(timeStamp, previousTimeStamp);
          if (!commitInfo.isEmpty())
          {
            InvalidationData sessionInvalidationData = new InvalidationData();
            sessionInvalidationData.setCommitInfo(commitInfo);
            sessionInvalidationData.setSender(transaction);
            sessionInvalidationData.setClearResourcePathCache(clearResourcePathCache);
            sessionInvalidationData.setSecurityImpact(result.getSecurityImpact());
            sessionInvalidationData.setNewPermissions(result.getNewPermissions());
            sessionInvalidationData.setLockChangeInfo(unlockChangeInfo);
            sessionInvalidationData.setLockModCount(lockModCount);

            if (lockModCount > 0L)
            {
              session.invalidate(sessionInvalidationData, lockCacheUpdate);
            }
            else
            {
              lockChangeData.cacheUpdate.run();
              session.invalidate(sessionInvalidationData);
            }
          }
          else
          {
            if (lockModCount > 0L)
            {
              enqueueLockChange(lockModCount, //
                  () -> {
                    lockCacheUpdate.run();
                    notifyLockChanges(unlockChangeInfo);
                  }, //
                  () -> {
                    // The authoritative snapshot supersedes this historical commit notification. The no-op still marks
                    // the sequenced operation as successfully covered so the caller can continue after recovery.
                  });
            }
            else
            {
              lockChangeData.cacheUpdate.run();
              notifyLockChanges(unlockChangeInfo);
            }
          }

          // Bug 290032 - Sticky views
          if (session.isSticky())
          {
            CDOBranchPoint commitBranchPoint = CDOBranchUtil.copyBranchPoint(result);

            // Note: keySet() does not work because ID mappings are not applied there!
            for (CDOObject object : newObjects.values())
            {
              session.setCommittedSinceLastRefresh(object.cdoID(), commitBranchPoint);
            }

            for (CDOID id : dirtyObjects.keySet())
            {
              session.setCommittedSinceLastRefresh(id, commitBranchPoint);
            }

            for (CDOID id : detachedObjectIDs)
            {
              session.setCommittedSinceLastRefresh(id, commitBranchPoint);
            }
          }
        }
        else
        {
          Map<CDOID, CDOID> idMappings = result.getIDMappings();
          // if (idMappings.isEmpty() || session.getRepositoryInfo().getIDGenerationLocation() ==
          // IDGenerationLocation.CLIENT)
          // {
          // idMappings = null;
          // }

          applyNewCommitData(newCommitData, idMappings, timeStamp);

          if (lockModCount > 0L)
          {
            enqueueLockChange(lockModCount, lockCacheUpdate, () -> {
              // The authoritative snapshot supersedes this historical commit notification.
            });
          }
          else
          {
            lockChangeData.cacheUpdate.run();
          }
        }

        CDOTransactionHandler2[] handlers = getTransactionHandlers2();
        for (int i = 0; i < handlers.length; i++)
        {
          CDOTransactionHandler2 handler = handlers[i];
          if (handler instanceof CDOTransactionHandler3)
          {
            CDOTransactionHandler3 handler3 = (CDOTransactionHandler3)handler;
            handler3.committedTransaction(transaction, this, commitInfo);
          }
          else
          {
            handler.committedTransaction(transaction, this);
          }
        }

        getChangeSubscriptionManager().committedTransaction(transaction, this);
        getAdapterManager().committedTransaction(transaction, this);

        if (newCommitData == null)
        {
          cleanUp(this);
        }

        IListener[] listeners = getListeners();
        if (listeners.length != 0)
        {
          if (branchChanged)
          {
            fireViewTargetChangedEvent(oldBranch.getHead(), listeners);
          }

          Map<CDOID, CDOID> idMappings = result.getIDMappings();
          fireEvent(new FinishedEvent(idMappings), listeners);
        }

        if (!sequenceCommitLockEvent && unlockChangeInfo != null && isActive())
        {
          // session.handleLockNotification(unlockChangeInfo, transaction, true);
          fireLocksChangedEvent(CDOTransactionImpl.this, unlockChangeInfo);
        }
      }
      catch (RuntimeException ex)
      {
        throw ex;
      }
      catch (Exception ex)
      {
        throw new TransactionException(ex);
      }
    }

    private CDOCommitInfo makeCommitInfo(long timeStamp, long previousTimeStamp)
    {
      InternalCDOSession session = getSession();
      CDOBranch branch = getBranch();
      String userID = session.getUserID();
      String comment = getCommitComment();
      CDOBranchPoint mergeSource = getCommitMergeSource();

      InternalCDOCommitInfoManager commitInfoManager = session.getCommitInfoManager();
      return commitInfoManager.createCommitInfo(branch, timeStamp, previousTimeStamp, userID, comment, mergeSource, commitData);
    }

    private LockChangeData processLocks(CommitTransactionResult result, CDOBranch oldBranch, CDOBranch newBranch, Set<CDOID> detachedObjectIDs)
    {
      CDOLockStateCache lockStateCache = getSession().getLockStateCache();
      CDOLockOwner lockOwner = getLockOwner();
      List<CDOID> detachedIDs = new ArrayList<>(detachedObjectIDs);

      List<CDOLockDelta> lockDeltasOldBranch = new ArrayList<>();
      List<CDOLockState> lockStatesOldBranch = new ArrayList<>();

      List<CDOLockDelta> lockDeltasNewBranch = new ArrayList<>();
      List<CDOLockState> lockStatesNewBranch = new ArrayList<>();

      // 1. Process new objects.
      Map<CDOID, CDOID> idMappings = result.getIDMappings();
      boolean branchChanged = newBranch != oldBranch;

      for (Map.Entry<CDOObject, InternalCDOLockState> entry : lockStatesOfNewObjects.entrySet())
      {
        CDOObject object = entry.getKey();
        if (FSMUtil.isTransient(object))
        {
          continue;
        }

        InternalCDOLockState lockState = entry.getValue();
        CDOID id = lockState.getID();

        CDOID newID = idMappings.get(id);
        if (newID == null)
        {
          newID = id;
        }

        if (newID != id || branchChanged)
        {
          lockState.remapID(newID);
        }

        Object lockTarget = lockState.getLockedObject();
        boolean deltaAdded = false;

        // Auto-release locks.
        if (options().isEffectiveAutoReleaseLock(object))
        {
          for (CDOLockDelta lockDelta : lockState.clearOwner(lockOwner))
          {
            lockDeltasNewBranch.add(lockDelta);
            deltaAdded = true;
          }
        }
        else
        {
          // Transfer lock state of the new object into the session-scoped lock state cache.
          for (LockType lockType : ALL_LOCK_TYPES)
          {
            if (lockState.isLocked(lockType, lockOwner, false))
            {
              lockDeltasNewBranch.add(CDOLockUtil.createLockDelta(lockTarget, lockType, null, lockOwner));
              deltaAdded = true;
            }
          }
        }

        if (!deltaAdded)
        {
          // Add a Null delta to make sure that lockStateCache.updateLockStates() does not ignore the lock state.
          lockDeltasNewBranch.add(CDOLockUtil.createLockDelta(lockTarget));
        }

        lockStatesNewBranch.add(lockState);
      }

      // 2. Process all other locks without changing the shared cache yet.
      forEachLockState(oldBranch, (object, lockState) -> {
        // Auto-release locks.
        if (options().isEffectiveAutoReleaseLock(object))
        {
          InternalCDOLockState lockStateCopy = copyLockState(lockState);

          for (CDOLockDelta lockDelta : lockStateCopy.clearOwner(lockOwner))
          {
            lockDeltasOldBranch.add(lockDelta);
          }

          lockStatesOldBranch.add(lockStateCopy);
        }
      });

      lockStatesOfNewObjects.clear();

      List<CDOLockDelta> cacheLockDeltasNewBranch = new ArrayList<>(lockDeltasNewBranch);
      List<CDOLockState> cacheLockStatesNewBranch = new ArrayList<>(lockStatesNewBranch);

      // Remove the Null deltas before makeLockChangeInfo() is called.
      for (Iterator<CDOLockDelta> it = lockDeltasNewBranch.iterator(); it.hasNext();)
      {
        CDOLockDelta delta = it.next();
        if (delta.getType() == null)
        {
          it.remove();
        }
      }

      if (!lockDeltasOldBranch.isEmpty())
      {
        // Make sure that the changes on the old branch end up in the lockChangeInfo below.
        lockDeltasNewBranch.addAll(lockDeltasOldBranch);
        lockStatesNewBranch.addAll(lockStatesOldBranch);
      }

      Runnable cacheUpdate = () -> {
        lockStateCache.removeLockStates(oldBranch, detachedIDs, null);

        if (!cacheLockDeltasNewBranch.isEmpty())
        {
          lockStateCache.updateLockStates(newBranch, cacheLockDeltasNewBranch, cacheLockStatesNewBranch, null);
        }

        if (!lockDeltasOldBranch.isEmpty())
        {
          lockStateCache.updateLockStates(oldBranch, lockDeltasOldBranch, lockStatesOldBranch, null);
        }
      };

      CDOLockChangeInfo lockChangeInfo = lockDeltasNewBranch.isEmpty() //
          ? null //
          : makeLockChangeInfo(result.getTimeStamp(), lockDeltasNewBranch, lockStatesNewBranch);

      return new LockChangeData(lockChangeInfo, cacheUpdate);
    }

    private InternalCDOLockState copyLockState(CDOLockState lockState)
    {
      InternalCDOLockState copy = (InternalCDOLockState)CDOLockUtil.createLockState(lockState.getLockedObject());

      for (CDOLockOwner owner : lockState.getReadLockOwners())
      {
        copy.addOwner(owner, LockType.READ);
      }

      CDOLockOwner writeLockOwner = lockState.getWriteLockOwner();
      if (writeLockOwner != null)
      {
        copy.addOwner(writeLockOwner, LockType.WRITE);
      }

      CDOLockOwner writeOptionOwner = lockState.getWriteOptionOwner();
      if (writeOptionOwner != null)
      {
        copy.addOwner(writeOptionOwner, LockType.OPTION);
      }

      return copy;
    }

    private void collectLobs(InternalCDORevision revision, Map<ByteArrayWrapper, CDOLob<?>> lobs)
    {
      for (EAttribute lobAttribute : revision.getClassInfo().getAllPersistentLobAttributes())
      {
        if (lobAttribute.isMany())
        {
          @SuppressWarnings("unchecked")
          List<CDOLob<?>> list = (List<CDOLob<?>>)revision.getValue(lobAttribute);
          if (list != null)
          {
            for (CDOLob<?> lob : list)
            {
              collectLob(lob, lobs);
            }
          }
        }
        else
        {
          CDOLob<?> lob = (CDOLob<?>)revision.getValue(lobAttribute);
          collectLob(lob, lobs);
        }
      }
    }

    private void collectLob(CDOLob<?> lob, Map<ByteArrayWrapper, CDOLob<?>> lobs)
    {
      if (lob != null)
      {
        lobs.put(new ByteArrayWrapper(lob.getID()), lob);
      }
    }

    private void preCommit(Map<CDOID, CDOObject> objects, Map<ByteArrayWrapper, CDOLob<?>> lobs)
    {
      if (!objects.isEmpty())
      {
        for (CDOObject object : objects.values())
        {
          collectLobs((InternalCDORevision)object.cdoRevision(), lobs);
          ((InternalCDOObject)object).cdoInternalPreCommit();
        }
      }
    }

    private void postCommit(Map<CDOID, CDOObject> objects, CommitTransactionResult result)
    {
      if (!objects.isEmpty())
      {
        CDOStateMachine.INSTANCE.commit(objects, result);
      }
    }

    private void applyNewCommitData(CommitData newCommitData, Map<CDOID, CDOID> idMappings, long timeStamp)
    {
      Map<CDOID, CDOObject> rememberedNewObjects = CDOIDUtil.createMap();
      rememberedNewObjects.putAll(newObjects);

      bypassRegistrationHandlers(() -> {
        // Transition objects DIRTY --> CLEAN and NEW --> TRANSIENT.
        getTransactionStrategy().rollback(transaction, firstSavepoint);

        // Transition objects PERSISTENT --> PROXY.
        waitForBaseline(timeStamp);

        Map<CDOID, InternalCDOObject> objects = getModifiableObjects();

        for (Map.Entry<CDOID, CDOObject> entry : rememberedNewObjects.entrySet())
        {
          InternalCDOObject rememberedNewObject = (InternalCDOObject)entry.getValue();
          if (rememberedNewObject instanceof CDOObjectImpl)
          {
            CDOID origID = entry.getKey();

            CDOID permID = idMappings.get(origID);
            if (permID == null)
            {
              permID = origID;
            }

            CDOObjectImpl object = (CDOObjectImpl)getObject(permID);
            object.cdoInternalCopyTo((CDOObjectImpl)rememberedNewObject);
            objects.put(permID, rememberedNewObject);
          }
        }
      });
    }

    /**
     * @author Eike Stepper
     */
    private final class LockChangeData
    {
      public final CDOLockChangeInfo lockChangeInfo;

      public final Runnable cacheUpdate;

      public LockChangeData(CDOLockChangeInfo lockChangeInfo, Runnable cacheUpdate)
      {
        this.lockChangeInfo = lockChangeInfo;
        this.cacheUpdate = cacheUpdate;
      }
    }
  }

  /**
   * Internal lifecycle object backed by an opening transaction boundary. The boundary is deliberately not exposed as
   * a user savepoint; it restores the shared transaction to the scope's begin state on rollback. Committing the scope
   * only releases it from the active stack and does not merge or rewrite the shared history.
   *
   * @author Eike Stepper
   */
  private final class CDOTransactionScopeImpl implements CDOTransactionScope
  {
    private final CDOTransactionScopeImpl outerScope;

    private final TransactionBoundary boundary;

    private final int depth;

    private boolean open = true;

    private CDONestedTransaction transactionFacade;

    private CDOTransactionScopeImpl(CDOTransactionScopeImpl outerScope, TransactionBoundary boundary, int depth)
    {
      this.outerScope = outerScope;
      this.boundary = boundary;
      this.depth = depth;
    }

    @Override
    public CDOTransaction getTransaction()
    {
      return CDOTransactionImpl.this;
    }

    @Override
    public CDOTransactionScope getOuterScope()
    {
      return outerScope;
    }

    @Override
    public CDOTransactionScope getInnerScope()
    {
      try (Access access = access())
      {
        int index = scopes.indexOf(this);
        return index >= 0 && index + 1 < scopes.size() ? scopes.get(index + 1) : null;
      }
    }

    @Override
    public int getDepth()
    {
      return depth;
    }

    @Override
    public boolean isOpen()
    {
      try (Access access = access())
      {
        return open;
      }
    }

    @Override
    public CDOTransactionScope openScope()
    {
      CDOTransactionScope scope;

      try (Access access = access())
      {
        scope = CDOTransactionImpl.this.openScope(this);
      }

      dispatchScopeEvents();
      return scope;
    }

    @Override
    public void commit()
    {
      try (Access access = access())
      {
        if (!open)
        {
          throw new IllegalStateException("The transaction scope is already closed");
        }

        closeScope(this, CDOTransactionScopeClosedEvent.Cause.COMMITTED);
      }

      dispatchScopeEvents();
    }

    @Override
    public void rollback()
    {
      try (Access access = access())
      {
        rollbackScope(this);
      }

      dispatchScopeEvents();
    }

    @Override
    public void close()
    {
      try (Access access = access())
      {
        if (open)
        {
          rollbackScope(this);
        }
      }

      dispatchScopeEvents();
    }

    @Override
    public CDONestedTransaction asTransaction()
    {
      try (Access access = access())
      {
        if (transactionFacade == null)
        {
          transactionFacade = new CDONestedTransactionImpl(this);
        }

        return transactionFacade;
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class ScopeOpenedEvent extends Event implements CDOTransactionScopeOpenedEvent
  {
    private static final long serialVersionUID = 1L;

    private final CDOTransactionScope scope;

    private ScopeOpenedEvent(CDOTransactionScope scope)
    {
      this.scope = scope;
    }

    @Override
    public CDOTransactionImpl getSource()
    {
      return CDOTransactionImpl.this;
    }

    @Override
    public CDOTransactionScope getScope()
    {
      return scope;
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class ScopeClosedEvent extends Event implements CDOTransactionScopeClosedEvent
  {
    private static final long serialVersionUID = 1L;

    private final CDOTransactionScope scope;

    private final Cause cause;

    private ScopeClosedEvent(CDOTransactionScope scope, Cause cause)
    {
      this.scope = scope;
      this.cause = cause;
    }

    @Override
    public CDOTransactionImpl getSource()
    {
      return CDOTransactionImpl.this;
    }

    @Override
    public CDOTransactionScope getScope()
    {
      return scope;
    }

    @Override
    public Cause getCause()
    {
      return cause;
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class StartedEvent extends Event implements CDOTransactionStartedEvent
  {
    private static final long serialVersionUID = 1L;

    private StartedEvent()
    {
    }

    @Override
    public String toString()
    {
      return MessageFormat.format("CDOTransactionStartedEvent[source={0}]", getSource()); //$NON-NLS-1$
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class FinishedEvent extends Event implements CDOTransactionFinishedEvent
  {
    private static final long serialVersionUID = 1L;

    private final Cause cause;

    private final Map<CDOID, CDOID> idMappings;

    private FinishedEvent(Map<CDOID, CDOID> idMappings)
    {
      cause = Cause.COMMITTED;
      this.idMappings = idMappings;
    }

    private FinishedEvent(boolean rolledBack)
    {
      cause = rolledBack ? Cause.ROLLED_BACK : Cause.UNDONE;
      idMappings = Collections.emptyMap();
    }

    @Override
    @Deprecated
    public Type getType()
    {
      switch (cause)
      {
      case COMMITTED:
        return Type.COMMITTED;

      case ROLLED_BACK:
      case UNDONE:
        return Type.ROLLED_BACK;

      default:
        throw new IllegalStateException("Illegal cause: " + cause);
      }
    }

    @Override
    public Cause getCause()
    {
      return cause;
    }

    @Override
    public Map<CDOID, CDOID> getIDMappings()
    {
      return idMappings;
    }

    @Override
    public String toString()
    {
      return MessageFormat.format("CDOTransactionFinishedEvent[source={0}, cause={1}, idMappings={2}]", getSource(), //$NON-NLS-1$
          getCause(), idMappings == null ? 0 : idMappings.size());
    }
  }

  /**
   * @author Eike Stepper
   */
  private abstract class ConflictChangedEvent extends Event implements CDOTransactionConflictChangedEvent
  {
    private static final long serialVersionUID = 1L;

    private final CDOObject conflictingObject;

    private final int conflicts;

    protected ConflictChangedEvent(CDOObject conflictingObject, int conflicts)
    {
      this.conflictingObject = conflictingObject;
      this.conflicts = conflicts;
    }

    @Override
    public final CDOObject getConflictingObject()
    {
      return conflictingObject;
    }

    @Override
    public final int getConflicts()
    {
      return conflicts;
    }

    @Override
    protected String formatAdditionalParameters()
    {
      return "conflictingObject=" + conflictingObject + ", conflicts=" + conflicts;
    }
  }

  /**
   * @author Eike Stepper
   */
  @SuppressWarnings("deprecation")
  private final class ConflictAddedEvent extends ConflictChangedEvent implements org.eclipse.emf.cdo.transaction.CDOTransactionConflictEvent
  {
    private static final long serialVersionUID = 1L;

    public ConflictAddedEvent(CDOObject conflictingObject, int conflicts)
    {
      super(conflictingObject, conflicts);
    }

    @Override
    public boolean isFirstConflict()
    {
      return getConflicts() == 1;
    }

    @Override
    protected String formatAdditionalParameters()
    {
      return super.formatAdditionalParameters() + ", firstConflict=" + isFirstConflict();
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class ConflictRemovedEvent extends ConflictChangedEvent implements CDOTransactionConflictRemovedEvent
  {
    private static final long serialVersionUID = 1L;

    public ConflictRemovedEvent(CDOObject conflictingObject, int conflicts)
    {
      super(conflictingObject, conflicts);
    }

    @Override
    public boolean wasLastConflict()
    {
      return getConflicts() == 0;
    }

    @Override
    protected String formatAdditionalParameters()
    {
      return super.formatAdditionalParameters() + ", lastConflict=" + wasLastConflict();
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class CountedRetryPredicate implements Predicate<Long>
  {
    private final int attempts;

    private int attempt;

    private CountedRetryPredicate(int attempts)
    {
      this.attempts = attempts;
    }

    @Override
    public boolean test(Long startMillis)
    {
      return ++attempt < attempts;
    }
  }

  /**
   * The revision visible immediately before a lifecycle transition changed an object in one savepoint segment.
   *
   * @author Eike Stepper
   */
  private static final class LifecycleBeforeImage
  {
    private final CDOID id;

    private final CDOState state;

    private final InternalCDORevision revision;

    private LifecycleBeforeImage(InternalCDOObject object)
    {
      id = object.cdoID();
      state = object.cdoState();

      InternalCDORevision currentRevision = object.cdoRevision();
      revision = copyLifecycleBeforeImageRevision(currentRevision);
    }
  }

  /**
   * @author Eike Stepper
   */
  private final class ApplyChangeSetPlan
  {
    private final TransactionBoundary applicationBoundary;

    private final ApplyChangeSetResult result = new ApplyChangeSetResult();

    private final Map<CDOID, InternalCDORevision> oldRevisions = CDOIDUtil.createMap();

    private final Map<CDOID, String> changeKinds = CDOIDUtil.createMap();

    private final Set<CDOID> detachedIDs = new HashSet<>();

    private final List<PlannedNewObject> newObjects = new ArrayList<>();

    private final List<InternalCDOObject> detachedRoots = new ArrayList<>();

    private final List<PlannedDetachedObject> detachClosure = new ArrayList<>();

    private final List<PlannedGoalObject> goalObjects = new ArrayList<>();

    private final Set<CDOObject> detachedSet = new HashSet<>();

    private final Map<InternalCDOObject, OriginalObjectState> originalObjectStates = new HashMap<>();

    private final Map<InternalCDOObject, InternalCDORevision> cleanRevisionsBefore = new HashMap<>(cleanRevisions);

    private final Map<CDOObject, InternalCDOLockState> lockStatesOfNewObjectsBefore = new HashMap<>(lockStatesOfNewObjects);

    private final Map<CDOID, CDORevision> attachedRevisionsBefore;

    private final int conflictBefore = conflict;

    private ApplyChangeSetPlan(TransactionBoundary applicationBoundary)
    {
      this.applicationBoundary = applicationBoundary;

      Map<CDOID, CDORevision> attachedRevisions = options().getAttachedRevisionsMap();
      attachedRevisionsBefore = attachedRevisions == null ? null : new HashMap<>(attachedRevisions);
    }

    private void claim(CDOID id, String changeKind)
    {
      String oldChangeKind = changeKinds.put(id, changeKind);
      if (oldChangeKind != null)
      {
        throw new IllegalArgumentException("Object " + id + " occurs as both " + oldChangeKind + " and " + changeKind);
      }
    }

    private void rememberOriginalState(InternalCDOObject object)
    {
      if (!originalObjectStates.containsKey(object))
      {
        originalObjectStates.put(object, new OriginalObjectState(object));
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class PlannedNewObject
  {
    private final InternalCDOObject object;

    private PlannedNewObject(InternalCDOObject object)
    {
      this.object = object;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class PlannedDetachedObject
  {
    private final CDOID id;

    private final InternalCDOObject object;

    private final InternalCDORevision cleanRevision;

    private PlannedDetachedObject(CDOID id, InternalCDOObject object, InternalCDORevision cleanRevision)
    {
      this.id = id;
      this.object = object;
      this.cleanRevision = cleanRevision;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class PlannedGoalObject
  {
    private final InternalCDOObject object;

    private final InternalCDORevision targetRevision;

    private final InternalCDORevision goalRevision;

    private final InternalCDORevisionDelta targetGoalDelta;

    private final boolean installTargetRevision;

    private final InternalCDORevision cleanRevision;

    private final Set<EStructuralFeature> changedFeatures;

    private PlannedGoalObject(InternalCDOObject object, InternalCDORevision targetRevision, InternalCDORevision goalRevision,
        InternalCDORevisionDelta targetGoalDelta, boolean installTargetRevision, InternalCDORevision cleanRevision, Set<EStructuralFeature> changedFeatures)
    {
      this.object = object;
      this.targetRevision = targetRevision;
      this.goalRevision = goalRevision;
      this.targetGoalDelta = targetGoalDelta;
      this.installTargetRevision = installTargetRevision;
      this.cleanRevision = cleanRevision;
      this.changedFeatures = changedFeatures;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class OriginalObjectState
  {
    private final InternalCDOObject object;

    private final CDOID id;

    private final CDOState state;

    private final InternalCDORevision revision;

    private OriginalObjectState(InternalCDOObject object)
    {
      this.object = object;
      id = object.cdoID();
      state = object.cdoState();
      revision = object.cdoRevision();
    }
  }

  /**
   * @author Eike Stepper
   * @since 2.0
   */
  protected final class OptionsImpl extends CDOViewImpl.OptionsImpl implements CDOTransaction.Options
  {
    private CDOUndoDetector undoDetector = DEFAULT_UNDO_DETECTOR;

    private final List<CDOConflictResolver> conflictResolvers = new ArrayList<>();

    private CDOStaleReferenceCleaner staleReferenceCleaner = CDOStaleReferenceCleaner.DEFAULT;

    private boolean autoReleaseLocksEnabled = true;

    private final Map<EObject, Boolean> autoReleaseLocksExemptions = new WeakHashMap<>();

    private long optimisticLockingTimeout = DEFAULT_OPTIMISTIC_LOCKING_TIMEOUT;

    private long commitInfoTimeout = DEFAULT_COMMIT_INFO_TIMEOUT;

    private Map<CDOID, CDORevision> attachedRevisionsMap;

    public OptionsImpl()
    {
    }

    @Override
    public CDOUndoDetector getUndoDetector()
    {
      return undoDetector;
    }

    @Override
    public void setUndoDetector(CDOUndoDetector undoDetector)
    {
      checkActive();

      undoDetector = ObjectUtil.requireNonNullElse(undoDetector, DEFAULT_UNDO_DETECTOR);
      IEvent event = null;

      try (Access access = access())
      {
        if (this.undoDetector != undoDetector)
        {
          this.undoDetector = undoDetector;
          event = new UndoDetectorEventImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public CDOTransactionImpl getContainer()
    {
      return (CDOTransactionImpl)super.getContainer();
    }

    @Override
    public CDOConflictResolver[] getConflictResolvers()
    {
      try (Access access = access())
      {
        return conflictResolvers.toArray(new CDOConflictResolver[conflictResolvers.size()]);
      }
    }

    @Override
    public void setConflictResolvers(CDOConflictResolver[] resolvers)
    {
      checkActive();

      try (Access access = access())
      {
        for (CDOConflictResolver resolver : conflictResolvers)
        {
          resolver.setTransaction(null);
        }

        conflictResolvers.clear();

        for (CDOConflictResolver resolver : resolvers)
        {
          validateResolver(resolver);
          conflictResolvers.add(resolver);
        }
      }

      fireEvent(new ConflictResolversEventImpl());
    }

    @Override
    public void addConflictResolver(CDOConflictResolver resolver)
    {
      checkActive();

      try (Access access = access())
      {
        validateResolver(resolver);
        conflictResolvers.add(resolver);
      }

      fireEvent(new ConflictResolversEventImpl());
    }

    @Override
    public void removeConflictResolver(CDOConflictResolver resolver)
    {
      checkActive();

      IEvent event = null;

      try (Access access = access())
      {
        if (conflictResolvers.remove(resolver))
        {
          resolver.setTransaction(null);
          event = new ConflictResolversEventImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public CDOStaleReferenceCleaner getStaleReferenceCleaner()
    {
      return staleReferenceCleaner;
    }

    @Override
    public void setStaleReferenceCleaner(CDOStaleReferenceCleaner staleReferenceCleaner)
    {
      checkActive();

      staleReferenceCleaner = ObjectUtil.requireNonNullElse(staleReferenceCleaner, CDOStaleReferenceCleaner.DEFAULT);
      IEvent event = null;

      try (Access access = access())
      {
        if (this.staleReferenceCleaner != staleReferenceCleaner)
        {
          this.staleReferenceCleaner = staleReferenceCleaner;
          event = new StaleReferenceCleanerEventImpl();
        }
      }

      fireEvent(event);
    }

    public void disposeConflictResolvers()
    {
      try
      {
        // Do not call getConflictResolvers() because that method may block!
        CDOConflictResolver[] array = conflictResolvers.toArray(new CDOConflictResolver[conflictResolvers.size()]);
        for (CDOConflictResolver resolver : array)
        {
          try
          {
            resolver.setTransaction(null);
          }
          catch (Exception ignore)
          {
          }
        }
      }
      catch (Exception ignore)
      {
      }
    }

    private void validateResolver(CDOConflictResolver resolver)
    {
      if (resolver.getTransaction() != null)
      {
        throw new IllegalArgumentException(Messages.getString("CDOTransactionImpl.17")); //$NON-NLS-1$
      }

      resolver.setTransaction(CDOTransactionImpl.this);
    }

    @Override
    public boolean isAutoReleaseLocksEnabled()
    {
      return autoReleaseLocksEnabled;
    }

    @Override
    public void setAutoReleaseLocksEnabled(boolean on)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        if (autoReleaseLocksEnabled != on)
        {
          autoReleaseLocksEnabled = on;
          event = new AutoReleaseLocksEnabledEventImpl();
        }

      }

      fireEvent(event);
    }

    @Override
    public Set<? extends EObject> getAutoReleaseLocksExemptions()
    {
      try (Access access = access())
      {
        return new HashSet<>(autoReleaseLocksExemptions.keySet());
      }
    }

    @Override
    public boolean isAutoReleaseLocksExemption(EObject object)
    {
      try (Access access = access())
      {
        return autoReleaseLocksExemptions.get(CDOUtil.getCDOObject(object)) == Boolean.TRUE;
      }
    }

    @Override
    public void clearAutoReleaseLocksExemptions()
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        if (!autoReleaseLocksExemptions.isEmpty())
        {
          autoReleaseLocksExemptions.clear();
          event = new AutoReleaseLocksExemptionsEventImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public void addAutoReleaseLocksExemptions(boolean recursive, EObject... objects)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        boolean needEvent = false;

        for (EObject object : objects)
        {
          if (autoReleaseLocksExemptions.put(CDOUtil.getCDOObject(object), Boolean.TRUE) == null)
          {
            needEvent = true;
          }

          if (recursive)
          {
            for (TreeIterator<EObject> it = object.eAllContents(); it.hasNext();)
            {
              EObject child = it.next();
              if (autoReleaseLocksExemptions.put(CDOUtil.getCDOObject(child), Boolean.TRUE) == null)
              {
                needEvent = true;
              }
            }
          }
        }

        if (needEvent)
        {
          event = new AutoReleaseLocksExemptionsEventImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public void removeAutoReleaseLocksExemptions(boolean recursive, EObject... objects)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        boolean needEvent = false;

        for (EObject object : objects)
        {
          if (autoReleaseLocksExemptions.remove(CDOUtil.getCDOObject(object)) != null)
          {
            needEvent = true;
          }

          if (recursive)
          {
            for (TreeIterator<EObject> it = object.eAllContents(); it.hasNext();)
            {
              EObject child = it.next();
              if (autoReleaseLocksExemptions.remove(CDOUtil.getCDOObject(child)) != null)
              {
                needEvent = true;
              }
            }
          }
        }

        if (needEvent)
        {
          event = new AutoReleaseLocksExemptionsEventImpl();
        }
      }

      fireEvent(event);
    }

    public boolean isEffectiveAutoReleaseLock(CDOObject newObject)
    {
      boolean effectiveAutoReleaseLock = autoReleaseLocksEnabled;
      if (autoReleaseLocksExemptions.containsKey(newObject))
      {
        effectiveAutoReleaseLock = !effectiveAutoReleaseLock;
      }

      return effectiveAutoReleaseLock;
    }

    @Override
    public Map<CDOID, CDORevision> getAttachedRevisionsMap()
    {
      return attachedRevisionsMap;
    }

    @Override
    public void setAttachedRevisionsMap(Map<CDOID, CDORevision> attachedRevisionsMap)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        if (this.attachedRevisionsMap != attachedRevisionsMap)
        {
          this.attachedRevisionsMap = attachedRevisionsMap;
          event = new AttachedRevisionsMapImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public long getOptimisticLockingTimeout()
    {
      return optimisticLockingTimeout;
    }

    @Override
    public void setOptimisticLockingTimeout(long optimisticLockingTimeout)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        if (this.optimisticLockingTimeout != optimisticLockingTimeout)
        {
          this.optimisticLockingTimeout = optimisticLockingTimeout;
          event = new OptimisticLockingTimeoutImpl();
        }
      }

      fireEvent(event);
    }

    @Override
    public long getCommitInfoTimeout()
    {
      return commitInfoTimeout;
    }

    @Override
    public void setCommitInfoTimeout(long commitInfoTimeout)
    {
      checkActive();
      IEvent event = null;

      try (Access access = access())
      {
        if (this.commitInfoTimeout != commitInfoTimeout)
        {
          this.commitInfoTimeout = commitInfoTimeout;
          event = new CommitInfoTimeoutImpl();
        }
      }

      fireEvent(event);
    }

    /**
     * @author Eike Stepper
     */
    private final class UndoDetectorEventImpl extends OptionsEvent implements UndoDetectorEvent
    {
      private static final long serialVersionUID = 1L;

      public UndoDetectorEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class ConflictResolversEventImpl extends OptionsEvent implements ConflictResolversEvent
    {
      private static final long serialVersionUID = 1L;

      public ConflictResolversEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class StaleReferenceCleanerEventImpl extends OptionsEvent implements StaleReferenceCleanerEvent
    {
      private static final long serialVersionUID = 1L;

      public StaleReferenceCleanerEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class AutoReleaseLocksEnabledEventImpl extends OptionsEvent implements AutoReleaseLocksEnabledEvent
    {
      private static final long serialVersionUID = 1L;

      public AutoReleaseLocksEnabledEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class AutoReleaseLocksExemptionsEventImpl extends OptionsEvent implements AutoReleaseLocksExemptionsEvent
    {
      private static final long serialVersionUID = 1L;

      public AutoReleaseLocksExemptionsEventImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class AttachedRevisionsMapImpl extends OptionsEvent implements AttachedRevisionsMap
    {
      private static final long serialVersionUID = 1L;

      public AttachedRevisionsMapImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class OptimisticLockingTimeoutImpl extends OptionsEvent implements CommitInfoTimeout
    {
      private static final long serialVersionUID = 1L;

      public OptimisticLockingTimeoutImpl()
      {
        super(OptionsImpl.this);
      }
    }

    /**
     * @author Eike Stepper
     */
    private final class CommitInfoTimeoutImpl extends OptionsEvent implements CommitInfoTimeout
    {
      private static final long serialVersionUID = 1L;

      public CommitInfoTimeoutImpl()
      {
        super(OptionsImpl.this);
      }
    }
  }
}
