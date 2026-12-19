/*
 * Copyright (c) 2010-2013, 2019, 2022, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.tests.general;

import org.eclipse.emf.cdo.common.lob.CDOBlob;
import org.eclipse.emf.cdo.common.lob.CDOClob;
import org.eclipse.emf.cdo.common.lob.CDOLobHandler;
import org.eclipse.emf.cdo.common.lob.CDOLobInfo;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.server.ILobCleanup;
import org.eclipse.emf.cdo.server.ILobCleanup.LobCleanupNotSupportedException;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.CDOLobStoreImpl;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.bundle.OM;
import org.eclipse.emf.cdo.tests.model3.File;
import org.eclipse.emf.cdo.tests.model3.Image;
import org.eclipse.emf.cdo.tests.model3.MultiLob;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.view.CDOView;

import org.eclipse.emf.internal.cdo.session.DelegatingSessionProtocol;

import org.eclipse.net4j.util.io.IOUtil;

import org.eclipse.emf.spi.cdo.CDOSessionProtocol;
import org.eclipse.emf.spi.cdo.InternalCDOSession;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Reader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * @author Eike Stepper
 */
public class LobTest extends AbstractCDOTest
{
  private static final boolean OUTPUT_TO_CONSOLE = false;

  @Override
  protected void doSetUp() throws Exception
  {
    super.doSetUp();
    skipStoreWithoutLargeObjects();
  }

  public void testCommitBlob() throws Exception
  {
    commitBlob();
  }

  public void testConcurrentBlobCommitsDeduplicate() throws Exception
  {
    byte[] content = "concurrent-blob-content".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    runConcurrentLobCommits(content, false);
  }

  public void testConcurrentClobCommitsDeduplicate() throws Exception
  {
    byte[] content = "concurrent-clob-content-\u00e9-\ud83d\ude03".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    runConcurrentLobCommits(content, true);
  }

