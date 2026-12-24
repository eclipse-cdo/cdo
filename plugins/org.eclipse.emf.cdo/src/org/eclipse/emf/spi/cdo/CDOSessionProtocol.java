/*
 * Copyright (c) 2009-2013, 2015-2017, 2019-2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 *    Christian W. Damus (CEA LIST) - bug 399306
 */
package org.eclipse.emf.spi.cdo;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.CDOObjectReference;
import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.CDOCommonSession.Options.LockNotificationMode;
import org.eclipse.emf.cdo.common.CDOCommonSession.Options.PassiveUpdateMode;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchPointRange;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDProvider;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.common.lob.CDOLobInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockDelta;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.lock.IDurableLockingManager.LockGrade;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol;
import org.eclipse.emf.cdo.common.revision.CDOCollectionLoadingConfig;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionHandler;
import org.eclipse.emf.cdo.common.revision.CDORevisionKey;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.common.util.CDOCommonUtil;
import org.eclipse.emf.cdo.session.remote.CDORemoteSession;
import org.eclipse.emf.cdo.session.remote.CDORemoteSessionMessage;
import org.eclipse.emf.cdo.session.remote.CDORemoteTopic;
import org.eclipse.emf.cdo.spi.common.CDORawReplicationContext;
import org.eclipse.emf.cdo.spi.common.CDOReplicationContext;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager.BranchLoader5;
import org.eclipse.emf.cdo.spi.common.commit.CDORevisionAvailabilityInfo;
import org.eclipse.emf.cdo.spi.common.commit.InternalCDOCommitInfoManager.CommitInfoLoader;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageRegistry.PackageLoader;
import org.eclipse.emf.cdo.spi.common.model.InternalCDOPackageUnit;
import org.eclipse.emf.cdo.spi.common.revision.CDOIDMapper;
import org.eclipse.emf.cdo.spi.common.revision.CDOReferenceAdjuster;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager.RevisionLoader3;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionManager.RevisionLoader4;
import org.eclipse.emf.cdo.view.CDOView;

import org.eclipse.net4j.util.ReflectUtil.ExcludeFromDump;
import org.eclipse.net4j.util.collection.Entity;
import org.eclipse.net4j.util.collection.UnionSet;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.net4j.util.om.monitor.OMMonitor;
import org.eclipse.net4j.util.security.operations.AuthorizableOperation;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;
import org.eclipse.emf.spi.cdo.InternalCDOXATransaction.InternalCDOXACommitContext;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.PlatformObject;

import java.io.IOException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/**
 * Defines the client-side operations for communicating with a CDO repository over a session protocol. Each operation
 * corresponds to a request handled by the server protocol, while the nested result types carry the repository's reply
 * and any state needed by the session to apply it.
 * <p>
 * Deprecated methods in this interface are retained for API compatibility only. Implementations should
 * implement the corresponding non-deprecated methods directly and must not use deprecated methods as
 * implementation fallbacks for newer methods, unless explicitly specified otherwise.
 * <p>
 * In particular, the presence of a deprecated method does not imply that implementations are required
 * to support it; implementations may throw {@link UnsupportedOperationException} where appropriate.
 *
 * @author Eike Stepper
 * @since 2.0
 * @noextend This interface is not intended to be extended by clients.
 * @noimplement This interface is not intended to be implemented by clients.
 */
public interface CDOSessionProtocol extends CDOProtocol, PackageLoader, BranchLoader5, RevisionLoader3, RevisionLoader4, CommitInfoLoader
{
  /**
   * Indicates that a lock-state query has no atomically captured sequence baseline.
   *
   * @since 4.31
   */
  public static final long UNSPECIFIED_LOCK_MOD_COUNT = -1L;

  public RepositoryTimeResult getRepositoryTime();

  /**
   * @since 4.5
   */
  public void openedSession();

  /**
   * @since 3.0
   */
  public void disablePassiveUpdate();

  /**
   * @since 3.0
   */
  public void setPassiveUpdateMode(PassiveUpdateMode mode);

  /**
   * @since 4.1
   */
  public void setLockNotificationMode(LockNotificationMode mode);

  /**
   * Replaces the complete collection-loading configuration of the server session.
   *
   * @param config the complete configuration snapshot, or {@code null} to disable modern partial collection loading
   * @since 4.31
   */
  public CDOCollectionLoadingConfig setCollectionLoadingConfig(CDOCollectionLoadingConfig config);

  /**
   * @since 3.0
   */
  public RefreshSessionResult refresh(long lastUpdateTime, Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions, int initialChunkSize,
      boolean enablePassiveUpdates);

  /**
   * @param accessIndex
   *          Index of the item access at the client (with modifications)
   * @param fetchIndex
   *          Index of the item access at the server (without any modifications)
   * @param fromIndex
   *          Load objects at the client from fromIndex (inclusive)
   * @param toIndex
   *          Load objects at the client to toIndex (inclusive)
   */
  public Object loadChunk(InternalCDORevision revision, EStructuralFeature feature, int accessIndex, int fetchIndex, int fromIndex, int toIndex);

  /**
   * Loads one or more ordered ranges of one feature of one exact revision.
   * <p>
   * Each range carries both the client/access coordinate and the corresponding server/source coordinate. The ranges
   * are inclusive at both ends and are returned in the same order.
   *
   * @param revision
   *          the exact revision to load
   * @param feature
   *          the many-valued feature to load
   * @param ranges
   *          the ordered ranges to load
   * @return the value at the access coordinate of a single-range request, or {@code null} for a multi-range request
   * @since 4.31
   */
  public Object loadChunk(InternalCDORevision revision, EStructuralFeature feature, List<ChunkRange> ranges);

  /**
   * @since 4.0
   */
  public void openView(int viewID, boolean readOnly, CDOBranchPoint branchPoint);

  /**
   * @since 4.15
   */
  public CDOBranchPoint openView(int viewID, boolean readOnly, String durableLockingID, BiConsumer<CDOID, LockGrade> consumer);

  /**
   * @since 4.0
   */
  public void switchTarget(int viewID, CDOBranchPoint branchPoint, List<InternalCDOObject> invalidObjects, List<CDORevisionKey> allChangedObjects,
      List<CDOIDAndVersion> allDetachedObjects, OMMonitor monitor);

  public void closeView(int viewID);

