/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.cdo.tests.db;

import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.db.IDBStore;
import org.eclipse.emf.cdo.server.db.IDBStoreAccessor;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Exercises bounded raw LOB persistence against DBStore.
 *
 * @author Eike Stepper
 */
public class DBStoreLobBoundaryTest extends AbstractCDOTest
{
  public void testRawStoreBlobConsumesOnlyDeclaredPayload() throws Exception
  {
    byte[] payload = ("raw-blob-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    byte[] id = new CDOBlob(payload).getID();
    assertBlobBoundary(id, payload, false);
    assertBlobBoundary(id, payload, true);
  }

  public void testRawStoreClobConsumesOnlyDeclaredPayload() throws Exception
  {
    String payload = "raw-clob-\ud83d\ude03-" + UUID.randomUUID(); //$NON-NLS-1$
    byte[] id = new CDOClob(payload).getID();
    assertClobBoundary(id, payload, false);
    assertClobBoundary(id, payload, true);
  }

  public void testCompetingRawBlobInsertSurvivesFirstTransactionRollback() throws Exception
  {
    byte[] payload = ("rollback-race-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    byte[] id = new CDOBlob(payload).getID();

    IDBStore store = (IDBStore)getRepository().getStore();
    IDBStoreAccessor firstAccessor = store.getWriter(null);
    IDBStoreAccessor secondAccessor = store.getWriter(null);
    IStoreAccessor.Raw firstRaw = firstAccessor;
    IStoreAccessor.Raw secondRaw = secondAccessor;
    firstRaw.rawStore(id, payload.length, new ByteArrayInputStream(payload));
    CountDownLatch secondInsertStarted = new CountDownLatch(1);
    ExecutorService executor = Executors.newSingleThreadExecutor();

    try
    {
      Future<?> secondInsert = executor.submit(() -> {
        secondInsertStarted.countDown();

        try
        {
          secondRaw.rawStore(id, payload.length, new ByteArrayInputStream(payload));
        }
        catch (IOException ex)
        {
          throw new RuntimeException(ex);
        }
      });

      assertTrue(secondInsertStarted.await(30, TimeUnit.SECONDS));
      firstAccessor.getDBConnection().rollback();
      secondInsert.get(30, TimeUnit.SECONDS);
      secondAccessor.getDBConnection().commit();

      ByteArrayOutputStream stored = new ByteArrayOutputStream();
      IDBStoreAccessor reader = store.getReader(null);

      try
      {
        reader.loadLob(id, stored);
      }
      finally
      {
        reader.release();
      }

      assertTrue(Arrays.equals(payload, stored.toByteArray()));
    }
    finally
    {
      executor.shutdownNow();
      firstAccessor.release();
      secondAccessor.release();
    }
  }

  private void assertBlobBoundary(byte[] id, byte[] payload, boolean duplicate) throws Exception
  {
    IDBStore store = (IDBStore)getRepository().getStore();
    IDBStoreAccessor accessor = store.getWriter(null);
    IStoreAccessor.Raw raw = accessor;

    try
    {
      if (duplicate)
      {
        raw.rawStore(id, payload.length, new ByteArrayInputStream(payload));
        accessor.getDBConnection().commit();
      }

      byte[] input = new byte[payload.length + 1];
      System.arraycopy(payload, 0, input, 0, payload.length);
      input[input.length - 1] = 0x5A;
      ByteArrayInputStream stream = new ByteArrayInputStream(input);
      raw.rawStore(id, payload.length, stream);
      assertEquals(0x5A, stream.read());

      accessor.getDBConnection().rollback();
    }
    finally
    {
      accessor.release();
    }
  }

  private void assertClobBoundary(byte[] id, String payload, boolean duplicate) throws Exception
  {
    IDBStore store = (IDBStore)getRepository().getStore();
    IDBStoreAccessor accessor = store.getWriter(null);
    IStoreAccessor.Raw raw = accessor;

    try
    {
      if (duplicate)
      {
        raw.rawStore(id, payload.length(), new StringReader(payload));
        accessor.getDBConnection().commit();
      }

      StringReader reader = new StringReader(payload + '\u0001');
      raw.rawStore(id, payload.length(), reader);
      assertEquals('\u0001', reader.read());

      accessor.getDBConnection().rollback();
    }
    finally
    {
      accessor.release();
    }
  }
}
