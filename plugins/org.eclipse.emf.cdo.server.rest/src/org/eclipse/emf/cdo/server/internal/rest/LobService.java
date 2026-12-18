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

import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.lob.CDOLob;
import org.eclipse.emf.cdo.common.model.CDOModelUtil;
import org.eclipse.emf.cdo.common.revision.CDOList;
import org.eclipse.emf.cdo.common.revision.CDORevisionData;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestException;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.spi.common.CDOLobStoreImpl;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.server.InternalRepository;

import org.eclipse.net4j.util.HexUtil;
import org.eclipse.net4j.util.io.ExtendedDataInputStream;
import org.eclipse.net4j.util.io.ExtendedDataOutputStream;
import org.eclipse.net4j.util.io.IOUtil;
import org.eclipse.net4j.util.om.monitor.Monitor;

import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EStructuralFeature;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimerTask;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Streams REST large-object transfers through native CDO stores and native commit framing. Uploads are staged on disk
 * per REST service, repository, and authenticated identity; no repository session or accessor is retained between
 * requests.
 *
 * @author Eike Stepper
 */
public final class LobService implements AutoCloseable
{
  private final Map<String, Stage> stages = new HashMap<>();

  private final Set<Stage> pendingCleanup = new HashSet<>();

  private final Set<Path> pendingFileCleanup = new HashSet<>();

  private final Object lifecycleLock = new Object();

  private final CDORestConfiguration configuration;

  private final File root;

  private volatile boolean closed;

  private int activeLeases;

  private long storageBytes;

  private long reservedStorageBytes;

  private final Map<Path, Long> accountedFiles = new HashMap<>();

  private TimerTask cleanupTask;

  /**
   * Creates the service staging area outside the repository checkout.
   */
  public LobService(CDORestConfiguration configuration)
  {
    this.configuration = new CDORestConfiguration(configuration);

    try
    {
      root = Files.createTempDirectory("cdo-rest-lobs-").toFile(); //$NON-NLS-1$
    }
    catch (IOException ex)
    {
      throw new IllegalStateException("Could not create the REST LOB staging area", ex); //$NON-NLS-1$
    }
  }

  /**
   * Starts periodic expiration of uploads that were abandoned before a commit.
   */
  public void activate()
  {
    synchronized (lifecycleLock)
    {
      ensureOpen();
    }

    long expirationMillis = configuration.getLobStagingTimeoutMillis();
    cleanupTask = Monitor.scheduleAtFixedRate(this::cleanupExpired, expirationMillis, Math.min(expirationMillis, TimeUnit.MINUTES.toMillis(1)));
  }

  /**
   * Stores one upload using native digest and content-size rules.
   *
   * @param repository the active repository that owns the pending transfer
   * @param userID the authenticated identity that owns the pending transfer
   * @param binary {@code true} for a BLOB, {@code false} for a UTF-8 CLOB
   * @param requestBody the HTTP payload stream
   * @return the native CDO LOB calculated from the payload
   * @throws IOException if a transfer or temporary-file operation fails
   */
  public CDOLob<?> upload(InternalRepository repository, String userID, boolean binary, InputStream requestBody) throws IOException
  {
    try (StageLease lease = acquireStage(repository, userID))
    {
      Stage stage = lease.stage;
      Path payload = Files.createTempFile(stage.directory.toPath(), "upload-", ".tmp"); //$NON-NLS-1$ //$NON-NLS-2$

      try
      {
        copyBounded(requestBody, payload.toFile(), configuration.getMaxLobUploadBytes());

        synchronized (stage.storeLock)
        {
          ensureStageOpen(stage);
          deletePending(stage);

          StorageReservation reservation = reserveStorageCapacity(binary ? Files.size(payload) : getCharacterStorageCapacity(Files.size(payload)));

          try
          {
            if (binary)
            {
              try (InputStream input = new BufferedInputStream(new FileInputStream(payload.toFile())))
              {
                CDOBlob blob = new CDOBlob(input, stage.store);
                register(stage, "blob", blob, reservation); //$NON-NLS-1$
                return blob;
              }
            }

            validateUTF8(payload);

            try (Reader reader = new StrictUTF8Reader(new BufferedInputStream(new FileInputStream(payload.toFile()))))
            {
              CDOClob clob = new CDOClob(reader, stage.store);
              register(stage, "clob", clob, reservation); //$NON-NLS-1$
              return clob;
            }
          }
          catch (IOException | RuntimeException ex)
          {
            cleanupNativeTemporaryFiles(stage, ex);
            throw ex;
          }
          finally
          {
            reservation.close();
          }
        }
      }
      finally
      {
        deleteAccounted(payload);
      }
    }
  }

