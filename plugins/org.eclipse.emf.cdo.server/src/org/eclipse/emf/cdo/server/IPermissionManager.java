/*
 * Copyright (c) 2012, 2013, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.server;

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.security.CDOPermission;

import java.util.Set;

/**
 * Provides the protection level of {@link CDORevision revisions} in the context of a specific user.
 *
 * @author Eike Stepper
 * @since 4.1
 * @noextend This interface is not intended to be extended by clients.
 * @noimplement This interface is not intended to be implemented by clients.
 */
public interface IPermissionManager
{
  /**
   * @deprecated As of 4.2 call {@link #getPermission(CDORevision, CDOBranchPoint, ISession)}.
   */
  @Deprecated
  public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID);

  /**
   * @since 4.2
   */
  public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session);

  /**
   * @since 4.3
   */
  public boolean hasAnyRule(ISession session, Set<? extends Object> rules);

  /**
   * Validates a user ID that has already been authenticated by the caller. This check is independent of any retained
   * permission state and may be invoked for every authenticated request.
   * <p>
   * The default implementation does nothing so existing permission managers remain compatible. Implementations may
   * reject unknown, locked, or otherwise unacceptable users by throwing a {@link SecurityException}.
   *
   * @param userID the opaque user ID to validate
   * @throws SecurityException if the user ID is not currently acceptable
   * @since 4.27
   */
  public default void validateUserID(String userID)
  {
  }

  /**
   * Authorizes a CDO session to execute a delegated commit under a user ID.
   * <p>
   * The default implementation accepts delegation only to the authenticated session identity. A user ID is not
   * considered authenticated merely because it is present on a session; the repository must have a session
   * authenticator configured. The built-in security manager allows its administrators to delegate to another
   * validated user. Other permission managers can override this method when they have an equivalent trusted
   * service-identity policy.
   *
   * @param session the session that sent the delegated commit
   * @param userID the user ID under which the commit is requested
   * @throws SecurityException if the session is not authenticated or is not authorized to delegate as the user ID
   * @since 4.27
   */
  public default void authorizeCommitDelegation(ISession session, String userID)
  {
    if (!session.getRepository().isAuthenticating() && !session.getRepository().isAuthorizing())
    {
      return;
    }

    String sessionUserID = session.getUserID();
    if (sessionUserID == null //
        || !sessionUserID.equals(userID) //
        || IRepository.SYSTEM_USER_ID.equals(sessionUserID) //
        || userID == null //
        || IRepository.SYSTEM_USER_ID.equals(userID) //
        || session.getRepository().getSessionManager().getAuthenticator() == null)
    {
      throw new SecurityException("Access denied"); //$NON-NLS-1$
    }

    validateUserID(sessionUserID);
    validateUserID(userID);
  }

  /**
   * Retains resource-associated security state for a user ID used by a session without a corresponding authenticated
   * CDO protocol session. Implementations that associate permission state with session lifecycle should acquire the
   * same state here that they acquire when a normal CDO session is opened. Identity acceptance is handled separately
   * by {@link #validateUserID(String)}.
   * <p>
   * The default implementation does nothing so existing permission managers that derive all state directly from the
   * supplied session remain compatible.
   *
   * @param userID the opaque user ID to retain
   * @since 4.27
   */
  public default void retainUserID(String userID)
  {
  }

  /**
   * Releases security state previously acquired through {@link #retainUserID(String)}. Each successful retain call is
   * paired with exactly one release call when the user is no longer active.
   * <p>
   * The default implementation does nothing so existing permission managers remain compatible.
   *
   * @param userID the opaque user ID to release
   * @since 4.27
   */
  public default void releaseUserID(String userID)
  {
  }
}
