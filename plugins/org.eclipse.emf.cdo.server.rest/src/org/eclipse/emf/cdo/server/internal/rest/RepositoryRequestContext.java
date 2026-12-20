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

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchManager;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoManager;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config;
import org.eclipse.emf.cdo.common.revision.CDORevisionManager.Request.Config.LookupMode;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.spi.common.id.InternalCDOIDObject;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalTransaction;
import org.eclipse.emf.cdo.spi.server.InternalView;
import org.eclipse.emf.cdo.spi.server.PooledViews;

import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import org.eclipse.emf.ecore.EStructuralFeature;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Borrows the repository context's long-lived session for one request. It captures a branch point before loading any
 * revisions, binds the shared session to the current thread for store access, and owns only request-specific views and
 * thread-local resources.
 *
 * @author Eike Stepper
 */
final class RepositoryRequestContext implements CDORevisionProvider, AutoCloseable
{
  private final RepositoryContext.Lease lease;

  private final CDOBranch branch;

  private final CDOBranchPoint branchPoint;

  private final boolean historical;

  private final CDORestConfiguration configuration;

  private final Config revisionConfig;

  private final RestWorkBudget workBudget;

  private final Map<RevisionLookupKey, InternalCDORevision> revisions;

  private final String previousUserID;

  private final RepositoryContext.UserIDLease userIDLease;

  private final Map<CDOID, CDOPermission> permissions = new HashMap<>();

  private InternalTransaction transaction;

  private RepositoryRequestContext(RepositoryContext.Lease lease, CDOBranch branch, CDOBranchPoint branchPoint, boolean historical,
      CDORestConfiguration configuration, String previousUserID, RepositoryContext.UserIDLease userIDLease, RestWorkBudget workBudget, boolean cacheRevisions)
  {
    this.lease = lease;
    this.branch = branch;
    this.branchPoint = branchPoint;
    this.historical = historical;
    this.configuration = configuration;
    this.previousUserID = previousUserID;
    this.userIDLease = userIDLease;
    revisionConfig = new Config(LookupMode.CACHE_THEN_LOADER, CDORevision.DEPTH_NONE, false, configuration.getRevisionReferenceChunk());
    this.workBudget = workBudget;
    revisions = cacheRevisions ? new HashMap<>() : null;
  }

  public InternalRepository getRepository()
  {
    return lease.getRepository();
  }

  public InternalSession getSession()
  {
    return lease.getSession();
  }

  public CDOBranch getBranch()
  {
    return branch;
  }

  public CDOBranchPoint getBranchPoint()
  {
    return branchPoint;
  }

  public CDORestConfiguration getConfiguration()
  {
    return configuration;
  }

  public RestWorkBudget getWorkBudget()
  {
    return workBudget;
  }

  @Override
  public InternalCDORevision getRevision(CDOID id)
  {
    return getRevision(id, branchPoint);
  }

  /**
   * Resolves a revision at an explicit branch point using this request's revision cache.
   *
   * @param id the persistent object identity
   * @param requestedBranchPoint the branch point at which the revision is requested
   * @return the revision visible at the branch point, or {@code null} if no revision exists
   */
  public InternalCDORevision getRevision(CDOID id, CDOBranchPoint requestedBranchPoint)
  {
    RevisionLookupKey key = revisions == null ? null : new RevisionLookupKey(id, requestedBranchPoint.getBranch().getID(), requestedBranchPoint.getTimeStamp());

    if (revisions != null && revisions.containsKey(key))
    {
      return revisions.get(key);
    }

    InternalRepository repository = getRepository();

    // Some stores cannot query object ID families that they do not support.
    if (id instanceof InternalCDOIDObject //
        && !repository.getObjectIDTypes().contains(((InternalCDOIDObject)id).getSubType()))
    {
      if (revisions != null)
      {
        revisions.put(key, null);
      }

      return null;
    }

    CDORevision revision = repository.getRevisionManager().getRevision(id, requestedBranchPoint, revisionConfig);
    InternalCDORevision result = (InternalCDORevision)revision;

    if (revisions != null)
    {
      revisions.put(key, result);
    }

    return result;
  }

  public CDOPermission getPermission(InternalCDORevision revision)
  {
    CDOID id = revision.getID();

    CDOPermission permission = permissions.get(id);
    if (permission == null)
    {
      permission = lease.getSession().getPermission(revision, branchPoint);
      if (permission == null)
      {
        throw new CDORestException(500, "permission-unavailable", "The repository did not return a permission for the requested revision."); //$NON-NLS-1$
      }

      permissions.put(id, permission);
    }

    return permission;
  }