  /**
   * Resolves a staged value only for the identity and repository that uploaded it.
   *
   * @param repository the repository receiving the commit
   * @param userID the authenticated identity making the commit
   * @param kind the expected kind, either {@code blob} or {@code clob}
   * @param id the claimed native digest
   * @param size the claimed native byte or character size
   * @return the matching staged LOB, or {@code null} if this identity has not staged it
   */
  public CDOLob<?> findStaged(InternalRepository repository, String userID, String kind, byte[] id, long size)
  {
    CDOLob<?> lob = findStaged(repository, userID, kind, id);
    return lob != null && lob.getSize() == size ? lob : null;
  }

  /**
   * Finds identity-owned staged content without trusting the client-supplied size, for cleanup after a commit attempt.
   *
   * @param repository the repository receiving the commit
   * @param userID the authenticated identity making the commit
   * @param kind the expected kind, either {@code blob} or {@code clob}
   * @param id the claimed native digest
   * @return the staged LOB with that identity, or {@code null} if this identity has not staged it
   */
  public CDOLob<?> findStaged(InternalRepository repository, String userID, String kind, byte[] id)
  {
    try (StageLease lease = acquireExistingStage(repository, userID))
    {
      if (lease == null)
      {
        return null;
      }

      synchronized (lifecycleLock)
      {
        return lease.stage.retired ? null : lease.stage.lobs.get(key(kind, id));
      }
    }
  }

  /**
   * Finds staged content while retaining the lease that protects its staging area.
   *
   * @param retainedLease the active lease held by the committing request
   * @param kind the expected kind, either {@code blob} or {@code clob}
   * @param id the claimed native digest
   * @return the matching staged LOB, or {@code null} if none is staged
   */
  public CDOLob<?> findStaged(StageLease retainedLease, String kind, byte[] id)
  {
    if (retainedLease == null)
    {
      return null;
    }

    synchronized (lifecycleLock)
    {
      return retainedLease.stage.lobs.get(key(kind, id));
    }
  }

  /**
   * Finds staged content by digest and verifies its native size while the lease remains active.
   *
   * @param retainedLease the active lease held by the committing request
   * @param kind the expected kind, either {@code blob} or {@code clob}
   * @param id the claimed native digest
   * @param size the claimed native byte or character size
   * @return the matching staged LOB, or {@code null} if its digest or size does not match
   */
  public CDOLob<?> findStaged(StageLease retainedLease, String kind, byte[] id, long size)
  {
    CDOLob<?> lob = findStaged(retainedLease, kind, id);
    return lob != null && lob.getSize() == size ? lob : null;
  }

  /**
   * Removes all staged content for one repository after its lifecycle ends.
   *
   * @param repositoryUUID the stable repository identifier
   */
  public void removeRepository(String repositoryUUID)
  {
    List<Stage> cleanup = new ArrayList<>();

    synchronized (lifecycleLock)
    {
      for (Iterator<Map.Entry<String, Stage>> it = stages.entrySet().iterator(); it.hasNext();)
      {
        Map.Entry<String, Stage> entry = it.next();
        if (entry.getKey().startsWith(repositoryUUID + '\u0000'))
        {
          Stage stage = entry.getValue();
          stage.retired = true;
          it.remove();

          if (stage.activeLeases == 0)
          {
            cleanup.add(stage);
          }

          else
          {
            pendingCleanup.add(stage);
          }
        }
      }
    }

    cleanupStages(cleanup);
  }

  /**
   * Removes staged values consumed by one commit attempt.
   *
   * @param retainedLease the lease for the exact staging generation used by the commit attempt
   * @param lobs staged values referenced by the attempted commit
   */
  public void consume(StageLease retainedLease, List<CDOLob<?>> lobs)
  {
    if (retainedLease == null || lobs.isEmpty())
    {
      return;
    }

    Stage stage = retainedLease.stage;

    synchronized (lifecycleLock)
    {
      for (CDOLob<?> lob : lobs)
      {
        String kind = lob instanceof CDOBlob ? "blob" : "clob"; //$NON-NLS-1$

        CDOLob<?> staged = stage.lobs.get(key(kind, lob.getID()));
        if (staged != null)
        {
          Path path = staged.getStoreFile().toPath();
          stage.pendingDeletion.put(path, accountedFiles.getOrDefault(path, Long.valueOf(0)));
        }
      }

      stage.lastAccess = System.currentTimeMillis();
    }

    synchronized (stage.storeLock)
    {
      deletePending(stage);
    }
  }

