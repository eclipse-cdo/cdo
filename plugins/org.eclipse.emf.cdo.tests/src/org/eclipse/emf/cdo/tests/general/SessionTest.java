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
 *    Christian W. Damus (CEA LIST) - bgu 418454
 */
package org.eclipse.emf.cdo.tests.general;

import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.util.CDOTimeProvider;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.net4j.CDONet4jSession;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionCache;
import org.eclipse.emf.cdo.spi.server.ISessionProtocol;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.config.ISessionConfig;
import org.eclipse.emf.cdo.tests.config.impl.RepositoryConfig;
import org.eclipse.emf.cdo.tests.config.impl.SessionConfig;
import org.eclipse.emf.cdo.tests.config.impl.SessionConfig.Net4j;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.view.CDOView;

import org.eclipse.net4j.acceptor.IAcceptor;
import org.eclipse.net4j.channel.IChannel;
import org.eclipse.net4j.connector.IConnector;
import org.eclipse.net4j.signal.ISignalProtocol;
import org.eclipse.net4j.signal.SignalProtocol.TimeoutChangedEvent;
import org.eclipse.net4j.util.WrappedException;
import org.eclipse.net4j.util.container.ContainerEventAdapter;
import org.eclipse.net4j.util.container.IContainer;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.OMPlatform;
import org.eclipse.net4j.util.om.log.OMLogHandler;
import org.eclipse.net4j.util.om.log.OMLogger;
import org.eclipse.net4j.util.security.NotAuthenticatedException;
import org.eclipse.net4j.util.security.PasswordCredentials;
import org.eclipse.net4j.util.security.PasswordCredentialsProvider;
import org.eclipse.net4j.util.security.UserManager;

import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.ecore.util.EContentAdapter;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * @author Eike Stepper
 */
public class SessionTest extends AbstractCDOTest
{
  private static final String USER_ID = "stepper"; //$NON-NLS-1$

  private static final char[] PASSWORD1 = "eike2007".toCharArray(); //$NON-NLS-1$

  private static final char[] PASSWORD2 = "invalid".toCharArray(); //$NON-NLS-1$

  @Override
  public void setUp() throws Exception
  {
    super.setUp();
    enableConsole();
  }

  public void testIsSupportingAudits() throws Exception
  {
    CDOSession session = openSession();
    boolean serverAudits = getRepository().isSupportingAudits();
    boolean clientAudits = session.getRepositoryInfo().isSupportingAudits();
    assertEquals(serverAudits, clientAudits);
    session.close();
  }

  public void testSessionIDChangeRemapsLockOwner() throws Exception
  {
    CDOSession session = openSession();
    CDOView view = session.openView();
    int oldSessionID = session.getSessionID();
    int newSessionID = oldSessionID + 1;

    try
    {
      ((InternalCDOSession)session).setSessionID(newSessionID);
      assertEquals(newSessionID, ((InternalCDOView)view).getLockOwner().getSessionID());
    }
    finally
    {
      ((InternalCDOSession)session).setSessionID(oldSessionID);
      session.close();
    }
  }

  public void testConcurrentSessionIDAllocation() throws Exception
  {
    int count = 16;
    ExecutorService executor = Executors.newFixedThreadPool(count);
    CountDownLatch start = new CountDownLatch(1);
    List<InternalSession> sessions = Collections.synchronizedList(new ArrayList<>());
    List<Future<Integer>> futures = new ArrayList<>();

    try
    {
      for (int i = 0; i < count; i++)
      {
        futures.add(executor.submit(() -> {
          if (!start.await(10, TimeUnit.SECONDS))
          {
            throw new AssertionError("Session allocation workers were not released"); //$NON-NLS-1$
          }

          InternalSession session = getRepository().getSessionManager().openSession(null);
          sessions.add(session);
          return session.getSessionID();
        }));
      }

      start.countDown();
      Set<Integer> ids = new HashSet<>();

      for (Future<Integer> future : futures)
      {
        ids.add(future.get(10, TimeUnit.SECONDS));
      }

      assertEquals(count, ids.size());
    }
    finally
    {
      for (InternalSession session : sessions)
      {
        session.close();
      }

      executor.shutdownNow();
    }
  }