  public void testConcurrentMultiLobCommitsPreserveStreams() throws Exception
  {
    byte[] duplicateBlob = ("duplicate-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    String duplicateClob = "duplicate-clob-\ud83d\ude03-" + UUID.randomUUID(); //$NON-NLS-1$
    byte[] firstExtraBlob = ("first-extra-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    byte[] secondExtraBlob = ("second-extra-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    String firstExtraClob = "first-extra-clob-" + UUID.randomUUID(); //$NON-NLS-1$
    String secondExtraClob = "second-extra-clob-" + UUID.randomUUID(); //$NON-NLS-1$
    String firstPath = getResourcePath("multi-lob-first-" + UUID.randomUUID()); //$NON-NLS-1$
    String secondPath = getResourcePath("multi-lob-second-" + UUID.randomUUID()); //$NON-NLS-1$
    CDOSession firstSession = openSession();
    CDOTransaction seedTransaction = firstSession.openTransaction();
    CDOResource firstSeedResource = seedTransaction.createResource(firstPath);
    CDOResource secondSeedResource = seedTransaction.createResource(secondPath);
    firstSeedResource.getContents().add(getModel3Factory().createMultiLob());
    secondSeedResource.getContents().add(getModel3Factory().createMultiLob());
    seedTransaction.commit();
    int originalLobCount = countLobs(firstSession);
    closeSession(firstSession);

    firstSession = openSession();
    CDOSession secondSession = openSession();
    CDOTransaction firstTransaction = firstSession.openTransaction();
    CDOTransaction secondTransaction = secondSession.openTransaction();
    CDOResource firstResource = firstTransaction.getResource(firstPath);
    CDOResource secondResource = secondTransaction.getResource(secondPath);
    MultiLob firstMulti = (MultiLob)firstResource.getContents().get(0);
    MultiLob secondMulti = (MultiLob)secondResource.getContents().get(0);
    firstMulti.getBlobs().add(firstSession.newBlob(duplicateBlob));
    firstMulti.getBlobs().add(firstSession.newBlob(firstExtraBlob));
    secondMulti.getBlobs().add(secondSession.newBlob(duplicateBlob));
    secondMulti.getBlobs().add(secondSession.newBlob(secondExtraBlob));
    firstMulti.getClobs().add(firstSession.newClob(duplicateClob));
    firstMulti.getClobs().add(firstSession.newClob(firstExtraClob));
    secondMulti.getClobs().add(secondSession.newClob(duplicateClob));
    secondMulti.getClobs().add(secondSession.newClob(secondExtraClob));
    byte[][] expectedUnknown = { firstMulti.getBlobs().get(0).getID(), firstMulti.getClobs().get(0).getID() };
    CountDownLatch bothQueriesReturned = new CountDownLatch(2);
    AtomicInteger unknownQueryCount = new AtomicInteger();
    InternalCDOSession firstInternalSession = (InternalCDOSession)firstSession;
    InternalCDOSession secondInternalSession = (InternalCDOSession)secondSession;
    CDOSessionProtocol firstProtocol = coordinateLobQuery(firstInternalSession, bothQueriesReturned, unknownQueryCount, expectedUnknown);
    CDOSessionProtocol secondProtocol = coordinateLobQuery(secondInternalSession, bothQueriesReturned, unknownQueryCount, expectedUnknown);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    int resultingLobCount;

    try
    {
      Future<?> firstCommit = executor.submit(() -> firstTransaction.commit());
      Future<?> secondCommit = executor.submit(() -> secondTransaction.commit());
      firstCommit.get(60, TimeUnit.SECONDS);
      secondCommit.get(60, TimeUnit.SECONDS);
      resultingLobCount = countLobs(firstSession);
    }
    finally
    {
      firstInternalSession.setSessionProtocol(firstProtocol);
      secondInternalSession.setSessionProtocol(secondProtocol);
      executor.shutdownNow();
      closeSession(firstSession);
      closeSession(secondSession);
    }

    assertEquals(originalLobCount + 6, resultingLobCount);
    assertEquals(2, unknownQueryCount.get());
    CDOSession verificationSession = openSession();
    CDOView verificationView = verificationSession.openView();

    try
    {
      MultiLob storedMulti = (MultiLob)verificationView.getResource(firstPath).getContents().get(0);
      assertEquals(2, storedMulti.getBlobs().size());
      assertEquals(2, storedMulti.getClobs().size());
      assertTrue(Arrays.equals(new CDOBlob(duplicateBlob).getID(), storedMulti.getBlobs().get(0).getID()));
      assertTrue(Arrays.equals(new CDOBlob(firstExtraBlob).getID(), storedMulti.getBlobs().get(1).getID()));
      assertTrue(Arrays.equals(new CDOClob(duplicateClob).getID(), storedMulti.getClobs().get(0).getID()));
      assertTrue(Arrays.equals(new CDOClob(firstExtraClob).getID(), storedMulti.getClobs().get(1).getID()));
      assertTrue(Arrays.equals(duplicateBlob, loadBlob(verificationSession, storedMulti.getBlobs().get(0))));
      assertTrue(Arrays.equals(firstExtraBlob, loadBlob(verificationSession, storedMulti.getBlobs().get(1))));
      assertEquals(duplicateClob, loadClob(verificationSession, storedMulti.getClobs().get(0)));
      assertEquals(firstExtraClob, loadClob(verificationSession, storedMulti.getClobs().get(1)));

      MultiLob secondStoredMulti = (MultiLob)verificationView.getResource(secondPath).getContents().get(0);
      assertTrue(Arrays.equals(duplicateBlob, loadBlob(verificationSession, secondStoredMulti.getBlobs().get(0))));
      assertTrue(Arrays.equals(secondExtraBlob, loadBlob(verificationSession, secondStoredMulti.getBlobs().get(1))));
      assertEquals(duplicateClob, loadClob(verificationSession, secondStoredMulti.getClobs().get(0)));
      assertEquals(secondExtraClob, loadClob(verificationSession, secondStoredMulti.getClobs().get(1)));
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testRollbackPreservesExistingLob() throws Exception
  {
    byte[] content = ("rollback-lob-" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("rollback-lob-first")); //$NON-NLS-1$
    CDOBlob blob = new CDOBlob(new ByteArrayInputStream(content));
    Image image = getModel3Factory().createImage();
    image.setData(blob);
    resource.getContents().add(image);
    transaction.commit();
    int persistedLobCount = countLobs(session);

    CDOTransaction rollbackTransaction = session.openTransaction();
    CDOResource rollbackResource = rollbackTransaction.createResource(getResourcePath("rollback-lob-second")); //$NON-NLS-1$
    Image rollbackImage = getModel3Factory().createImage();
    rollbackImage.setData(new CDOBlob(new ByteArrayInputStream(content)));
    rollbackResource.getContents().add(rollbackImage);
    rollbackTransaction.rollback();

    assertEquals(persistedLobCount, countLobs(session));
    assertTrue(Arrays.equals(content, readBlob(blob)));
  }

  public void testReadBlob() throws Exception
  {
    byte[] lobID = commitBlob();
    CDOLobStoreImpl.INSTANCE.getBinaryFile(lobID).delete();

    CDOSession session = openSession();
    CDOView view = session.openView();
    CDOResource resource = view.getResource(getResourcePath("res"));

    Image image = (Image)resource.getContents().get(0);
    assertEquals(320, image.getWidth());
    assertEquals(200, image.getHeight());

    CDOBlob blob = image.getData();

    try (InputStream inputStream = blob.getContents())
    {
      IOUtil.copyBinary(inputStream, getPrintStream());
    }
  }

  public void testCommitClob() throws Exception
  {
    commitClob();
  }

  public void testReadClob() throws Exception
  {
    byte[] lobID = commitClob();
    CDOLobStoreImpl.INSTANCE.getCharacterFile(lobID).delete();

    CDOSession session = openSession();
    CDOView view = session.openView();
    CDOResource resource = view.getResource(getResourcePath("res"));

    File file = (File)resource.getContents().get(0);
    assertEquals("Ecore.uml", file.getName());

    CDOClob clob = file.getData();

    try (Reader reader = clob.getContents())
    {
      IOUtil.copyCharacter(reader, new OutputStreamWriter(getPrintStream()));
    }
  }

  @CleanRepositoriesBefore(reason = "Large object counting")
  public void testCleanupBlobs() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("res"));

    for (int i = 0; i < 10; i++)
    {
      Image image = getModel3Factory().createImage();
      image.setWidth(320);
      image.setHeight(200);
      image.setData(new CDOBlob(("Very big blob number " + i).getBytes()));

      resource.getContents().add(image);
    }

    transaction.commit();
    assertEquals(10, countLobs(session));

    for (int i = 0; i < 5; i++)
    {
      Image image = (Image)resource.getContents().get(i);
      image.setData(new CDOBlob(("Even much bigger blob number " + i).getBytes()));
    }

    transaction.commit();
    cleanupLobs(session, 15, 5);
  }

  @CleanRepositoriesBefore(reason = "Large object counting")
  public void testCleanupClobs() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("res"));

    for (int i = 0; i < 10; i++)
    {
      File file = getModel3Factory().createFile();
      file.setName("Unnamed");
      file.setData(new CDOClob("Very big clob number " + i));

      resource.getContents().add(file);
    }

    transaction.commit();
    assertEquals(10, countLobs(session));

    for (int i = 0; i < 5; i++)
    {
      File file = (File)resource.getContents().get(i);
      file.setData(new CDOClob("Even much bigger clob number " + i));
    }

    transaction.commit();
    cleanupLobs(session, 15, 5);
  }