  /**
   * Creates the native commit stream containing only LOBs not already present in the repository.
   *
   * @param repository the active repository
   * @param userID the authenticated identity whose staging area is used
   * @param lobs LOB values referenced by the pending commit
   * @param retainedLease the request lease that keeps its staging area alive
   * @return a closeable native LOB stream ready for {@code InternalCommitContext.setLobs}
   * @throws IOException if a staged file cannot be streamed
   */
  public LobTransfer createTransfer(InternalRepository repository, String userID, List<CDOLob<?>> lobs, StageLease retainedLease) throws IOException
  {
    StageLease lease = retainedLease == null ? acquireStage(repository, userID) : retainStageLease(retainedLease);
    if (lease == null)
    {
      return null;
    }

    boolean transferOwnsLease = false;

    try
    {
      Stage stage = lease.stage;
      Map<String, CDOLob<?>> stagedSnapshot;

      synchronized (lifecycleLock)
      {
        ensureOpen();
        stagedSnapshot = new LinkedHashMap<>(stage.lobs);
      }

      Map<String, CDOLob<?>> unique = new LinkedHashMap<>();

      for (CDOLob<?> lob : lobs)
      {
        unique.put(key(lob instanceof CDOBlob ? "blob" : "clob", lob.getID()), lob); //$NON-NLS-1$ //$NON-NLS-2$
      }

      List<CDOLob<?>> missing = new ArrayList<>(unique.values());
      List<byte[]> ids = new ArrayList<>(missing.size());

      for (CDOLob<?> lob : missing)
      {
        ids.add(lob.getID());
      }

      repository.queryLobs(ids);
      List<CDOLob<?>> toTransfer = new ArrayList<>();

      for (CDOLob<?> lob : missing)
      {
        if (!containsID(ids, lob.getID()))
        {
          toTransfer.add(lob);
        }
      }

      File transferFile = File.createTempFile("commit-", ".lobs", root); //$NON-NLS-1$
      boolean success = false;

      try
      {
        try (ExtendedDataOutputStream output = new ExtendedDataOutputStream(new BufferedOutputStream(new AccountingOutputStream(transferFile))))
        {
          output.writeInt(toTransfer.size());

          for (CDOLob<?> lob : toTransfer)
          {
            String lobKey = key(lob instanceof CDOBlob ? "blob" : "clob", lob.getID()); //$NON-NLS-1$ //$NON-NLS-2$

            CDOLob<?> staged = stagedSnapshot.get(lobKey);
            if (staged == null || staged.getSize() != lob.getSize())
            {
              throw new CDORestException(422, "lob-content-unavailable", "The LOB content is not staged for this repository and authenticated identity."); //$NON-NLS-1$
            }

            output.writeByteArray(lob.getID());
            output.writeLong(lob.getSize());

            if (lob instanceof CDOBlob)
            {
              output.writeBoolean(true);

              try (InputStream input = ((CDOBlob)staged).getContents())
              {
                IOUtil.copyBinary(input, output, lob.getSize());
              }
            }
            else
            {
              output.writeBoolean(false);
              output.writeLong(staged.getByteCount());
              Files.copy(staged.getStoreFile().toPath(), output);
            }
          }
        }

        success = true;
      }
      finally
      {
        if (!success)
        {
          deleteAccounted(transferFile.toPath());
        }
      }

      LobTransfer transfer;

      try
      {
        transfer = new LobTransfer(this, transferFile, lease);
      }
      catch (IOException ex)
      {
        try
        {
          deleteAccounted(transferFile.toPath());
        }
        catch (IOException cleanupFailure)
        {
          ex.addSuppressed(cleanupFailure);
        }

        throw ex;
      }

      transferOwnsLease = true;
      return transfer;
    }
    finally
    {
      if (!transferOwnsLease)
      {
        lease.close();
      }
    }
  }

  /**
   * Retains an existing staging area while a commit transfers its LOB content.
   *
   * @param repository the repository receiving the commit
   * @param userID the authenticated identity making the commit
   * @return a lease for the existing staging area, or {@code null} if none exists
   */
  public StageLease retainStage(InternalRepository repository, String userID)
  {
    return acquireExistingStage(repository, userID);
  }

  /**
   * Stops expiration and removes all staged content and temporary transfer files owned by this service instance.
   */
  @Override
  public void close()
  {
    List<Stage> cleanup;

    synchronized (lifecycleLock)
    {
      if (closed)
      {
        return;
      }

      closed = true;

      if (cleanupTask != null)
      {
        cleanupTask.cancel();
        cleanupTask = null;
      }

      cleanup = retireStages(stages.values());
      stages.clear();
      List<Stage> active = new ArrayList<>();

      cleanup.removeIf(stage -> {
        if (stage.activeLeases != 0)
        {
          active.add(stage);
          return true;
        }

        return false;
      });

      pendingCleanup.addAll(active);
    }

    cleanupStages(cleanup);
    deleteRootIfIdle();
  }

  private StageLease acquireStage(InternalRepository repository, String userID)
  {
    return acquireStage(repository, userID, true);
  }

  private StageLease acquireExistingStage(InternalRepository repository, String userID)
  {
    return acquireStage(repository, userID, false);
  }

  private StageLease retainStageLease(StageLease lease)
  {
    if (lease == null)
    {
      return null;
    }

    synchronized (lifecycleLock)
    {
      if (lease.closed || lease.stage.activeLeases == 0)
      {
        return null;
      }

      ++lease.stage.activeLeases;
      ++activeLeases;
      return new StageLease(this, lease.stage);
    }
  }