  public void changeSubscription(int viewId, List<CDOID> ids, boolean subscribeMode, boolean clear);

  /**
   * @since 4.0
   */
  public void query(CDOView view, AbstractQueryIterator<?> queryResult);

  public boolean cancelQuery(int queryId);

  /**
   * @since 4.1
   */
  public LockObjectsResult lockObjects2(List<CDORevisionKey> revisionKeys, int viewID, CDOBranch viewedBranch, LockType lockType, boolean recursive,
      long timeout) throws InterruptedException;

  /**
   * @since 4.1
   */
  public LockObjectsResult delegateLockObjects(String lockAreaID, List<CDORevisionKey> revisionKeys, CDOBranch viewedBranch, LockType lockType,
      boolean recursive, long timeout) throws InterruptedException;

  /**
   * @since 4.1
   */
  public UnlockObjectsResult unlockObjects2(CDOView view, Collection<CDOID> objectIDs, LockType lockType, boolean recursive);

  /**
   * @since 4.1
   */
  public UnlockObjectsResult delegateUnlockObjects(String lockAreaID, Collection<CDOID> objectIDs, LockType lockType, boolean recursive);

  /**
   * @since 3.0
   */
  public boolean isObjectLocked(CDOView view, CDOObject object, LockType lockType, boolean byOthers);

  /**
   * Changes durable locking and returns the sequence number of the resulting
   * owner remap for this session.
   *
   * @since 4.31
   */
  public ChangeLockAreaResult changeLockArea2(CDOView view, boolean create);

  /**
   * @since 4.0
   */
  public List<byte[]> queryLobs(Set<byte[]> ids);

  /**
   * @since 4.0
   */
  public void loadLob(CDOLobInfo info, Object outputStreamOrWriter) throws IOException;

  /**
   * @since 4.1
   */
  public CommitTransactionResult commitTransaction(InternalCDOCommitContext context, OMMonitor monitor);

  /**
   * @since 4.1
   */
  public CommitTransactionResult commitDelegation(InternalCDOCommitContext context, OMMonitor monitor);

  /**
   * @since 3.0
   */
  public CommitTransactionResult commitXATransactionPhase1(InternalCDOXACommitContext xaContext, OMMonitor monitor);

  /**
   * @since 3.0
   */
  public CommitTransactionResult commitXATransactionPhase2(InternalCDOXACommitContext xaContext, OMMonitor monitor);

  /**
   * @since 3.0
   */
  public CommitTransactionResult commitXATransactionPhase3(InternalCDOXACommitContext xaContext, OMMonitor monitor);

  /**
   * @since 3.0
   */
  public CommitTransactionResult commitXATransactionCancel(InternalCDOXACommitContext xaContext, OMMonitor monitor);

  /**
   * @since 4.5
   */
  public CDOCommitInfo resetTransaction(int transactionID, int commitNumber);

  public List<CDORemoteSession> getRemoteSessions(InternalCDORemoteSessionManager manager, boolean subscribe);

  /**
   * @since 4.17
   */
  public Set<Integer> sendRemoteMessage(CDORemoteSessionMessage message, CDORemoteTopic topic, List<CDORemoteSession> recipients);

  /**
   * @since 4.17
   */
  public Set<Integer> subscribeRemoteTopic(String id, boolean on);

  /**
   * @since 3.0
   */
  public boolean unsubscribeRemoteSessions();

  /**
   * @since 4.0
   */
  public void replicateRepository(CDOReplicationContext context, OMMonitor monitor);

  /**
   * @since 4.0
   */
  public void replicateRepositoryRaw(CDORawReplicationContext context, OMMonitor monitor);

  /**
   * @since 3.0
   */
  public CDOChangeSetData[] loadChangeSets(CDOBranchPointRange... ranges);

  /**
   * @since 4.6
   */
  public MergeDataResult loadMergeData2(CDORevisionAvailabilityInfo targetInfo, CDORevisionAvailabilityInfo sourceInfo,
      CDORevisionAvailabilityInfo targetBaseInfo, CDORevisionAvailabilityInfo sourceBaseInfo);

  /**
   * Returns a selective lock-state query paired with the exact session lock-change sequence baseline
   * represented by the query result.
   *
   * @param branchID the ID of the branch to query
   * @param ids the object IDs to query
   * @param depth the containment prefetch depth
   * @return the queried lock states and the session sequence baseline
   * @since 4.31
   */
  public LockStateQueryResult getLockStates3(int branchID, Collection<CDOID> ids, int depth);

  /**
   * Returns an authoritative lock-state snapshot and the exact session lock
   * sequence baseline represented by that snapshot.
   *
   * @since 4.31
   */
  public LockStateSnapshotResult getLockStateSnapshot();

  /**
   * @since 4.1
   */
  public void enableLockNotifications(int viewID, boolean enable);

  /**
   * @since 4.22
   */
  public Map<CDORevision, CDOPermission> loadPermissions3(Map<CDOBranchPoint, Set<InternalCDORevision>> revisions);

  /**
   * @since 4.15
   */
  public String[] authorizeOperations(AuthorizableOperation[] operations);

  /**
   * Requests that the server initiate the change-credentials protocol.
   * This is an optional session protocol operation.
   *
   * @since 4.13
   *
   * @throws UnsupportedOperationException if the session protocol implementation does
   *         not support requesting change of credentials
   */
  public void requestChangeServerPassword(AtomicReference<char[]> receiver);

  /**
   * Requests that the server initiate the reset-credentials protocol.
   * This is an optional session protocol operation.
   *
   * @param userID the ID of the user whose credentials are to be reset
   *
   * @since 4.3
   *
   * @throws UnsupportedOperationException if the session protocol implementation does
   *         not support requesting reset of credentials
   */
  public void requestResetCredentials(String userID);

  /**
   * @since 4.23
   */
  public boolean requestUnit(int viewID, CDOID rootID, UnitOpcode opcode, boolean prefetchLockStates, CDORevisionHandler revisionHandler, OMMonitor safe);

  /**
   * @since 4.26
   */
  public Map<String, Entity> requestEntities(String namespace, String... names);

