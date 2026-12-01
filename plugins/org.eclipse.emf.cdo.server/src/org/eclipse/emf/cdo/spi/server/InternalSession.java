/*
 * Copyright (c) 2009-2013, 2015, 2016, 2019-2022, 2024-2026 Eike Stepper (Loehne, Germany) and others.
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

import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.CDOCommonSession;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchChangedEvent.ChangeKind;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDProvider;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.lock.CDOLockState;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol.CommitNotificationInfo;
import org.eclipse.emf.cdo.common.revision.CDOCollectionLoadingConfig;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.security.CDOPermissionProvider;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.session.remote.CDORemoteSessionMessage;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranch;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;

import org.eclipse.net4j.util.collection.Entity;
import org.eclipse.net4j.util.concurrent.IExecutorServiceProvider;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Server representation of one connected client session. It owns that client's views and protocol, supplies ID and
 * permission context for requests, and projects repository notifications—including ordered lock changes—into the
 * state visible to that client.
 *
 * @author Eike Stepper
 * @since 4.3
 * @noextend This interface is not intended to be extended by clients.
 * @noimplement This interface is not intended to be implemented by clients.
 */
public interface InternalSession
    extends ISession, CDOIDProvider, CDOPermissionProvider, CDOCommonSession.Options, IExecutorServiceProvider, Entity.Store.Provider
{
  public static final int TEMP_VIEW_ID = 0;

  /**
   * Selects a thread-local user ID holder for protocol-free sessions constructed synchronously inside the current
   * lexical scope. The flag is intended for infrastructure that deliberately shares one protocol-free session across
   * concurrent request threads; ordinary sessions continue to use their existing session-wide user ID.
   *
   * @since 4.27
   */
  public static final ThreadLocal<Boolean> CREATE_THREAD_LOCAL_USER_ID_HOLDER = new ThreadLocal<>();

  /**
   * Executes an operation while marking protocol-free session construction on the current thread to use a
   * thread-local user ID holder.
   * <p>
   * The previous flag value is restored even if the operation fails. Nested scopes are supported and restore the
   * enclosing scope's value.
   *
   * @param <T> the operation's result type
   * @param supplier the operation to execute synchronously
   * @return the operation's result
   * @throws NullPointerException if {@code supplier} is {@code null}
   * @since 4.27
   */
  public static <T> T withThreadLocalUserIDHolder(Supplier<T> supplier)
  {
    Objects.requireNonNull(supplier, "supplier"); //$NON-NLS-1$
    Boolean previous = CREATE_THREAD_LOCAL_USER_ID_HOLDER.get();
    CREATE_THREAD_LOCAL_USER_ID_HOLDER.set(Boolean.TRUE);

    try
    {
      return supplier.get();
    }
    finally
    {
      if (previous == null)
      {
        CREATE_THREAD_LOCAL_USER_ID_HOLDER.remove();
      }
      else
      {
        CREATE_THREAD_LOCAL_USER_ID_HOLDER.set(previous);
      }
    }
  }

  @Override
  public InternalSessionManager getManager();

  /**
   * @since 4.13
   */
  @Override
  public InternalRepository getRepository();

  /**
   * @since 4.2
   */
  public void setUserID(String userID);

  /**
   * Executes an operation with a temporary user ID visible through this session on the current thread. The session's
   * configured user ID is not changed, and the temporary identity is not inherited by other threads.
   * <p>
   * Nested scopes restore the enclosing identity, and the configured identity is restored even if the operation fails.
   * A {@code null} user ID is a valid scoped identity.
   *
   * @param <T> the operation's result type
   * @param userID the temporary user ID, or {@code null}
   * @param supplier the operation to execute synchronously
   * @return the operation's result
   * @throws NullPointerException if {@code supplier} is {@code null}
   * @since 4.27
   */
  public <T> T withUserID(String userID, Supplier<T> supplier);

  /**
   * Returns the complete modern collection-loading configuration snapshot.
   *
   * @return the configuration, or {@code null}
   * @since 4.27
   */
  public CDOCollectionLoadingConfig getCollectionLoadingConfig();

  /**
   * Replaces the complete modern collection-loading configuration snapshot.
   *
   * @param config the configuration, or {@code null} to disable modern partial collection loading
   * @since 4.27
   */
  public void setCollectionLoadingConfig(CDOCollectionLoadingConfig config);

  /**
   * @since 4.12
   */
  public void setOpeningTime(long openingTime);

  /**
   * @since 4.5
   */
  public long getFirstUpdateTime();

  /**
   * @since 4.5
   */
  public void setFirstUpdateTime(long firstUpdateTime);

  /**
   * @since 4.5
   */
  public boolean isOpenOnClientSide();

  /**
   * @since 4.5
   */
  public void setOpenOnClientSide();

  @Override
  public InternalView[] getViews();

  @Override
  public InternalView getView(int viewID);

  @Override
  public InternalView openView(int viewID, CDOBranchPoint branchPoint);

  /**
   * @since 4.19
   */
  @Override
  public InternalView openView(int viewID, CDOBranchPoint branchPoint, String durableLockingID);

  @Override
  public InternalTransaction openTransaction(int viewID, CDOBranchPoint branchPoint);

  /**
   * @since 4.19
   */
  @Override
  public InternalTransaction openTransaction(int viewID, CDOBranchPoint branchPoint, String durableLockingID);

  /**
   * @since 4.15
   */
  public void viewClosed(InternalView view, boolean inverse);

  public void setSubscribed(boolean subscribed);

  public void collectContainedRevisions(InternalCDORevision revision, CDOBranchPoint branchPoint, int referenceChunk, Set<CDOID> revisions,
      List<CDORevision> additionalRevisions);

  public void sendRepositoryTypeNotification(CDOCommonRepository.Type oldType, CDOCommonRepository.Type newType) throws Exception;

  /**
   * @since 4.1
   */
  public void sendRepositoryStateNotification(CDOCommonRepository.State oldState, CDOCommonRepository.State newState, CDOID rootResourceID) throws Exception;

  /**
   * @since 4.15
   */
  public void sendBranchNotification(ChangeKind changeKind, CDOBranch... branches) throws Exception;

  /**
   * @since 4.10
   */
  public void sendTagNotification(int modCount, String oldName, String newName, CDOBranchPoint branchPoint) throws Exception;

  /**
   * @since 4.3
   */
  public void sendCommitNotification(CommitNotificationInfo info) throws Exception;

  /**
   * @since 4.17
   */
  public void sendRemoteSessionNotification(InternalSession sender, InternalTopic topic, byte opcode) throws Exception;

  /**
   * @since 4.17
   */
  public void sendRemoteMessageNotification(InternalSession sender, InternalTopic topic, CDORemoteSessionMessage message) throws Exception;

  /**
   * @since 4.1
   */
  public void sendLockNotification(CDOLockChangeInfo lockChangeInfo) throws Exception;

  /**
   * Sends an owner remap with the sequence number assigned to this exact
   * change for this session.
   *
   * @since 4.27
   */
  public void sendLockOwnerRemappedNotification(CDOBranch branch, CDOLockOwner oldOwner, CDOLockOwner newOwner, long lockModCount) throws Exception;

  /**
   * Returns the last lock modification count assigned to this server session.
   *
   * @since 4.27
   */
  public long getLockModCount();

  /**
   * Sets the initial lock-change sequence number when a server session is reconnected.
   *
   * @since 4.27
   */
  public void setLockModCountBaseline(long lockModCount);

  /**
   * Reserves this session's place in the lock-change notification sequence.
   *
   * @param forceFull whether the resulting notification must contain the full change
   * @return the reservation, or {@code null} if this session is closed
   * @since 4.27
   */
  public LockChangeReservation reserveLockChange(boolean forceFull);

  /**
   * Returns whether all reserved lock changes for this session have completed.
   *
   * @since 4.27
   */
  public boolean isLockChangesQuiescent();

  /**
   * Waits until all reserved lock changes for this session have completed.
   *
   * @since 4.27
   */
  public void awaitLockChangesQuiescent();

  /**
   * Returns whether a lock state belongs in a snapshot for this session.
   *
   * @since 4.27
   */
  public boolean isLockStateRelevantForSnapshot(CDOLockState state);

  /**
   * Sends the visible result of a reserved lock change with its assigned sequence number.
   *
   * @since 4.27
   */
  public void sendLockNotification(LockChangeResult result) throws Exception;

  /**
   * Represents a position reserved in this session's lock-change sequence. The reservation
   * captures the notification context when it is created, so completing it later preserves
   * recipient-specific projection and ordering even if the session's views change meanwhile.
   *
   * @author Eike Stepper
   * @since 4.27
   */
  public interface LockChangeReservation
  {
    /**
     * Makes the reserved position ready with the lock change that linearized at that position.
     * A later ready reservation cannot overtake an earlier pending reservation.
     *
     * @param info the lock change to project for this session
     */
    public void complete(CDOLockChangeInfo info);

    /**
     * Cancels this position because its lock change did not complete. Cancellation preserves
     * the sequence of subsequent relevant changes without assigning a count to this position.
     */
    public void cancel();

    /**
     * Waits until this position has been resolved and returns its session-specific result.
     *
     * @return the assigned count and visible projection, or a result with no visible change
     */
    public LockChangeResult awaitResult();
  }

  /**
   * The session-specific result of a completed lock-change reservation. A zero count or a
   * {@code null} change info means that the change was not visible to this session. A
   * {@code null} filtered ID set means the complete change info should be sent; otherwise the
   * set identifies the subset of lock IDs included in the projection.
   *
   * @author Eike Stepper
   * @since 4.27
   */
  public interface LockChangeResult
  {
    /**
     * Returns the exact sequence count assigned to this reservation, or zero when it was
     * cancelled or irrelevant to this session.
     */
    public long getLockModCount();

    /**
     * Returns the projected lock change, or {@code null} when the change is not visible.
     */
    public CDOLockChangeInfo getLockChangeInfo();

    /**
     * Returns the projected lock IDs, or {@code null} when the complete change is visible.
     */
    public Set<CDOID> getFilteredIDs();
  }

  /**
   * @deprecated As of 4.15 use {@link #viewClosed(InternalView, boolean)}.
   */
  @Deprecated
  public void viewClosed(InternalView view);

  /**
   * @deprecated use
   *             {@link #sendRepositoryStateNotification(org.eclipse.emf.cdo.common.CDOCommonRepository.State, org.eclipse.emf.cdo.common.CDOCommonRepository.State, CDOID)}
   *             instead
   */
  @Deprecated
  public void sendRepositoryStateNotification(CDOCommonRepository.State oldState, CDOCommonRepository.State newState) throws Exception;

  /**
   * @deprecated As of 4.3 use {@link #sendBranchNotification(InternalCDOBranch, ChangeKind)}.
   */
  @Deprecated
  public void sendBranchNotification(InternalCDOBranch branch) throws Exception;

  /**
   * @since 4.3
   * @deprecated As of 4.15 use {@link #sendBranchNotification(ChangeKind, CDOBranch...)}.
   */
  @Deprecated
  public void sendBranchNotification(InternalCDOBranch branch, ChangeKind changeKind) throws Exception;

  /**
   * @deprecated As of 4.2 use {@link #sendCommitNotification(CDOCommitInfo, boolean)}.
   */
  @Deprecated
  public void sendCommitNotification(CDOCommitInfo commitInfo) throws Exception;

  /**
   * @since 4.2
   * @deprecated As of 4.3 use {@link #sendCommitNotification(CommitNotificationInfo)}.
   */
  @Deprecated
  public void sendCommitNotification(CDOCommitInfo commitInfo, boolean clearResourcePathCache) throws Exception;

  /**
   *@deprecated As of 4.8 use {@link #sendRemoteSessionNotification(InternalSession, InternalTopic, byte)}.
   */
  @Deprecated
  public void sendRemoteSessionNotification(InternalSession sender, byte opcode) throws Exception;

  /**
   * @deprecated As of 4.8 use {@link #sendRemoteMessageNotification(InternalSession, InternalTopic, CDORemoteSessionMessage)}.
   */
  @Deprecated
  public void sendRemoteMessageNotification(InternalSession sender, CDORemoteSessionMessage message) throws Exception;

  /**
   * @since 4.19
   * @deprecated As of 4.27 use {@link #sendLockOwnerRemappedNotification(CDOBranch, CDOLockOwner, CDOLockOwner, long)}.
   */
  @Deprecated
  public void sendLockOwnerRemappedNotification(CDOBranch branch, CDOLockOwner oldOwner, CDOLockOwner newOwner) throws Exception;
}