  private StageLease acquireStage(InternalRepository repository, String userID, boolean create)
  {
    List<Stage> cleanup = new ArrayList<>();
    Stage stage;

    synchronized (lifecycleLock)
    {
      ensureOpen();
      cleanup.addAll(retireExpiredLocked(System.currentTimeMillis()));
      String repositoryUUID = repository.getUUID();
      String identity = userID == null ? "N" : "U" + userID; //$NON-NLS-1$
      String mapKey = repositoryUUID + '\u0000' + identity;
      stage = stages.get(mapKey);

      while (stage != null && stage.cleaningPending)
      {
        try
        {
          lifecycleLock.wait();
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new CDORestException(503, "lob-operation-interrupted", "The LOB staging operation was interrupted."); //$NON-NLS-1$
        }

        ensureOpen();
        cleanup.addAll(retireExpiredLocked(System.currentTimeMillis()));
        stage = stages.get(mapKey);
      }

      if (stage == null && create)
      {
        String directoryName = digestName(mapKey) + '-' + UUID.randomUUID();

        File directory = new File(root, directoryName);
        if (!directory.mkdirs() && !directory.isDirectory())
        {
          throw new IllegalStateException("Could not create the LOB staging directory"); //$NON-NLS-1$
        }

        stage = new Stage(directory, new CDOLobStoreImpl(directory));
        stages.put(mapKey, stage);
      }

      if (stage != null)
      {
        ++stage.activeLeases;
        ++activeLeases;
        stage.lastAccess = System.currentTimeMillis();
      }
    }

    cleanupStages(cleanup);
    return stage == null ? null : new StageLease(this, stage);
  }

  private void register(Stage stage, String kind, CDOLob<?> lob, StorageReservation reservation)
  {
    try
    {
      accountExisting(lob.getStoreFile().toPath(), reservation);
    }
    catch (RuntimeException ex)
    {
      try
      {
        deleteAccounted(lob.getStoreFile().toPath());
      }
      catch (IOException deleteFailure)
      {
        ex.addSuppressed(deleteFailure);
      }

      throw ex;
    }

    long contentSize = lob.getStoreFile().length();
    boolean rejected = false;

    synchronized (lifecycleLock)
    {
      ensureStageOpen(stage);
      String key = key(kind, lob.getID());

      if (!stage.lobs.containsKey(key))
      {
        long maxStagedBytes = configuration.getMaxStagedLobBytes();
        if (maxStagedBytes != CDORestConfiguration.UNLIMITED && contentSize > maxStagedBytes - stage.stagedBytes)
        {
          rejected = true;
        }
        else
        {
          stage.lobs.put(key, lob);
          stage.stagedBytes += contentSize;
        }
      }

      stage.lastAccess = System.currentTimeMillis();
    }

    if (rejected)
    {
      try
      {
        deleteAccounted(lob.getStoreFile().toPath());
      }
      catch (IOException ex)
      {
        throw new IllegalStateException("Could not remove a rejected staged LOB file", ex); //$NON-NLS-1$
      }

      throw new CDORestException(413, "lob-staging-limit", "The authenticated identity has reached its aggregate LOB staging limit."); //$NON-NLS-1$
    }
  }

  private void cleanupExpired()
  {
    List<Stage> cleanup;
    List<Stage> retryCleanup;
    List<Path> retryFiles;

    synchronized (lifecycleLock)
    {
      cleanup = retireExpiredLocked(System.currentTimeMillis());
      retryCleanup = new ArrayList<>();

      for (Stage stage : pendingCleanup)
      {
        if (stage.activeLeases == 0)
        {
          retryCleanup.add(stage);
        }
      }

      pendingCleanup.removeAll(retryCleanup);
      retryFiles = new ArrayList<>(pendingFileCleanup);
    }

    cleanupStages(cleanup);
    cleanupStages(retryCleanup);

    for (Path path : retryFiles)
    {
      try
      {
        deleteAccounted(path);
      }
      catch (IOException ex)
      {
        // Keep failed deletions accounted and queued for the next cleanup pass.
      }
    }

    deleteRootIfIdle();
  }

  private List<Stage> retireExpiredLocked(long now)
  {
    List<Stage> cleanup = new ArrayList<>();

    for (Iterator<Map.Entry<String, Stage>> it = stages.entrySet().iterator(); it.hasNext();)
    {
      Stage stage = it.next().getValue();
      if (now - stage.lastAccess >= configuration.getLobStagingTimeoutMillis())
      {
        stage.retired = true;
        it.remove();

        if (stage.activeLeases == 0)
        {
          cleanup.add(stage);
        }

        else
        {
          pendingCleanup.add(stage);
        }
      }
    }

    return cleanup;
  }

  private void ensureOpen()
  {
    if (closed)
    {
      throw new CDORestException(503, "lob-service-unavailable", "The REST LOB service is not active."); //$NON-NLS-1$
    }
  }

