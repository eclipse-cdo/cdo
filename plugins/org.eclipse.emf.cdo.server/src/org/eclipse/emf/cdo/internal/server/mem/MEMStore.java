/*
 * Copyright (c) 2009-2016, 2019-2021, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Simon McDuff - initial API and implementation
 *    Simon McDuff - bug 233273
 *    Eike Stepper - maintenance
 *    Andre Dietisheim - bug 256649
 */
package org.eclipse.emf.cdo.internal.server.mem;

import org.eclipse.emf.cdo.common.CDOCommonRepository.IDGenerationLocation;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchHandler;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoHandler;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.lob.CDOLobHandler;
import org.eclipse.emf.cdo.common.lock.CDOLockUtil;
import org.eclipse.emf.cdo.common.lock.IDurableLockingManager.LockArea.Handler;
import org.eclipse.emf.cdo.common.model.CDOModelConstants;
import org.eclipse.emf.cdo.common.protocol.CDODataInput;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionHandler;
import org.eclipse.emf.cdo.common.util.CDOCommonUtil;
import org.eclipse.emf.cdo.common.util.CDODuplicateResourceException;
import org.eclipse.emf.cdo.common.util.CDOTimeProvider;
import org.eclipse.emf.cdo.internal.common.revision.CDORevisionKeyImpl;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.IStoreAccessor.DurableLocking2;
import org.eclipse.emf.cdo.server.IStoreAccessor.QueryXRefsContext;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.server.IView;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.server.mem.IMEMStore;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranch;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager.BranchLoader5;
import org.eclipse.emf.cdo.spi.common.commit.CDOChangeSetSegment;
import org.eclipse.emf.cdo.spi.common.commit.CDOCommitInfoUtil;
import org.eclipse.emf.cdo.spi.common.commit.InternalCDOCommitInfoManager;
import org.eclipse.emf.cdo.spi.common.revision.DetachedCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.SyntheticCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalLockManager;
import org.eclipse.emf.cdo.spi.server.LongIDStore;
import org.eclipse.emf.cdo.spi.server.StoreAccessorPool;

import org.eclipse.emf.internal.cdo.transaction.CDOTransactionImpl;

import org.eclipse.net4j.util.HexUtil;
import org.eclipse.net4j.util.ObjectUtil;
import org.eclipse.net4j.util.ReflectUtil.ExcludeFromDump;
import org.eclipse.net4j.util.collection.AbstractFilteredIterator;
import org.eclipse.net4j.util.collection.BidirectionalIterator;
import org.eclipse.net4j.util.collection.LimitedIterator;
import org.eclipse.net4j.util.collection.Pair;
import org.eclipse.net4j.util.concurrent.IRWLockManager.LockType;
import org.eclipse.net4j.util.io.IOUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.CharArrayReader;
import java.io.CharArrayWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * @author Simon McDuff
 */
public class MEMStore extends LongIDStore implements IMEMStore, BranchLoader5, DurableLocking2
{
  public static final String TYPE = "mem"; //$NON-NLS-1$

  private static final int XREF_IDENTITY_LOOKUP_THRESHOLD = 2;

  private final Map<String, String> properties = new HashMap<>();

  private final NavigableMap<Integer, BranchInfo> branchInfos = new TreeMap<>();

  private final Map<Object, Object> revisions = new HashMap<>();

  private final List<CommitInfo> commitInfos = new ArrayList<>();

  private final Map<CDOID, EClass> objectTypes = CDOIDUtil.createMap();

  private final Map<String, LockArea> lockAreas = new HashMap<>();

  private final Map<String, Object> lobs = new HashMap<>();

  private long creationTime;

  private boolean auditing;

  private int listLimit;

  @ExcludeFromDump
  private transient EStructuralFeature resourceNameFeature;

  /**
   * @param listLimit
   *          See {@link #setListLimit(int)}.
   * @since 2.0
   */
  public MEMStore(int listLimit)
  {
    super(TYPE, set(ChangeFormat.REVISION, ChangeFormat.DELTA), set(RevisionTemporality.NONE, RevisionTemporality.AUDITING),
        set(RevisionParallelism.NONE, RevisionParallelism.BRANCHING));
    setRevisionTemporality(RevisionTemporality.AUDITING);
    setRevisionParallelism(RevisionParallelism.BRANCHING);
    this.listLimit = listLimit;
  }

  public MEMStore()
  {
    this(UNLIMITED);
  }

  @Override
  public CDOID createObjectID(String val)
  {
    if (getRepository().getIDGenerationLocation() == IDGenerationLocation.CLIENT)
    {
      byte[] decoded = CDOIDUtil.decodeUUID(val);
      return CDOIDUtil.createUUID(decoded);
    }

    return super.createObjectID(val);
  }

  @Override
  public void ensureLastObjectID(CDOID id)
  {
    if (getRepository().getIDGenerationLocation() == IDGenerationLocation.CLIENT)
    {
      return;
    }

    super.ensureLastObjectID(id);
  }

  @Override
  public synchronized Map<String, String> getPersistentProperties(Set<String> names)
  {
    if (ObjectUtil.isEmpty(names))
    {
      return new HashMap<>(properties);
    }

    Map<String, String> result = new HashMap<>();
    for (String name : names)
    {
      String value = properties.get(name);
      if (value != null)
      {
        result.put(name, value);
      }
    }

    return result;
  }

  @Override
  public synchronized void setPersistentProperties(Map<String, String> properties)
  {
    this.properties.putAll(properties);
  }

  @Override
  public synchronized void removePersistentProperties(Set<String> names)
  {
    for (String name : names)
    {
      properties.remove(name);
    }
  }

  @Override
  public synchronized Pair<Integer, Long> createBranch(int branchID, BranchInfo branchInfo)
  {
    if (branchID == NEW_BRANCH)
    {
      branchID = getNextBranchID();
    }
    else if (branchID == NEW_LOCAL_BRANCH)
    {
      branchID = getNextLocalBranchID();
    }

    branchInfos.put(branchID, branchInfo);
    return Pair.create(branchID, branchInfo.getBaseTimeStamp());
  }

  @Override
  public synchronized BranchInfo loadBranch(int branchID)
  {
    return branchInfos.get(branchID);
  }