  /**
   * Carries the repository metadata and initial session state returned when a client opens a session. The session uses
   * this response to initialize its repository view and to determine which repository capabilities are available.
   *
   * @author Eike Stepper
   * @since 3.0
   * @noinstantiate This class is not intended to be instantiated by clients.
   */
  public static final class OpenSessionResult extends PlatformObject implements CDOCommonRepository
  {
    private int sessionID;

    private String userID;

    private String uuid;

    private String name;

    private CDOCommonRepository.Type type;

    private CDOCommonRepository.State state;

    private String storeType;

    private final Set<CDOID.ObjectType> objectIDTypes = new HashSet<>();

    private long repositoryCreationTime;

    private long lastUpdateTime;

    private long openingTime;

    private int tagModCount;

    private long lockModCount;

    @ExcludeFromDump
    private byte[] recoveryToken;

    private RepositoryTimeResult repositoryTimeResult;

    private CDOID rootResourceID;

    private boolean authenticating;

    private boolean authorizing;

    private boolean supportingLoginPeeks;

    private boolean supportingAudits;

    private boolean supportingBranches;

    private boolean supportingUnits;

    private boolean serializingCommits;

    private boolean ensuringReferentialIntegrity;

    private boolean authorizingOperations;

    private final List<InternalCDOPackageUnit> packageUnits = new ArrayList<>();

    private IDGenerationLocation idGenerationLocation;

    private String lobDigestAlgorithm;

    private CommitInfoStorage commitInfoStorage;

    private String[] authorizationResults;

    private Entity[] clientEntities;

    /**
     * @since 4.4
     */
    public OpenSessionResult(CDODataInput in, int sessionID) throws IOException
    {
      this.sessionID = sessionID;

      userID = in.readString();
      uuid = in.readString();
      name = in.readString();
      type = in.readEnum(CDOCommonRepository.Type.class);
      state = in.readEnum(CDOCommonRepository.State.class);
      storeType = in.readString();

      int types = in.readXInt();
      for (int i = 0; i < types; i++)
      {
        CDOID.ObjectType objectIDType = in.readEnum(CDOID.ObjectType.class);
        objectIDTypes.add(objectIDType);
      }

      repositoryCreationTime = in.readXLong();
      lastUpdateTime = in.readXLong();
      openingTime = in.readXLong();
      tagModCount = in.readXInt();
      rootResourceID = in.readCDOID();
      authenticating = in.readBoolean();
      authorizing = in.readBoolean();
      supportingLoginPeeks = in.readBoolean();
      supportingAudits = in.readBoolean();
      supportingBranches = in.readBoolean();
      supportingUnits = in.readBoolean();
      serializingCommits = in.readBoolean();
      ensuringReferentialIntegrity = in.readBoolean();
      authorizingOperations = in.readBoolean();
      idGenerationLocation = in.readEnum(IDGenerationLocation.class);
      lobDigestAlgorithm = in.readString();
      commitInfoStorage = in.readEnum(CommitInfoStorage.class);

      authorizationResults = new String[in.readXInt()];
      for (int i = 0; i < authorizationResults.length; i++)
      {
        authorizationResults[i] = in.readString();
      }

      CDOPackageUnit[] packageUnits = in.readCDOPackageUnits(null);
      for (int i = 0; i < packageUnits.length; i++)
      {
        this.packageUnits.add((InternalCDOPackageUnit)packageUnits[i]);
      }

      clientEntities = new Entity[in.readXInt()];
      for (int i = 0; i < clientEntities.length; i++)
      {
        clientEntities[i] = Entity.read(in);
      }

      lockModCount = in.readXLong();
      recoveryToken = in.readByteArray();
    }

    /**
     * @since 4.2
     * @deprecated As of 4.4 use {@link #OpenSessionResult(CDODataInput, int)}.
     */
    @Deprecated
    public OpenSessionResult(int sessionID, String userID, String repositoryUUID, CDOCommonRepository.Type repositoryType,
        CDOCommonRepository.State repositoryState, String storeType, Set<CDOID.ObjectType> objectIDTypes, long repositoryCreationTime, long lastUpdateTime,
        CDOID rootResourceID, boolean repositorySupportingAudits, boolean repositorySupportingBranches, boolean repositorySerializingCommits,
        boolean repositoryEnsuringReferentialIntegrity, IDGenerationLocation repositoryIDGenerationLocation)
    {
      throw new UnsupportedOperationException();
    }

    public int getSessionID()
    {
      return sessionID;
    }

    /**
     * Returns the bearer token used by this session for bounded transport recovery.
     *
     * @return the recovery token
     * @since 4.32
     */
    public byte[] getRecoveryToken()
    {
      return recoveryToken;
    }

    /**
     * @since 3.0
     */
    public String getUserID()
    {
      return userID;
    }

    /**
     * @since 4.5
     */
    @Override
    public String getUUID()
    {
      return uuid;
    }

    /**
     * @since 4.5
     */
    @Override
    public String getName()
    {
      return name;
    }

    /**
     * @since 4.5
     */
    @Override
    public Type getType()
    {
      return type;
    }

    /**
     * @since 4.5
     */
    @Override
    public State getState()
    {
      return state;
    }

    /**
     * @since 3.0
     */
    @Override
    public String getStoreType()
    {
      return storeType;
    }

    /**
     * @since 3.0
     */
    @Override
    public Set<CDOID.ObjectType> getObjectIDTypes()
    {
      return objectIDTypes;
    }

    /**
     * @since 3.0
     */
    @Override
    public CDOID getRootResourceID()
    {
      return rootResourceID;
    }