  private void ensureStageOpen(Stage stage)
  {
    ensureOpen();

    if (stage.retired)
    {
      throw new CDORestException(503, "lob-stage-retired", "The LOB staging area is no longer available."); //$NON-NLS-1$
    }
  }

  private void release(Stage stage)
  {
    List<Stage> cleanup = List.of();
    boolean cleanPending = false;

    synchronized (lifecycleLock)
    {
      --stage.activeLeases;
      --activeLeases;

      if (stage.activeLeases == 0)
      {
        if (stage.retired && pendingCleanup.remove(stage))
        {
          cleanup = List.of(stage);
        }
        else
        {
          cleanPending = true;
        }
      }
    }

    cleanupStages(cleanup);

    if (cleanPending)
    {
      synchronized (stage.storeLock)
      {
        deletePending(stage);
      }
    }

    deleteRootIfIdle();
  }

  private void cleanupStages(List<Stage> cleanup)
  {
    for (Stage stage : cleanup)
    {
      try
      {
        synchronized (stage.storeLock)
        {
          delete(stage.directory);

          synchronized (lifecycleLock)
          {
            for (Iterator<Path> it = accountedFiles.keySet().iterator(); it.hasNext();)
            {
              Path path = it.next();
              if (path.startsWith(stage.directory.toPath()))
              {
                storageBytes -= accountedFiles.get(path).longValue();
                it.remove();
              }
            }
          }
        }
      }
      catch (RuntimeException ex)
      {
        synchronized (lifecycleLock)
        {
          pendingCleanup.add(stage);
        }
      }
    }
  }

  private void deletePending(Stage stage)
  {
    List<Path> paths;

    synchronized (lifecycleLock)
    {
      if (stage.activeLeases > 1)
      {
        return;
      }

      stage.cleaningPending = true;
      paths = new ArrayList<>(stage.pendingDeletion.keySet());
    }

    try
    {
      for (Path path : paths)
      {
        try
        {
          Files.deleteIfExists(path);
        }
        catch (IOException ex)
        {
          throw new IllegalStateException("Could not remove consumed staged LOB content", ex); //$NON-NLS-1$
        }

        synchronized (lifecycleLock)
        {
          Long stagedSize = stage.pendingDeletion.get(path);

          Long size = accountedFiles.remove(path);
          if (size != null)
          {
            storageBytes -= size.longValue();
          }

          stage.pendingDeletion.remove(path);

          if (stagedSize != null)
          {
            stage.stagedBytes -= stagedSize.longValue();
          }

          for (Iterator<Map.Entry<String, CDOLob<?>>> it = stage.lobs.entrySet().iterator(); it.hasNext();)
          {
            Map.Entry<String, CDOLob<?>> entry = it.next();
            if (entry.getValue().getStoreFile().toPath().equals(path))
            {
              it.remove();
            }
          }
        }
      }
    }
    finally
    {
      synchronized (lifecycleLock)
      {
        stage.cleaningPending = false;
        lifecycleLock.notifyAll();
      }
    }
  }

  private void deleteRootIfIdle()
  {
    synchronized (lifecycleLock)
    {
      if (!closed || activeLeases != 0)
      {
        return;
      }
    }

    delete(root);

    synchronized (lifecycleLock)
    {
      if (!root.exists())
      {
        accountedFiles.clear();
        pendingFileCleanup.clear();
        pendingCleanup.clear();
        storageBytes = 0;
        reservedStorageBytes = 0;
      }
    }
  }

  private void accountExisting(Path path, StorageReservation reservation)
  {
    try
    {
      long amount = Files.size(path);

      synchronized (lifecycleLock)
      {
        long already = accountedFiles.getOrDefault(path, Long.valueOf(0)).longValue();
        long delta = amount - already;
        long maximum = configuration.getMaxLobStorageBytes();
        reservedStorageBytes -= reservation.amount;

        if (delta > 0 && maximum != CDORestConfiguration.UNLIMITED && delta > maximum - storageBytes - reservedStorageBytes)
        {
          reservedStorageBytes += reservation.amount;
          throw new CDORestException(413, "lob-storage-limit", "The REST service has reached its aggregate LOB storage limit."); //$NON-NLS-1$
        }

        storageBytes += delta;
        accountedFiles.put(path, Long.valueOf(amount));
        reservation.active = false;
      }
    }
    catch (IOException ex)
    {
      throw new IllegalStateException("Could not inspect staged LOB content", ex); //$NON-NLS-1$
    }
  }

  private void reserveStorage(Path path, long amount)
  {
    synchronized (lifecycleLock)
    {
      long already = accountedFiles.getOrDefault(path, Long.valueOf(0)).longValue();
      long delta = amount - already;
      long maximum = configuration.getMaxLobStorageBytes();

      if (delta > 0 && maximum != CDORestConfiguration.UNLIMITED && delta > maximum - storageBytes - reservedStorageBytes)
      {
        throw new CDORestException(413, "lob-storage-limit", "The REST service has reached its aggregate LOB storage limit."); //$NON-NLS-1$
      }

      storageBytes += delta;
      accountedFiles.put(path, Long.valueOf(amount));
    }
  }