  @Override
  public synchronized int loadBranches(int startID, int endID, CDOBranchHandler handler)
  {
    if (endID != 0 && startID > endID)
    {
      return 0;
    }

    int count = 0;
    InternalCDOBranchManager branchManager = getRepository().getBranchManager();
    NavigableMap<Integer, BranchInfo> branchRange = endID == 0 ? branchInfos.tailMap(startID, true) : branchInfos.subMap(startID, true, endID, true);

    for (Map.Entry<Integer, BranchInfo> entry : branchRange.entrySet())
    {
      int id = entry.getKey();
      BranchInfo branchInfo = entry.getValue();

      InternalCDOBranch branch = branchManager.getBranch(id, branchInfo);
      handler.handleBranch(branch);

      ++count;
    }

    return count;
  }

  @Override
  public synchronized SubBranchInfo[] loadSubBranches(int branchID)
  {
    List<SubBranchInfo> result = new ArrayList<>();
    for (Map.Entry<Integer, BranchInfo> entry : branchInfos.entrySet())
    {
      BranchInfo branchInfo = entry.getValue();
      if (branchInfo.getBaseBranchID() == branchID)
      {
        int id = entry.getKey();
        result.add(new SubBranchInfo(id, branchInfo.getName(), branchInfo.getBaseTimeStamp()));
      }
    }

    return result.toArray(new SubBranchInfo[result.size()]);
  }

  @Override
  public synchronized CDOBranch[] deleteBranches(int branchID, OMMonitor monitor)
  {
    Set<CDOBranch> deletedBranches = getRepository().getBranchManager().getBranches(branchID);

    monitor.begin(revisions.size());

    for (Iterator<Map.Entry<Object, Object>> it = revisions.entrySet().iterator(); it.hasNext();)
    {
      Map.Entry<Object, Object> entry = it.next();

      CDOBranch revisionBranch = getBranch(entry.getKey());
      if (deletedBranches.contains(revisionBranch))
      {
        it.remove();
      }

      monitor.worked();
    }

    for (Iterator<CommitInfo> it = commitInfos.iterator(); it.hasNext();)
    {
      CommitInfo commitInfo = it.next();
      if (deletedBranches.contains(commitInfo.getBranch()))
      {
        it.remove();
      }
    }

    for (Iterator<Map.Entry<String, LockArea>> it = lockAreas.entrySet().iterator(); it.hasNext();)
    {
      Map.Entry<String, LockArea> entry = it.next();

      LockArea lockArea = entry.getValue();
      if (deletedBranches.contains(lockArea.getBranch()))
      {
        it.remove();
      }
    }

    for (CDOBranch branch : deletedBranches)
    {
      branchInfos.remove(branch.getID());
    }

    return deletedBranches.toArray(new CDOBranch[deletedBranches.size()]);
  }

  @Override
  public synchronized void renameBranch(int branchID, String oldName, String newName)
  {
    BranchInfo branchInfo = branchInfos.get(branchID);
    if (branchInfo != null)
    {
      branchInfo.setName(newName);
    }
  }

  @Override
  public CDOBranchPoint changeTag(AtomicInteger modCount, String oldName, String newName, CDOBranchPoint branchPoint)
  {
    // This store is not persistent.
    // The accessor will initially be asked to load stored tags and return none.
    // Later the repository will only serve and modify the cached tags.
    throw new UnsupportedOperationException();
  }

  @Override
  public void loadTags(String name, Consumer<BranchInfo> handler)
  {
    // This store is not persistent.
    // The accessor will initially be asked to load stored tags and return none.
    // Later the repository will only serve and modify the cached tags.
    throw new UnsupportedOperationException();
  }

  public synchronized void loadCommitInfos(final CDOBranch branch, long startTime, final long endTime, CDOCommitInfoHandler handler)
  {
    InternalCDOCommitInfoManager manager = getRepository().getCommitInfoManager();

    // Optimize the getCommitInfo(timeStamp) case.
    if (startTime == endTime && startTime > CDOBranchPoint.UNSPECIFIED_DATE)
    {
      int index = Collections.binarySearch(commitInfos, new CommitInfoKey(startTime));
      if (index >= 0)
      {
        // Found.
        CommitInfo commitInfo = commitInfos.get(index);
        commitInfo.handle(manager, handler);
      }

      return;
    }

    boolean counting = endTime < CDOBranchPoint.UNSPECIFIED_DATE;
    int count = CDOCommitInfoUtil.decodeCount(endTime);
    boolean forward = counting ? count > 0 : endTime > startTime;

    int startIndex;
    if (startTime == CDOBranchPoint.UNSPECIFIED_DATE)
    {
      startIndex = commitInfos.size();
    }
    else
    {
      startIndex = Collections.binarySearch(commitInfos, new CommitInfoKey(startTime));
      if (startIndex >= 0)
      {
        // Found.
        if (!forward)
        {
          ++startIndex;
        }
      }
      else
      {
        // Not found.
        startIndex = -(startIndex + 1); // Insertion point.
        if (forward)
        {
          --startIndex;
        }
      }
    }

    ListIterator<CommitInfo> listIterator = commitInfos.listIterator(startIndex);
    Iterator<CommitInfo> iterator = new BidirectionalIterator<>(listIterator, !forward);

    if (branch != null)
    {
      iterator = new AbstractFilteredIterator<>(iterator)
      {
        @Override
        protected boolean isValid(CommitInfo element)
        {
          return element.getBranch() == branch;
        }
      };
    }

    if (counting)
    {
      iterator = new LimitedIterator<>(iterator, Math.abs(count));
    }
    else if (startTime != CDOBranchPoint.UNSPECIFIED_DATE || endTime != CDOBranchPoint.UNSPECIFIED_DATE)
    {
      Predicate<CDOTimeProvider> predicate = forward ? new UpTo(endTime) : new DownTo(endTime);
      iterator = new AbstractFilteredIterator.Predicated<>(iterator, predicate);
    }

    while (iterator.hasNext())
    {
      CommitInfo commitInfo = iterator.next();
      commitInfo.handle(manager, handler);
    }
  }

  public synchronized Set<CDOID> readChangeSet(CDOChangeSetSegment[] segments)
  {
    Set<CDOID> ids = new HashSet<>();

    for (CDOChangeSetSegment segment : segments)
    {
      for (Object value : revisions.values())
      {
        if (value instanceof InternalCDORevision)
        {
          readChangeSet(segment, (InternalCDORevision)value, ids);
        }
        else
        {
          readChangeSet(segment, asRevisionList(value), ids);
        }
      }
    }

    return ids;
  }