  @CleanRepositoriesBefore(reason = "Large object counting")
  public void testCleanupMultiLobs() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("res"));

    // Add 80 Lobs.
    for (int i = 0; i < 10; i++)
    {
      MultiLob multi = getModel3Factory().createMultiLob();
      multi.setName("Multi");

      for (int j = 0; j < 4; j++)
      {
        multi.getBlobs().add(new CDOBlob(("Very big blob number " + i + "/" + j).getBytes()));
        multi.getClobs().add(new CDOClob("Very big clob number " + i + "/" + j));
      }

      resource.getContents().add(multi);
    }

    transaction.commit();
    assertEquals(80, countLobs(session));

    // Replace 20 Lobs.
    for (int i = 0; i < 5; i++)
    {
      MultiLob multi = (MultiLob)resource.getContents().get(i);

      for (int j = 0; j < 2; j++)
      {
        multi.getBlobs().set(j, new CDOBlob(("Even much bigger blob number " + i + "/" + j).getBytes()));
        multi.getClobs().set(j, new CDOClob("Even much bigger clob number " + i + "/" + j));
      }
    }

    transaction.commit();
    cleanupLobs(session, 80 + 20, 20);
  }

  private byte[] commitBlob() throws Exception
  {
    try (InputStream inputStream = OM.BUNDLE.getInputStream("backup-tests/Ecore.uml"))
    {
      CDOBlob blob = new CDOBlob(inputStream);

      Image image = getModel3Factory().createImage();
      image.setWidth(320);
      image.setHeight(200);
      image.setData(blob);

      CDOSession session = openSession();
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("res"));
      resource.getContents().add(image);
      transaction.commit();

      return blob.getID();
    }
  }

  private void runConcurrentLobCommits(byte[] content, boolean clob) throws Exception
  {
    byte[] uniqueContent = (UUID.randomUUID().toString() + new String(content, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
    String firstPath = getResourcePath("concurrent-lob-first-" + UUID.randomUUID()); //$NON-NLS-1$
    String secondPath = getResourcePath("concurrent-lob-second-" + UUID.randomUUID()); //$NON-NLS-1$
    CDOSession seedSession = openSession();
    CDOTransaction seedTransaction = seedSession.openTransaction();
    CDOResource firstSeedResource = seedTransaction.createResource(firstPath);
    CDOResource secondSeedResource = seedTransaction.createResource(secondPath);

    if (clob)
    {
      firstSeedResource.getContents().add(getModel3Factory().createFile());
      secondSeedResource.getContents().add(getModel3Factory().createFile());
    }
    else
    {
      firstSeedResource.getContents().add(getModel3Factory().createImage());
      secondSeedResource.getContents().add(getModel3Factory().createImage());
    }

    seedTransaction.commit();
    int originalLobCount = countLobs(seedSession);
    closeSession(seedSession);

    CDOSession firstSession = openSession();
    CDOSession secondSession = openSession();
    CDOTransaction firstTransaction = firstSession.openTransaction();
    CDOTransaction secondTransaction = secondSession.openTransaction();
    CDOResource firstResource = firstTransaction.getResource(firstPath);
    CDOResource secondResource = secondTransaction.getResource(secondPath);
    byte[] firstID;
    byte[] secondID;

    if (clob)
    {
      String lobContent = new String(uniqueContent, StandardCharsets.UTF_8);
      CDOClob firstClob = firstSession.newClob(lobContent);
      CDOClob secondClob = secondSession.newClob(lobContent);
      File firstFile = (File)firstResource.getContents().get(0);
      firstFile.setData(firstClob);
      File secondFile = (File)secondResource.getContents().get(0);
      secondFile.setData(secondClob);
      firstID = firstClob.getID();
      secondID = secondClob.getID();
    }
    else
    {
      CDOBlob firstBlob = firstSession.newBlob(uniqueContent);
      CDOBlob secondBlob = secondSession.newBlob(uniqueContent);
      Image firstImage = (Image)firstResource.getContents().get(0);
      firstImage.setData(firstBlob);
      Image secondImage = (Image)secondResource.getContents().get(0);
      secondImage.setData(secondBlob);
      firstID = firstBlob.getID();
      secondID = secondBlob.getID();
    }

    assertTrue(Arrays.equals(firstID, secondID));
    CountDownLatch bothQueriesReturned = new CountDownLatch(2);
    AtomicInteger unknownQueryCount = new AtomicInteger();
    InternalCDOSession firstInternalSession = (InternalCDOSession)firstSession;
    InternalCDOSession secondInternalSession = (InternalCDOSession)secondSession;
    CDOSessionProtocol firstProtocol = coordinateLobQuery(firstInternalSession, bothQueriesReturned, unknownQueryCount, firstID);
    CDOSessionProtocol secondProtocol = coordinateLobQuery(secondInternalSession, bothQueriesReturned, unknownQueryCount, firstID);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    int resultingLobCount;

    try
    {
      Future<?> firstCommit = executor.submit(() -> firstTransaction.commit());
      Future<?> secondCommit = executor.submit(() -> secondTransaction.commit());
      firstCommit.get(60, TimeUnit.SECONDS);
      secondCommit.get(60, TimeUnit.SECONDS);
      resultingLobCount = countLobs(firstSession);
    }
    finally
    {
      firstInternalSession.setSessionProtocol(firstProtocol);
      secondInternalSession.setSessionProtocol(secondProtocol);
      executor.shutdownNow();
      closeSession(firstSession);
      closeSession(secondSession);
    }

    assertEquals(originalLobCount + 1, resultingLobCount);
    assertEquals(2, unknownQueryCount.get());
    assertTrue(Arrays.equals(firstID, secondID));

    CDOSession verificationSession = openSession();
    CDOView verificationView = verificationSession.openView();

    try
    {
      CDOResource verificationResource = verificationView.getResource(firstPath);
      if (clob)
      {
        File file = (File)verificationResource.getContents().get(0);
        assertTrue(Arrays.equals(firstID, file.getData().getID()));
        assertEquals(new String(uniqueContent, StandardCharsets.UTF_8), readClob(file.getData()));
      }
      else
      {
        Image image = (Image)verificationResource.getContents().get(0);
        assertTrue(Arrays.equals(firstID, image.getData().getID()));
        assertTrue(Arrays.equals(uniqueContent, readBlob(image.getData())));
      }

      CDOResource secondVerificationResource = verificationView.getResource(secondPath);
      if (clob)
      {
        File file = (File)secondVerificationResource.getContents().get(0);
        assertTrue(Arrays.equals(firstID, file.getData().getID()));
        assertEquals(new String(uniqueContent, StandardCharsets.UTF_8), readClob(file.getData()));
      }
      else
      {
        Image image = (Image)secondVerificationResource.getContents().get(0);
        assertTrue(Arrays.equals(firstID, image.getData().getID()));
        assertTrue(Arrays.equals(uniqueContent, readBlob(image.getData())));
      }
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  private CDOSessionProtocol coordinateLobQuery(InternalCDOSession session, CountDownLatch bothQueriesReturned, AtomicInteger unknownQueryCount,
      byte[]... expectedUnknown)
  {
    CDOSessionProtocol originalProtocol = session.getSessionProtocol();
    session.setSessionProtocol(new DelegatingSessionProtocol(originalProtocol, null)
    {
      @Override
      public List<byte[]> queryLobs(Set<byte[]> ids)
      {
        List<byte[]> knownLobs = super.queryLobs(ids);
        boolean allUnknown = true;

        for (byte[] expectedID : expectedUnknown)
        {
          for (byte[] knownID : knownLobs)
          {
            if (Arrays.equals(expectedID, knownID))
            {
              allUnknown = false;
              break;
            }
          }
        }

        if (allUnknown)
        {
          unknownQueryCount.incrementAndGet();
        }

        bothQueriesReturned.countDown();

        try
        {
          if (!bothQueriesReturned.await(60, TimeUnit.SECONDS))
          {
            throw new IllegalStateException("Both LOB queries did not complete"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(ex);
        }

        return knownLobs;
      }
    });

    return originalProtocol;
  }

  private byte[] commitClob() throws Exception
  {
    try (InputStream inputStream = OM.BUNDLE.getInputStream("backup-tests/Ecore.uml"))
    {
      CDOClob clob = new CDOClob(new InputStreamReader(inputStream));

      File file = getModel3Factory().createFile();
      file.setName("Ecore.uml");
      file.setData(clob);

      CDOSession session = openSession();
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("res"));
      resource.getContents().add(file);
      transaction.commit();

      return clob.getID();
    }
  }

  private final void cleanupLobs(CDOSession session, int originalLobs, int deletedLobs) throws Exception
  {
    assertEquals(originalLobs, countLobs(session));
    InternalRepository repository = getRepository();
    int deleted;

    try
    {
      deleted = repository.cleanupLobs(false);
    }
    catch (LobCleanupNotSupportedException ex)
    {
      deleted = -1;
    }

    if (repository.getStore() instanceof ILobCleanup)
    {
      if (repository.isSupportingAudits())
      {
        assertEquals(0, deleted);
        assertEquals(originalLobs, countLobs(session));
      }
      else
      {
        assertEquals(deletedLobs, deleted);
        assertEquals(originalLobs - deletedLobs, countLobs(session));
      }
    }
    else
    {
      assertEquals(-1, deleted);
    }
  }

  private int countLobs(CDOSession session) throws Exception
  {
    InternalSession serverSession = serverSession(session);

    return StoreThreadLocal.wrap(serverSession, () -> {
      AtomicInteger count = new AtomicInteger();

      try
      {
        IStoreAccessor reader = serverSession.getRepository().getStore().getReader(serverSession);
        reader.handleLobs(0, Long.MAX_VALUE, new CDOLobHandler()
        {
          @Override
          public Writer handleClob(byte[] id, long size) throws IOException
          {
            count.incrementAndGet();
            return null;
          }

          @Override
          public OutputStream handleBlob(byte[] id, long size) throws IOException
          {
            count.incrementAndGet();
            return null;
          }
        });
      }
      catch (IOException ex)
      {
        throw new RuntimeException(ex);
      }

      return count.get();
    }).call();
  }

  private static PrintStream getPrintStream()
  {
    return OUTPUT_TO_CONSOLE ? System.out : new PrintStream(new ByteArrayOutputStream());
  }

  private static byte[] readBlob(CDOBlob blob) throws IOException
  {
    ByteArrayOutputStream output = new ByteArrayOutputStream();

    try (InputStream input = blob.getContents())
    {
      IOUtil.copyBinary(input, output);
    }

    return output.toByteArray();
  }

  private static String readClob(CDOClob clob) throws IOException
  {
    StringWriter output = new StringWriter();

    try (Reader reader = clob.getContents())
    {
      IOUtil.copyCharacter(reader, output);
    }

    return output.toString();
  }

  private static byte[] loadBlob(CDOSession session, CDOBlob blob) throws IOException
  {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    ((InternalCDOSession)session).getSessionProtocol().loadLob(new CDOLobInfo(blob.getID(), blob.getSize()), output);
    return output.toByteArray();
  }

  private static String loadClob(CDOSession session, CDOClob clob) throws IOException
  {
    StringWriter output = new StringWriter();
    ((InternalCDOSession)session).getSessionProtocol().loadLob(new CDOLobInfo(clob.getID(), clob.getSize()), output);
    return output.toString();
  }
}