  private StorageReservation reserveStorageCapacity(long amount)
  {
    synchronized (lifecycleLock)
    {
      long maximum = configuration.getMaxLobStorageBytes();

      if (amount < 0 || maximum != CDORestConfiguration.UNLIMITED && amount > maximum - storageBytes - reservedStorageBytes)
      {
        throw new CDORestException(413, "lob-storage-limit", "The REST service has reached its aggregate LOB storage limit."); //$NON-NLS-1$
      }

      reservedStorageBytes += amount;
      return new StorageReservation(this, amount);
    }
  }

  private void releaseStorageCapacity(StorageReservation reservation)
  {
    synchronized (lifecycleLock)
    {
      if (reservation.active)
      {
        reservation.active = false;
        reservedStorageBytes -= reservation.amount;
      }
    }
  }

  private void deleteAccounted(Path path) throws IOException
  {
    try
    {
      Files.deleteIfExists(path);
    }
    catch (IOException ex)
    {
      synchronized (lifecycleLock)
      {
        pendingFileCleanup.add(path);
      }

      throw ex;
    }

    synchronized (lifecycleLock)
    {
      pendingFileCleanup.remove(path);
      Long size = accountedFiles.remove(path);
      if (size != null)
      {
        storageBytes -= size.longValue();
      }
    }
  }

  private void cleanupNativeTemporaryFiles(Stage stage, Throwable failure)
  {
    File[] files = stage.directory.listFiles(file -> file.getName().startsWith("contents") && file.getName().endsWith(".tmp")); //$NON-NLS-1$
    if (files == null)
    {
      return;
    }

    for (File file : files)
    {
      try
      {
        deleteAccounted(file.toPath());
      }
      catch (IOException ex)
      {
        failure.addSuppressed(ex);
      }
    }
  }

  private long copyBounded(InputStream input, File file, long maximum) throws IOException
  {
    long count = 0;
    byte[] buffer = new byte[64 * 1024];

    try (OutputStream output = new BufferedOutputStream(new FileOutputStream(file)))
    {
      int read;

      while ((read = input.read(buffer)) != -1)
      {
        count += read;

        if (maximum != CDORestConfiguration.UNLIMITED && count > maximum)
        {
          throw new CDORestException(413, "lob-upload-limit", "The LOB upload exceeds the configured individual or aggregate limit."); //$NON-NLS-1$
        }

        reserveStorage(file.toPath(), count);
        output.write(buffer, 0, read);
      }
    }

    return count;
  }

  private static List<Stage> retireStages(Iterable<Stage> stages)
  {
    List<Stage> cleanup = new ArrayList<>();

    for (Stage stage : stages)
    {
      stage.retired = true;
      cleanup.add(stage);
    }

    return cleanup;
  }

  private static long getCharacterStorageCapacity(long utf8Bytes)
  {
    double maximum = utf8Bytes * Charset.defaultCharset().newEncoder().maxBytesPerChar();
    return maximum >= Long.MAX_VALUE ? Long.MAX_VALUE : (long)Math.ceil(maximum);
  }

  private static String key(String kind, byte[] id)
  {
    return kind + ':' + HexUtil.bytesToHex(id);
  }

  private static boolean containsID(List<byte[]> ids, byte[] expected)
  {
    for (byte[] id : ids)
    {
      if (Arrays.equals(id, expected))
      {
        return true;
      }
    }

    return false;
  }

  private static String digestName(String value)
  {
    try
    {
      return HexUtil.bytesToHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
    }
    catch (NoSuchAlgorithmException ex)
    {
      throw new IllegalStateException(ex);
    }
  }

  private static void delete(File file)
  {
    if (file.isDirectory())
    {
      File[] children = file.listFiles();
      if (children != null)
      {
        for (File child : children)
        {
          delete(child);
        }
      }
    }

    if (file.exists() && !file.delete())
    {
      throw new IllegalStateException("Could not delete REST LOB staging file " + file); //$NON-NLS-1$
    }
  }

  private static void validateUTF8(Path path) throws IOException
  {
    try (Reader reader = new StrictUTF8Reader(new BufferedInputStream(new FileInputStream(path.toFile()))))
    {
      char[] buffer = new char[16 * 1024];

      while (reader.read(buffer) != -1)
      {
      }
    }
  }