  private void readChangeSet(CDOChangeSetSegment segment, List<InternalCDORevision> list, Set<CDOID> ids)
  {
    long startTime = segment.getTimeStamp();
    long endTime = segment.getEndTime();
    boolean listCheckDone = false;

    for (InternalCDORevision revision : list)
    {
      CDOID id = revision.getID();

      if (!listCheckDone)
      {
        if (ids.contains(id))
        {
          return;
        }

        if (revision.getBranch() != segment.getBranch())
        {
          return;
        }

        listCheckDone = true;
      }

      if (CDOCommonUtil.isValidTimeStamp(revision.getTimeStamp(), startTime, endTime))
      {
        ids.add(id);
      }
    }
  }

  private void readChangeSet(CDOChangeSetSegment segment, InternalCDORevision revision, Set<CDOID> ids)
  {
    if (ids.contains(revision.getID()) || revision.getBranch() != segment.getBranch())
    {
      return;
    }

    if (CDOCommonUtil.isValidTimeStamp(revision.getTimeStamp(), segment.getTimeStamp(), segment.getEndTime()))
    {
      ids.add(revision.getID());
    }
  }

  public synchronized void handleRevisions(EClass eClass, CDOBranch branch, long timeStamp, boolean exactTime, CDORevisionHandler handler)
  {
    for (Object value : revisions.values())
    {
      if (value instanceof InternalCDORevision)
      {
        if (!handleRevision((InternalCDORevision)value, eClass, branch, timeStamp, exactTime, handler))
        {
          return;
        }
      }
      else
      {
        for (InternalCDORevision revision : asRevisionList(value))
        {
          if (!handleRevision(revision, eClass, branch, timeStamp, exactTime, handler))
          {
            return;
          }
        }
      }
    }
  }

  private boolean handleRevision(InternalCDORevision revision, EClass eClass, CDOBranch branch, long timeStamp, boolean exactTime, CDORevisionHandler handler)
  {
    if (eClass != null && revision.getEClass() != eClass)
    {
      return true;
    }

    if (branch != null && revision.getBranch() != branch)
    {
      return true;
    }

    if (timeStamp != CDOBranchPoint.INVALID_DATE)
    {
      if (exactTime)
      {
        if (timeStamp != CDOBranchPoint.UNSPECIFIED_DATE && revision.getTimeStamp() != timeStamp)
        {
          return true;
        }
      }
      else
      {
        if (!revision.isValid(timeStamp))
        {
          return true;
        }
      }
    }

    return handler.handleRevision(revision);
  }

  /**
   * @since 2.0
   */
  @Override
  public synchronized int getListLimit()
  {
    return listLimit;
  }

  /**
   * @since 2.0
   */
  @Override
  public synchronized void setListLimit(int listLimit)
  {
    if (listLimit != UNLIMITED && this.listLimit != listLimit)
    {
      this.listLimit = listLimit;

      for (Iterator<Map.Entry<Object, Object>> it = revisions.entrySet().iterator(); it.hasNext();)
      {
        Map.Entry<Object, Object> entry = it.next();

        Object value = entry.getValue();
        if (value instanceof List<?>)
        {
          List<InternalCDORevision> list = asRevisionList(value);
          enforceListLimit(list);
          compactRevisionList(entry.getKey(), list, it);
        }
        else if (listLimit == 0)
        {
          it.remove();
        }
      }
    }

    this.listLimit = listLimit;
  }

  /**
   * @since 2.0
   */
  public synchronized List<InternalCDORevision> getCurrentRevisions()
  {
    ArrayList<InternalCDORevision> simpleRevisions = new ArrayList<>();

    for (Object value : revisions.values())
    {
      simpleRevisions.add(getCurrentRevision(value));
    }

    return simpleRevisions;
  }

  public synchronized InternalCDORevision getRevisionByVersion(CDOID id, CDOBranchVersion branchVersion)
  {
    Object listKey = createListKey(id, branchVersion.getBranch());

    Object value = revisions.get(listKey);
    if (value == null)
    {
      return null;
    }

    return getRevisionByVersion(value, branchVersion.getVersion());
  }

  /**
   * @since 2.0
   */
  public synchronized InternalCDORevision getRevision(CDOID id, CDOBranchPoint branchPoint)
  {
    Object listKey = createListKey(id, branchPoint.getBranch());

    if (branchPoint.getTimeStamp() == CDORevision.UNSPECIFIED_DATE)
    {
      Object value = revisions.get(listKey);
      if (value == null)
      {
        return null;
      }

      return getCurrentRevision(value);
    }

    if (!auditing)
    {
      throw new UnsupportedOperationException("Auditing not supported");
    }

    Object value = revisions.get(listKey);
    if (value == null)
    {
      return null;
    }

    return getRevision(value, branchPoint);
  }

  public synchronized void addRevision(InternalCDORevision revision, boolean raw)
  {
    InternalCDOBranch branch = revision.getBranch();
    if (branch.getBranchManager().getRepository() != getRepository())
    {
      throw new IllegalArgumentException("Branch does not belong to this repository: " + branch);
    }

    Object listKey = createListKey(revision.getID(), branch);
    addRevisionAtKey(listKey, revision, raw);

    if (raw)
    {
      ensureLastObjectID(revision.getID());
    }
  }

  private void addRevisionAtKey(Object listKey, InternalCDORevision revision, boolean raw)
  {
    Object value = revisions.get(listKey);
    if (value == null)
    {
      if (auditing)
      {
        List<InternalCDORevision> list = new ArrayList<>();
        revisions.put(listKey, list);
        addRevision(listKey, list, revision, raw);
      }
      else
      {
        addRevision(listKey, (InternalCDORevision)null, revision, raw);
      }
    }
    else if (auditing || value instanceof List<?>)
    {
      addRevision(listKey, asRevisionList(value), revision, raw);
    }
    else
    {
      addRevision(listKey, (InternalCDORevision)value, revision, raw);
    }
  }

  public synchronized void addCommitInfo(CDOBranch branch, long timeStamp, long previousTimeStamp, String userID, String comment, CDOBranchPoint mergeSource)
  {
    int index = commitInfos.size() - 1;

    while (index >= 0)
    {
      CommitInfo info = commitInfos.get(index);
      if (timeStamp > info.getTimeStamp())
      {
        break;
      }

      --index;
    }

    CommitInfo commitInfo = new CommitInfo(branch, timeStamp, previousTimeStamp, userID, comment, mergeSource);
    commitInfos.add(index + 1, commitInfo);
  }

