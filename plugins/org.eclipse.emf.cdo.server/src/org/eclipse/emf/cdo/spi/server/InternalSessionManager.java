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
 *    Christian W. Damus (CEA LIST) - bug 399306
 *    Christian W. Damus (CEA LIST) - bug 418454
 */
package org.eclipse.emf.cdo.spi.server;

import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchChangedEvent.ChangeKind;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.lock.CDOLockChangeInfo;
import org.eclipse.emf.cdo.common.lock.CDOLockOwner;
import org.eclipse.emf.cdo.common.protocol.CDOProtocol.CommitNotificationInfo;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.ISessionManager;
import org.eclipse.emf.cdo.session.remote.CDORemoteSessionMessage;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranch;
import org.eclipse.emf.cdo.spi.server.InternalLockManager.LockChangeReservationSet;

import org.eclipse.net4j.util.concurrent.IExecutorServiceProvider;
import org.eclipse.net4j.util.security.DiffieHellman;
import org.eclipse.net4j.util.security.IAuthenticator;
import org.eclipse.net4j.util.security.IUserManager;

import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * Repository service that owns connected sessions and coordinates their authentication and notification flow. It opens
 * and closes session state, routes repository changes to relevant clients, and delegates user and permission decisions
 * to the configured security services.
 *
 * @author Eike Stepper
 * @since 3.0
 * @noextend This interface is not intended to be extended by clients.
 * @noimplement This interface is not intended to be implemented by clients.
 */
public interface InternalSessionManager extends ISessionManager, IExecutorServiceProvider
{
  @Override
  public InternalRepository getRepository();

  public void setRepository(InternalRepository repository);

  /**
   * @since 4.17
   */
  @Override
  public InternalTopicManager getTopicManager();

  /**
   * @since 4.2
   */
  public DiffieHellman.Server getAuthenticationServer();

  /**
   * @since 4.2
   */
  public void setAuthenticationServer(DiffieHellman.Server authenticationServer);

  /**
   * Initiates the change-credentials protocol with the client and processes the
   * client response to update the user's credentials.
   *
   * @since 4.3
   */
  public void changeUserCredentials(IAuthenticationProtocol sessionProtocol, String userID);

  /**
   * Initiates the administrative reset-credentials protocol with the client and
   * processes the client response to reset the specified {@code userID}'s credentials.
   *
   * @since 4.3
   */
  public void resetUserCredentials(IAuthenticationProtocol sessionProtocol, String userID);

  /**
   * Challenges the connected user to authenticate the connection.
   *
   * @param sessionProtocol the authenticatable session protocol
   * @return the user ID with which the user authenticated herself, or {@code null}
   *         if the server does not require authentication for this connection
   *
   * @throws SecurityException on failure to authenticate
   *
   * @since 4.3
   */
  public String authenticateUser(IAuthenticationProtocol sessionProtocol) throws SecurityException;

  /**
   * @since 4.1
   */
  public IPermissionManager getPermissionManager();

  /**
   * @since 4.1
   */
  public void setPermissionManager(IPermissionManager permissionManager);

  @Override
  public InternalSession[] getSessions();

  @Override
  public InternalSession getSession(int sessionID);

  /**
   * @return Never <code>null</code>
   */
  public InternalSession openSession(ISessionProtocol sessionProtocol);

  /**
   * @return Never <code>null</code>
   * @since 4.14
   */
  public InternalSession openSession(ISessionProtocol protocol, int sessionID);

  /**
   * @return Never <code>null</code>
   * @since 4.23
   */
  public InternalSession openSession(ISessionProtocol protocol, int sessionID, Consumer<InternalSession> sessionInitializer);

  /**
   * @return Never <code>null</code>
   * @since 4.23
   */
  public InternalSession openSession(ISessionProtocol protocol, int sessionID, Consumer<InternalSession> sessionInitializer, byte[] oneTimeLoginToken);

  /**
   * Opens a session with an optional recovery token that authorizes replacement of the exact session incarnation to
   * which the token belongs.
   *
   * @param protocol the session protocol, or {@code null} for an embedded session
   * @param sessionID the requested session ID, or {@code 0} to allocate a new ID
   * @param sessionInitializer the initializer, or {@code null}
   * @param oneTimeLoginToken the one-time login token, or {@code null}
   * @param recoveryToken the recovery token, or {@code null}
   * @return the opened session
   * @since 4.28
   */
  public InternalSession openSession(ISessionProtocol protocol, int sessionID, Consumer<InternalSession> sessionInitializer, byte[] oneTimeLoginToken,
      byte[] recoveryToken);

  /**
   * Returns the recovery token associated with an active session.
   *
   * @param session the session
   * @return a copy of the recovery token, or {@code null} if the session has no token
   * @since 4.28
   */
  public byte[] getRecoveryToken(InternalSession session);