  /**
   * Streams the content named by an authorized revision feature to the HTTP response.
   *
   * @param response the response receiving raw content
   * @param context the request context that authorized the exact revision
   * @param revision the exact authorized revision selected by the route
   * @param featureName the persistent attribute name
   * @param index the collection index, or {@code null} for a single-valued attribute
   * @throws IOException if the repository or response stream fails
   */
  public static void writeDownload(CDORestResponse response, RepositoryRequestContext context, InternalCDORevision revision, String featureName, Integer index,
      boolean exactRevision) throws IOException
  {
    boolean readable = exactRevision ? context.getPermission(revision, revision.getBranch().getPoint(revision.getTimeStamp())).isReadable()
        : context.getPermission(revision).isReadable();
    if (!readable)
    {
      throw new CDORestException(403, "revision-access-denied", "The authenticated identity cannot read the selected object revision."); //$NON-NLS-1$
    }

    EStructuralFeature feature = revision.getEClass().getEStructuralFeature(featureName);
    if (!(feature instanceof EAttribute) || !CDOModelUtil.getClassInfo(revision.getEClass()).isPersistent(feature) || feature.isDerived()
        || feature.isVolatile())
    {
      throw new CDORestException(404, "lob-feature-not-found", "The selected feature is not a persistent attribute."); //$NON-NLS-1$
    }

    Class<?> type = ((EAttribute)feature).getEAttributeType().getInstanceClass();
    if (type != CDOBlob.class && type != CDOClob.class)
    {
      throw new CDORestException(404, "lob-feature-not-found", "The selected feature is not a large-object attribute."); //$NON-NLS-1$
    }

    Object rawValue;
    if (feature.isMany())
    {
      if (index == null)
      {
        throw new CDORestException(400, "missing-lob-index", "A collection-valued large-object feature requires an index."); //$NON-NLS-1$
      }

      if (index.intValue() < 0 || index.intValue() >= revision.size(feature))
      {
        throw new CDORestException(404, "lob-value-not-found", "The selected large-object collection index does not exist."); //$NON-NLS-1$
      }

      context.getRepository().ensureChunk(revision, feature, index.intValue(), index.intValue() + 1);
      CDOList values = revision.getListOrNull(feature);
      rawValue = values == null || !values.isLoadedAt(index.intValue()) ? null : values.get(index.intValue(), false);
    }
    else
    {
      if (index != null)
      {
        throw new CDORestException(400, "unexpected-lob-index", "A single-valued large-object feature does not accept an index."); //$NON-NLS-1$
      }

      rawValue = revision.getValue(feature);
    }

    if (!(rawValue instanceof CDOLob))
    {
      if (rawValue == null || rawValue == CDORevisionData.NIL)
      {
        throw new CDORestException(404, "lob-value-not-found", "The selected feature value does not contain large-object content."); //$NON-NLS-1$
      }

      throw new CDORestException(500, "invalid-lob-value", "The selected native large-object value has an unsupported representation."); //$NON-NLS-1$
    }

    CDOLob<?> value = (CDOLob<?>)rawValue;
    List<byte[]> ids = new ArrayList<>();
    ids.add(value.getID());
    context.getRepository().queryLobs(ids);

    if (ids.isEmpty())
    {
      throw new CDORestException(404, "lob-content-not-found", "The selected revision refers to missing large-object content."); //$NON-NLS-1$
    }

    response.setStatus(200);

    if (value instanceof CDOBlob)
    {
      response.setHeader("Content-Type", "application/octet-stream"); //$NON-NLS-1$
      response.setHeader("Content-Length", Long.toString(value.getSize())); //$NON-NLS-1$
      response.setHeader("X-CDO-LOB-Size", Long.toString(value.getSize())); //$NON-NLS-1$
      context.getRepository().loadLob(value.getID(), response.getOutputStream());
      return;
    }

    response.setHeader("Content-Type", "text/plain; charset=utf-8"); //$NON-NLS-1$
    response.setHeader("X-CDO-LOB-Size", Long.toString(value.getSize())); //$NON-NLS-1$
    Writer utf8Writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8);