  public void testSessionIDAllocationWrapsAtIntegerMaximum() throws Exception
  {
    InternalSession maximumSession = null;
    InternalSession allocatedSession = null;

    try
    {
      maximumSession = getRepository().getSessionManager().openSession(null, Integer.MAX_VALUE);
      Set<Integer> activeIDs = new HashSet<>();

      for (InternalSession session : getRepository().getSessionManager().getSessions())
      {
        activeIDs.add(session.getSessionID());
      }

      int expectedID = 1;
      while (activeIDs.contains(expectedID))
      {
        expectedID++;
      }

      allocatedSession = getRepository().getSessionManager().openSession(null);
      assertEquals(expectedID, allocatedSession.getSessionID());
    }
    finally
    {
      if (allocatedSession != null)
      {
        allocatedSession.close();
      }

      if (maximumSession != null)
      {
        maximumSession.close();
      }
    }
  }

  public void testSessionRecoveryAuthorizationAndIDReservation() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession session = manager.openSession(null);
    int sessionID = session.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(session);

    try
    {
      assertNotNull(recoveryToken);

      try
      {
        manager.openSession(null, sessionID, null, null, null);
        fail("A recovery token is required for an active session"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
      }

      byte[] incorrectToken = recoveryToken.clone();
      incorrectToken[0] ^= 1;

      try
      {
        manager.openSession(null, sessionID, null, null, incorrectToken);
        fail("An incorrect recovery token must be rejected"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      InternalSession recoveredSession = manager.openSession(null, sessionID, null, null, recoveryToken);
      assertEquals(sessionID, recoveredSession.getSessionID());
      assertTrue(Arrays.equals(recoveryToken, manager.getRecoveryToken(recoveredSession)));
      recoveredSession.close();

      try
      {
        manager.openSession(null, sessionID, null, null, recoveryToken);
        fail("An explicitly closed session must not remain recoverable"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      InternalSession reusableSession = manager.openSession(null, sessionID);
      assertEquals(sessionID, reusableSession.getSessionID());
      reusableSession.close();
    }
    finally
    {
      if (!session.isClosed())
      {
        session.close();
      }
    }
  }

  public void testUnexpectedSessionLossRetainsRecoveryID() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession session = manager.openSession(null);
    int sessionID = session.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(session);

    try
    {
      LifecycleUtil.deactivate(session);
      assertTrue(session.isClosed());

      try
      {
        manager.openSession(null, sessionID);
        fail("An ID with retained recovery state must not be allocated"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      InternalSession recoveredSession = manager.openSession(null, sessionID, null, null, recoveryToken);
      assertEquals(sessionID, recoveredSession.getSessionID());
      recoveredSession.close();
    }
    finally
    {
      if (!session.isClosed())
      {
        session.close();
      }
    }
  }

  public void testRecoveryStateIndexLifecycle() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession originalSession = manager.openSession(null);
    int sessionID = originalSession.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(originalSession);

    try
    {
      LifecycleUtil.deactivate(originalSession);

      try
      {
        manager.openSession(null, sessionID);
        fail("A retained recovery ID must not be allocated without its credential"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      InternalSession recoveredSession = manager.openSession(null, sessionID, null, null, recoveryToken);
      assertSame(recoveredSession, manager.getSession(sessionID));
      recoveredSession.close();

      InternalSession replacementSession = manager.openSession(null, sessionID);

      try
      {
        assertEquals(sessionID, replacementSession.getSessionID());

        try
        {
          manager.openSession(null, sessionID, null, null, recoveryToken);
          fail("A recovery credential must not survive an explicit session closure"); //$NON-NLS-1$
        }
        catch (SecurityException expected)
        {
          // SUCCESS
        }
      }
      finally
      {
        replacementSession.close();
      }
    }
    finally
    {
      if (!originalSession.isClosed())
      {
        originalSession.close();
      }
    }
  }

  public void testConcurrentSessionRecoveryReservesID() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession session = manager.openSession(null);
    int sessionID = session.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(session);
    CountDownLatch initializerEntered = new CountDownLatch(1);
    CountDownLatch releaseInitializer = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try
    {
      Future<InternalSession> first = executor.submit(() -> manager.openSession(null, sessionID, recoveredSession -> {
        initializerEntered.countDown();

        try
        {
          if (!releaseInitializer.await(10, TimeUnit.SECONDS))
          {
            throw new AssertionError("Recovery initializer was not released"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw WrappedException.wrap(ex);
        }
      }, null, recoveryToken));

      assertTrue(initializerEntered.await(10, TimeUnit.SECONDS));

      Future<InternalSession> second = executor.submit(() -> manager.openSession(null, sessionID, null, null, recoveryToken));

      try
      {
        second.get(10, TimeUnit.SECONDS);
        fail("A concurrent recovery must not replace the reserved session"); //$NON-NLS-1$
      }
      catch (ExecutionException ex)
      {
        assertTrue(ex.getCause() instanceof SecurityException);
      }

      releaseInitializer.countDown();
      first.get(10, TimeUnit.SECONDS).close();
    }
    finally
    {
      releaseInitializer.countDown();

      if (!session.isClosed())
      {
        session.close();
      }

      executor.shutdownNow();
    }
  }

  @CleanRepositoriesAfter(reason = "Controlled recovery time provider")
  public void testRecoveryExpiryAndActiveCredentialLifetime() throws Exception
  {
    ControllableTimeProvider timeProvider = new ControllableTimeProvider();
    getTestProperties().put(RepositoryConfig.PROP_TEST_TIME_PROVIDER, timeProvider);
    InternalRepository repository = getRepository("recovery-expiry");
    long recoveryTimeout = OMPlatform.INSTANCE.getProperty("org.eclipse.emf.cdo.internal.server.SessionManager.RECOVERY_TOKEN_TIMEOUT", 30 * 1000);

    InternalSessionManager manager = repository.getSessionManager();
    InternalSession session = null;

    try
    {
      session = manager.openSession(null);
      int sessionID = session.getSessionID();
      byte[] activeRecoveryToken = manager.getRecoveryToken(session);

      timeProvider.advance(recoveryTimeout + 1L);
      InternalSession recoveredActiveSession = manager.openSession(null, sessionID, null, null, activeRecoveryToken);
      assertEquals(sessionID, recoveredActiveSession.getSessionID());
      recoveredActiveSession.close();
      session = null;

      session = manager.openSession(null);
      sessionID = session.getSessionID();
      byte[] retainedRecoveryToken = manager.getRecoveryToken(session);
      LifecycleUtil.deactivate(session);
      session = null;

      timeProvider.advance(recoveryTimeout / 2L);
      InternalSession recoveredRetainedSession = manager.openSession(null, sessionID, null, null, retainedRecoveryToken);
      assertEquals(sessionID, recoveredRetainedSession.getSessionID());
      recoveredRetainedSession.close();

      session = manager.openSession(null);
      sessionID = session.getSessionID();
      byte[] expiredRecoveryToken = manager.getRecoveryToken(session);
      LifecycleUtil.deactivate(session);
      session = null;

      timeProvider.advance(recoveryTimeout + 1L);
      try
      {
        manager.openSession(null, sessionID, null, null, expiredRecoveryToken);
        fail("An expired recovery token must be rejected"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      InternalSession reusedSession = manager.openSession(null, sessionID);
      assertEquals(sessionID, reusedSession.getSessionID());

      try
      {
        manager.openSession(null, sessionID, null, null, expiredRecoveryToken);
        fail("An expired token must not authorize an unrelated incarnation"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }

      reusedSession.close();
    }
    finally
    {
      if (session != null && !session.isClosed())
      {
        session.close();
      }

      getTestProperties().remove(RepositoryConfig.PROP_TEST_TIME_PROVIDER);
    }
  }

  public void testFailedSessionInitializationReleasesIDReservation() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    int sessionID = 1;

    while (manager.getSession(sessionID) != null)
    {
      sessionID++;
    }

    try
    {
      manager.openSession(null, sessionID, failedSession -> {
        throw new IllegalStateException("Expected session initialization failure"); //$NON-NLS-1$
      });
      fail("The session initializer must fail"); //$NON-NLS-1$
    }
    catch (IllegalStateException expected)
    {
      // SUCCESS
    }

    InternalSession session = manager.openSession(null, sessionID);
    assertEquals(sessionID, session.getSessionID());
    session.close();
  }

  public void testRecoveryRetryAndStaleSessionCleanup() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession originalSession = manager.openSession(null);
    int sessionID = originalSession.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(originalSession);

    try
    {
      InternalSession firstRecovery = manager.openSession(null, sessionID, null, null, recoveryToken);
      assertSame(firstRecovery, manager.getSession(sessionID));

      originalSession.close();
      assertSame(firstRecovery, manager.getSession(sessionID));

      InternalSession retryRecovery = manager.openSession(null, sessionID, null, null, recoveryToken);
      assertEquals(sessionID, retryRecovery.getSessionID());
      retryRecovery.close();
    }
    finally
    {
      if (!originalSession.isClosed())
      {
        originalSession.close();
      }
    }
  }

  public void testSessionManagerDeactivationClearsRecoveryState() throws Exception
  {
    InternalSessionManager manager = getRepository().getSessionManager();
    InternalSession session = manager.openSession(null);
    int sessionID = session.getSessionID();
    byte[] recoveryToken = manager.getRecoveryToken(session);

    LifecycleUtil.deactivate(session);
    LifecycleUtil.deactivate(manager);

    try
    {
      LifecycleUtil.activate(manager);

      try
      {
        manager.openSession(null, sessionID, null, null, recoveryToken);
        fail("Recovery state must not survive session manager deactivation"); //$NON-NLS-1$
      }
      catch (SecurityException expected)
      {
        // SUCCESS
      }
    }
    finally
    {
      LifecycleUtil.deactivate(manager);
    }
  }

  public void testRefresh() throws CommitException
  {
    CDOSession session1 = openSession();
    session1.options().setPassiveUpdateEnabled(false);
    CDOTransaction transaction = session1.openTransaction();
    CDOResource resource1 = transaction.createResource(getResourcePath("ttt"));
    resource1.getContents().add(getModel1Factory().createCategory());
    transaction.commit();

    CDOSession session2 = openSession();
    session2.options().setPassiveUpdateEnabled(false);
    CDOView view = session2.openView();
    CDOResource resource2 = view.getResource(getResourcePath("ttt"));
    assertEquals(1, resource2.getContents().size());

    resource1.getContents().add(getModel1Factory().createCategory());
    transaction.commit();
    dump(session1);

    dump(session2);
    assertEquals(1, resource2.getContents().size());

    session2.refresh();
    dump(session2);
    assertEquals(2, resource2.getContents().size());
  }

  public void testRefreshWithPackages() throws CommitException
  {
    CDOSession session1 = openSession();
    session1.options().setPassiveUpdateEnabled(false);
    CDOTransaction transaction = session1.openTransaction();
    CDOResource resource1 = transaction.createResource(getResourcePath("ttt"));
    transaction.commit();

    CDOSession session2 = openSession();
    session2.options().setPassiveUpdateEnabled(false);
    CDOView view = session2.openView();
    CDOResource resource2 = view.getResource(getResourcePath("ttt"));
    assertEquals(0, resource2.getContents().size());

    resource1.getContents().add(getModel1Factory().createCategory());
    transaction.commit();
    dump(session1);

    dump(session2);
    assertEquals(0, resource2.getContents().size());

    session2.refresh();
    dump(session2);
    assertEquals(1, resource2.getContents().size());
  }

  private void dump(CDOSession session)
  {
    InternalCDORevisionCache cache = ((InternalCDOSession)session).getRevisionManager().getCache();
    CDORevisionUtil.dumpAllRevisions(cache.getAllRevisions(), System.out);
  }

  public void testEContentAdapter() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("ttt"));
    resource.getContents().add(getModel1Factory().createCompany());
    transaction.commit();

    transaction.getResourceSet().eAdapters().add(new EContentAdapter()
    {
      @Override
      public void notifyChanged(Notification notification)
      {
        super.notifyChanged(notification);
        System.out.println(notification);
      }
    });

    OMLogHandler logHandler = new OMLogHandler()
    {
      @Override
      public void logged(OMLogger logger, OMLogger.Level level, String msg, Throwable t)
      {
        t.printStackTrace();
        fail("Detaching the resource set adapter should not log inactive transaction exception");
      }
    };

    try
    {
      OMPlatform.INSTANCE.addLogHandler(logHandler);
      session.close();
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(logHandler);
    }
  }

  public void testLastUpdateLocal() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    transaction.createResource(getResourcePath("ttt"));
    long commitTime = transaction.commit().getTimeStamp();

    waitForUpdate(commitTime, session);
    session.close();
  }

  public void testLastUpdateRemote() throws Exception
  {
    CDOSession session1 = openSession();
    final CDOTransaction transaction = session1.openTransaction();
    transaction.createResource(getResourcePath("ttt"));
    long commitTime1 = transaction.commit().getTimeStamp();

    final CDOSession session2 = openSession();
    waitForUpdate(commitTime1, session2);

    transaction.createResource(getResourcePath("xxx"));
    long commitTime2 = transaction.commit().getTimeStamp();
    waitForUpdate(commitTime2, session2);

    session1.close();
    session2.close();
  }

  private void waitForUpdate(final long commitTime, final CDOSession session) throws InterruptedException
  {
    assertNoTimeout(() -> commitTime >= session.getLastUpdateTime());
  }

  public void testWaitForUpdateLocal() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    transaction.createResource(getResourcePath("ttt"));
    long commitTime = transaction.commit().getTimeStamp();

    assertEquals(true, session.waitForUpdate(commitTime, DEFAULT_TIMEOUT));
    session.close();
  }

  public void testWaitForUpdateRemote() throws Exception
  {
    final CDOTransaction transaction = openSession().openTransaction();
    transaction.createResource(getResourcePath("ttt"));

    final CountDownLatch startLatch = new CountDownLatch(1);
    final CountDownLatch stopLatch = new CountDownLatch(1);
    final long[] commitTime = { 0 };

    new Thread()
    {
      @Override
      public void run()
      {
        try
        {
          await(startLatch);

          msg("Committing NOW!");
          commitTime[0] = transaction.commit().getTimeStamp();

          stopLatch.countDown();
        }
        catch (Exception ex)
        {
          throw WrappedException.wrap(ex);
        }
      }
    }.start();

    CDOSession session2 = openSession();

    startLatch.countDown();
    await(stopLatch);
    assertEquals(true, session2.waitForUpdate(commitTime[0], DEFAULT_TIMEOUT));

    transaction.getSession().close();
    session2.close();
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testNoAuthentication() throws Exception
  {
    IRepository repository = getRepository("authrepo1");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(new PasswordCredentials(USER_ID, PASSWORD1)));

    CDOSession session = openSession("authrepo1");
    assertEquals(null, session.getUserID());
    assertEquals(null, repository.getSessionManager().getSessions()[0].getUserID());
    session.close();
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthentication() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    IRepository repository = getRepository("authrepo2");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(new PasswordCredentials(USER_ID, PASSWORD1)));

    CDOSession session = openSession("authrepo2");
    assertEquals(USER_ID, session.getUserID());

    ISession serverSession = repository.getSessionManager().getSession(session.getSessionID());
    assertEquals(USER_ID, serverSession.getUserID());
    session.close();
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthenticationNoCredentialsProvider() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    getRepository("authrepo3");

    try
    {
      openSession("authrepo3");
      fail("NotAuthenticatedException expected");
    }
    catch (NotAuthenticatedException expected)
    {
      // SUCCESS
    }
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthenticationNoCredentials() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    getRepository("authrepo4");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(null));

    try
    {
      openSession("authrepo4");
      fail("NotAuthenticatedException expected");
    }
    catch (NotAuthenticatedException success)
    {
      // Success
    }
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthenticationWrongCredentials() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    getRepository("authrepo5");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(new PasswordCredentials(USER_ID, PASSWORD2)));

    try
    {
      openSession("authrepo5");
      fail("SecurityException expected");
    }
    catch (SecurityException expected)
    {
      // SUCCESS
    }
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthenticationNoUserID() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    getRepository("authrepo6");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(new PasswordCredentials(null, PASSWORD2)));

    try
    {
      openSession("authrepo6");
      fail("NotAuthenticatedException expected");
    }
    catch (NotAuthenticatedException expected)
    {
      // SUCCESS
    }
  }

