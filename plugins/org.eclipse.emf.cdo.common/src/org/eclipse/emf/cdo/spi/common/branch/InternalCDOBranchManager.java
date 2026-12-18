/*
 * Copyright (c) 2010-2013, 2015, 2017, 2019-2022, 2024-2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.spi.common.branch;

import org.eclipse.emf.cdo.common.CDOCommonRepository;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchChangedEvent.ChangeKind;
import org.eclipse.emf.cdo.common.branch.CDOBranchHandler;
import org.eclipse.emf.cdo.common.branch.CDOBranchManager;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchTag;
import org.eclipse.emf.cdo.common.branch.CDODuplicateBranchException;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.util.CDOTimeProvider;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager.BranchLoader.BranchInfo;

import org.eclipse.net4j.util.collection.Pair;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Internal owner of a repository's branch tree and branch tags. It combines the in-memory branch objects with a
 * {@link BranchLoader} that persists, creates, and lazily loads branch metadata, and propagates branch and tag changes
 * to registered handlers.
 *
 * @author Eike Stepper
 * @since 3.0
 * @noextend This interface is not intended to be extended by clients.
 * @noimplement This interface is not intended to be implemented by clients.
 */
public interface InternalCDOBranchManager extends CDOBranchManager, ILifecycle
{
  /**
   * @since 4.2
   */
  public void setRepository(CDOCommonRepository repository);

  public BranchLoader getBranchLoader();

  public void setBranchLoader(BranchLoader branchLoader);

  public CDOTimeProvider getTimeProvider();

  /**
   * @deprecated As of 4.2 replaced by {@link #setRepository(CDOCommonRepository)}
   */
  @Deprecated
  public void setTimeProvider(CDOTimeProvider timeProvider);

  /**
   * @since 4.0
   */
  public void initMainBranch(boolean local, long timestamp);

  @Override
  public InternalCDOBranch getMainBranch();

  @Override
  public InternalCDOBranch getBranch(int branchID);

  public InternalCDOBranch getBranch(int id, String name, InternalCDOBranch baseBranch, long baseTimeStamp);

  public InternalCDOBranch getBranch(int id, BranchInfo branchInfo);

  @Override
  public InternalCDOBranch getBranch(String path);

  public InternalCDOBranch createBranch(int id, String name, InternalCDOBranch baseBranch, long baseTimeStamp) throws CDODuplicateBranchException;

  /**
   * @since 4.15
   */
  public CDOBranch[] deleteBranches(int id, OMMonitor monitor);

  /**
   * @since 4.3
   * @deprecated As of 4.4 use {@link CDOBranch#setName(String)}.
   */
  @Deprecated
  public void renameBranch(CDOBranch branch, String newName);

  /**
   * @deprecated As of 4.3 use {@link #handleBranchChanged(InternalCDOBranch, ChangeKind)}.
   */
  @Deprecated
  public void handleBranchCreated(InternalCDOBranch branch);

  /**
   * @since 4.3
   * @deprecated As of 4.15 use {@link #handleBranchChanged(InternalCDOBranch, ChangeKind, int...)}.
   */
  @Deprecated
  public void handleBranchChanged(InternalCDOBranch branch, ChangeKind changeKind);

  /**
   * @since 4.15
   */
  public void handleBranchChanged(InternalCDOBranch branch, ChangeKind changeKind, int... branchIDs);

  /**
   * @since 4.11
   */
  public int getTagModCount();

  /**
   * @since 4.11
   */
  public void setTagModCount(int tagModCount);

  /**
   * @since 4.11
   */
  public void renameTag(String oldName, String newName);

  /**
   * @since 4.11
   */
  public void moveTag(CDOBranchTag tag, CDOBranchPoint branchPoint);

  /**
   * @since 4.11
   */
  public void deleteTag(CDOBranchTag tag);

  /**
   * @since 4.11
   */
  public CDOBranchPoint changeTagWithModCount(AtomicInteger modCount, String oldName, String newName, CDOBranchPoint branchPoint);

  /**
   * @since 4.11
   */
  public void handleTagChanged(int modCount, String oldName, String newName, CDOBranchPoint branchPoint);

  /**
   * @since 4.11
   */
  public static TagChangeKind getTagChangeKind(String oldName, String newName, CDOBranchPoint branchPoint)
  {
    if (oldName == null)
    {
      return TagChangeKind.CREATED;
    }

    if (branchPoint == null)
    {
      if (newName == null)
      {
        return TagChangeKind.DELETED;
      }

      return TagChangeKind.RENAMED;
    }

    return TagChangeKind.MOVED;
  }

  /**
   * Enumerates the possible kinds of changes to a {@link CDOBranchTag branch tag}.
   *
   * @author Eike Stepper
   * @since 4.11
   * @see InternalCDOBranchManager#getTagChangeKind(String, String, CDOBranchPoint)
   */
  public enum TagChangeKind
  {
    CREATED, RENAMED, MOVED, DELETED;
  }

  /**
   * Persistence boundary used by the branch manager to allocate branches and load branch metadata and descendants.
   * Implementations translate between repository storage and the manager's in-memory branch tree.
   *
   * @author Eike Stepper
   * @since 3.0
   */
  public interface BranchLoader
  {
    /**
     * Passed as the branchID in {@link #createBranch(int, BranchInfo)} causes a new non-local branch to be created.
     */
    public static final int NEW_BRANCH = Integer.MAX_VALUE;

    /**
     * Passed as the branchID in {@link #createBranch(int, BranchInfo)} causes a new local branch to be created.
     */
    public static final int NEW_LOCAL_BRANCH = Integer.MIN_VALUE;