  /**
   * @since 2.0
   */
  public synchronized boolean rollbackRevision(InternalCDORevision revision)
  {
    CDOID id = revision.getID();
    CDOBranch branch = revision.getBranch();
    int version = revision.getVersion();

    Object listKey = createListKey(id, branch);

    Object value = revisions.get(listKey);
    if (value == null)
    {
      return false;
    }

    if (value instanceof InternalCDORevision)
    {
      InternalCDORevision existing = (InternalCDORevision)value;
      if (existing.getVersion() == version)
      {
        revisions.remove(listKey);
        return true;
      }

      if (existing.getVersion() == version - 1)
      {
        existing.setRevised(CDORevision.UNSPECIFIED_DATE);
      }

      return false;
    }

    List<InternalCDORevision> list = asRevisionList(value);

    for (Iterator<InternalCDORevision> it = list.iterator(); it.hasNext();)
    {
      InternalCDORevision rev = it.next();
      if (rev.getVersion() == version)
      {
        it.remove();
        compactRevisionList(listKey, list);
        return true;
      }

      if (rev.getVersion() == version - 1)
      {
        rev.setRevised(CDORevision.UNSPECIFIED_DATE);
      }
    }

    return false;
  }

  /**
   * Restores an exact predecessor revision retained by a transaction-local rollback record.
   */
  public synchronized void restoreRevision(InternalCDORevision revision)
  {
    CDOID id = revision.getID();
    Object listKey = createListKey(id, revision.getBranch());

    Object value = revisions.get(listKey);
    if (value == null)
    {
      if (auditing)
      {
        List<InternalCDORevision> list = new ArrayList<>();
        list.add(revision);
        revisions.put(listKey, list);
      }
      else
      {
        revisions.put(listKey, revision);
      }

      objectTypes.putIfAbsent(id, revision.getEClass());
      return;
    }

    InternalCDORevision existing = getRevisionByVersion(value, revision.getVersion());
    if (existing != null)
    {
      existing.setRevised(revision.getRevised());
      return;
    }

    List<InternalCDORevision> list;
    if (value instanceof InternalCDORevision)
    {
      list = new ArrayList<>();
      list.add((InternalCDORevision)value);
      revisions.put(listKey, list);
    }
    else
    {
      list = asRevisionList(value);
    }

    int index = 0;
    int size = list.size();

    while (index < size && list.get(index).getVersion() < revision.getVersion())
    {
      index++;
    }

    list.add(index, revision);
    objectTypes.putIfAbsent(id, revision.getEClass());
  }

  /**
   * @since 3.0
   */
  public synchronized DetachedCDORevision detachObject(CDOID id, CDOBranch branch, long timeStamp)
  {
    Object listKey = createListKey(id, branch);

    Object value = revisions.get(listKey);
    if (value != null)
    {
      InternalCDORevision revision = getRevision(value, branch.getHead());
      if (revision != null)
      {
        revision.setRevised(timeStamp - 1);
      }
    }

    int version;

    if (value == null)
    {
      version = CDOBranchVersion.FIRST_VERSION;
    }
    else
    {
      version = getHighestVersion(value) + 1;
    }

    EClass eClass = getObjectType(id);
    DetachedCDORevision detached = new DetachedCDORevision(eClass, id, branch, version, timeStamp);
    addRevisionAtKey(listKey, detached, false);
    return detached;
  }

  /**
   * @since 2.0
   */
  public synchronized void queryResources(IStoreAccessor.QueryResourcesContext context)
  {
    CDOID folderID = context.getFolderID();
    String name = context.getName();
    boolean exactMatch = context.exactMatch();

    for (Map.Entry<Object, Object> entry : revisions.entrySet())
    {
      CDOBranch branch = getBranch(entry.getKey());
      if (branch != context.getBranch())
      {
        continue;
      }

      Object value = entry.getValue();
      InternalCDORevision firstRevision = getFirstRevision(value);
      if (firstRevision == null)
      {
        continue;
      }

      InternalCDORevision revision = firstRevision;
      if (revision instanceof SyntheticCDORevision)
      {
        continue;
      }

      if (!revision.isResourceNode())
      {
        continue;
      }

      revision = getRevision(value, context);
      if (revision == null || revision instanceof DetachedCDORevision)
      {
        continue;
      }

      CDOID revisionFolder = (CDOID)revision.data().getContainerID();
      if (!CDOIDUtil.equals(revisionFolder, folderID))
      {
        continue;
      }

      String revisionName = (String)revision.data().get(resourceNameFeature, 0);
      if (CDOTransactionImpl.isResourceMatch(revisionName, name, exactMatch))
      {
        if (!context.addResource(revision.getID()))
        {
          // No more results allowed
          break;
        }
      }
    }
  }

  public synchronized void queryXRefs(QueryXRefsContext context)
  {
    Set<CDOID> targetIDs = context.getTargetObjects().keySet();
    Set<CDOID> targetIDLookup = null;

    if (targetIDs.size() > XREF_IDENTITY_LOOKUP_THRESHOLD)
    {
      targetIDLookup = Collections.newSetFromMap(new IdentityHashMap<>(targetIDs.size()));
      targetIDLookup.addAll(targetIDs);
    }

    Map<EClass, List<EReference>> sourceCandidates = context.getSourceCandidates();

    for (Map.Entry<Object, Object> entry : revisions.entrySet())
    {
      CDOBranch branch = getBranch(entry.getKey());
      if (branch != context.getBranch())
      {
        continue;
      }

      Object storedValue = entry.getValue();

      InternalCDORevision revision = getRevision(storedValue, context);
      if (revision == null || revision instanceof SyntheticCDORevision)
      {
        continue;
      }

      EClass eClass = revision.getEClass();
      CDOID sourceID = revision.getID();

      List<EReference> eReferences = sourceCandidates.get(eClass);
      if (eReferences != null)
      {
        for (EReference eReference : eReferences)
        {
          Object value = revision.getValue(eReference);
          if (value != null)
          {
            if (eReference.isMany())
            {
              @SuppressWarnings("unchecked")
              List<CDOID> ids = (List<CDOID>)value;
              int index = 0;

              for (CDOID id : ids)
              {
                if (!queryXRefs(context, targetIDs, targetIDLookup, id, sourceID, eReference, index++))
                {
                  return;
                }
              }
            }
            else
            {
              CDOID id = (CDOID)value;

              if (!queryXRefs(context, targetIDs, targetIDLookup, id, sourceID, eReference, 0))
              {
                return;
              }
            }
          }
        }
      }
    }
  }