  public CDOPermission getPermission(InternalCDORevision revision, CDOBranchPoint securityContext)
  {
    CDOPermission permission = lease.getSession().getPermission(revision, securityContext);
    if (permission == null)
    {
      throw new CDORestException(500, "permission-unavailable", "The repository did not return a permission for the requested revision."); //$NON-NLS-1$
    }

    return permission;
  }

  public InternalCDORevision resolveResourcePath(String path)
  {
    if (path == null || path.isEmpty() || "/".equals(path))
    {
      return resolveResourcePath(List.of());
    }

    if (!path.startsWith("/"))
    {
      throw new CDORestException(400, "invalid-resource-path", "Resource paths must be absolute.");
    }

    return resolveResourcePath(List.of(path.substring(1).split("/", -1)));
  }

  public InternalCDORevision resolveResourcePath(List<String> segments)
  {
    for (String segment : segments)
    {
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment))
      {
        throw new CDORestException(400, "invalid-resource-path", "Resource paths must not contain empty, '.' or '..' segments.");
      }
    }

    CDOID rootID = getRepository().getRootResourceID();
    InternalCDORevision node = getRevision(rootID);
    if (node == null)
    {
      return null;
    }

    getPermission(node);

    if (segments.isEmpty())
    {
      return node;
    }

    for (String segment : segments)
    {
      boolean rootResource = rootID.equals(node.getID());
      if (!rootResource && !node.isResourceFolder())
      {
        return null;
      }

      EStructuralFeature nodesFeature = node.getEClass().getEStructuralFeature(rootResource ? "contents" : "nodes");
      if (nodesFeature == null || !nodesFeature.isMany())
      {
        throw new CDORestException(500, "invalid-resource-folder", "The repository resource folder has no node collection.");
      }

      int size = node.data().size(nodesFeature);
      InternalCDORevision child = null;

      int chunkSize = configuration.getRevisionReferenceChunk();
      if (chunkSize == CDORevision.UNCHUNKED)
      {
        chunkSize = Math.max(1, size);
      }

      for (int start = 0; start < size;)
      {
        int end = (int)Math.min(size, (long)start + chunkSize);
        getRepository().ensureChunk(node, nodesFeature, start, end);

        CDOList nodes = node.data().getListOrNull(nodesFeature);
        if (nodes == null)
        {
          throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
        }

        for (int i = start; i < end; i++)
        {
          if (!nodes.isLoadedAt(i))
          {
            throw new CDORestException(500, "revision-not-loaded", "The repository did not load a resource namespace slice.");
          }

          Object value = nodes.get(i, false);
          if (value instanceof CDOID)
          {
            InternalCDORevision candidate = getRevision((CDOID)value);
            if (candidate != null)
            {
              getPermission(candidate);

              if (segment.equals(candidate.getResourceNodeName()))
              {
                child = candidate;
                break;
              }
            }
          }
        }

        if (child != null)
        {
          break;
        }

        start = end;
      }

      node = child;
      if (node == null)
      {
        return null;
      }
    }

    return node;
  }

  public InternalTransaction openTransaction()
  {
    if (transaction == null)
    {
      if (historical)
      {
        throw new CDORestException(400, "historical-write", "Graph modifications must target the current branch head.");
      }

      PooledViews pooledViews = lease.getPooledViews();
      transaction = pooledViews.openTransaction(branch.getHead());
    }

    return transaction;
  }

  public InternalView openQueryView()
  {
    return (InternalView)lease.getPooledViews().openView(branchPoint);
  }

  public void closeTransaction()
  {
    if (transaction != null)
    {
      InternalTransaction closingTransaction = transaction;
      transaction = null;
      LifecycleUtil.deactivate(closingTransaction);
    }
  }

  @Override
  public void close()
  {
    try
    {
      closeTransaction();
    }
    finally
    {
      try
      {
        StoreThreadLocal.release();
      }
      finally
      {
        try
        {
          lease.getSession().setUserID(previousUserID);
        }
        finally
        {
          try
          {
            userIDLease.close();
          }
          finally
          {
            lease.close();
          }
        }
      }
    }
  }

  private static RepositoryRequestContext open(RepositoryContext.Lease lease, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager, CDORestConfiguration configuration, RestWorkBudget workBudget, boolean cacheRevisions)
  {
    InternalSession session = lease.getSession();

    boolean threadLocalBound = false;
    boolean userIDBound = false;
    boolean opened = false;

    String previousUserID = session.getUserID();
    RepositoryContext.UserIDLease userIDLease = null;

    try
    {
      session.setUserID(userID);
      userIDBound = true;
      userIDLease = lease.retainUserID(userID, permissionManager);

      if (StoreThreadLocal.hasSession())
      {
        throw new IllegalStateException("A CDO store session is already associated with this request thread"); //$NON-NLS-1$
      }

      StoreThreadLocal.setSession(session);
      threadLocalBound = true;

      InternalRepository repository = session.getRepository();
      CDOBranchManager branchManager = repository.getBranchManager();
      CDOBranch branch = branchName == null ? branchManager.getMainBranch() : branchManager.getBranch(branchName);
      if (branch == null)
      {
        throw new CDORestException(404, "unknown-branch", "The requested branch does not exist.");
      }

      if (timeStamp != null && !repository.isSupportingAudits())
      {
        throw new CDORestException(501, "auditing-unavailable", "Historical reads require an auditing repository.");
      }

      CDOBranchPoint head = currentHead(repository, branch);
      if (timeStamp != null && (timeStamp.longValue() < 0 || timeStamp.longValue() > head.getTimeStamp()))
      {
        throw new CDORestException(400, "invalid-timestamp", "The requested timestamp is outside the selected branch's history.");
      }

      CDOBranchPoint branchPoint = timeStamp == null ? head : branch.getPoint(timeStamp.longValue());
      RepositoryRequestContext context = new RepositoryRequestContext(lease, branch, branchPoint, //
          !branchPoint.equals(head), configuration, previousUserID, userIDLease, workBudget, cacheRevisions);

      opened = true;
      return context;
    }
    catch (CDORestException ex)
    {
      throw ex;
    }
    catch (SecurityException ex)
    {
      throw new CDORestException(403, "repository-access-denied", "The authenticated identity is not authorized for this repository."); //$NON-NLS-1$
    }
    catch (RuntimeException ex)
    {
      throw new CDORestException(500, "repository-unavailable", "The repository could not resolve the requested revision state.");
    }
    finally
    {
      if (!opened)
      {
        try
        {
          if (threadLocalBound)
          {
            StoreThreadLocal.release();
          }
        }
        finally
        {
          try
          {
            if (userIDBound)
            {
              session.setUserID(previousUserID);
            }
          }
          finally
          {
            try
            {
              if (userIDLease != null)
              {
                userIDLease.close();
              }
            }
            finally
            {
              lease.close();
            }
          }
        }
      }
    }
  }

  /**
   * Captures a branch head using the repository's persisted last commit when auditing is available.
   *
   * @param repository the repository providing branch history
   * @param branch the branch whose current stable point is required
   * @return the branch head, with a concrete timestamp when auditing is supported
   */
  public static CDOBranchPoint currentHead(InternalRepository repository, CDOBranch branch)
  {
    if (!repository.isSupportingAudits())
    {
      return branch.getHead();
    }

    CDOCommitInfoManager commitInfoManager = repository.getCommitInfoManager();

    long lastCommit = commitInfoManager.getLastCommitOfBranch(branch, true);
    if (lastCommit != CDOBranchPoint.UNSPECIFIED_DATE)
    {
      return branch.getPoint(lastCommit);
    }

    CDOBranchPoint base = branch.getBase();
    return base.getBranch() == null ? branch.getHead() : branch.getPoint(base.getTimeStamp());
  }

  public static RepositoryRequestContext open(RepositoryContext.Lease lease, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager, CDORestConfiguration configuration)
  {
    return open(lease, branchName, timeStamp, userID, permissionManager, configuration, new RestWorkBudget(configuration.getMaxProcessingWork()), false);
  }

  public static RepositoryRequestContext open(RepositoryContext.Lease lease, String branchName, Long timeStamp, String userID,
      IPermissionManager permissionManager, CDORestConfiguration configuration, RestWorkBudget workBudget)
  {
    return open(lease, branchName, timeStamp, userID, permissionManager, configuration, workBudget, true);
  }

  /**
   * Identifies a persisted revision lookup at one repository snapshot.
   *
   * @author Eike Stepper
   */
  private static final class RevisionLookupKey
  {
    private final CDOID id;

    private final int branchID;

    private final long timeStamp;

    public RevisionLookupKey(CDOID id, int branchID, long timeStamp)
    {
      this.id = id;
      this.branchID = branchID;
      this.timeStamp = timeStamp;
    }

    @Override
    public int hashCode()
    {
      return Objects.hash(id, branchID, timeStamp);
    }

    @Override
    public boolean equals(Object obj)
    {
      if (this == obj)
      {
        return true;
      }

      if (!(obj instanceof RevisionLookupKey))
      {
        return false;
      }

      RevisionLookupKey other = (RevisionLookupKey)obj;
      return id.equals(other.id) && branchID == other.branchID && timeStamp == other.timeStamp;
    }
  }
}