    try (CharacterTranscodingOutputStream transcoder = new CharacterTranscodingOutputStream(utf8Writer, Charset.defaultCharset()))
    {
      context.getRepository().loadLob(value.getID(), transcoder);
      utf8Writer.flush();
    }
  }

  /**
   * Reserves aggregate storage before bytes are written to a commit transfer file.
   *
   * @author Eike Stepper
   */
  private final class AccountingOutputStream extends OutputStream
  {
    private final FileOutputStream output;

    private final Path path;

    private long count;

    public AccountingOutputStream(File file) throws IOException
    {
      output = new FileOutputStream(file);
      path = file.toPath();
    }

    @Override
    public void write(int value) throws IOException
    {
      reserveStorage(path, ++count);
      output.write(value);
    }

    @Override
    public void write(byte[] values, int offset, int length) throws IOException
    {
      reserveStorage(path, count + length);
      output.write(values, offset, length);
      count += length;
    }

    @Override
    public void flush() throws IOException
    {
      output.flush();
    }

    @Override
    public void close() throws IOException
    {
      output.close();
    }
  }

  /**
   * Decodes HTTP character uploads using strict UTF-8 validation.
   *
   * @author Eike Stepper
   */
  private static final class StrictUTF8Reader extends Reader
  {
    private final Reader delegate;

    private StrictUTF8Reader(InputStream input) throws IOException
    {
      delegate = new InputStreamReader(input,
          StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
    }

    @Override
    public int read(char[] cbuf, int off, int len) throws IOException
    {
      return delegate.read(cbuf, off, len);
    }

    @Override
    public void close() throws IOException
    {
      delegate.close();
    }
  }

  /**
   * Converts the native repository character encoding to UTF-8 while streaming to the HTTP response.
   *
   * @author Eike Stepper
   */
  private static final class CharacterTranscodingOutputStream extends OutputStream
  {
    private final Writer writer;

    private final CharsetDecoder decoder;

    private ByteBuffer bytes = ByteBuffer.allocate(16 * 1024);

    private final CharBuffer characters = CharBuffer.allocate(8 * 1024);

    public CharacterTranscodingOutputStream(Writer writer, Charset charset)
    {
      this.writer = writer;
      decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
    }

    @Override
    public void write(int value) throws IOException
    {
      byte[] one = { (byte)value };
      write(one, 0, 1);
    }

    @Override
    public void write(byte[] values, int offset, int length) throws IOException
    {
      while (length > 0)
      {
        int copied = Math.min(length, bytes.remaining());
        bytes.put(values, offset, copied);
        offset += copied;
        length -= copied;
        decode(false);
      }
    }

    @Override
    public void flush() throws IOException
    {
      writer.flush();
    }

    @Override
    public void close() throws IOException
    {
      decode(true);
      writer.flush();
    }

    private void decode(boolean endOfInput) throws IOException
    {
      bytes.flip();
      CoderResult result;

      do
      {
        result = decoder.decode(bytes, characters, endOfInput);
        characters.flip();
        writer.write(characters.array(), characters.position(), characters.remaining());
        characters.clear();

        if (result.isError())
        {
          result.throwException();
        }
      } while (result.isOverflow());

      bytes.compact();

      if (endOfInput)
      {
        result = decoder.flush(characters);
        if (result.isError())
        {
          result.throwException();
        }

        characters.flip();
        writer.write(characters.array(), characters.position(), characters.remaining());
        characters.clear();
      }
    }
  }

  /**
   * Tracks one repository and authenticated identity's staged native LOB content.
   *
   * @author Eike Stepper
   */
  private static final class Stage
  {
    public final File directory;

    public final CDOLobStoreImpl store;

    public final Object storeLock = new Object();

    public final Map<String, CDOLob<?>> lobs = new LinkedHashMap<>();

    public final Map<Path, Long> pendingDeletion = new LinkedHashMap<>();

    public long stagedBytes;

    public long lastAccess = System.currentTimeMillis();

    public int activeLeases;

    public boolean retired;

    public boolean cleaningPending;

    public Stage(File directory, CDOLobStoreImpl store)
    {
      this.directory = directory;
      this.store = store;
    }
  }

  /**
   * Reserves aggregate storage while the native LOB store creates its content file.
   *
   * @author Eike Stepper
   */
  private static final class StorageReservation implements AutoCloseable
  {
    public final long amount;

    public boolean active = true;

    private final LobService service;

    public StorageReservation(LobService service, long amount)
    {
      this.service = service;
      this.amount = amount;
    }

    @Override
    public void close()
    {
      service.releaseStorageCapacity(this);
    }
  }

  /**
   * Keeps one staging directory alive while an operation or commit transfer uses it.
   *
   * @author Eike Stepper
   */
  public static final class StageLease implements AutoCloseable
  {
    public final Stage stage;

    public boolean closed;

    private final LobService service;

    private StageLease(LobService service, Stage stage)
    {
      this.service = service;
      this.stage = stage;
    }

    @Override
    public void close()
    {
      if (!closed)
      {
        closed = true;
        service.release(stage);
      }
    }
  }

  /**
   * Owns the temporary file containing native commit LOB framing.
   *
   * @author Eike Stepper
   */
  public static final class LobTransfer implements AutoCloseable
  {
    private final LobService service;

    private final File file;

    private final StageLease lease;

    private final ExtendedDataInputStream input;

    public LobTransfer(LobService service, File file, StageLease lease) throws IOException
    {
      this.service = service;
      this.file = file;
      this.lease = lease;
      input = new ExtendedDataInputStream(new BufferedInputStream(new FileInputStream(file)));
    }

    /**
     * Returns the framed LOB stream for the native commit context.
     *
     * @return the LOB framing stream
     */
    public ExtendedDataInputStream getInput()
    {
      return input;
    }

    @Override
    public void close() throws IOException
    {
      try
      {
        input.close();
      }
      finally
      {
        try
        {
          service.deleteAccounted(file.toPath());
        }
        finally
        {
          lease.close();
        }
      }
    }
  }
}