    /**
     * Creates a new branch with the given id and branch info. If the id is equal to {@link #NEW_BRANCH} the implementor
     * of this method will determine a new positive unique branch id. If the id is equal to {@link #NEW_LOCAL_BRANCH}
     * the implementor of this method will determine a new negative unique branch id, so that the new branch becomes a
     * local branch. In either case the used branch id is returned to the caller.
     *
     * @since 4.0
     */
    public Pair<Integer, Long> createBranch(int branchID, BranchInfo branchInfo);

    public BranchInfo loadBranch(int branchID);

    public SubBranchInfo[] loadSubBranches(int branchID);

    /**
     * Loads stored branch records whose IDs fall in the requested range and passes them to the handler. The lower
     * bound is inclusive. A non-zero upper bound is inclusive; {@code endID == 0} means there is no upper bound, so
     * all records with IDs greater than or equal to {@code startID} are loaded. The main branch (ID 0) is not a stored
     * branch record and is obtained directly from the branch manager. Negative IDs are valid for local branches. No
     * callback ordering is guaranteed.
     *
     * @param startID the inclusive lower bound of the branch ID range
     * @param endID the inclusive upper bound, or {@code 0} to load from {@code startID} without an upper bound
     * @param branchHandler the handler to receive each matching branch
     * @return the number of handler invocations
     */
    public int loadBranches(int startID, int endID, CDOBranchHandler branchHandler);

    /**
     * Serialized metadata for a branch: its name and the branch point from which its history was forked. The branch
     * manager uses this record when loading or creating a branch.
     *
     * @author Eike Stepper
     * @since 3.0
     */
    public static final class BranchInfo
    {
      private String name;

      private int baseBranchID;

      private long baseTimeStamp;

      public BranchInfo(String name, int baseBranchID, long baseTimeStamp)
      {
        this.name = name;
        this.baseBranchID = baseBranchID;
        this.baseTimeStamp = baseTimeStamp;
      }

      public BranchInfo(CDODataInput in) throws IOException
      {
        name = in.readString();
        baseBranchID = in.readXInt();
        baseTimeStamp = in.readXLong();
      }

      public void write(CDODataOutput out) throws IOException
      {
        out.writeString(name);
        out.writeXInt(baseBranchID);
        out.writeXLong(baseTimeStamp);
      }

      public String getName()
      {
        return name;
      }

      /**
       * @since 4.4
       */
      public void setName(String name)
      {
        this.name = name;
      }

      public int getBaseBranchID()
      {
        return baseBranchID;
      }

      public long getBaseTimeStamp()
      {
        return baseTimeStamp;
      }

      @Override
      public String toString()
      {
        return "BranchInfo[name=" + name + ", baseBranchID=" + baseBranchID + ", baseTimeStamp=" + baseTimeStamp + "]";
      }
    }

    /**
     * Serialized metadata for one child branch in a branch listing. It supplies the child's identity, name, and base
     * timestamp so the manager can materialize that branch beneath its parent.
     * @author Eike Stepper
     * @since 3.0
     */
    public static final class SubBranchInfo
    {
      private int id;

      private String name;

      private long baseTimeStamp;

      public SubBranchInfo(int id, String name, long baseTimeStamp)
      {
        this.id = id;
        this.name = name;
        this.baseTimeStamp = baseTimeStamp;
      }

      public SubBranchInfo(CDODataInput in) throws IOException
      {
        id = in.readXInt();
        name = in.readString();
        baseTimeStamp = in.readXLong();
      }

      public void write(CDODataOutput out) throws IOException
      {
        out.writeXInt(id);
        out.writeString(name);
        out.writeXLong(baseTimeStamp);
      }

      public int getID()
      {
        return id;
      }

      public String getName()
      {
        return name;
      }

      public long getBaseTimeStamp()
      {
        return baseTimeStamp;
      }
    }
  }

  /**
   * Compatibility extension of the branch persistence contract for branch deletion and renaming. Later loader versions
   * add richer change notifications while retaining these operations for older stores.
   *
   * @author Mathieu Velten
   * @since 4.3
   */
  public interface BranchLoader2 extends BranchLoader
  {
    /**
     * @deprecated As of 4.15 use {@link BranchLoader5#deleteBranches(int, OMMonitor)}.
     */
    @Deprecated
    public void deleteBranch(int branchID);

    /**
     * @deprecated As of 4.4. use {@link BranchLoader3#renameBranch(int, String, String)}.
     */
    @Deprecated
    public void renameBranch(int branchID, String newName);
  }

  /**
   * Branch-loader extension that persists a rename with both the old and new names, allowing the store to detect
   * duplicate names and report them as a branch-specific error.
   *
   * @author Eike Stepper
   * @since 4.4
   */
  public interface BranchLoader3 extends BranchLoader2
  {
    public void renameBranch(int branchID, String oldName, String newName) throws CDODuplicateBranchException;
  }

  /**
   * Branch-loader extension that persists branch-tag changes and streams stored tags back to the manager during load.
   * The modification counter lets callers distinguish an update based on stale tag state.
   *
   * @author Eike Stepper
   * @since 4.11
   */
  public interface BranchLoader4 extends BranchLoader3
  {
    public CDOBranchPoint changeTag(AtomicInteger modCount, String oldName, String newName, CDOBranchPoint branchPoint);

    public void loadTags(String name, Consumer<BranchInfo> handler);
  }

  /**
   * Branch-loader extension for deleting a branch together with its descendants. It returns the removed branch tree so
   * the manager can update its in-memory structure and notify clients of the affected branches.
   *
   * @author Eike Stepper
   * @since 4.15
   */
  public interface BranchLoader5 extends BranchLoader4
  {
    public CDOBranch[] deleteBranches(int branchID, OMMonitor monitor);
  }
}