  private boolean queryXRefs(QueryXRefsContext context, Set<CDOID> targetIDs, Set<CDOID> targetIDLookup, CDOID targetID, CDOID sourceID,
      EReference sourceReference, int index)
  {
    if (targetIDLookup != null)
    {
      return !targetIDLookup.contains(targetID) || context.addXRef(targetID, sourceID, sourceReference, index);
    }

    for (CDOID id : targetIDs)
    {
      if (id == targetID)
      {
        if (!context.addXRef(targetID, sourceID, sourceReference, index))
        {
          // No more results allowed
          return false;
        }
      }
    }

    return true;
  }

  public synchronized void rawExport(CDODataOutput out, int fromBranchID, int toBranchID, long fromCommitTime, long toCommitTime)
  {
    // TODO: implement MEMStore.rawExport(out, fromBranchID, toBranchID, fromCommitTime, toCommitTime)
    throw new UnsupportedOperationException();
  }

  public synchronized void rawImport(CDODataInput in, int fromBranchID, int toBranchID, long fromCommitTime, long toCommitTime, OMMonitor monitor)
  {
    // TODO: implement MEMStore.rawImport(in, fromBranchID, toBranchID, fromCommitTime, toCommitTime, monitor)
    throw new UnsupportedOperationException();
  }

  public synchronized void rawDelete(CDOID id, int version, CDOBranch branch)
  {
    Object listKey = createListKey(id, branch);

    Object value = revisions.get(listKey);
    if (value instanceof InternalCDORevision)
    {
      InternalCDORevision revision = (InternalCDORevision)value;
      if (revision.getVersion() == version)
      {
        revisions.remove(listKey);
      }
    }
    else if (value != null)
    {
      List<InternalCDORevision> list = asRevisionList(value);

      for (Iterator<InternalCDORevision> it = list.iterator(); it.hasNext();)
      {
        InternalCDORevision revision = it.next();
        if (revision.getVersion() == version)
        {
          it.remove();
          compactRevisionList(listKey, list);
          break;
        }
      }
    }
  }

  @Override
  public synchronized LockArea createLockArea(String userID, CDOBranchPoint branchPoint, boolean readOnly, Map<CDOID, LockGrade> locks)
  {
    return createLockArea(null, userID, branchPoint, readOnly, locks);
  }

  @Override
  public synchronized LockArea createLockArea(String durableLockingID, String userID, CDOBranchPoint branchPoint, boolean readOnly, Map<CDOID, LockGrade> locks)
  {
    if (durableLockingID != null)
    {
      // If the caller is specifying the ID, make sure there is no area with this ID yet
      if (lockAreas.containsKey(durableLockingID))
      {
        throw new LockAreaAlreadyExistsException(durableLockingID);
      }
    }
    else
    {
      do
      {
        durableLockingID = CDOLockUtil.createDurableLockingID();
      } while (lockAreas.containsKey(durableLockingID));
    }

    LockArea area = CDOLockUtil.createLockArea(durableLockingID, userID, branchPoint, readOnly, locks);
    lockAreas.put(durableLockingID, area);
    return area;
  }

  @Override
  public synchronized void updateLockArea(LockArea lockArea)
  {
    String durableLockingID = lockArea.getDurableLockingID();
    lockAreas.put(durableLockingID, lockArea);
  }

  @Override
  public synchronized LockArea getLockArea(String durableLockingID) throws LockAreaNotFoundException
  {
    LockArea area = lockAreas.get(durableLockingID);
    if (area == null)
    {
      throw new LockAreaNotFoundException(durableLockingID);
    }

    return area;
  }

  @Override
  public synchronized void getLockAreas(String userIDPrefix, Handler handler)
  {
    for (LockArea area : lockAreas.values())
    {
      String userID = area.getUserID();
      if (userID == null || userID.startsWith(userIDPrefix))
      {
        if (!handler.handleLockArea(area))
        {
          return;
        }
      }
    }
  }

  @Override
  public synchronized void deleteLockArea(String durableLockingID)
  {
    lockAreas.remove(durableLockingID);
  }

  @Override
  public synchronized void lock(String durableLockingID, LockType type, Collection<? extends Object> objectsToLock)
  {
    LockArea area = getLockArea(durableLockingID);
    Map<CDOID, LockGrade> locks = area.getLocks();

    InternalLockManager lockManager = getRepository().getLockingManager();
    for (Object objectToLock : objectsToLock)
    {
      CDOID id = lockManager.getLockKeyID(objectToLock);
      LockGrade grade = locks.get(id);
      if (grade != null)
      {
        grade = grade.getUpdated(type, true);
      }
      else
      {
        grade = LockGrade.get(type);
      }

      locks.put(id, grade);
    }
  }

  @Override
  public synchronized void unlock(String durableLockingID, LockType type, Collection<? extends Object> objectsToUnlock)
  {
    LockArea area = getLockArea(durableLockingID);
    Map<CDOID, LockGrade> locks = area.getLocks();

    if (objectsToUnlock == null)
    {
      locks.clear();
    }
    else
    {
      InternalLockManager lockManager = getRepository().getLockingManager();
      for (Object objectToUnlock : objectsToUnlock)
      {
        CDOID id = lockManager.getLockKeyID(objectToUnlock);
        LockGrade grade = locks.get(id);
        if (grade != null)
        {
          grade = grade.getUpdated(type, false);
          if (grade == LockGrade.NONE)
          {
            locks.remove(id);
          }
          else
          {
            locks.put(id, grade);
          }
        }
      }
    }
  }

  public synchronized void queryLobs(List<byte[]> ids)
  {
    for (Iterator<byte[]> it = ids.iterator(); it.hasNext();)
    {
      byte[] id = it.next();
      String key = HexUtil.bytesToHex(id);
      if (!lobs.containsKey(key))
      {
        it.remove();
      }
    }
  }

