/*
 * Copyright (c) 2010-2012, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 *    Simon McDuff - bug 201266
 *    Simon McDuff - bug 213402
 *    Andre Dietisheim - bug 256649
 */
package org.eclipse.emf.cdo.server.internal.net4j.protocol;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.protocol.CDOProtocolConstants;
import org.eclipse.emf.cdo.internal.server.TransactionCommitContext;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalTransaction;

import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

/**
 * @author Eike Stepper
 */
public class CommitDelegationIndication extends CommitTransactionIndication
{
  private InternalTransaction transaction;

  private String userID;

  private IPermissionManager permissionManager;

  private boolean userIDRetained;

  public CommitDelegationIndication(CDOServerProtocol protocol)
  {
    super(protocol, CDOProtocolConstants.SIGNAL_COMMIT_DELEGATION);
  }

  @Override
  protected void initializeCommitContext(CDODataInput in) throws Exception
  {
    InternalSession session = getSession();

    CDOBranch branch = in.readCDOBranch();
    userID = in.readString();
    permissionManager = session.getManager().getPermissionManager();

    authorizeCommitDelegation(session);

    if (permissionManager != null)
    {
      permissionManager.retainUserID(userID);
      userIDRetained = true;
    }

    transaction = session.withUserID(userID, () -> session.openTransaction(InternalSession.TEMP_VIEW_ID, branch.getHead()));
    commitContext = new TransactionCommitContext(transaction)
    {
      @Override
      public String getUserID()
      {
        return userID;
      }
    };
  }

  @Override
  protected void indicatingReadAfterInitialization(CDODataInput in, OMMonitor monitor) throws Exception
  {
    getSession().withUserID(userID, () -> {
      try
      {
        super.indicatingReadAfterInitialization(in, monitor);
      }
      catch (Exception ex)
      {
        throw WrappedException.wrap(ex);
      }

      return null;
    });
  }

  @Override
  protected void indicatingCommit(CDODataInput in, OMMonitor monitor)
  {
    getSession().withUserID(userID, () -> {
      super.indicatingCommit(in, monitor);
      return null;
    });
  }

  @Override
  protected void responding(CDODataOutput out, OMMonitor monitor) throws Exception
  {
    try
    {
      getSession().withUserID(userID, () -> {
        try
        {
          super.responding(out, monitor);
        }
        catch (Exception ex)
        {
          throw WrappedException.wrap(ex);
        }

        return null;
      });
    }
    finally
    {
      cleanup();
    }
  }

  @Override
  protected void indicatingFailed()
  {
    try
    {
      if (transaction == null)
      {
        super.indicatingFailed();
      }
      else
      {
        getSession().withUserID(userID, () -> {
          super.indicatingFailed();
          return null;
        });
      }
    }
    finally
    {
      cleanup();
    }
  }

  private void cleanup()
  {
    try
    {
      if (transaction != null)
      {
        InternalTransaction currentTransaction = transaction;
        transaction = null;

        getSession().withUserID(userID, () -> {
          currentTransaction.close();
          return null;
        });
      }
    }
    finally
    {
      if (userIDRetained)
      {
        userIDRetained = false;
        permissionManager.releaseUserID(userID);
      }
    }
  }

  private void authorizeCommitDelegation(InternalSession session)
  {
    boolean authenticated = session.getManager().getAuthenticator() != null;
    if (!authenticated && permissionManager == null)
    {
      return;
    }

    String sessionUserID = session.getUserID();
    if (IRepository.SYSTEM_USER_ID.equals(sessionUserID) || IRepository.SYSTEM_USER_ID.equals(userID))
    {
      throw new SecurityException("Access denied"); //$NON-NLS-1$
    }

    if (permissionManager != null)
    {
      permissionManager.authorizeCommitDelegation(session, userID);
      return;
    }

    boolean sameUserID = sessionUserID == null ? userID == null : sessionUserID.equals(userID);
    if (!sameUserID || userID != null && !authenticated || userID == null && authenticated)
    {
      throw new SecurityException("Access denied"); //$NON-NLS-1$
    }
  }
}