  /**
   * @since 4.23
   */
  public byte[] generateOneTimeLoginToken();

  public void sessionClosed(InternalSession session);

  /**
   * Removes a session and optionally retains its recovery credential for the bounded transport-recovery window.
   *
   * @param session the session being removed
   * @param recoverable whether the removal was caused by an unexpected transport loss
   * @since 4.28
   */
  public void sessionClosed(InternalSession session, boolean recoverable);

  /**
   * @since 4.5
   */
  public void openedOnClientSide(InternalSession session);

  public void sendRepositoryTypeNotification(CDOCommonRepository.Type oldType, CDOCommonRepository.Type newType);

  /**
   * @since 4.1
   */
  public void sendRepositoryStateNotification(CDOCommonRepository.State oldState, CDOCommonRepository.State newState, CDOID rootResourceID);

  /**
   * @since 4.15
   */
  public void sendBranchNotification(InternalSession sender, ChangeKind changeKind, CDOBranch... branches);

  /**
   * @since 4.10
   */
  public void sendTagNotification(InternalSession sender, int modCount, String oldName, String newName, CDOBranchPoint branchPoint);

  /**
   * @since 4.3
   */
  public void sendCommitNotification(CommitNotificationInfo info);

  /**
   * @since 4.27
   */
  public void sendCommitNotification(CommitNotificationInfo info, InternalLockManager.LockChangeReservationSet reservation);

  /**
   * @since 4.1
   */
  public void sendLockNotification(InternalSession sender, CDOLockChangeInfo lockChangeInfo);

  /**
   * @since 4.27
   */
  public void sendLockNotification(InternalSession sender, CDOLockChangeInfo lockChangeInfo, InternalLockManager.LockChangeReservationSet reservation);

  /**
   * @since 4.19
   */
  public void sendLockOwnerRemappedNotification(InternalSession sender, CDOBranch branch, CDOLockOwner oldOwner, CDOLockOwner newOwner);

  /**
   * @since 4.27
   */
  public void sendLockOwnerRemappedNotification(InternalSession session, CDOBranch branch, CDOLockOwner oldOwner, CDOLockOwner newOwner,
      LockChangeReservationSet reservation);

  public void sendRemoteSessionNotification(InternalSession sender, byte opcode);

  /**
   * @since 4.17
   */
  public void sendRemoteSessionNotification(InternalSession sender, Collection<InternalSession> recipients, InternalTopic topic, byte opcode);

  public List<Integer> sendRemoteMessageNotification(InternalSession sender, CDORemoteSessionMessage message, int[] recipients);

  /**
   * @since 4.17
   */
  public List<Integer> sendRemoteMessageNotification(InternalSession sender, CDORemoteSessionMessage message, InternalTopic topic);

  /**
   * @since 4.1
   * @deprecated As of 4.2 use {@link #getAuthenticator()}
   */
  @Deprecated
  public IUserManager getUserManager();

  /**
   * @deprecated As of 4.2 use {@link #setAuthenticator(IAuthenticator)}
   */
  @Deprecated
  public void setUserManager(IUserManager userManager);

  /**
   * @deprecated use
   *             {@link #sendRepositoryStateNotification(org.eclipse.emf.cdo.common.CDOCommonRepository.State, org.eclipse.emf.cdo.common.CDOCommonRepository.State, CDOID)}
   *             instead
   */
  @Deprecated
  public void sendRepositoryStateNotification(CDOCommonRepository.State oldState, CDOCommonRepository.State newState);

  /**
   * @deprecated As of 4.3 use {@link #sendBranchNotification(InternalSession, InternalCDOBranch, ChangeKind)}.
   */
  @Deprecated
  public void sendBranchNotification(InternalSession sender, InternalCDOBranch branch);

  /**
   * @since 4.3
   * @deprecated As of 4.15 use {@link #sendBranchNotification(InternalSession, ChangeKind, CDOBranch...)}.
   */
  @Deprecated
  public void sendBranchNotification(InternalSession sender, InternalCDOBranch branch, ChangeKind changeKind);

  /**
   * @deprecated As of 4.2 use {@link #sendCommitNotification(InternalSession, CDOCommitInfo, boolean)}.
   */
  @Deprecated
  public void sendCommitNotification(InternalSession sender, CDOCommitInfo commitInfo);

  /**
   * @since 4.2
   * @deprecated As of 4.3 use {@link #sendCommitNotification(ISessionProtocol.CommitNotificationInfo)}.
   */
  @Deprecated
  public void sendCommitNotification(InternalSession sender, CDOCommitInfo commitInfo, boolean clearResourcePathCache);
}