  public void handleLobs(long fromTime, long toTime, CDOLobHandler handler) throws IOException
  {
    Map<String, Object> lobSnapshot;
    synchronized (this)
    {
      lobSnapshot = new HashMap<>(lobs);
    }

    for (Map.Entry<String, Object> entry : lobSnapshot.entrySet())
    {
      byte[] id = HexUtil.hexToBytes(entry.getKey());
      Object lob = entry.getValue();
      if (lob instanceof byte[])
      {
        byte[] blob = (byte[])lob;
        ByteArrayInputStream in = new ByteArrayInputStream(blob);
        OutputStream out = handler.handleBlob(id, blob.length);
        if (out != null)
        {
          try
          {
            IOUtil.copyBinary(in, out, blob.length);
          }
          finally
          {
            IOUtil.close(out);
          }
        }
      }
      else
      {
        char[] clob = (char[])lob;
        CharArrayReader in = new CharArrayReader(clob);
        Writer out = handler.handleClob(id, clob.length);
        if (out != null)
        {
          try
          {
            IOUtil.copyCharacter(in, out, clob.length);
          }
          finally
          {
            IOUtil.close(out);
          }
        }
      }
    }
  }

  public synchronized void loadLob(byte[] id, OutputStream out) throws IOException
  {
    String key = HexUtil.bytesToHex(id);
    Object lob = lobs.get(key);
    if (lob == null)
    {
      throw new IOException("Lob not found: " + key);
    }

    if (lob instanceof byte[])
    {
      byte[] blob = (byte[])lob;
      ByteArrayInputStream in = new ByteArrayInputStream(blob);
      IOUtil.copyBinary(in, out, blob.length);
    }
    else
    {
      char[] clob = (char[])lob;
      CharArrayReader in = new CharArrayReader(clob);
      IOUtil.copyCharacter(in, new OutputStreamWriter(out), clob.length);
    }
  }

  public void writeBlob(byte[] id, long size, InputStream inputStream) throws IOException
  {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    IOUtil.copyBinary(inputStream, out, size);
    byte[] blob = out.toByteArray();

    synchronized (this)
    {
      lobs.put(HexUtil.bytesToHex(id), blob);
    }
  }

  public void writeClob(byte[] id, long size, Reader reader) throws IOException
  {
    CharArrayWriter out = new CharArrayWriter();
    IOUtil.copyCharacter(reader, out, size);
    char[] clob = out.toCharArray();

    synchronized (this)
    {
      lobs.put(HexUtil.bytesToHex(id), clob);
    }
  }

  @Override
  public MEMStoreAccessor createReader(ISession session)
  {
    return new MEMStoreAccessor(this, session);
  }

  /**
   * @since 2.0
   */
  @Override
  public MEMStoreAccessor createWriter(ITransaction transaction)
  {
    return new MEMStoreAccessor(this, transaction);
  }

  /**
   * @since 2.0
   */
  @Override
  public synchronized long getCreationTime()
  {
    return creationTime;
  }

  @Override
  public synchronized void setCreationTime(long creationTime)
  {
    this.creationTime = creationTime;
  }

  @Override
  public boolean isFirstStart()
  {
    return true;
  }

  @Override
  public synchronized Map<CDOBranch, List<CDORevision>> getAllRevisions()
  {
    InternalCDOBranchManager branchManager = getRepository().getBranchManager();

    Map<CDOBranch, List<CDORevision>> result = new HashMap<>();
    result.put(branchManager.getMainBranch(), new ArrayList<>());

    for (Integer branchID : branchInfos.keySet())
    {
      InternalCDOBranch branch = branchManager.getBranch(branchID);
      result.put(branch, new ArrayList<>());
    }

    for (Object value : revisions.values())
    {
      if (value instanceof InternalCDORevision)
      {
        InternalCDORevision revision = (InternalCDORevision)value;
        result.get(revision.getBranch()).add(revision);
      }
      else
      {
        for (InternalCDORevision revision : asRevisionList(value))
        {
          CDOBranch branch = revision.getBranch();
          List<CDORevision> resultList = result.get(branch);
          resultList.add(revision);
        }
      }
    }

    return result;
  }

  @Override
  public synchronized EClass getObjectType(CDOID id)
  {
    return objectTypes.get(id);
  }

  /**
   * @since 2.0
   */
  @Override
  protected void doActivate() throws Exception
  {
    super.doActivate();

    synchronized (this)
    {
      creationTime = getRepository().getTimeStamp();
      auditing = getRepository().isSupportingAudits();
    }

    if (getRepository().getIDGenerationLocation() == IDGenerationLocation.CLIENT)
    {
      setObjectIDTypes(Collections.singleton(CDOID.ObjectType.UUID));
    }
  }

  @Override
  protected void doDeactivate() throws Exception
  {
    synchronized (this)
    {
      revisions.clear();
      branchInfos.clear();
      commitInfos.clear();
      objectTypes.clear();
      properties.clear();
      resourceNameFeature = null;
      setLastBranchID(0);
      setLastLocalBranchID(0);
    }

    super.doDeactivate();
  }

  @Override
  protected StoreAccessorPool getReaderPool(ISession session, boolean forReleasing)
  {
    // Pooling of store accessors not supported
    return null;
  }

  @Override
  protected StoreAccessorPool getWriterPool(IView view, boolean forReleasing)
  {
    // Pooling of store accessors not supported
    return null;
  }

  private Object createListKey(CDOID id, CDOBranch branch)
  {
    if (getRevisionParallelism() == RevisionParallelism.NONE)
    {
      return id;
    }

    return new BranchingListKey(id, branch);
  }

  private CDOBranch getBranch(Object key)
  {
    if (key instanceof BranchingListKey)
    {
      return ((BranchingListKey)key).getBranch();
    }

    return getRepository().getBranchManager().getMainBranch();
  }

  private InternalCDORevision getCurrentRevision(Object value)
  {
    if (value instanceof InternalCDORevision)
    {
      return (InternalCDORevision)value;
    }

    List<InternalCDORevision> list = asRevisionList(value);
    return list.get(list.size() - 1);
  }

  private InternalCDORevision getFirstRevision(Object value)
  {
    if (value instanceof InternalCDORevision)
    {
      return (InternalCDORevision)value;
    }

    List<InternalCDORevision> list = asRevisionList(value);
    return list.isEmpty() ? null : list.get(0);
  }

  private int getHighestVersion(Object value)
  {
    if (value instanceof InternalCDORevision)
    {
      return ((InternalCDORevision)value).getVersion();
    }

    return getHighestVersion(asRevisionList(value));
  }