  @CleanRepositoriesAfter(reason = "Repository not used again")
  public void testWithAuthenticationNoPassword() throws Exception
  {
    UserManager userManager = new UserManager();
    userManager.activate();
    userManager.addUser(USER_ID, PASSWORD1);

    getTestProperties().put(RepositoryConfig.PROP_TEST_AUTHENTICATOR, userManager);
    getRepository("authrepo7");

    getTestProperties().put(SessionConfig.PROP_TEST_CREDENTIALS_PROVIDER, new PasswordCredentialsProvider(new PasswordCredentials(USER_ID)));

    try
    {
      openSession("authrepo7");
      fail("NotAuthenticatedException expected");
    }
    catch (NotAuthenticatedException expected)
    {
      // SUCCESS
    }
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testProtocolTimeoutChangedEvent() throws Exception
  {
    final boolean[] eventSent = { false };

    CDONet4jSession session = (CDONet4jSession)openSession();
    session.options().getNet4jProtocol().addListener(new IListener()
    {
      @Override
      public void notifyEvent(IEvent event)
      {
        if (event instanceof TimeoutChangedEvent)
        {
          TimeoutChangedEvent e = (TimeoutChangedEvent)event;
          System.out.println(e);
          eventSent[0] = true;
        }
      }
    });

    session.options().getNet4jProtocol().setTimeout(20L * 1000L);
    assertEquals(true, eventSent[0]);
  }

  public void testSetProtocolTimeout() throws Exception
  {
    IRepository repository = getRepository();
    repository.getSessionManager().addListener(new ContainerEventAdapter<ISession>()
    {
      @Override
      protected void onAdded(IContainer<ISession> container, ISession session)
      {
        ISessionProtocol protocol = session.getProtocol();
        if (protocol instanceof ISignalProtocol)
        {
          ISignalProtocol<?> signalProtocol = (ISignalProtocol<?>)protocol;
          signalProtocol.setTimeout(30L * 1000L);
        }
      }
    });

    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    transaction.createResource(getResourcePath("ttt"));
    transaction.commit();
  }

  @Requires(ISessionConfig.CAPABILITY_NET4J)
  public void testRepositoryNotFound() throws Exception
  {
    CDOSession session = null;

    try
    {
      session = openSession("sdkghfaifuzicxuhvnjlksah");
    }
    catch (Exception ex)
    {
    }

    assertEquals(null, session);

    Net4j sessionConfig = (Net4j)getSessionConfig();
    IAcceptor acceptor = sessionConfig.getAcceptor();
    assertNoTimeout(() -> {
      for (IConnector connector : acceptor.getAcceptedConnectors())
      {
        if (!connector.getChannels().isEmpty())
        {
          return false;
        }
      }

      return true;
    });

    for (IConnector connector : acceptor.getAcceptedConnectors())
    {
      Collection<IChannel> channels = connector.getChannels();
      assertEquals(0, channels.size());
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class ControllableTimeProvider implements CDOTimeProvider
  {
    private long timeStamp;

    public ControllableTimeProvider()
    {
    }

    @Override
    public long getTimeStamp()
    {
      return timeStamp++;
    }

    private void advance(long delta)
    {
      timeStamp += delta;
    }
  }
}