    /**
     * @since 4.5
     */
    @Override
    public long getCreationTime()
    {
      return repositoryCreationTime;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isAuthenticating()
    {
      return authenticating;
    }

    @Override
    public boolean isAuthorizing()
    {
      return authorizing;
    }

    @Override
    public boolean isSupportingLoginPeeks()
    {
      return supportingLoginPeeks;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isSupportingAudits()
    {
      return supportingAudits;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isSupportingBranches()
    {
      return supportingBranches;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isSupportingUnits()
    {
      return supportingUnits;
    }

    /**
     * @since 4.5
     * @deprecated As of 4.2 instances of Ecore are always supported (on demand).
     */
    @Override
    @Deprecated
    public boolean isSupportingEcore()
    {
      return true;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isSerializingCommits()
    {
      return serializingCommits;
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean isEnsuringReferentialIntegrity()
    {
      return ensuringReferentialIntegrity;
    }

    /**
     * @since 4.15
     */
    @Override
    public boolean isAuthorizingOperations()
    {
      return authorizingOperations;
    }

    /**
     * @since 4.5
     */
    @Override
    public IDGenerationLocation getIDGenerationLocation()
    {
      return idGenerationLocation;
    }

    @Override
    public String getLobDigestAlgorithm()
    {
      return lobDigestAlgorithm;
    }

    /**
     * @since 4.6
     */
    @Override
    public CommitInfoStorage getCommitInfoStorage()
    {
      return commitInfoStorage;
    }

    /**
     * @since 4.15
     */
    public String[] getAuthorizationResults()
    {
      return authorizationResults;
    }

    /**
     * @since 4.27
     */
    public Entity[] getClientEntities()
    {
      return clientEntities;
    }

    /**
     * @since 4.11
     */
    public int getTagModCount()
    {
      return tagModCount;
    }

    /**
     * Returns the server-side lock sequence cutoff inherited by this session.
     * This is a stale-carrier cutoff and does not imply that a client cache is
     * synchronized to that count.
     *
    * @since 4.31
     */
    public long getLockModCount()
    {
      return lockModCount;
    }

    /**
     * @since 4.13
     */
    public long getOpeningTime()
    {
      return openingTime;
    }

    /**
     * @since 3.0
     */
    public long getLastUpdateTime()
    {
      return lastUpdateTime;
    }

    public List<InternalCDOPackageUnit> getPackageUnits()
    {
      return packageUnits;
    }

    public RepositoryTimeResult getRepositoryTimeResult()
    {
      return repositoryTimeResult;
    }

    public void setRepositoryTimeResult(RepositoryTimeResult repositoryTimeResult)
    {
      this.repositoryTimeResult = repositoryTimeResult;
    }

    /**
     * @since 4.5
     */
    @Override
    public long getTimeStamp()
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.5
     */
    @Override
    public boolean waitWhileInitial(IProgressMonitor monitor)
    {
      throw new UnsupportedOperationException();
    }

    /**
    * @deprecated As of 4.5 use {@link #getUUID()}.
     */
    @Deprecated
    public String getRepositoryUUID()
    {
      return getUUID();
    }

    /**
     * @since 3.0
     * @deprecated As of 4.5 use {@link #getType()}.
     */
    @Deprecated
    public CDOCommonRepository.Type getRepositoryType()
    {
      return getType();
    }

    /**
     * @since 3.0
     * @deprecated As of 4.5 use {@link #getState()}.
     */
    @Deprecated
    public CDOCommonRepository.State getRepositoryState()
    {
      return getState();
    }

    /**
     * @deprecated As of 4.5 use {@link #getCreationTime()}.
     */
    @Deprecated
    public long getRepositoryCreationTime()
    {
      return getCreationTime();
    }

    /**
     * @since 4.4
     * @deprecated As of 4.5 use {@link #isAuthenticating()}.
     */
    @Deprecated
    public boolean isRepositoryAuthenticating()
    {
      return isAuthenticating();
    }

    /**
     * @deprecated As of 4.5 use {@link #isSupportingAudits()}.
     */
    @Deprecated
    public boolean isRepositorySupportingAudits()
    {
      return isSupportingAudits();
    }

    /**
     * @since 3.0
     * @deprecated As of 4.5 use {@link #isSupportingBranches()}.
     */
    @Deprecated
    public boolean isRepositorySupportingBranches()
    {
      return isSupportingBranches();
    }

    /**
     * @deprecated As of 4.2 instances of Ecore are always supported (on demand).
     */
    @Deprecated
    public boolean isRepositorySupportingEcore()
    {
      return isSupportingEcore();
    }

    /**
     * @since 4.2
     * @deprecated As of 4.5 use {@link #isSerializingCommits()}.
     */
    @Deprecated
    public boolean isRepositorySerializingCommits()
    {
      return isSerializingCommits();
    }

    /**
     * @since 4.0
     * @deprecated As of 4.5 use {@link #isEnsuringReferentialIntegrity()}.
     */
    @Deprecated
    public boolean isRepositoryEnsuringReferentialIntegrity()
    {
      return isEnsuringReferentialIntegrity();
    }

    /**
     * @since 4.1
     * @deprecated As of 4.5 use {@link #getIDGenerationLocation()}.
     */
    @Deprecated
    public IDGenerationLocation getRepositoryIDGenerationLocation()
    {
      return getIDGenerationLocation();
    }
  }

  /**
   * Contains the repository update position and package-unit information returned when a session refreshes. The client
   * uses this snapshot to synchronize its views with repository changes that have occurred since its previous update.
   *
   * @author Eike Stepper
   * @since 3.0
   */
  public static final class RefreshSessionResult
  {
    private long lastUpdateTime;

    private List<CDOPackageUnit> packageUnits = new ArrayList<>();

    private Map<CDOBranch, List<InternalCDORevision>> changedObjects = new HashMap<>();

    private Map<CDOBranch, Map<CDOID, InternalCDORevisionDelta>> changedObjectDeltas = new HashMap<>();

    private Map<CDOBranch, List<CDOIDAndVersion>> detachedObjects = new HashMap<>();

    public RefreshSessionResult(long lastUpdateTime)
    {
      this.lastUpdateTime = lastUpdateTime;
    }

    public long getLastUpdateTime()
    {
      return lastUpdateTime;
    }

    public List<CDOPackageUnit> getPackageUnits()
    {
      return packageUnits;
    }

    public List<InternalCDORevision> getChangedObjects(CDOBranch branch)
    {
      List<InternalCDORevision> list = changedObjects.get(branch);
      if (list == null)
      {
        return Collections.emptyList();
      }

      return list;
    }

    /**
     * Returns the server-derived revision delta for a changed object, if one was supplied by the refresh protocol.
     *
     * @param branch
     *          the branch of the changed object
     * @param id
     *          the ID of the changed object
     * @return the revision delta, or {@code null} if no delta was supplied
     * @since 4.31
     */
    public InternalCDORevisionDelta getChangedObjectDelta(CDOBranch branch, CDOID id)
    {
      Map<CDOID, InternalCDORevisionDelta> deltas = changedObjectDeltas.get(branch);
      return deltas == null ? null : deltas.get(id);
    }

    /**
     * Indicates whether the refresh response carried delta metadata for the changed object.
     *
     * @param branch
     *          the branch of the changed object
     * @param id
     *          the ID of the changed object
     * @return {@code true} if the response supplied a delta field, including an explicitly absent delta
     * @since 4.31
     */
    public boolean hasChangedObjectDelta(CDOBranch branch, CDOID id)
    {
      Map<CDOID, InternalCDORevisionDelta> deltas = changedObjectDeltas.get(branch);
      return deltas != null && deltas.containsKey(id);
    }

    public List<CDOIDAndVersion> getDetachedObjects(CDOBranch branch)
    {
      List<CDOIDAndVersion> list = detachedObjects.get(branch);
      if (list == null)
      {
        return Collections.emptyList();
      }

      return list;
    }

    public void addPackageUnit(CDOPackageUnit packageUnit)
    {
      packageUnits.add(packageUnit);
    }

    public void addChangedObject(InternalCDORevision revision)
    {
      CDOBranch branch = revision.getBranch();
      List<InternalCDORevision> list = changedObjects.get(branch);
      if (list == null)
      {
        list = new ArrayList<>();
        changedObjects.put(branch, list);
      }

      list.add(revision);
    }

    /**
     * Adds a changed revision and its server-derived delta to this refresh result.
     *
     * @param revision
     *          the refreshed revision
     * @param delta
     *          the delta from the viewed revision to the refreshed revision
     * @since 4.31
     */
    public void addChangedObject(InternalCDORevision revision, InternalCDORevisionDelta delta)
    {
      addChangedObject(revision);

      if (delta != null || !changedObjectDeltas.containsKey(revision.getBranch()))
      {
        CDOBranch branch = revision.getBranch();

        Map<CDOID, InternalCDORevisionDelta> deltas = changedObjectDeltas.get(branch);
        if (deltas == null)
        {
          deltas = new HashMap<>();
          changedObjectDeltas.put(branch, deltas);
        }

      }

      changedObjectDeltas.get(revision.getBranch()).put(revision.getID(), delta);
    }

    public void addDetachedObject(CDORevisionKey revision)
    {
      CDOBranch branch = revision.getBranch();
      List<CDOIDAndVersion> list = detachedObjects.get(branch);
      if (list == null)
      {
        list = new ArrayList<>();
        detachedObjects.put(branch, list);
      }

      list.add(revision);
    }

    /**
     * Provides a hook for customizing the creation of {@link RefreshSessionResult RefreshSessionResults}.
     *
     * @author Eike Stepper
     * @since 4.4
     */
    public interface Provider
    {
      public RefreshSessionResult getRefreshSessionResult(Map<CDOBranch, List<InternalCDOView>> views,
          Map<CDOBranch, Map<CDOID, InternalCDORevision>> viewedRevisions);
    }
  }

  /**
   * Reports the repository time values exchanged during time synchronization, including the requested, indicated,
   * responded, and confirmed timestamps used to estimate the repository's current time.
   *
   * @author Eike Stepper
   */
  public static final class RepositoryTimeResult
  {
    private long requested;

    private long indicated;

    private long responded;

    private long confirmed;

    public RepositoryTimeResult()
    {
    }

    public long getRequested()
    {
      return requested;
    }

    public void setRequested(long requested)
    {
      this.requested = requested;
    }

    public long getIndicated()
    {
      return indicated;
    }

    public void setIndicated(long indicated)
    {
      this.indicated = indicated;
    }

    public long getResponded()
    {
      return responded;
    }

    public void setResponded(long responded)
    {
      this.responded = responded;
    }

    public long getConfirmed()
    {
      return confirmed;
    }

    public void setConfirmed(long confirmed)
    {
      this.confirmed = confirmed;
    }

    public long getAproximateRepositoryOffset()
    {
      long latency = confirmed - requested >> 1;
      long shift = confirmed - responded;
      return shift - latency;
    }

    public long getAproximateRepositoryTime()
    {
      long offset = getAproximateRepositoryOffset();
      return System.currentTimeMillis() + offset;
    }

    @Override
    public String toString()
    {
      return MessageFormat.format("RepositoryTime[requested={0}, indicated={1}, responded={2}, confirmed={3}]", //$NON-NLS-1$
          CDOCommonUtil.formatTimeStamp(requested), CDOCommonUtil.formatTimeStamp(indicated), CDOCommonUtil.formatTimeStamp(responded),
          CDOCommonUtil.formatTimeStamp(confirmed));
    }
  }

  /**
   * Describes the object IDs and branch point produced by a repository merge request. The session uses this result to
   * apply the merged data to the target branch at the repository-selected result base.
   *
   * @author Eike Stepper
   * @since 4.6
   */
  public static final class MergeDataResult
  {
    private final Set<CDOID> targetIDs = new HashSet<>();

    private final Set<CDOID> sourceIDs = new HashSet<>();

    private CDOBranchPoint resultBase;

    public MergeDataResult()
    {
    }

    /**
     * @since 4.13
     */
    public Set<CDOID> getIDs()
    {
      return new UnionSet<>(sourceIDs, targetIDs);
    }

    public Set<CDOID> getTargetIDs()
    {
      return targetIDs;
    }

    public Set<CDOID> getSourceIDs()
    {
      return sourceIDs;
    }

    public CDOBranchPoint getResultBase()
    {
      return resultBase;
    }

    public void setResultBase(CDOBranchPoint resultBase)
    {
      this.resultBase = resultBase;
    }
  }

  /**
   * Returns the commit outcome to the client, including the commit point and the information needed to reconcile the
   * transaction's objects and commit metadata with the repository's accepted commit.
   *
   * @author Eike Stepper
   * @since 3.0
   */
  public static final class CommitTransactionResult implements CDOBranchPoint
  {
    private CDOIDProvider idProvider;

    private byte rollbackReason;

    private String rollbackMessage;

    private List<CDOObjectReference> xRefs;

    private CDOBranchPoint branchPoint;

    private long previousTimeStamp;

    private Map<CDOID, CDOID> idMappings = CDOIDUtil.createMap();

    private CDOReferenceAdjuster referenceAdjuster;

    private List<CDOLockDelta> lockDeltas;

    private List<CDOLockState> lockStates;

    private long lockModCount;

    private boolean clearResourcePathCache;

    private byte securityImpact;

    private Map<CDOID, CDOPermission> newPermissions;

    private CommitData newCommitData;

    /**
     * @since 4.3
     */
    public CommitTransactionResult()
    {
    }

    /**
     * @since 4.0
     * @deprecated As of 4.2
     */
    @Deprecated
    public CommitTransactionResult(CDOIDProvider idProvider, String rollbackMessage, CDOBranchPoint branchPoint, long previousTimeStamp,
        List<CDOObjectReference> xRefs)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.2
     * @deprecated As of 4.3
     */
    @Deprecated
    public CommitTransactionResult(CDOIDProvider idProvider, byte rollbackReason, String rollbackMessage, CDOBranchPoint branchPoint, long previousTimeStamp,
        List<CDOObjectReference> xRefs, boolean clearResourcePathCache)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.0
     * @deprecated As of 4.2
     */
    @Deprecated
    public CommitTransactionResult(CDOIDProvider idProvider, CDOBranchPoint branchPoint, long previousTimeStamp)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.2
     * @deprecated As of 4.3
     */
    @Deprecated
    public CommitTransactionResult(CDOIDProvider idProvider, CDOBranchPoint branchPoint, long previousTimeStamp, boolean clearResourcePathCache)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 3.0
     */
    @Override
    public CDOBranch getBranch()
    {
      return branchPoint.getBranch();
    }

    @Override
    public long getTimeStamp()
    {
      return branchPoint.getTimeStamp();
    }

    /**
     * @since 4.3
     */
    public void setBranchPoint(CDOBranchPoint branchPoint)
    {
      this.branchPoint = branchPoint;
    }

    /**
     * @since 4.0
     */
    public long getPreviousTimeStamp()
    {
      return previousTimeStamp;
    }

    /**
     * @since 4.3
     */
    public void setPreviousTimeStamp(long previousTimeStamp)
    {
      this.previousTimeStamp = previousTimeStamp;
    }

    /**
     * @since 4.0
     */
    public CDOReferenceAdjuster getReferenceAdjuster()
    {
      if (referenceAdjuster == null)
      {
        referenceAdjuster = createReferenceAdjuster();
      }

      return referenceAdjuster;
    }

    /**
     * @since 4.0
     */
    public void setReferenceAdjuster(CDOReferenceAdjuster referenceAdjuster)
    {
      this.referenceAdjuster = referenceAdjuster;
    }

    /**
     * @since 4.2
     */
    public byte getRollbackReason()
    {
      return rollbackReason;
    }

    /**
     * @since 4.3
     */
    public void setRollbackReason(byte rollbackReason)
    {
      this.rollbackReason = rollbackReason;
    }

    public String getRollbackMessage()
    {
      return rollbackMessage;
    }

    /**
     * @since 4.3
     */
    public void setRollbackMessage(String rollbackMessage)
    {
      this.rollbackMessage = rollbackMessage;
    }

    /**
     * @since 4.0
     */
    public List<CDOObjectReference> getXRefs()
    {
      return xRefs;
    }

    /**
     * @since 4.3
     */
    public void setXRefs(List<CDOObjectReference> xRefs)
    {
      this.xRefs = xRefs;
    }

    /**
     * @since 4.2
     */
    public boolean isClearResourcePathCache()
    {
      return clearResourcePathCache;
    }

    /**
     * @since 4.3
     */
    public void setClearResourcePathCache(boolean clearResourcePathCache)
    {
      this.clearResourcePathCache = clearResourcePathCache;
    }

    /**
     * @since 4.3
     */
    public byte getSecurityImpact()
    {
      return securityImpact;
    }

    /**
     * @since 4.3
     */
    public void setSecurityImpact(byte securityImpact)
    {
      this.securityImpact = securityImpact;
    }

    /**
     * @since 4.3
     */
    public CDOIDProvider getIDProvider()
    {
      return idProvider;
    }

    /**
     * @since 4.3
     */
    public void setIDProvider(CDOIDProvider idProvider)
    {
      this.idProvider = idProvider;
    }

    public Map<CDOID, CDOID> getIDMappings()
    {
      return idMappings;
    }

    /**
     * @since 3.0
     */
    public void addIDMapping(CDOID oldID, CDOID newID)
    {
      idMappings.put(oldID, newID);
    }

    /**
     * @since 4.15
     */
    public List<CDOLockDelta> getLockDeltas()
    {
      return lockDeltas;
    }

    /**
     * @since 4.15
     */
    public void setLockDeltas(List<CDOLockDelta> lockDeltas)
    {
      this.lockDeltas = lockDeltas;
    }

    /**
     * @since 4.15
     */
    public List<CDOLockState> getLockStates()
    {
      return lockStates;
    }

    /**
     * @since 4.15
     */
    public void setLockStates(List<CDOLockState> lockStates)
    {
      this.lockStates = lockStates;
    }

    /**
     * Returns the exact per-session sequence number of the commit's lock
     * change, or zero if the commit contains no visible lock change.
     *
     * @since 4.31
     */
    public long getLockModCount()
    {
      return lockModCount;
    }

    /**
     * Sets the exact per-session sequence number of the commit's lock change.
     *
     * @since 4.31
     */
    public void setLockModCount(long lockModCount)
    {
      this.lockModCount = lockModCount;
    }

    /**
     * @since 4.3
     */
    public Map<CDOID, CDOPermission> getNewPermissions()
    {
      return newPermissions;
    }

    /**
     * @since 4.3
     */
    public void addNewPermission(CDOID id, CDOPermission permission)
    {
      if (newPermissions == null)
      {
        newPermissions = CDOIDUtil.createMap();
      }

      newPermissions.put(id, permission);
    }

    /**
     * @since 4.8
     */
    public CommitData getNewCommitData()
    {
      return newCommitData;
    }

    /**
     * @since 4.8
     */
    public void setNewCommitData(CommitData newCommitData)
    {
      this.newCommitData = newCommitData;
    }

    protected PostCommitReferenceAdjuster createReferenceAdjuster()
    {
      return new PostCommitReferenceAdjuster(idProvider, new CDOIDMapper(idMappings));
    }

    /**
     * @since 4.1
     * @deprecated As of 4.15 use {@link #getLockDeltas()}.
     */
    @Deprecated
    public CDOLockState[] getNewLockStates()
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.1
     * @deprecated As of 4.15 use {@link #setLockStates(List)}.
     */
    @Deprecated
    public void setNewLockStates(CDOLockState[] newLockStates)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * Adjusts references in post-commit notifications when the repository assigns or remaps object IDs during commit.
     * It applies the ID provider and mapper supplied by the commit response so adapters see references consistent with
     * the committed objects.
     *
     * @author Simon McDuff
     */
    protected static class PostCommitReferenceAdjuster implements CDOReferenceAdjuster
    {
      private CDOIDProvider idProvider;

      private CDOIDMapper idMapper;

      public PostCommitReferenceAdjuster(CDOIDProvider idProvider, CDOIDMapper idMapper)
      {
        this.idProvider = idProvider;
        this.idMapper = idMapper;
      }

      /**
       * @since 4.0
       */
      @Override
      public Object adjustReference(Object id, EStructuralFeature feature, int index)
      {
        if (id == null || id == CDOID.NULL)
        {
          return id;
        }

        if (idProvider != null && (id instanceof CDOID || id instanceof InternalEObject))
        {
          id = idProvider.provideCDOID(id);
        }

        return idMapper.adjustReference(id, feature, index);
      }
    }
  }

  /**
   * Describes the outcome of a repository object-lock request, including whether the requested locks were obtained and
   * the lock-state information the client needs to update its view.
   *
   * @author Eike Stepper
   * @since 4.0
   */
  public static final class LockObjectsResult
  {
    private final boolean successful;

    private final boolean timedOut;

    private final boolean waitForUpdate;

    private final long requiredTimestamp;

    private final long timestamp;

    private final long lockModCount;

    private final CDORevisionKey[] staleRevisions;

    private final List<CDOLockDelta> lockDeltas;

    private final List<CDOLockState> lockStates;

    /**
     * @since 4.15
     */
    public LockObjectsResult(boolean successful, boolean timedOut, boolean waitForUpdate, long requiredTimestamp, CDORevisionKey[] staleRevisions,
        List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates, long timestamp)
    {
      this(successful, timedOut, waitForUpdate, requiredTimestamp, staleRevisions, lockDeltas, lockStates, timestamp, 0L);
    }

    /**
     * Creates a lock result with the sequence number of its authoritative lock
     * change.
     *
     * @since 4.31
     */
    public LockObjectsResult(boolean successful, boolean timedOut, boolean waitForUpdate, long requiredTimestamp, CDORevisionKey[] staleRevisions,
        List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates, long timestamp, long lockModCount)
    {
      this.successful = successful;
      this.timedOut = timedOut;
      this.waitForUpdate = waitForUpdate;
      this.requiredTimestamp = requiredTimestamp;
      this.staleRevisions = staleRevisions;
      this.lockDeltas = lockDeltas;
      this.lockStates = lockStates;
      this.timestamp = timestamp;
      this.lockModCount = lockModCount;
    }

    public boolean isSuccessful()
    {
      return successful;
    }

    public boolean isTimedOut()
    {
      return timedOut;
    }

    public boolean isWaitForUpdate()
    {
      return waitForUpdate;
    }

    public long getRequiredTimestamp()
    {
      return requiredTimestamp;
    }

    /**
     * @since 4.1
     */
    public long getTimestamp()
    {
      return timestamp;
    }

    /**
     * Returns the exact per-session sequence number of this lock change, or
     * zero if the result contains no visible lock change.
     *
     * @since 4.31
     */
    public long getLockModCount()
    {
      return lockModCount;
    }

    public CDORevisionKey[] getStaleRevisions()
    {
      return staleRevisions;
    }

    /**
     * @since 4.15
     */
    public List<CDOLockDelta> getLockDeltas()
    {
      return lockDeltas;
    }

    /**
     * @since 4.15
     */
    public List<CDOLockState> getLockStates()
    {
      return lockStates;
    }

    /**
     * @since 4.1
     * @deprecated As of 4.15 use {@link #getLockStates()}.
     */
    @Deprecated
    public CDOLockState[] getNewLockStates()
    {
      throw new UnsupportedOperationException();
    }

    @Deprecated
    public LockObjectsResult(boolean successful, boolean timedOut, boolean waitForUpdate, long requiredTimestamp, CDORevisionKey[] staleRevisions)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @since 4.1
     */
    @Deprecated
    public LockObjectsResult(boolean successful, boolean timedOut, boolean waitForUpdate, long requiredTimestamp, CDORevisionKey[] staleRevisions,
        CDOLockState[] newLockStates, long timestamp)
    {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * Carries the repository's response to an object-unlock request, including the lock changes and their update timestamp
   * so the client can bring its lock state in line with the repository.
   *
   * @author Eike Stepper
   * @since 4.1
   */
  public static final class UnlockObjectsResult
  {
    private final long timestamp;

    private final List<CDOLockDelta> lockDeltas;

    private final List<CDOLockState> lockStates;

    private final long lockModCount;

    /**
     * @since 4.15
     */
    public UnlockObjectsResult(long timestamp, List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates)
    {
      this(timestamp, lockDeltas, lockStates, 0L);
    }

    /**
     * Creates an unlock result with the sequence number of its authoritative
     * lock change.
     *
     * @since 4.31
     */
    public UnlockObjectsResult(long timestamp, List<CDOLockDelta> lockDeltas, List<CDOLockState> lockStates, long lockModCount)
    {
      this.timestamp = timestamp;
      this.lockDeltas = lockDeltas;
      this.lockStates = lockStates;
      this.lockModCount = lockModCount;
    }

    public long getTimestamp()
    {
      return timestamp;
    }

    /**
     * Returns the exact per-session sequence number of this unlock change, or
     * zero if the result contains no visible lock change.
     *
     * @since 4.31
     */
    public long getLockModCount()
    {
      return lockModCount;
    }

    /**
     * @since 4.15
     */
    public List<CDOLockDelta> getLockDeltas()
    {
      return lockDeltas;
    }

    /**
     * @since 4.15
     */
    public List<CDOLockState> getLockStates()
    {
      return lockStates;
    }

    @Deprecated
    public UnlockObjectsResult(CDOLockState[] newLockStates, long timestamp)
    {
      throw new UnsupportedOperationException();
    }

    /**
     * @deprecated As of 4.15 use {@link #getLockStates()}.
     */
    @Deprecated
    public CDOLockState[] getNewLockStates()
    {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * A client/server-coordinate range for a collection chunk request.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class ChunkRange
  {
    private final int accessIndex;

    private final int fetchIndex;

    private final int fromIndex;

    private final int toIndex;

    /**
     * Creates a client/server-coordinate range.
     *
     * @param accessIndex
     *          the first client/access index represented by the range
     * @param fetchIndex
     *          the corresponding first server/source index
     * @param fromIndex
     *          the first client/access index to load, inclusive
     * @param toIndex
     *          the last client/access index to load, inclusive
     */
    public ChunkRange(int accessIndex, int fetchIndex, int fromIndex, int toIndex)
    {
      this.accessIndex = accessIndex;
      this.fetchIndex = fetchIndex;
      this.fromIndex = fromIndex;
      this.toIndex = toIndex;
    }

    /**
     * @return the first client/access index represented by the range
     */
    public int getAccessIndex()
    {
      return accessIndex;
    }

    /**
     * @return the corresponding first server/source index
     */
    public int getFetchIndex()
    {
      return fetchIndex;
    }

    /**
     * @return the first client/access index to load, inclusive
     */
    public int getFromIndex()
    {
      return fromIndex;
    }

    /**
     * @return the last client/access index to load, inclusive
     */
    public int getToIndex()
    {
      return toIndex;
    }
  }

  /**
   * The result of changing durable locking for a view.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class ChangeLockAreaResult
  {
    private final String durableLockingID;

    private final long lockModCount;

    public ChangeLockAreaResult(String durableLockingID, long lockModCount)
    {
      this.durableLockingID = durableLockingID;
      this.lockModCount = lockModCount;
    }

    public String getDurableLockingID()
    {
      return durableLockingID;
    }

    public long getLockModCount()
    {
      return lockModCount;
    }
  }

  /**
   * An authoritative lock-state snapshot paired with its sequence baseline.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class LockStateSnapshotResult
  {
    private final long lockModCount;

    private final List<CDOLockState> lockStates;

    public LockStateSnapshotResult(long lockModCount, List<CDOLockState> lockStates)
    {
      this.lockModCount = lockModCount;
      this.lockStates = Collections.unmodifiableList(new ArrayList<>(lockStates));
    }

    public long getLockModCount()
    {
      return lockModCount;
    }

    public List<CDOLockState> getLockStates()
    {
      return lockStates;
    }
  }

  /**
   * A partial lock-state query paired with the session lock-change sequence baseline represented by
   * the queried states. Unlike a lock-state snapshot, this result does not describe the complete
   * session cache.
   *
   * @author Eike Stepper
   * @since 4.31
   */
  public static final class LockStateQueryResult
  {
    private final long lockModCount;

    private final List<CDOLockState> lockStates;

    /**
     * Creates a result for a selective lock-state query.
     *
     * @param lockModCount the session-specific sequence baseline represented by {@code lockStates}
     * @param lockStates the existing lock states found for the query targets
     */
    public LockStateQueryResult(long lockModCount, List<CDOLockState> lockStates)
    {
      this.lockModCount = lockModCount;
      this.lockStates = Collections.unmodifiableList(new ArrayList<>(lockStates));
    }

    /**
     * Returns the session-specific lock-change sequence baseline represented by the queried lock
     * states. This value is not a global lock-manager version.
     *
     * @return the session lock-change sequence baseline
     */
    public long getLockModCount()
    {
      return lockModCount;
    }

    /**
     * Returns the existing lock states among the query targets. Targets with no lock state are
     * omitted, and the returned list is immutable.
     *
     * @return the lock states returned by the selective query
     */
    public List<CDOLockState> getLockStates()
    {
      return lockStates;
    }
  }

  @Deprecated
  public LockObjectsResult lockObjects(List<InternalCDORevision> viewedRevisions, int viewID, CDOBranch viewedBranch, LockType lockType, long timeout)
      throws InterruptedException;

  @Deprecated
  public void unlockObjects(CDOView view, Collection<CDOID> objectIDs, LockType lockType);

  /**
   * @since 4.0
   * @deprecated As of 4.31 use {@link #changeLockArea2(CDOView, boolean)}.
   */
  @Deprecated
  public String changeLockArea(CDOView view, boolean create);

  @Deprecated
  public CommitTransactionResult commitTransaction(int transactionID, String comment, boolean releaseLocks, CDOIDProvider idProvider, CDOCommitData commitData,
      Collection<CDOLob<?>> lobs, OMMonitor monitor);

  @Deprecated
  public CommitTransactionResult commitDelegation(CDOBranch branch, String userID, String comment, CDOCommitData commitData,
      Map<CDOID, EClass> detachedObjectTypes, Collection<CDOLob<?>> lobs, OMMonitor monitor);

  @Deprecated
  public Set<CDOID> loadMergeData(CDORevisionAvailabilityInfo targetInfo, CDORevisionAvailabilityInfo sourceInfo, CDORevisionAvailabilityInfo targetBaseInfo,
      CDORevisionAvailabilityInfo sourceBaseInfo);

  @Deprecated
  public CDOLockState[] getLockStates(int viewID, Collection<CDOID> ids);

  @Deprecated
  public CDOLockState[] getLockStates(int branchID, Collection<CDOID> ids, int depth);

  /**
   * @since 4.15
   * @deprecated As of 4.31 use {@link #getLockStates3(int, Collection, int)}.
   */
  @Deprecated
  public List<CDOLockState> getLockStates2(int branchID, Collection<CDOID> ids, int depth);

  @Deprecated
  public CDOBranchPoint openView(int viewID, boolean readOnly, String durableLockingID);

  @Deprecated
  public void requestChangeCredentials();

  @Deprecated
  public Map<CDORevision, CDOPermission> loadPermissions(InternalCDORevision[] revisions);

  @Deprecated
  public boolean requestUnit(int viewID, CDOID rootID, UnitOpcode opcode, CDORevisionHandler revisionHandler, OMMonitor monitor);

  /**
   * @since 3.0
   * @deprecated As of 4.8 use {@link #sendRemoteMessage(CDORemoteSessionMessage, CDORemoteTopic, List)}.
   */
  @Deprecated
  public Set<Integer> sendRemoteMessage(CDORemoteSessionMessage message, List<CDORemoteSession> recipients);
}