  private int getHighestVersion(List<InternalCDORevision> list)
  {
    if (auditing)
    {
      int size = list.size();
      return size == 0 ? CDOBranchVersion.UNSPECIFIED_VERSION : list.get(size - 1).getVersion();
    }

    int version = CDOBranchVersion.UNSPECIFIED_VERSION;

    for (InternalCDORevision revision : list)
    {
      if (revision.getVersion() > version)
      {
        version = revision.getVersion();
      }
    }

    return version;
  }

  private InternalCDORevision getRevisionByVersion(Object value, int version)
  {
    if (value instanceof InternalCDORevision)
    {
      InternalCDORevision revision = (InternalCDORevision)value;
      return revision.getVersion() == version ? revision : null;
    }

    return getRevisionByVersion(asRevisionList(value), version);
  }

  private InternalCDORevision getRevisionByVersion(List<InternalCDORevision> list, int version)
  {
    if (auditing)
    {
      int lastIndex = list.size() - 1;
      if (lastIndex < 0)
      {
        return null;
      }

      InternalCDORevision lastRevision = list.get(lastIndex);
      if (lastRevision.getVersion() == version)
      {
        while (lastIndex > 0 && list.get(lastIndex - 1).getVersion() == version)
        {
          lastIndex--;
        }

        return list.get(lastIndex);
      }

      int low = 0;
      int high = lastIndex;

      while (low < high)
      {
        int middle = low + high >>> 1;

        if (list.get(middle).getVersion() < version)
        {
          low = middle + 1;
        }
        else
        {
          high = middle;
        }
      }

      if (list.get(low).getVersion() == version)
      {
        return list.get(low);
      }

      return null;
    }

    for (InternalCDORevision revision : list)
    {
      if (revision.getVersion() == version)
      {
        return revision;
      }
    }

    return null;
  }

  private InternalCDORevision getRevision(Object value, CDOBranchPoint branchPoint)
  {
    if (value instanceof InternalCDORevision)
    {
      InternalCDORevision revision = (InternalCDORevision)value;

      long timeStamp = branchPoint.getTimeStamp();
      if (timeStamp == CDORevision.UNSPECIFIED_DATE)
      {
        return revision.isHistorical() ? null : revision;
      }

      return revision.isValid(timeStamp) ? revision : null;
    }

    return getRevision(asRevisionList(value), branchPoint);
  }

  private InternalCDORevision getRevision(List<InternalCDORevision> list, CDOBranchPoint branchPoint)
  {
    long timeStamp = branchPoint.getTimeStamp();

    for (InternalCDORevision revision : list)
    {
      if (timeStamp == CDORevision.UNSPECIFIED_DATE)
      {
        if (!revision.isHistorical())
        {
          return revision;
        }
      }
      else
      {
        if (revision.isValid(timeStamp))
        {
          return revision;
        }
      }
    }

    return null;
  }

  private void addRevision(Object listKey, List<InternalCDORevision> list, InternalCDORevision revision, boolean raw)
  {
    boolean resource = isResourceRevision(revision);
    prepareRevision(revision);

    if (!raw)
    {
      // Check version conflict
      int version = revision.getVersion();

      InternalCDORevision rev = getRevisionByVersion(list, version);
      if (rev != null)
      {
        throw new IllegalStateException(
            "Concurrent modification of " + rev.getEClass().getName() + "@" + new CDORevisionKeyImpl(rev.getID(), rev.getBranch(), version));
      }

      // Revise old revision
      int oldVersion = version - 1;
      if (oldVersion >= CDORevision.UNSPECIFIED_VERSION)
      {
        InternalCDORevision oldRevision = getRevisionByVersion(list, oldVersion);
        if (oldRevision != null)
        {
          if (auditing)
          {
            oldRevision.setRevised(revision.getTimeStamp() - 1);
          }
          else
          {
            list.remove(oldRevision);
          }
        }
      }

      // Check duplicate resource
      if (resource)
      {
        checkDuplicateResource(revision);
      }
    }

    // Adjust the list
    if (auditing)
    {
      int size = list.size();

      int lastIndex = size - 1;
      if (lastIndex < 0 || revision.getVersion() > list.get(lastIndex).getVersion())
      {
        list.add(revision);
      }
      else
      {
        int low = 0;
        int high = size;

        while (low < high)
        {
          int middle = low + high >>> 1;

          if (list.get(middle).getVersion() <= revision.getVersion())
          {
            low = middle + 1;
          }
          else
          {
            high = middle;
          }
        }

        list.add(low, revision);
      }
    }
    else
    {
      list.add(revision);
    }

    if (listLimit != UNLIMITED)
    {
      enforceListLimit(list);
    }

    setObjectType(revision);
    compactRevisionList(listKey, list);
  }

  private void addRevision(Object listKey, InternalCDORevision existing, InternalCDORevision revision, boolean raw)
  {
    prepareRevision(revision);

    if (!raw)
    {
      if (existing != null && existing.getVersion() == revision.getVersion())
      {
        throw new IllegalStateException("Concurrent modification of " + existing.getEClass().getName() + "@"
            + new CDORevisionKeyImpl(existing.getID(), existing.getBranch(), revision.getVersion()));
      }

      if (existing != null && existing.getVersion() == revision.getVersion() - 1)
      {
        revisions.remove(listKey);

        if (isResourceRevision(revision))
        {
          checkDuplicateResource(revision);
        }

        if (listLimit != 0)
        {
          revisions.put(listKey, revision);
        }

        setObjectType(revision);
        return;
      }

      if (isResourceRevision(revision))
      {
        checkDuplicateResource(revision);
      }
    }

    if (existing == null)
    {
      if (listLimit != 0)
      {
        revisions.put(listKey, revision);
      }

      setObjectType(revision);
      return;
    }

    List<InternalCDORevision> list = new ArrayList<>();
    list.add(existing);
    list.add(revision);

    if (listLimit != UNLIMITED)
    {
      enforceListLimit(list);
    }

    revisions.put(listKey, list);
    compactRevisionList(listKey, list);
    setObjectType(revision);
  }

  private void prepareRevision(InternalCDORevision revision)
  {
    if (isResourceRevision(revision) && resourceNameFeature == null)
    {
      resourceNameFeature = revision.getEClass().getEStructuralFeature(CDOModelConstants.RESOURCE_NODE_NAME_ATTRIBUTE);
    }
  }

  private boolean isResourceRevision(InternalCDORevision revision)
  {
    return !(revision instanceof SyntheticCDORevision) && revision.isResourceNode();
  }

  private void setObjectType(InternalCDORevision revision)
  {
    CDOID id = revision.getID();

    if (!objectTypes.containsKey(id))
    {
      objectTypes.put(id, revision.getEClass());
    }
  }

  private void compactRevisionList(Object listKey, List<InternalCDORevision> list)
  {
    int size = list.size();
    if (size == 0)
    {
      revisions.remove(listKey);
    }
    else if (size == 1 && !auditing)
    {
      revisions.put(listKey, list.get(0));
    }
  }

  private void compactRevisionList(Object listKey, List<InternalCDORevision> list, Iterator<Map.Entry<Object, Object>> iterator)
  {
    int size = list.size();
    if (size == 0)
    {
      iterator.remove();
    }
    else if (size == 1 && !auditing)
    {
      revisions.put(listKey, list.get(0));
    }
  }

  private void checkDuplicateResource(InternalCDORevision revision)
  {
    CDOID revisionFolder = (CDOID)revision.data().getContainerID();
    String revisionName = (String)revision.data().get(resourceNameFeature, 0);

    IStoreAccessor accessor = StoreThreadLocal.getAccessor();

    CDOID resourceID = accessor.readResourceID(revisionFolder, revisionName, revision);
    if (!CDOIDUtil.isNull(resourceID))
    {
      boolean releasesName = false;

      IStoreAccessor.CommitContext context = StoreThreadLocal.getCommitContext();
      if (context != null)
      {
        for (CDOID detachedID : context.getDetachedObjects())
        {
          if (resourceID.equals(detachedID))
          {
            releasesName = true;
            break;
          }
        }

        if (!releasesName)
        {
          releasesName = releasesName(context.getNewObjects(), resourceID, revisionFolder, revisionName)
              || releasesName(context.getDirtyObjects(), resourceID, revisionFolder, revisionName);
        }
      }

      if (!releasesName)
      {
        throw new CDODuplicateResourceException("Duplicate resource: name=" + revisionName + ", folderID=" + revisionFolder); //$NON-NLS-1$ //$NON-NLS-2$
      }
    }
  }

  private boolean releasesName(InternalCDORevision[] revisions, CDOID resourceID, CDOID folderID, String name)
  {
    for (InternalCDORevision revision : revisions)
    {
      if (resourceID.equals(revision.getID()))
      {
        CDOID finalFolderID = (CDOID)revision.data().getContainerID();
        String finalName = (String)revision.data().get(resourceNameFeature, 0);
        return !folderID.equals(finalFolderID) || !name.equals(finalName);
      }
    }

    return false;
  }

  private void enforceListLimit(List<InternalCDORevision> list)
  {
    while (list.size() > listLimit)
    {
      list.remove(0);
    }
  }

  @SuppressWarnings("unchecked")
  private static List<InternalCDORevision> asRevisionList(Object value)
  {
    return (List<InternalCDORevision>)value;
  }

  /**
   * @author Eike Stepper
   */
  private static final class UpTo implements Predicate<CDOTimeProvider>
  {
    private final long timeStamp;

    public UpTo(long timeStamp)
    {
      this.timeStamp = timeStamp;
    }

    @Override
    public boolean test(CDOTimeProvider commitInfo)
    {
      return commitInfo.getTimeStamp() <= timeStamp;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class DownTo implements Predicate<CDOTimeProvider>
  {
    private final long timeStamp;

    public DownTo(long timeStamp)
    {
      this.timeStamp = timeStamp;
    }

    @Override
    public boolean test(CDOTimeProvider commitInfo)
    {
      return commitInfo.getTimeStamp() >= timeStamp;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class BranchingListKey
  {
    private final CDOID id;

    private final CDOBranch branch;

    public BranchingListKey(CDOID id, CDOBranch branch)
    {
      this.id = id;
      this.branch = branch;
    }

    public CDOID getID()
    {
      return id;
    }

    public CDOBranch getBranch()
    {
      return branch;
    }

    @Override
    public int hashCode()
    {
      return id.hashCode() ^ branch.hashCode();
    }

    @Override
    public boolean equals(Object obj)
    {
      if (obj == this)
      {
        return true;
      }

      if (obj instanceof BranchingListKey)
      {
        BranchingListKey that = (BranchingListKey)obj;
        return id == that.getID() && branch == that.getBranch();
      }

      return false;
    }

    @Override
    public String toString()
    {
      return MessageFormat.format("{0}:{1}", id, branch.getID());
    }
  }

  /**
   * @author Eike Stepper
   */
  private static class CommitInfoKey implements CDOTimeProvider, Comparable<CommitInfoKey>
  {
    private final long timeStamp;

    public CommitInfoKey(long timeStamp)
    {
      this.timeStamp = timeStamp;
    }

    @Override
    public long getTimeStamp()
    {
      return timeStamp;
    }

    @Override
    public int compareTo(CommitInfoKey o)
    {
      return CDOCommonUtil.compareTimeStamps(timeStamp, o.timeStamp);
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class CommitInfo extends CommitInfoKey
  {
    private final CDOBranch branch;

    private final long previousTimeStamp;

    private final String userID;

    private final String comment;

    private final CDOBranchPoint mergeSource;

    public CommitInfo(CDOBranch branch, long timeStamp, long previousTimeStamp, String userID, String comment, CDOBranchPoint mergeSource)
    {
      super(timeStamp);
      this.branch = branch;
      this.previousTimeStamp = previousTimeStamp;
      this.userID = userID;
      this.comment = comment;
      this.mergeSource = mergeSource;
    }

    public CDOBranch getBranch()
    {
      return branch;
    }

    public void handle(InternalCDOCommitInfoManager manager, CDOCommitInfoHandler handler)
    {
      CDOCommitInfo commitInfo = manager.createCommitInfo(branch, getTimeStamp(), previousTimeStamp, userID, comment, mergeSource, null);
      handler.handleCommitInfo(commitInfo);
    }

    @Override
    public String toString()
    {
      return MessageFormat.format("CommitInfo[{0}, {1}, {2}, {3}, {4}, {5}]", branch, getTimeStamp(), previousTimeStamp, userID, comment, mergeSource);
    }
  }

  @Override
  @Deprecated
  public boolean isLocal(CDOID id)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void deleteBranch(int branchID)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void renameBranch(int branchID, String newName)
  {
    throw new UnsupportedOperationException();
  }

  @Override
  @Deprecated
  public void unlock(String durableLockingID)
  {
    throw new UnsupportedOperationException();
  }
}
