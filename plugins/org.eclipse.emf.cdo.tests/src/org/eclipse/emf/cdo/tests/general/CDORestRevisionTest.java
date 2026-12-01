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
package org.eclipse.emf.cdo.tests.general;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceFolder;
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.security.SecurityFactory;
import org.eclipse.emf.cdo.security.User;
import org.eclipse.emf.cdo.security.UserPassword;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.server.IStoreAccessor;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.config.IRepositoryConfig;
import org.eclipse.emf.cdo.tests.model1.Customer;
import org.eclipse.emf.cdo.tests.model1.OrderDetail;
import org.eclipse.emf.cdo.tests.model1.Product1;
import org.eclipse.emf.cdo.tests.model1.SalesOrder;
import org.eclipse.emf.cdo.tests.model1.VAT;
import org.eclipse.emf.cdo.tests.model2.NotUnsettable;
import org.eclipse.emf.cdo.tests.model4.RefSingleNonContained;
import org.eclipse.emf.cdo.tests.model4.SingleNonContainedElement;
import org.eclipse.emf.cdo.tests.model6.EmptyStringDefaultUnsettable;
import org.eclipse.emf.cdo.tests.model6.HasNillableAttribute;
import org.eclipse.emf.cdo.tests.model6.MyEnumListUnsettable;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;

import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

import org.eclipse.emf.ecore.EGenericType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.util.EcoreUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Exercises native revision graph reads and atomic commits against the active CDO test repository.
 *
 * @author Eike Stepper
 */
public class CDORestRevisionTest extends AbstractCDOTest
{
  private CDORestService restService;

  public void testUserPasswordDataIsProtectedInDirectAndGraphReads() throws Exception
  {
    String resourcePath = getResourcePath("/protected-user-password"); //$NON-NLS-1$
    CDOSession setupSession = openSession();
    CDOID passwordID;
    CDORevision passwordRevision;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(resourcePath);
      User user = SecurityFactory.eINSTANCE.createUser();
      user.setId("rest-protected-user"); //$NON-NLS-1$
      UserPassword password = SecurityFactory.eINSTANCE.createUserPassword();
      password.setEncrypted("rest-user-password-secret"); //$NON-NLS-1$
      user.setPassword(password);
      resource.getContents().add(user);
      transaction.commit();
      passwordID = CDOUtil.getCDOObject(password).cdoID();
      passwordRevision = CDOUtil.getCDOObject(password).cdoRevision();
      transaction.close();
    }
    finally
    {
      closeSession(setupSession);
    }

    InternalRepository repository = getRepository();
    InternalSessionManager sessionManager = repository.getSessionManager();
    IPermissionManager previousPermissionManager = sessionManager.getPermissionManager();
    IPermissionManager permissionManager = new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        return passwordID.equals(revision.getID()) ? CDOPermission.NONE : CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
      {
        return getPermission(revision, securityContext, session.getUserID());
      }

      @Override
      public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
      {
        return false;
      }
    };

    CDORestAuthenticator authenticator = (request, addressedRepository) -> "password-reader"; //$NON-NLS-1$
    CDORestRepositoryProvider provider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String alias)
      {
        return "test".equals(alias) ? repository : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "test".equals(alias) ? authenticator : null; //$NON-NLS-1$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    sessionManager.setPermissionManager(permissionManager);
    CDORestService service = new CDORestService(provider);
    try
    {
      LifecycleUtil.activate(service);

      Map<String, List<String>> headers = Map.of("Authorization", List.of("Bearer password-reader")); //$NON-NLS-1$ //$NON-NLS-2$
      String metadata = "version,branch,created,revised,resource,container,containerFeature,permission"; //$NON-NLS-1$
      TestResponse direct = invokeWithQueryAndHeaders(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(passwordID), "metadata=" + metadata, //$NON-NLS-1$ //$NON-NLS-2$
          null, null, headers);
      assertEquals(direct.body(), 200, direct.status);
      assertTrue(direct.body().contains("\"permission\":\"NONE\"")); //$NON-NLS-1$
      assertTrue(direct.body().contains("\"$features\":{}")); //$NON-NLS-1$
      assertFalse(direct.body().contains("rest-user-password-secret")); //$NON-NLS-1$
      assertSystemMetadata(direct.body(), passwordRevision);
      assertFalse(direct.body().contains("\"containerFeature\":")); //$NON-NLS-1$

      TestResponse graph = invokeWithQueryAndHeaders(service, "GET", "/api/cdo/v1/repositories/test/resources", //$NON-NLS-1$
          "path=" + resourcePath + "&depth=2&referenceDepth=1&metadata=" + metadata, null, null, headers); //$NON-NLS-1$
      assertEquals(graph.body(), 200, graph.status);
      assertTrue("The graph should include the protected UserPassword revision: " + graph.body(), //$NON-NLS-1$
          graph.body().contains("\"name\":\"UserPassword\"")); //$NON-NLS-1$
      assertTrue(graph.body().contains("\"permission\":\"NONE\"")); //$NON-NLS-1$
      assertFalse(graph.body().contains("rest-user-password-secret")); //$NON-NLS-1$
      assertSystemMetadata(graph.body(), passwordRevision);
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(service);
      sessionManager.setPermissionManager(previousPermissionManager);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testConcurrentPermissionProjectionsUsePerRequestUserIDsAndRetainIdentities() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID customerID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/permission-projection")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("rest-secret-customer"); //$NON-NLS-1$
      resource.getContents().add(customer);
      transaction.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      transaction.close();
    }
    finally
    {
      closeSession(setupSession);
    }

    InternalRepository repository = getRepository();
    InternalSessionManager sessionManager = repository.getSessionManager();
    IPermissionManager previousPermissionManager = sessionManager.getPermissionManager();
    CountDownLatch permissionRequests = new CountDownLatch(3);
    CountDownLatch allowPermissions = new CountDownLatch(1);
    CountDownLatch positivePermissionStarted = new CountDownLatch(2);
    CountDownLatch allowPositivePermission = new CountDownLatch(1);
    CountDownLatch positiveIdentityReleased = new CountDownLatch(1);
    CountDownLatch expiringReleaseStarted = new CountDownLatch(1);
    CountDownLatch allowExpiringRelease = new CountDownLatch(1);
    CountDownLatch expiringSecondRetained = new CountDownLatch(1);
    AtomicInteger retainedIdentities = new AtomicInteger();
    AtomicInteger releasedIdentities = new AtomicInteger();
    AtomicInteger validatedIdentities = new AtomicInteger();
    AtomicInteger expiringRetains = new AtomicInteger();
    AtomicInteger expiringReleases = new AtomicInteger();
    AtomicBoolean holdFirstExpiringRelease = new AtomicBoolean(true);
    AtomicLong retentionTimeout = new AtomicLong(-1);
    IPermissionManager permissionManager = new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        return CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
      {
        if (customerID.equals(revision.getID()))
        {
          if ("positive".equals(session.getUserID())) //$NON-NLS-1$
          {
            positivePermissionStarted.countDown();
            try
            {
              if (!allowPositivePermission.await(10, TimeUnit.SECONDS))
              {
                throw new IllegalStateException("The positive-timeout request was not released"); //$NON-NLS-1$
              }
            }
            catch (InterruptedException ex)
            {
              Thread.currentThread().interrupt();
              throw new IllegalStateException("The positive-timeout request was interrupted", ex); //$NON-NLS-1$
            }
          }

          permissionRequests.countDown();
          try
          {
            if (!allowPermissions.await(10, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("Concurrent permission requests were not released"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent permission request was interrupted", ex); //$NON-NLS-1$
          }

          return "reader".equals(session.getUserID()) ? CDOPermission.NONE : CDOPermission.WRITE; //$NON-NLS-1$
        }

        return CDOPermission.WRITE;
      }

      @Override
      public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
      {
        return false;
      }

      @Override
      public void validateUserID(String userID)
      {
        validatedIdentities.incrementAndGet();
      }

      @Override
      public void retainUserID(String userID)
      {
        retainedIdentities.incrementAndGet();
        if ("expiring".equals(userID)) //$NON-NLS-1$
        {
          if (expiringRetains.incrementAndGet() == 2)
          {
            expiringSecondRetained.countDown();
          }
        }
      }

      @Override
      public void releaseUserID(String userID)
      {
        if ("expiring".equals(userID)) //$NON-NLS-1$
        {
          if (holdFirstExpiringRelease.compareAndSet(true, false))
          {
            expiringReleaseStarted.countDown();
            try
            {
              if (!allowExpiringRelease.await(10, TimeUnit.SECONDS))
              {
                throw new IllegalStateException("The expiring identity release was not released"); //$NON-NLS-1$
              }
            }
            catch (InterruptedException ex)
            {
              Thread.currentThread().interrupt();
              throw new IllegalStateException("The expiring identity release was interrupted", ex); //$NON-NLS-1$
            }
          }

          expiringReleases.incrementAndGet();
        }

        releasedIdentities.incrementAndGet();
        if ("positive".equals(userID)) //$NON-NLS-1$
        {
          positiveIdentityReleased.countDown();
        }
      }
    };

    CDORestAuthenticator authenticator = (request, addressedRepository) -> {
      List<String> authorization = request.getHeaderValues("Authorization"); //$NON-NLS-1$
      if (authorization.size() == 1 && "Bearer reader".equals(authorization.get(0))) //$NON-NLS-1$
      {
        return "reader"; //$NON-NLS-1$
      }

      if (authorization.size() == 1 && "Bearer writer".equals(authorization.get(0))) //$NON-NLS-1$
      {
        return "writer"; //$NON-NLS-1$
      }

      if (authorization.size() == 1 && "Bearer positive".equals(authorization.get(0))) //$NON-NLS-1$
      {
        return "positive"; //$NON-NLS-1$
      }

      if (authorization.size() == 1 && "Bearer expiring".equals(authorization.get(0))) //$NON-NLS-1$
      {
        return "expiring"; //$NON-NLS-1$
      }

      throw new CDORestAuthenticationException("Valid credentials are required."); //$NON-NLS-1$
    };

    CDORestRepositoryProvider provider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String name)
      {
        return "test".equals(name) ? repository : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "test".equals(alias) ? authenticator : null; //$NON-NLS-1$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return retentionTimeout.get();
      }
    };

    CDORestRepositoryProvider anonymousProvider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String name)
      {
        return "test".equals(name) ? repository : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return null;
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    sessionManager.setPermissionManager(null);
    try
    {
      CDORestService anonymousService = new CDORestService(anonymousProvider);
      LifecycleUtil.activate(anonymousService);
      try
      {
        TestResponse anonymousResponse = invoke(anonymousService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null); //$NON-NLS-1$
        assertEquals(200, anonymousResponse.status);
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(anonymousService);
        if (failure != null)
        {
          throw failure;
        }
      }

      CDORestService lateProtectionService = new CDORestService(anonymousProvider);
      LifecycleUtil.activate(lateProtectionService);
      try
      {
        sessionManager.setPermissionManager(permissionManager);
        TestResponse deniedAfterProtection = invoke(lateProtectionService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null); //$NON-NLS-1$
        assertEquals(403, deniedAfterProtection.status);
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(lateProtectionService);
        sessionManager.setPermissionManager(null);
        if (failure != null)
        {
          throw failure;
        }
      }

      CDORestService authenticatedService = new CDORestService(provider);
      LifecycleUtil.activate(authenticatedService);
      try
      {
        TestResponse authenticatedResponse = invokeWithHeaders(authenticatedService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), //$NON-NLS-1$
            null, null, Map.of("Authorization", List.of("Bearer reader"))); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(200, authenticatedResponse.status);
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(authenticatedService);
        if (failure != null)
        {
          throw failure;
        }
      }

      sessionManager.setPermissionManager(permissionManager);
      CDORestService protectedService = new CDORestService(anonymousProvider);
      LifecycleUtil.activate(protectedService);
      try
      {
        TestResponse denied = invoke(protectedService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null); //$NON-NLS-1$
        assertEquals(403, denied.status);
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(protectedService);
        if (failure != null)
        {
          throw failure;
        }
      }
    }
    finally
    {
      sessionManager.setPermissionManager(previousPermissionManager);
    }

    sessionManager.setPermissionManager(permissionManager);
    AtomicReference<String> commitUserID = new AtomicReference<>();
    AtomicReference<String> commitContextUserID = new AtomicReference<>();
    AtomicReference<Thread> commitThread = new AtomicReference<>();
    IRepository.WriteAccessHandler userIDHandler = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        String userID = transaction.getSession().getUserID();
        commitUserID.set(userID);
        commitContextUserID.set(commitContext.getUserID());
        commitThread.set(Thread.currentThread());
        if ("reader".equals(userID)) //$NON-NLS-1$
        {
          throw new SecurityException("The reader identity is not allowed to write"); //$NON-NLS-1$
        }
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };
    repository.addHandler(userIDHandler);

    CDORestService service = new CDORestService(provider);
    LifecycleUtil.activate(service);
    ExecutorService executor = Executors.newFixedThreadPool(3);
    try
    {
      TestResponse invalidAuthenticatedRoute = invokeWithHeaders(service, "GET", "/api/cdo/v1/repositories/test/unknown", null, null, //$NON-NLS-1$
          Map.of("Authorization", List.of("Bearer reader"))); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(404, invalidAuthenticatedRoute.status);
      assertEquals(1, validatedIdentities.get());

      CountDownLatch ready = new CountDownLatch(3);
      CountDownLatch start = new CountDownLatch(1);
      Future<TestResponse> reader = executor.submit(() -> invokeAfterStart(service, customerID, "reader", ready, start)); //$NON-NLS-1$
      Future<TestResponse> writer = executor.submit(() -> invokeAfterStart(service, customerID, "writer", ready, start)); //$NON-NLS-1$
      Future<TestResponse> secondReader = executor.submit(() -> invokeAfterStart(service, customerID, "reader", ready, start)); //$NON-NLS-1$

      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();
      assertTrue(permissionRequests.await(10, TimeUnit.SECONDS));
      allowPermissions.countDown();

      TestResponse readerResponse = reader.get(10, TimeUnit.SECONDS);
      TestResponse writerResponse = writer.get(10, TimeUnit.SECONDS);
      TestResponse secondReaderResponse = secondReader.get(10, TimeUnit.SECONDS);
      assertEquals(200, readerResponse.status);
      assertEquals(200, writerResponse.status);
      assertEquals(200, secondReaderResponse.status);
      assertEquals(4, validatedIdentities.get());
      assertTrue(readerResponse.body().contains("\"permission\":\"NONE\"")); //$NON-NLS-1$
      assertFalse(readerResponse.body().contains("rest-secret-customer")); //$NON-NLS-1$
      assertTrue(readerResponse.body().contains("\"$features\":{}")); //$NON-NLS-1$
      assertTrue(secondReaderResponse.body().contains("\"permission\":\"NONE\"")); //$NON-NLS-1$
      assertTrue(writerResponse.body().contains("\"permission\":\"WRITE\"")); //$NON-NLS-1$
      assertTrue(writerResponse.body().contains("rest-secret-customer")); //$NON-NLS-1$

      String deniedUpdate = batch(List.of(setOperation(idString(customerID), "name", "reader must not write"))); //$NON-NLS-1$ //$NON-NLS-2$
      Thread deniedCommitThread = Thread.currentThread();
      TestResponse deniedCommit = invokeWithHeaders(service, "POST", "/api/cdo/v1/repositories/test/commits", deniedUpdate, "application/json", //$NON-NLS-1$ //$NON-NLS-2$
          Map.of("Authorization", List.of("Bearer reader"))); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(403, deniedCommit.status);
      assertEquals("reader", commitUserID.get()); //$NON-NLS-1$
      assertEquals("reader", commitContextUserID.get()); //$NON-NLS-1$
      assertSame(deniedCommitThread, commitThread.get());
      assertEquals(5, validatedIdentities.get());

      TestResponse unchanged = invokeWithHeaders(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null, //$NON-NLS-1$
          Map.of("Authorization", List.of("Bearer writer"))); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(200, unchanged.status);
      assertTrue(unchanged.body().contains("rest-secret-customer")); //$NON-NLS-1$
      assertFalse(unchanged.body().contains("reader must not write")); //$NON-NLS-1$
      assertEquals(6, validatedIdentities.get());

      String update = batch(List.of(setOperation(idString(customerID), "name", "updated by REST writer"))); //$NON-NLS-1$ //$NON-NLS-2$
      Thread writerCommitThread = Thread.currentThread();
      TestResponse commitResponse = invokeWithHeaders(service, "POST", "/api/cdo/v1/repositories/test/commits", update, "application/json", //$NON-NLS-1$ //$NON-NLS-2$
          Map.of("Authorization", List.of("Bearer writer"))); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(commitResponse.body(), 200, commitResponse.status);
      assertEquals("writer", commitUserID.get()); //$NON-NLS-1$
      assertEquals("writer", commitContextUserID.get()); //$NON-NLS-1$
      assertSame(writerCommitThread, commitThread.get());
      assertEquals(7, validatedIdentities.get());

      assertEquals(2, retainedIdentities.get());
      assertEquals(0, releasedIdentities.get());

      retentionTimeout.set(0);
      CDORestService zeroRetentionService = new CDORestService(provider);
      LifecycleUtil.activate(zeroRetentionService);
      try
      {
        TestResponse zeroRetentionResponse = invokeWithHeaders(zeroRetentionService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(customerID), //$NON-NLS-1$
            null, null, Map.of("Authorization", List.of("Bearer reader"))); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(200, zeroRetentionResponse.status);
        assertEquals(3, retainedIdentities.get());
        assertEquals(1, releasedIdentities.get());
        assertEquals(8, validatedIdentities.get());

        ExecutorService expirationExecutor = Executors.newFixedThreadPool(2);
        try
        {
          Future<TestResponse> expiringRequest = expirationExecutor.submit(() -> invokeWithHeaders(zeroRetentionService, "GET",
              "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null, Map.of("Authorization", List.of("Bearer expiring")))); //$NON-NLS-1$ //$NON-NLS-2$
          assertTrue(expiringReleaseStarted.await(10, TimeUnit.SECONDS));

          Future<TestResponse> reacquiredRequest = expirationExecutor.submit(() -> invokeWithHeaders(zeroRetentionService, "GET",
              "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null, Map.of("Authorization", List.of("Bearer expiring")))); //$NON-NLS-1$ //$NON-NLS-2$
          assertTrue(expiringSecondRetained.await(10, TimeUnit.SECONDS));
          assertEquals(200, reacquiredRequest.get(10, TimeUnit.SECONDS).status);
          assertEquals(1, expiringReleases.get());

          allowExpiringRelease.countDown();
          assertEquals(200, expiringRequest.get(10, TimeUnit.SECONDS).status);
          assertEquals(2, expiringRetains.get());
          assertEquals(2, expiringReleases.get());
          assertEquals(10, validatedIdentities.get());
        }
        finally
        {
          allowExpiringRelease.countDown();
          expirationExecutor.shutdownNow();
        }
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(zeroRetentionService);
        if (failure != null)
        {
          throw failure;
        }
      }

      retentionTimeout.set(100);
      CDORestService timedRetentionService = new CDORestService(provider);
      LifecycleUtil.activate(timedRetentionService);
      ExecutorService timedExecutor = Executors.newFixedThreadPool(2);
      try
      {
        Future<TestResponse> timedRequest = timedExecutor.submit(() -> invokeWithHeaders(timedRetentionService, "GET",
            "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null, Map.of("Authorization", List.of("Bearer positive")))); //$NON-NLS-1$ //$NON-NLS-2$
        Future<TestResponse> secondTimedRequest = timedExecutor.submit(() -> invokeWithHeaders(timedRetentionService, "GET",
            "/api/cdo/v1/repositories/test/objects/" + idString(customerID), null, null, Map.of("Authorization", List.of("Bearer positive")))); //$NON-NLS-1$ //$NON-NLS-2$
        assertTrue(positivePermissionStarted.await(10, TimeUnit.SECONDS));
        assertEquals(12, validatedIdentities.get());
        assertEquals(6, retainedIdentities.get());
        assertEquals(3, releasedIdentities.get());
        allowPositivePermission.countDown();
        assertEquals(200, timedRequest.get(10, TimeUnit.SECONDS).status);
        assertEquals(200, secondTimedRequest.get(10, TimeUnit.SECONDS).status);
        assertTrue(positiveIdentityReleased.await(10, TimeUnit.SECONDS));
        assertEquals(4, releasedIdentities.get());
        assertEquals(12, validatedIdentities.get());
      }
      finally
      {
        allowPositivePermission.countDown();
        timedExecutor.shutdownNow();
        Exception failure = LifecycleUtil.deactivate(timedRetentionService);
        if (failure != null)
        {
          throw failure;
        }
      }
    }
    finally
    {
      allowPermissions.countDown();
      executor.shutdownNow();
      Exception failure = LifecycleUtil.deactivate(service);
      repository.removeHandler(userIDHandler);
      sessionManager.setPermissionManager(previousPermissionManager);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertEquals(6, retainedIdentities.get());
    assertEquals(6, releasedIdentities.get());
  }

  public void testScopedSessionUserIDHoldersAndProtocolSessions() throws Exception
  {
    InternalSessionManager sessionManager = getRepository().getSessionManager();
    ThreadLocal<Boolean> creationFlag = InternalSession.CREATE_THREAD_LOCAL_USER_ID_HOLDER;
    assertNull(creationFlag.get());

    creationFlag.set(Boolean.FALSE);
    try
    {
      String result = InternalSession.withThreadLocalUserIDHolder(() -> {
        assertEquals(Boolean.TRUE, creationFlag.get());
        return InternalSession.withThreadLocalUserIDHolder(() -> {
          assertEquals(Boolean.TRUE, creationFlag.get());
          return "nested"; //$NON-NLS-1$
        });
      });
      assertEquals("nested", result); //$NON-NLS-1$
      assertEquals(Boolean.FALSE, creationFlag.get());

      try
      {
        InternalSession.withThreadLocalUserIDHolder(() -> {
          throw new IllegalStateException("Expected test failure"); //$NON-NLS-1$
        });
        fail("The scoped operation must propagate its exception"); //$NON-NLS-1$
      }
      catch (IllegalStateException expected)
      {
        assertEquals("Expected test failure", expected.getMessage()); //$NON-NLS-1$
      }

      assertEquals(Boolean.FALSE, creationFlag.get());
    }
    finally
    {
      creationFlag.remove();
    }

    InternalSession ordinarySession = sessionManager.openSession(null);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try
    {
      ordinarySession.setUserID("ordinary-user"); //$NON-NLS-1$
      assertEquals("ordinary-user", executor.submit(ordinarySession::getUserID).get(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertFalse(ordinarySession.getRepository().isAuthenticating());
      assertFalse(ordinarySession.getRepository().isAuthorizing());

      IPermissionManager unprotectedPermissionManager = new IPermissionManager()
      {
        @Override
        @Deprecated
        public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
        {
          return CDOPermission.WRITE;
        }

        @Override
        public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
        {
          return CDOPermission.WRITE;
        }

        @Override
        public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
        {
          return false;
        }
      };
      unprotectedPermissionManager.authorizeCommitDelegation(ordinarySession, "forwarded-user"); //$NON-NLS-1$
    }
    finally
    {
      executor.shutdownNow();
      Exception failure = LifecycleUtil.deactivate(ordinarySession);
      if (failure != null)
      {
        throw failure;
      }
    }

    List<InternalSession> previousSessions = new ArrayList<>();
    Collections.addAll(previousSessions, sessionManager.getSessions());
    CDOSession clientSession = InternalSession.withThreadLocalUserIDHolder(this::openSession);
    try
    {
      InternalSession protocolSession = null;
      for (InternalSession candidate : sessionManager.getSessions())
      {
        if (!previousSessions.contains(candidate) && candidate.getProtocol() != null)
        {
          protocolSession = candidate;
          break;
        }
      }

      assertNotNull("The protocol client must have opened a server session", protocolSession); //$NON-NLS-1$
      InternalSession scopedSession = protocolSession;
      String previousUserID = scopedSession.getUserID();
      scopedSession.setUserID("protocol-user"); //$NON-NLS-1$
      ExecutorService protocolExecutor = Executors.newFixedThreadPool(2);
      try
      {
        Future<String> userID = scopedSession.withUserID("delegated-user", () -> {
          assertEquals("delegated-user", scopedSession.getUserID()); //$NON-NLS-1$
          return protocolExecutor.submit(scopedSession::getUserID);
        });

        assertEquals("protocol-user", userID.get(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        String nestedUserID = scopedSession.withUserID("outer-user", () -> {
          assertEquals("outer-user", scopedSession.getUserID()); //$NON-NLS-1$
          String innerUserID = scopedSession.withUserID("inner-user", scopedSession::getUserID); //$NON-NLS-1$
          assertEquals("outer-user", scopedSession.getUserID()); //$NON-NLS-1$
          return innerUserID;
        });
        assertEquals("inner-user", nestedUserID); //$NON-NLS-1$

        CountDownLatch concurrentScopesEntered = new CountDownLatch(2);
        CountDownLatch releaseConcurrentScopes = new CountDownLatch(1);
        Future<String> firstConcurrentScope = protocolExecutor.submit(() -> scopedSession.withUserID("concurrent-user-1", () -> {
          concurrentScopesEntered.countDown();
          try
          {
            if (!releaseConcurrentScopes.await(10, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("Concurrent identity scopes were not released"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
          }

          return scopedSession.getUserID();
        }));
        Future<String> secondConcurrentScope = protocolExecutor.submit(() -> scopedSession.withUserID("concurrent-user-2", () -> {
          concurrentScopesEntered.countDown();
          try
          {
            if (!releaseConcurrentScopes.await(10, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("Concurrent identity scopes were not released"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
          }

          return scopedSession.getUserID();
        }));
        assertTrue("Both concurrent identity scopes must be active before either finishes", concurrentScopesEntered.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        releaseConcurrentScopes.countDown();
        assertEquals("concurrent-user-1", firstConcurrentScope.get(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        assertEquals("concurrent-user-2", secondConcurrentScope.get(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        assertEquals("protocol-user", scopedSession.getUserID()); //$NON-NLS-1$

        try
        {
          scopedSession.withUserID("failing-user", () -> {
            throw new IllegalStateException("Expected scoped operation failure"); //$NON-NLS-1$
          });
          fail("The scoped operation must propagate its exception"); //$NON-NLS-1$
        }
        catch (IllegalStateException expected)
        {
          // The exception must not leave the temporary identity installed.
        }

        assertEquals("protocol-user", scopedSession.getUserID()); //$NON-NLS-1$
      }
      finally
      {
        protocolExecutor.shutdownNow();
        scopedSession.setUserID(previousUserID);
      }
    }
    finally
    {
      closeSession(clientSession);
    }

    InternalSession threadLocalSession = InternalSession.withThreadLocalUserIDHolder(() -> {
      assertEquals(Boolean.TRUE, creationFlag.get());
      return sessionManager.openSession(null);
    });
    assertNull(creationFlag.get());

    ExecutorService threadLocalExecutor = Executors.newSingleThreadExecutor();
    try
    {
      threadLocalSession.setUserID("owner-thread"); //$NON-NLS-1$
      assertNull(threadLocalExecutor.submit(threadLocalSession::getUserID).get(10, TimeUnit.SECONDS));
      assertEquals("owner-thread", threadLocalSession.getUserID()); //$NON-NLS-1$

      assertNull(threadLocalExecutor.submit(threadLocalSession::getUserID).get(10, TimeUnit.SECONDS));
      assertEquals("owner-thread", threadLocalSession.getUserID()); //$NON-NLS-1$
    }
    finally
    {
      threadLocalExecutor.shutdownNow();
      Exception failure = LifecycleUtil.deactivate(threadLocalSession);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testUnsettableNullAndUnsetStatesAreDistinct() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID unsetID;
    CDOID explicitNullID;
    CDOID restExplicitNullID;
    CDOID unsetDefaultID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest"));
      HasNillableAttribute unset = getModel6Factory().createHasNillableAttribute();
      unset.unsetNillable();
      HasNillableAttribute explicitNull = getModel6Factory().createHasNillableAttribute();
      explicitNull.setNillable(null);
      HasNillableAttribute restExplicitNull = getModel6Factory().createHasNillableAttribute();
      restExplicitNull.setNillable("before REST"); //$NON-NLS-1$
      EmptyStringDefaultUnsettable unsetDefault = getModel6Factory().createEmptyStringDefaultUnsettable();
      resource.getContents().add(unset);
      resource.getContents().add(explicitNull);
      resource.getContents().add(restExplicitNull);
      resource.getContents().add(unsetDefault);
      transaction.commit();

      unsetID = CDOUtil.getCDOObject(unset).cdoID();
      explicitNullID = CDOUtil.getCDOObject(explicitNull).cdoID();
      restExplicitNullID = CDOUtil.getCDOObject(restExplicitNull).cdoID();
      unsetDefaultID = CDOUtil.getCDOObject(unsetDefault).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDORestService service = service();
    TestResponse unsetResponse = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(unsetID), null, null);
    TestResponse explicitNullResponse = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(explicitNullID), null, null);
    assertEquals(200, unsetResponse.status);
    assertEquals(200, explicitNullResponse.status);
    assertTrue(unsetResponse.body().contains("\"$unset\":[\"nillable\"]")); //$NON-NLS-1$
    assertTrue(unsetResponse.body().contains("\"nillable\":null")); //$NON-NLS-1$
    assertFalse(explicitNullResponse.body().contains("\"$unset\"")); //$NON-NLS-1$
    assertTrue(explicitNullResponse.body().contains("\"nillable\":null")); //$NON-NLS-1$

    TestResponse unsetDefaultResponse = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(unsetDefaultID), null, null); //$NON-NLS-1$
    assertEquals(200, unsetDefaultResponse.status);
    assertTrue(unsetDefaultResponse.body().contains("\"$unset\":[\"attribute\"]")); //$NON-NLS-1$
    assertTrue(unsetDefaultResponse.body().contains("\"attribute\":\"\"")); //$NON-NLS-1$

    String batch = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(restExplicitNullID) //$NON-NLS-1$
        + "\",\"feature\":\"nillable\",\"value\":null}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(200, commit.status);
    TestResponse restExplicitNull = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(restExplicitNullID), null, null); //$NON-NLS-1$
    assertEquals(200, restExplicitNull.status);
    assertFalse(restExplicitNull.body().contains("\"$unset\"")); //$NON-NLS-1$
    assertTrue(restExplicitNull.body().contains("\"nillable\":null")); //$NON-NLS-1$

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      HasNillableAttribute verified = (HasNillableAttribute)CDOUtil.getEObject(verification.getObject(restExplicitNullID));
      assertTrue(verified.isSetNillable());
      assertNull(verified.getNillable());
      EmptyStringDefaultUnsettable verifiedDefault = (EmptyStringDefaultUnsettable)CDOUtil.getEObject(verification.getObject(unsetDefaultID));
      assertFalse(verifiedDefault.isSetAttribute());
      assertEquals("", verifiedDefault.getAttribute()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testSettingAndUnsettingAnUnsettableEmptyListMatchesOrdinaryCDOEditing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID ordinaryID;
    CDOID restID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest"));
      MyEnumListUnsettable ordinary = getModel6Factory().createMyEnumListUnsettable();
      MyEnumListUnsettable rest = getModel6Factory().createMyEnumListUnsettable();
      resource.getContents().add(ordinary);
      resource.getContents().add(rest);
      setup.commit();

      ordinaryID = CDOUtil.getCDOObject(ordinary).cdoID();
      restID = CDOUtil.getCDOObject(rest).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession editingSession = openSession();
    try
    {
      CDOTransaction editing = editingSession.openTransaction();
      EObject ordinary = CDOUtil.getEObject(editing.getObject(ordinaryID));
      ordinary.eSet(ordinary.eClass().getEStructuralFeature("myEnum"), Collections.emptyList()); //$NON-NLS-1$
      editing.commit();
      editing.close();
    }
    finally
    {
      closeSession(editingSession);
    }

    String batch = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(restID) //$NON-NLS-1$
        + "\",\"feature\":\"myEnum\",\"value\":[]}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession setVerificationSession = openSession();
    try
    {
      CDOTransaction verification = setVerificationSession.openTransaction();
      MyEnumListUnsettable ordinary = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(ordinaryID));
      MyEnumListUnsettable rest = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(restID));
      assertTrue(ordinary.isSetMyEnum());
      assertTrue(ordinary.getMyEnum().isEmpty());
      assertTrue(rest.isSetMyEnum());
      assertTrue(rest.getMyEnum().isEmpty());
      verification.close();
    }
    finally
    {
      closeSession(setVerificationSession);
    }

    CDOSession unsetSession = openSession();
    try
    {
      CDOTransaction editing = unsetSession.openTransaction();
      MyEnumListUnsettable ordinary = (MyEnumListUnsettable)CDOUtil.getEObject(editing.getObject(ordinaryID));
      ordinary.unsetMyEnum();
      editing.commit();
      editing.close();
    }
    finally
    {
      closeSession(unsetSession);
    }

    String unsetBatch = "{\"operations\":[{\"op\":\"unset\",\"object\":\"" + idString(restID) //$NON-NLS-1$
        + "\",\"feature\":\"myEnum\"}]}"; //$NON-NLS-1$
    TestResponse unset = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", unsetBatch, "application/json"); //$NON-NLS-1$
    assertEquals(unset.body(), 200, unset.status);

    CDOSession unsetVerificationSession = openSession();
    try
    {
      CDOTransaction verification = unsetVerificationSession.openTransaction();
      MyEnumListUnsettable ordinary = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(ordinaryID));
      MyEnumListUnsettable rest = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(restID));
      assertFalse(ordinary.isSetMyEnum());
      assertTrue(ordinary.getMyEnum().isEmpty());
      assertFalse(rest.isSetMyEnum());
      assertTrue(rest.getMyEnum().isEmpty());
      verification.close();
    }
    finally
    {
      closeSession(unsetVerificationSession);
    }
  }

  public void testRevisionReadAndNativeCommitAreVisibleToCDOClients() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID productID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest"));
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Before REST");
      resource.getContents().add(product);
      transaction.commit();

      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String productIDString = idString(productID);

    CDORestService service = service();
    TestResponse read = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + productIDString, null, null);
    assertEquals(200, read.status);
    assertTrue(read.body().contains("\"name\":\"Before REST\"")); //$NON-NLS-1$
    assertTrue(read.body().contains(getModel1Package().getNsURI()));

    String batch = "{\"expectedVersions\":{\"" + productIDString + "\":1},\"operations\":[{\"op\":\"set\",\"object\":\"" //$NON-NLS-1$
        + productIDString + "\",\"feature\":\"name\",\"value\":\"After REST\"}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(200, commit.status);
    assertTrue(commit.body().contains("\"timestamp\":")); //$NON-NLS-1$
    assertTrue(commit.body().contains("\"version\":2")); //$NON-NLS-1$

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Product1 updated = (Product1)CDOUtil.getEObject(verification.getObject(productID));
      assertEquals("After REST", updated.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testRESTCommitNotifiesAndConflictsWithStaleCDOClient() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID productID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Before REST"); //$NON-NLS-1$
      resource.getContents().add(product);
      setup.commit();
      productID = CDOUtil.getCDOObject(product).cdoID();
      setup.close();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession ordinarySession = openSession();
    try
    {
      ordinarySession.options().setPassiveUpdateEnabled(true);
      CDOTransaction ordinary = ordinarySession.openTransaction();
      Product1 staleProduct = (Product1)CDOUtil.getEObject(ordinary.getObject(productID));
      staleProduct.setName("Ordinary client"); //$NON-NLS-1$

      CountDownLatch notificationReceived = new CountDownLatch(1);
      CDOSessionInvalidationEvent[] notification = { null };
      ordinarySession.addListener(new IListener()
      {
        @Override
        public void notifyEvent(IEvent event)
        {
          if (event instanceof CDOSessionInvalidationEvent)
          {
            CDOSessionInvalidationEvent invalidation = (CDOSessionInvalidationEvent)event;
            if (invalidation.isRemote())
            {
              notification[0] = invalidation;
              notificationReceived.countDown();
            }
          }
        }
      });

      String batch = batch(List.of(setOperation(idString(productID), "name", "REST client"))); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
      assertEquals(200, commit.status);

      Matcher timestampMatcher = Pattern.compile("\\\"timestamp\\\"\\s*:\\s*(\\d+)").matcher(commit.body()); //$NON-NLS-1$
      assertTrue("The REST commit response must include its repository commit timestamp", timestampMatcher.find()); //$NON-NLS-1$
      long timestamp = Long.parseLong(timestampMatcher.group(1));
      assertTrue(ordinary.waitForUpdate(timestamp, DEFAULT_TIMEOUT));
      assertTrue(notificationReceived.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      assertNotNull(notification[0]);
      assertEquals(timestamp, notification[0].getTimeStamp());
      assertTrue(notification[0].getAffectedIDs().contains(productID));

      boolean conflicted = false;
      try
      {
        ordinary.commit();
      }
      catch (CommitException expected)
      {
        conflicted = true;
      }

      assertTrue("The stale CDO transaction must retain ordinary optimistic conflict behavior", conflicted); //$NON-NLS-1$
      ordinary.close();
    }
    finally
    {
      closeSession(ordinarySession);
    }

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Product1 product = (Product1)CDOUtil.getEObject(verification.getObject(productID));
      assertEquals("REST client", product.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testCommittedChangeSurvivesFailureWhileWritingHTTPResponse() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID productID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/response-failure")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Before"); //$NON-NLS-1$
      resource.getContents().add(product);
      setup.commit();
      productID = CDOUtil.getCDOObject(product).cdoID();
      setup.close();
    }
    finally
    {
      closeSession(setupSession);
    }

    String body = batch(List.of(setOperation(idString(productID), "name", "Committed"))); //$NON-NLS-1$ //$NON-NLS-2$
    CDORestRequest request = new CDORestRequest("POST", "/api/cdo/v1/repositories/test/commits", null, "application/json", //$NON-NLS-1$ //$NON-NLS-2$
        new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    CDORestResponse response = new TestResponse()
    {
      @Override
      public OutputStream getOutputStream()
      {
        return new OutputStream()
        {
          @Override
          public void write(int value) throws IOException
          {
            throw new IOException("The HTTP response stream is unavailable"); //$NON-NLS-1$
          }
        };
      }
    };

    try
    {
      service().service(request, response);
      fail("The response write must fail after the repository commit"); //$NON-NLS-1$
    }
    catch (IOException expected)
    {
    }

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Product1 product = (Product1)CDOUtil.getEObject(verification.getObject(productID));
      assertEquals("Committed", product.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testRemovingContainmentDetachesObject() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    CDOID productID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest"));
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Removed from resource"); //$NON-NLS-1$
      resource.getContents().add(product);
      transaction.commit();

      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String resourceIDString = idString(resourceID);
    String productIDString = idString(productID);
    String batch = "{\"expectedVersions\":{\"" + resourceIDString + "\":1,\"" + productIDString //$NON-NLS-1$
        + "\":1},\"operations\":[{\"op\":\"remove\",\"object\":\"" + resourceIDString //$NON-NLS-1$
        + "\",\"feature\":\"contents\",\"index\":0}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(200, commit.status);

    TestResponse detached = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + productIDString, null, null);
    assertEquals(404, detached.status);
  }

  public void testReparentingMaintainsOppositeContainment() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID oldOrderID;
    CDOID newOrderID;
    CDOID detailID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest"));
      Customer customer = getModel1Factory().createCustomer();
      SalesOrder oldOrder = getModel1Factory().createSalesOrder();
      SalesOrder newOrder = getModel1Factory().createSalesOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      oldOrder.setCustomer(customer);
      newOrder.setCustomer(customer);
      detail.setOrder(oldOrder);
      resource.getContents().add(customer);
      resource.getContents().add(oldOrder);
      resource.getContents().add(newOrder);
      transaction.commit();

      oldOrderID = CDOUtil.getCDOObject(oldOrder).cdoID();
      newOrderID = CDOUtil.getCDOObject(newOrder).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String oldOrderIDString = idString(oldOrderID);
    String newOrderIDString = idString(newOrderID);
    String detailIDString = idString(detailID);
    String batch = "{\"expectedVersions\":{\"" + oldOrderIDString + "\":1,\"" + newOrderIDString + "\":1,\"" //$NON-NLS-1$
        + detailIDString + "\":1},\"operations\":[{\"op\":\"set\",\"object\":\"" + detailIDString //$NON-NLS-1$
        + "\",\"feature\":\"order\",\"value\":{\"$ref\":\"" + newOrderIDString + "\"}}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(200, commit.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      SalesOrder oldOrder = (SalesOrder)CDOUtil.getEObject(verification.getObject(oldOrderID));
      SalesOrder newOrder = (SalesOrder)CDOUtil.getEObject(verification.getObject(newOrderID));
      OrderDetail detail = (OrderDetail)CDOUtil.getEObject(verification.getObject(detailID));
      assertFalse(oldOrder.getOrderDetails().contains(detail));
      assertTrue(newOrder.getOrderDetails().contains(detail));
      assertSame(newOrder, detail.getOrder());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testReparentingMatchesOrdinaryCDOEditing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID emfSourceID;
    CDOID emfTargetID;
    CDOID emfDetailID;
    CDOID restSourceID;
    CDOID restTargetID;
    CDOID restDetailID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource emfResource = setup.createResource(getResourcePath("/differential/emf")); //$NON-NLS-1$
      CDOResource restResource = setup.createResource(getResourcePath("/differential/rest")); //$NON-NLS-1$

      SalesOrder emfSource = getModel1Factory().createSalesOrder();
      SalesOrder emfTarget = getModel1Factory().createSalesOrder();
      OrderDetail emfDetail = getModel1Factory().createOrderDetail();
      emfDetail.setOrder(emfSource);
      emfResource.getContents().add(emfSource);
      emfResource.getContents().add(emfTarget);

      SalesOrder restSource = getModel1Factory().createSalesOrder();
      SalesOrder restTarget = getModel1Factory().createSalesOrder();
      OrderDetail restDetail = getModel1Factory().createOrderDetail();
      restDetail.setOrder(restSource);
      restResource.getContents().add(restSource);
      restResource.getContents().add(restTarget);
      setup.commit();

      emfSourceID = CDOUtil.getCDOObject(emfSource).cdoID();
      emfTargetID = CDOUtil.getCDOObject(emfTarget).cdoID();
      emfDetailID = CDOUtil.getCDOObject(emfDetail).cdoID();
      restSourceID = CDOUtil.getCDOObject(restSource).cdoID();
      restTargetID = CDOUtil.getCDOObject(restTarget).cdoID();
      restDetailID = CDOUtil.getCDOObject(restDetail).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession emfSession = openSession();
    try
    {
      CDOTransaction transaction = emfSession.openTransaction();
      SalesOrder target = (SalesOrder)CDOUtil.getEObject(transaction.getObject(emfTargetID));
      OrderDetail detail = (OrderDetail)CDOUtil.getEObject(transaction.getObject(emfDetailID));
      detail.setOrder(target);
      transaction.commit();
      transaction.close();
    }
    finally
    {
      closeSession(emfSession);
    }

    String batch = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(restDetailID) //$NON-NLS-1$
        + "\",\"feature\":\"order\",\"value\":{\"$ref\":\"" + idString(restTargetID) + "\"}}]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse response = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, response.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      EObject emfGraph = CDOUtil.getEObject(verification.getObject(emfSourceID));
      EObject restGraph = CDOUtil.getEObject(verification.getObject(restSourceID));
      assertTrue(EcoreUtil.equals(emfGraph, restGraph));

      EObject emfTargetGraph = CDOUtil.getEObject(verification.getObject(emfTargetID));
      EObject restTargetGraph = CDOUtil.getEObject(verification.getObject(restTargetID));
      SalesOrder emfTarget = (SalesOrder)emfTargetGraph;
      SalesOrder restTarget = (SalesOrder)restTargetGraph;
      assertEquals("Reparenting should produce the same target containment count", emfTarget.getOrderDetails().size(), restTarget.getOrderDetails().size()); //$NON-NLS-1$
      assertSame(emfTarget.eClass(), restTarget.eClass());
      if (!emfTarget.getOrderDetails().isEmpty())
      {
        OrderDetail emfTargetDetail = emfTarget.getOrderDetails().get(0);
        OrderDetail restTargetDetail = restTarget.getOrderDetails().get(0);
        assertSame(emfTarget, emfTargetDetail.getOrder());
        assertSame(restTarget, restTargetDetail.getOrder());
        assertEquals(emfTargetDetail.getPrice(), restTargetDetail.getPrice());
        assertEquals(emfTargetDetail.getProduct() == null, restTargetDetail.getProduct() == null);
      }

      // The fixtures have intentionally different CDO IDs; compare their copied model graphs after removing that
      // technical identity.
      assertTrue("Equivalent target graphs should match after the same reparenting operation", //$NON-NLS-1$
          EcoreUtil.equals(EcoreUtil.copy(emfTargetGraph), EcoreUtil.copy(restTargetGraph)));
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testReplacingSingleValuedOppositeMatchesOrdinaryCDOEditing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID ordinaryOldReferenceID;
    CDOID ordinaryNewReferenceID;
    CDOID ordinaryElementID;
    CDOID restOldReferenceID;
    CDOID restNewReferenceID;
    CDOID restElementID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/single-opposite")); //$NON-NLS-1$

      RefSingleNonContained ordinaryOldReference = getModel4Factory().createRefSingleNonContained();
      RefSingleNonContained ordinaryNewReference = getModel4Factory().createRefSingleNonContained();
      SingleNonContainedElement ordinaryElement = getModel4Factory().createSingleNonContainedElement();
      ordinaryElement.setParent(ordinaryOldReference);

      RefSingleNonContained restOldReference = getModel4Factory().createRefSingleNonContained();
      RefSingleNonContained restNewReference = getModel4Factory().createRefSingleNonContained();
      SingleNonContainedElement restElement = getModel4Factory().createSingleNonContainedElement();
      restElement.setParent(restOldReference);

      resource.getContents().add(ordinaryOldReference);
      resource.getContents().add(ordinaryNewReference);
      resource.getContents().add(ordinaryElement);
      resource.getContents().add(restOldReference);
      resource.getContents().add(restNewReference);
      resource.getContents().add(restElement);
      setup.commit();

      ordinaryOldReferenceID = CDOUtil.getCDOObject(ordinaryOldReference).cdoID();
      ordinaryNewReferenceID = CDOUtil.getCDOObject(ordinaryNewReference).cdoID();
      ordinaryElementID = CDOUtil.getCDOObject(ordinaryElement).cdoID();
      restOldReferenceID = CDOUtil.getCDOObject(restOldReference).cdoID();
      restNewReferenceID = CDOUtil.getCDOObject(restNewReference).cdoID();
      restElementID = CDOUtil.getCDOObject(restElement).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession ordinarySession = openSession();
    try
    {
      CDOTransaction ordinaryEditing = ordinarySession.openTransaction();
      RefSingleNonContained ordinaryNewReference = (RefSingleNonContained)CDOUtil.getEObject(ordinaryEditing.getObject(ordinaryNewReferenceID));
      SingleNonContainedElement ordinaryElement = (SingleNonContainedElement)CDOUtil.getEObject(ordinaryEditing.getObject(ordinaryElementID));
      ordinaryNewReference.setElement(ordinaryElement);
      ordinaryEditing.commit();
      ordinaryEditing.close();
    }
    finally
    {
      closeSession(ordinarySession);
    }

    String operation = "{\"op\":\"set\",\"object\":\"" + idString(restNewReferenceID) + "\",\"feature\":\"element\",\"value\":{\"$ref\":\"" //$NON-NLS-1$
        + idString(restElementID) + "\"}}"; //$NON-NLS-1$
    String batch = "{\"expectedVersions\":{\"" + idString(restOldReferenceID) + "\":1,\"" + idString(restNewReferenceID) + "\":1,\"" //$NON-NLS-1$ //$NON-NLS-2$
        + idString(restElementID) + "\":1},\"operations\":[" + operation + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      RefSingleNonContained ordinaryOldReference = (RefSingleNonContained)CDOUtil.getEObject(verification.getObject(ordinaryOldReferenceID));
      RefSingleNonContained ordinaryNewReference = (RefSingleNonContained)CDOUtil.getEObject(verification.getObject(ordinaryNewReferenceID));
      SingleNonContainedElement ordinaryElement = (SingleNonContainedElement)CDOUtil.getEObject(verification.getObject(ordinaryElementID));
      RefSingleNonContained restOldReference = (RefSingleNonContained)CDOUtil.getEObject(verification.getObject(restOldReferenceID));
      RefSingleNonContained restNewReference = (RefSingleNonContained)CDOUtil.getEObject(verification.getObject(restNewReferenceID));
      SingleNonContainedElement restElement = (SingleNonContainedElement)CDOUtil.getEObject(verification.getObject(restElementID));
      assertNull(ordinaryOldReference.getElement());
      assertNull(restOldReference.getElement());
      assertSame(ordinaryElement, ordinaryNewReference.getElement());
      assertSame(ordinaryNewReference, ordinaryElement.getParent());
      assertSame(restElement, restNewReference.getElement());
      assertSame(restNewReference, restElement.getParent());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testReplacingManyValuedDisplacedSourceMatchesOrdinaryCDOEditing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID ordinaryOldCustomerID;
    CDOID ordinaryNewCustomerID;
    CDOID ordinaryOrderID;
    CDOID restOldCustomerID;
    CDOID restNewCustomerID;
    CDOID restOrderID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/many-opposite")); //$NON-NLS-1$

      Customer ordinaryOldCustomer = getModel1Factory().createCustomer();
      Customer ordinaryNewCustomer = getModel1Factory().createCustomer();
      SalesOrder ordinaryOrder = getModel1Factory().createSalesOrder();
      ordinaryOrder.setCustomer(ordinaryOldCustomer);

      Customer restOldCustomer = getModel1Factory().createCustomer();
      Customer restNewCustomer = getModel1Factory().createCustomer();
      SalesOrder restOrder = getModel1Factory().createSalesOrder();
      restOrder.setCustomer(restOldCustomer);

      resource.getContents().add(ordinaryOldCustomer);
      resource.getContents().add(ordinaryNewCustomer);
      resource.getContents().add(ordinaryOrder);
      resource.getContents().add(restOldCustomer);
      resource.getContents().add(restNewCustomer);
      resource.getContents().add(restOrder);
      setup.commit();

      ordinaryOldCustomerID = CDOUtil.getCDOObject(ordinaryOldCustomer).cdoID();
      ordinaryNewCustomerID = CDOUtil.getCDOObject(ordinaryNewCustomer).cdoID();
      ordinaryOrderID = CDOUtil.getCDOObject(ordinaryOrder).cdoID();
      restOldCustomerID = CDOUtil.getCDOObject(restOldCustomer).cdoID();
      restNewCustomerID = CDOUtil.getCDOObject(restNewCustomer).cdoID();
      restOrderID = CDOUtil.getCDOObject(restOrder).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession ordinarySession = openSession();
    try
    {
      CDOTransaction ordinaryEditing = ordinarySession.openTransaction();
      Customer ordinaryNewCustomer = (Customer)CDOUtil.getEObject(ordinaryEditing.getObject(ordinaryNewCustomerID));
      SalesOrder ordinaryOrder = (SalesOrder)CDOUtil.getEObject(ordinaryEditing.getObject(ordinaryOrderID));
      ordinaryNewCustomer.getSalesOrders().add(ordinaryOrder);
      ordinaryEditing.commit();
      ordinaryEditing.close();
    }
    finally
    {
      closeSession(ordinarySession);
    }

    String operation = "{\"op\":\"add\",\"object\":\"" + idString(restNewCustomerID) + "\",\"feature\":\"salesOrders\",\"value\":{\"$ref\":\"" //$NON-NLS-1$
        + idString(restOrderID) + "\"}}"; //$NON-NLS-1$
    String batch = "{\"expectedVersions\":{\"" + idString(restOldCustomerID) + "\":1,\"" + idString(restNewCustomerID) + "\":1,\"" //$NON-NLS-1$ //$NON-NLS-2$
        + idString(restOrderID) + "\":1},\"operations\":[" + operation + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Customer ordinaryOldCustomer = (Customer)CDOUtil.getEObject(verification.getObject(ordinaryOldCustomerID));
      Customer ordinaryNewCustomer = (Customer)CDOUtil.getEObject(verification.getObject(ordinaryNewCustomerID));
      SalesOrder ordinaryOrder = (SalesOrder)CDOUtil.getEObject(verification.getObject(ordinaryOrderID));
      Customer restOldCustomer = (Customer)CDOUtil.getEObject(verification.getObject(restOldCustomerID));
      Customer restNewCustomer = (Customer)CDOUtil.getEObject(verification.getObject(restNewCustomerID));
      SalesOrder restOrder = (SalesOrder)CDOUtil.getEObject(verification.getObject(restOrderID));
      assertFalse(ordinaryOldCustomer.getSalesOrders().contains(ordinaryOrder));
      assertFalse(restOldCustomer.getSalesOrders().contains(restOrder));
      assertTrue(ordinaryNewCustomer.getSalesOrders().contains(ordinaryOrder));
      assertTrue(restNewCustomer.getSalesOrders().contains(restOrder));
      assertSame(ordinaryNewCustomer, ordinaryOrder.getCustomer());
      assertSame(restNewCustomer, restOrder.getCustomer());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testCreatingThroughSingleValuedContainmentMatchesOrdinaryCDOEditing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID ordinaryParentID;
    CDOID ordinaryOldBoundID;
    CDOID restParentID;
    CDOID restOldBoundID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/single-containment")); //$NON-NLS-1$
      EGenericType ordinaryParent = EcoreFactory.eINSTANCE.createEGenericType();
      EGenericType ordinaryOldBound = EcoreFactory.eINSTANCE.createEGenericType();
      ordinaryParent.setEUpperBound(ordinaryOldBound);
      EGenericType restParent = EcoreFactory.eINSTANCE.createEGenericType();
      EGenericType restOldBound = EcoreFactory.eINSTANCE.createEGenericType();
      restParent.setEUpperBound(restOldBound);
      resource.getContents().add(ordinaryParent);
      resource.getContents().add(restParent);
      setup.commit();

      ordinaryParentID = CDOUtil.getCDOObject(ordinaryParent).cdoID();
      ordinaryOldBoundID = CDOUtil.getCDOObject(ordinaryOldBound).cdoID();
      restParentID = CDOUtil.getCDOObject(restParent).cdoID();
      restOldBoundID = CDOUtil.getCDOObject(restOldBound).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDOSession editingSession = openSession();
    try
    {
      CDOTransaction editing = editingSession.openTransaction();
      EGenericType ordinaryParent = (EGenericType)CDOUtil.getEObject(editing.getObject(ordinaryParentID));
      ordinaryParent.setEUpperBound(EcoreFactory.eINSTANCE.createEGenericType());
      editing.commit();
      editing.close();
    }
    finally
    {
      closeSession(editingSession);
    }

    String operation = createOperation("tmp:upper-bound", EcorePackage.eNS_URI, "EGenericType", idString(restParentID), "eUpperBound"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(List.of(operation)), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      EGenericType ordinaryParent = (EGenericType)CDOUtil.getEObject(verification.getObject(ordinaryParentID));
      EGenericType restParent = (EGenericType)CDOUtil.getEObject(verification.getObject(restParentID));
      EGenericType ordinaryChild = ordinaryParent.getEUpperBound();
      EGenericType restChild = restParent.getEUpperBound();
      assertNotNull(ordinaryChild);
      assertNotNull(restChild);
      assertNull(verification.getObject(ordinaryOldBoundID, false));
      assertNull(verification.getObject(restOldBoundID, false));
      assertSame(ordinaryParent, ordinaryChild.eContainer());
      assertSame(restParent, restChild.eContainer());
      assertSame(EcorePackage.Literals.EGENERIC_TYPE__EUPPER_BOUND, ordinaryChild.eContainingFeature());
      assertSame(EcorePackage.Literals.EGENERIC_TYPE__EUPPER_BOUND, restChild.eContainingFeature());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testResourceNamespaceAndContentsCanBeMovedAndRenamed() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID sourceResourceID;
    CDOID destinationResourceID;
    CDOID archiveFolderID;
    CDOID productID;
    CDOID orderID;
    CDOID orderDetailID;
    CDOID ordinaryProductID;
    CDOID ordinaryOrderID;
    CDOID ordinaryOrderDetailID;
    String sourcePath = getResourcePath("/source"); //$NON-NLS-1$
    String destinationPath = getResourcePath("/destination"); //$NON-NLS-1$
    String movedPath = getResourcePath("/archive/renamed"); //$NON-NLS-1$
    String ordinarySourcePath = getResourcePath("/ordinary-source"); //$NON-NLS-1$
    String ordinaryDestinationPath = getResourcePath("/ordinary-destination"); //$NON-NLS-1$
    String ordinaryArchivePath = getResourcePath("/ordinary-archive"); //$NON-NLS-1$
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource source = setup.createResource(sourcePath);
      setup.createResource(getResourcePath("/destination")); //$NON-NLS-1$
      setup.createResourceFolder(getResourcePath("/archive")); //$NON-NLS-1$
      setup.createResource(ordinarySourcePath);
      setup.createResource(ordinaryDestinationPath);
      setup.createResourceFolder(ordinaryArchivePath);
      Product1 product = getModel1Factory().createProduct1();
      SalesOrder order = getModel1Factory().createSalesOrder();
      OrderDetail orderDetail = getModel1Factory().createOrderDetail();
      product.setName("Moved between resources"); //$NON-NLS-1$
      product.getOrderDetails().add(orderDetail);
      order.getOrderDetails().add(orderDetail);
      source.getContents().add(product);
      source.getContents().add(order);

      CDOResource ordinarySource = setup.getResource(ordinarySourcePath);
      Product1 ordinaryProduct = getModel1Factory().createProduct1();
      SalesOrder ordinaryOrder = getModel1Factory().createSalesOrder();
      OrderDetail ordinaryOrderDetail = getModel1Factory().createOrderDetail();
      ordinaryProduct.getOrderDetails().add(ordinaryOrderDetail);
      ordinaryOrder.getOrderDetails().add(ordinaryOrderDetail);
      ordinarySource.getContents().add(ordinaryProduct);
      ordinarySource.getContents().add(ordinaryOrder);
      setup.commit();

      sourceResourceID = CDOUtil.getCDOObject(source).cdoID();
      destinationResourceID = CDOUtil.getCDOObject(setup.getResource(destinationPath)).cdoID();
      archiveFolderID = CDOUtil.getCDOObject(setup.getResourceFolder(getResourcePath("/archive"))).cdoID(); //$NON-NLS-1$
      productID = CDOUtil.getCDOObject(product).cdoID();
      orderID = CDOUtil.getCDOObject(order).cdoID();
      orderDetailID = CDOUtil.getCDOObject(orderDetail).cdoID();
      ordinaryProductID = CDOUtil.getCDOObject(ordinaryProduct).cdoID();
      ordinaryOrderID = CDOUtil.getCDOObject(ordinaryOrder).cdoID();
      ordinaryOrderDetailID = CDOUtil.getCDOObject(ordinaryOrderDetail).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    List<String> operations = new ArrayList<>();
    operations.add(setOperation(idString(sourceResourceID), "name", "renamed")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(archiveFolderID) //$NON-NLS-1$
        + "\",\"feature\":\"nodes\",\"value\":{\"$ref\":\"" + idString(sourceResourceID) + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(destinationResourceID) //$NON-NLS-1$
        + "\",\"feature\":\"contents\",\"value\":{\"$ref\":\"" + idString(productID) + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(destinationResourceID) //$NON-NLS-1$
        + "\",\"feature\":\"contents\",\"value\":{\"$ref\":\"" + idString(orderID) + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + sourcePath, null, null).status); //$NON-NLS-1$
    assertEquals(200, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + movedPath, null, null).status); //$NON-NLS-1$
    TestResponse movedDetail = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(orderDetailID), //$NON-NLS-1$
        "metadata=version", null, null); //$NON-NLS-1$
    assertEquals(200, movedDetail.status);

    CDOSession editingSession = openSession();
    try
    {
      CDOTransaction editing = editingSession.openTransaction();
      CDOResource ordinarySource = editing.getResource(ordinarySourcePath);
      CDOResource ordinaryDestination = editing.getResource(ordinaryDestinationPath);
      CDOResourceFolder ordinaryArchive = editing.getResourceFolder(ordinaryArchivePath);
      ordinarySource.setName("renamed"); //$NON-NLS-1$
      ordinaryArchive.getNodes().add(ordinarySource);
      ordinaryDestination.getContents().add(CDOUtil.getEObject(editing.getObject(ordinaryProductID)));
      ordinaryDestination.getContents().add(CDOUtil.getEObject(editing.getObject(ordinaryOrderID)));
      editing.commit();
      editing.close();
    }
    finally
    {
      closeSession(editingSession);
    }

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource moved = verification.getResource(movedPath);
      CDOResource destination = verification.getResource(destinationPath);
      assertEquals(0, moved.getContents().size());
      assertEquals(2, destination.getContents().size());
      assertEquals(productID, CDOUtil.getCDOObject(destination.getContents().get(0)).cdoID());
      EObject movedOrderDetail = CDOUtil.getEObject(verification.getObject(orderDetailID));
      assertEquals(destination.getURI(), movedOrderDetail.eResource().getURI());
      Product1 movedProduct = (Product1)CDOUtil.getEObject(verification.getObject(productID));
      assertSame(movedOrderDetail, movedProduct.getOrderDetails().get(0));

      int ordinaryVersion = CDOUtil.getCDOObject(verification.getObject(ordinaryOrderDetailID)).cdoRevision().getVersion();
      assertTrue("The REST move must produce the same committed descendant version as ordinary CDO editing: " + movedDetail.body(), //$NON-NLS-1$
          movedDetail.body().contains("\"version\":" + ordinaryVersion)); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testDetachingResourcesAndFoldersDetachesTheirContents() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    CDOID folderID;
    CDOID directProductID;
    CDOID nestedResourceID;
    CDOID nestedProductID;
    String directPath = getResourcePath("/direct"); //$NON-NLS-1$
    String nestedPath = getResourcePath("/folder/nested"); //$NON-NLS-1$
    String folderPath = getResourcePath("/folder"); //$NON-NLS-1$
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource direct = setup.createResource(directPath);
      CDOResource nested = setup.createResource(nestedPath);
      Product1 directProduct = getModel1Factory().createProduct1();
      Product1 nestedProduct = getModel1Factory().createProduct1();
      direct.getContents().add(directProduct);
      nested.getContents().add(nestedProduct);
      setup.commit();

      resourceID = CDOUtil.getCDOObject(direct).cdoID();
      folderID = CDOUtil.getCDOObject(setup.getResourceFolder(folderPath)).cdoID();
      directProductID = CDOUtil.getCDOObject(directProduct).cdoID();
      nestedResourceID = CDOUtil.getCDOObject(nested).cdoID();
      nestedProductID = CDOUtil.getCDOObject(nestedProduct).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    TestResponse resourceDetach = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"operations\":[{\"op\":\"detach\",\"object\":\"" + idString(resourceID) + "\"}]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, resourceDetach.status);
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + directPath, null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(directProductID), null, null).status); //$NON-NLS-1$

    TestResponse folderDetach = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"operations\":[{\"op\":\"detach\",\"object\":\"" + idString(folderID) + "\"}]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, folderDetach.status);
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + folderPath, null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + nestedPath, null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(nestedResourceID), null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(nestedProductID), null, null).status); //$NON-NLS-1$
  }

  @Requires(IRepositoryConfig.CAPABILITY_AUDITING)
  public void testAuditingReadRetainsPreDetachGraph() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID productID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/historical")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Historical value"); //$NON-NLS-1$
      resource.getContents().add(product);
      setup.commit();
      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    CDORestService service = service();
    TestResponse before = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), null, null); //$NON-NLS-1$
    assertEquals(200, before.status);
    Matcher timestampMatcher = Pattern.compile("\\\"timestamp\\\":(\\d+)").matcher(before.body()); //$NON-NLS-1$
    assertTrue(timestampMatcher.find());
    String timestamp = timestampMatcher.group(1);

    TestResponse detach = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"operations\":[{\"op\":\"detach\",\"object\":\"" + idString(productID) + "\"}]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, detach.status);
    assertEquals(404, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), null, null).status); //$NON-NLS-1$

    TestResponse historical = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), //$NON-NLS-1$
        "timestamp=" + timestamp, null, null);
    assertEquals(historical.body(), 200, historical.status);
    assertTrue(historical.body().contains("Historical value")); //$NON-NLS-1$
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testPermissionsUseHistoricalAndBranchSecurityContexts() throws Exception
  {
    assertTrue(getRepository().isSupportingAudits());
    assertTrue(getRepository().isSupportingBranches());

    CDOSession setupSession = openSession();
    CDOID productID;
    CDOBranch subBranch;
    long timeStamp;
    long revisedTimeStamp;
    int mainBranchID;
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/branch-permission")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Branch permission value"); //$NON-NLS-1$
      resource.getContents().add(product);
      timeStamp = setup.commit().getTimeStamp();
      productID = CDOUtil.getCDOObject(product).cdoID();

      CDOBranch mainBranch = setupSession.getBranchManager().getMainBranch();
      mainBranchID = mainBranch.getID();
      subBranch = mainBranch.createBranch(getBranchName("permission-branch"), timeStamp); //$NON-NLS-1$

      product.setName("Revised branch permission value"); //$NON-NLS-1$
      revisedTimeStamp = setup.commit().getTimeStamp();
      assertTrue(revisedTimeStamp > timeStamp);
    }
    finally
    {
      closeSession(setupSession);
    }

    InternalRepository repository = getRepository();
    InternalSessionManager sessionManager = repository.getSessionManager();
    IPermissionManager previousPermissionManager = sessionManager.getPermissionManager();
    int subBranchID = subBranch.getID();
    IPermissionManager permissionManager = new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        return getPermission(revision, securityContext, (ISession)null);
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
      {
        if (!productID.equals(revision.getID()))
        {
          return CDOPermission.WRITE;
        }

        if (securityContext.getBranch().getID() == subBranchID)
        {
          return CDOPermission.READ;
        }

        if (securityContext.getBranch().getID() == mainBranchID && securityContext.getTimeStamp() == timeStamp)
        {
          return CDOPermission.NONE;
        }

        return CDOPermission.WRITE;
      }

      @Override
      public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
      {
        return false;
      }
    };

    CDORestAuthenticator authenticator = (request, addressedRepository) -> "branch-reader"; //$NON-NLS-1$
    CDORestRepositoryProvider provider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String alias)
      {
        return "test".equals(alias) ? repository : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "test".equals(alias) ? authenticator : null; //$NON-NLS-1$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    sessionManager.setPermissionManager(permissionManager);
    CDORestService branchService = new CDORestService(provider);
    try
    {
      LifecycleUtil.activate(branchService);
      Map<String, List<String>> headers = Map.of("Authorization", List.of("Bearer branch-reader")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse historical = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), //$NON-NLS-1$
          "metadata=permission,revised&timestamp=" + timeStamp, null, null, headers); //$NON-NLS-1$
      assertEquals(historical.body(), 200, historical.status);
      assertTrue(historical.body().contains("\"permission\":\"NONE\"")); //$NON-NLS-1$
      assertTrue(historical.body().contains("\"revised\":")); //$NON-NLS-1$
      assertTrue(historical.body().contains("\"$features\":{}")); //$NON-NLS-1$
      assertFalse(historical.body().contains("Branch permission value")); //$NON-NLS-1$

      TestResponse branch = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), //$NON-NLS-1$
          "metadata=permission&branch=" + subBranch.getPathName(), null, null, headers); //$NON-NLS-1$
      assertEquals(branch.body(), 200, branch.status);
      assertTrue(branch.body().contains("\"permission\":\"READ\"")); //$NON-NLS-1$
      assertTrue(branch.body().contains("Branch permission value")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(branchService);
      sessionManager.setPermissionManager(previousPermissionManager);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testTemporaryIDsAndBatchValidationAreAtomic() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest"));
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Stable");
      resource.getContents().add(product);
      transaction.commit();

      resourceID = CDOUtil.getCDOObject(resource).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String resourceIDString = idString(resourceID);
    CDORestService service = service();
    String batch = "{\"operations\":[{\"op\":\"create\",\"id\":\"tmp:new-product\",\"type\":{\"package\":\"" //$NON-NLS-1$
        + getModel1Package().getNsURI() + "\",\"name\":\"Product1\"},\"resource\":\"" + resourceIDString //$NON-NLS-1$
        + "\"},{\"op\":\"set\",\"object\":\"tmp:new-product\",\"feature\":\"name\",\"value\":\"Created by REST\"}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(commit.body(), 200, commit.status);

    Matcher mapping = Pattern.compile("\\\"tmp:new-product\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").matcher(commit.body()); //$NON-NLS-1$
    assertTrue("The commit result must map the temporary Object ID", mapping.find()); //$NON-NLS-1$
    CDOID permanentID = CDOIDUtil.read(mapping.group(1));

    String rejectedBatch = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(permanentID) //$NON-NLS-1$
        + "\",\"feature\":\"name\",\"value\":\"Must roll back\"},{\"op\":\"set\",\"object\":\"" + idString(permanentID) //$NON-NLS-1$
        + "\",\"feature\":\"missingFeature\",\"value\":true}]}"; //$NON-NLS-1$
    TestResponse rejected = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", rejectedBatch, "application/json"); //$NON-NLS-1$
    assertEquals(422, rejected.status);

    TestResponse unsupportedMediaType = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", "{}", "text/plain"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(415, unsupportedMediaType.status);

    TestResponse malformedJSON = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", "{\"operations\":[}", "application/json"); //$NON-NLS-1$
    assertEquals(400, malformedJSON.status);

    String staleBatch = "{\"expectedVersions\":{\"" + idString(permanentID) + "\":0},\"operations\":[{\"op\":\"set\",\"object\":\"" //$NON-NLS-1$
        + idString(permanentID) + "\",\"feature\":\"name\",\"value\":\"Stale edit\"}]}"; //$NON-NLS-1$
    TestResponse stale = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", staleBatch, "application/json"); //$NON-NLS-1$
    assertEquals(409, stale.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Product1 created = (Product1)CDOUtil.getEObject(verification.getObject(permanentID));
      assertEquals("Created by REST", created.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testRESTCreatesAnInitialNestedResourceGraph() throws Exception
  {
    String resourcePath = getResourcePath("/rest-created/models/initial"); //$NON-NLS-1$
    CDORestService service = service();
    List<String> operations = createResourcePathOperations(resourcePath, "tmp:resource", rootResourceID(service)); //$NON-NLS-1$
    operations.add(createResourceObjectOperation("tmp:product", getModel1Package().getNsURI(), "Product1", "tmp:resource")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setOperation("tmp:product", "name", "Created by REST")); //$NON-NLS-1$ //$NON-NLS-2$

    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);
    assertNotNull(mappedID(commit.body(), "tmp:resource")); //$NON-NLS-1$
    CDOID productID = mappedID(commit.body(), "tmp:product"); //$NON-NLS-1$
    assertNotNull(productID);

    TestResponse graph = invoke(service, "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null); //$NON-NLS-1$
    assertEquals(200, graph.status);
    assertTrue(graph.body().contains("Created by REST")); //$NON-NLS-1$

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource resource = verification.getResource(resourcePath);
      assertEquals(1, resource.getContents().size());
      EObject object = CDOUtil.getEObject(CDOUtil.getCDOObject(resource.getContents().get(0)));
      assertTrue(object instanceof Product1);
      assertEquals("Created by REST", ((Product1)object).getName()); //$NON-NLS-1$
      assertEquals(productID, CDOUtil.getCDOObject(object).cdoID());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testDuplicateAndInvalidResourceNamesAreRejectedAtomically() throws Exception
  {
    String resourcePath = getResourcePath("/namespace/duplicate"); //$NON-NLS-1$
    String[] pathSegments = resourcePath.substring(1).split("/"); //$NON-NLS-1$
    String parentTemporaryID = "tmp:folder-" + (pathSegments.length - 2); //$NON-NLS-1$
    CDORestService service = service();
    List<String> operations = createResourcePathOperations(resourcePath, "tmp:resource", rootResourceID(service)); //$NON-NLS-1$
    TestResponse initial = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, initial.status);
    CDOID parentID = mappedID(initial.body(), parentTemporaryID);
    assertNotNull(parentID);

    List<String> duplicateOperations = new ArrayList<>();
    duplicateOperations.add(createOperation("tmp:duplicate", EresourcePackage.eNS_URI, "CDOResource", idString(parentID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
    duplicateOperations.add(setOperation("tmp:duplicate", "name", pathSegments[pathSegments.length - 1])); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse duplicate = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(duplicateOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(409, duplicate.status);

    for (String invalidName : new String[] { ".", "..", "invalid/name" }) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    {
      List<String> invalidOperations = new ArrayList<>();
      invalidOperations.add(createOperation("tmp:invalid", EresourcePackage.eNS_URI, "CDOResourceFolder", idString(parentID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
      invalidOperations.add(setOperation("tmp:invalid", "name", invalidName)); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse invalid = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(invalidOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(422, invalid.status);
    }

    TestResponse existing = invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null); //$NON-NLS-1$
    assertEquals(200, existing.status);

    int lastSeparator = resourcePath.lastIndexOf('/');
    String parentPath = resourcePath.substring(1, lastSeparator);
    String finalSegment = resourcePath.substring(lastSeparator + 1);
    TestResponse emptySegment = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", //$NON-NLS-1$
        "path=" + parentPath + "//" + finalSegment, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(400, emptySegment.status);
    TestResponse parentSegment = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", //$NON-NLS-1$
        "path=" + parentPath + "/%2E%2E/" + finalSegment, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(400, parentSegment.status);
  }

  public void testConcurrentResourceCreationPreservesNamespaceUniqueness() throws Exception
  {
    CDORestService service = service();
    String resourceName = "concurrent-" + UUID.randomUUID(); //$NON-NLS-1$
    String resourcePath = getResourcePath("/" + resourceName); //$NON-NLS-1$
    String rootID = idString(getRepository().getRootResourceID());
    String firstBatch = batch(createResourcePathOperations(resourcePath, "tmp:first", rootID)); //$NON-NLS-1$
    String secondBatch = batch(createResourcePathOperations(resourcePath, "tmp:second", rootID)); //$NON-NLS-1$
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try
    {
      Future<TestResponse> first = executor.submit(() -> invokeAfterBarrier(service, firstBatch, ready, start));
      Future<TestResponse> second = executor.submit(() -> invokeAfterBarrier(service, secondBatch, ready, start));
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();

      TestResponse firstResponse = first.get(10, TimeUnit.SECONDS);
      TestResponse secondResponse = second.get(10, TimeUnit.SECONDS);
      int firstStatus = firstResponse.status;
      int secondStatus = secondResponse.status;
      assertTrue("Expected one successful namespace create and one conflict, got " + firstStatus + " and " + secondStatus + ": " //$NON-NLS-1$
          + firstResponse.body() + " / " + secondResponse.body(), //$NON-NLS-1$
          firstStatus == 200 && secondStatus == 409 || firstStatus == 409 && secondStatus == 200);

      TestResponse created = invoke(service, "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null); //$NON-NLS-1$
      assertEquals(200, created.status);
    }
    finally
    {
      start.countDown();
      executor.shutdownNow();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      Exception failure = LifecycleUtil.deactivate(service);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue(terminated);
    }
  }

  public void testConcurrentRESTUpdatesHonorExpectedVersions() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID productID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/concurrent-update")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("initial"); //$NON-NLS-1$
      resource.getContents().add(product);
      transaction.commit();
      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String id = idString(productID);
    String firstBatch = "{\"expectedVersions\":{" + jsonString(id) + ":1},\"operations\":[{" //$NON-NLS-1$
        + "\"op\":\"set\",\"object\":" + jsonString(id) + ",\"feature\":\"name\",\"value\":\"REST A\"}]}"; //$NON-NLS-1$ //$NON-NLS-2$
    String secondBatch = "{\"expectedVersions\":{" + jsonString(id) + ":1},\"operations\":[{" //$NON-NLS-1$
        + "\"op\":\"set\",\"object\":" + jsonString(id) + ",\"feature\":\"name\",\"value\":\"REST B\"}]}"; //$NON-NLS-1$ //$NON-NLS-2$
    CDORestService service = service();
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try
    {
      Future<TestResponse> first = executor.submit(() -> invokeAfterBarrier(service, firstBatch, ready, start));
      Future<TestResponse> second = executor.submit(() -> invokeAfterBarrier(service, secondBatch, ready, start));
      assertTrue(ready.await(10, TimeUnit.SECONDS));
      start.countDown();

      int firstStatus = first.get(10, TimeUnit.SECONDS).status;
      int secondStatus = second.get(10, TimeUnit.SECONDS).status;
      assertTrue("Expected one successful update and one conflict, got " + firstStatus + " and " + secondStatus, //$NON-NLS-1$
          firstStatus == 200 && secondStatus == 409 || firstStatus == 409 && secondStatus == 200);

      CDOSession verificationSession = openSession();
      try
      {
        CDOTransaction verification = verificationSession.openTransaction();
        Product1 product = (Product1)CDOUtil.getEObject(verification.getObject(productID));
        assertTrue("REST A".equals(product.getName()) || "REST B".equals(product.getName())); //$NON-NLS-1$ //$NON-NLS-2$
        verification.close();
      }
      finally
      {
        closeSession(verificationSession);
      }
    }
    finally
    {
      start.countDown();
      executor.shutdownNow();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      Exception failure = LifecycleUtil.deactivate(service);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue(terminated);
    }
  }

  public void testLongDateEnumAndNonFiniteValuesRoundTrip() throws Exception
  {
    Date initialDate = new Date(1764238530123L);
    long initialLong = 9007199254740993L;
    CDOSession setupSession = openSession();
    CDOID objectID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/datatype-round-trip")); //$NON-NLS-1$
      NotUnsettable value = getModel2Factory().createNotUnsettable();
      value.setNotUnsettableLong(initialLong);
      value.setNotUnsettableDate(initialDate);
      value.setNotUnsettableVAT(VAT.VAT7);
      value.setNotUnsettableDouble(Double.NaN);
      value.setNotUnsettableFloat(Float.POSITIVE_INFINITY);
      value.setNotUnsettableString("München, Δ"); //$NON-NLS-1$
      resource.getContents().add(value);
      transaction.commit();
      objectID = CDOUtil.getCDOObject(value).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String id = idString(objectID);
    CDORestService service = service();
    TestResponse initial = invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + id, null, null); //$NON-NLS-1$
    assertEquals(200, initial.status);
    assertTrue(initial.body(), initial.body().contains("\"notUnsettableLong\":\"9007199254740993\"")); //$NON-NLS-1$
    assertTrue(initial.body(), initial.body().contains("\"notUnsettableDouble\":\"NaN\"")); //$NON-NLS-1$
    assertTrue(initial.body(), initial.body().contains("\"notUnsettableFloat\":\"Infinity\"")); //$NON-NLS-1$
    assertTrue(initial.body(), initial.body().contains("\"notUnsettableVAT\":\"vat7\"")); //$NON-NLS-1$
    Matcher serializedDate = Pattern.compile("\\\"notUnsettableDate\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").matcher(initial.body()); //$NON-NLS-1$
    assertTrue(serializedDate.find());

    String dateValue = serializedDate.group(1);
    List<String> operations = new ArrayList<>();
    operations.add(setRawOperation(id, "notUnsettableLong", jsonString("9007199254740995"))); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setRawOperation(id, "notUnsettableDate", jsonString(dateValue))); //$NON-NLS-1$
    operations.add(setRawOperation(id, "notUnsettableVAT", jsonString("vat15"))); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setRawOperation(id, "notUnsettableDouble", jsonString("NaN"))); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setRawOperation(id, "notUnsettableFloat", jsonString("Infinity"))); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setRawOperation(id, "notUnsettableString", jsonString("München, 雪"))); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      NotUnsettable verified = (NotUnsettable)CDOUtil.getEObject(verification.getObject(objectID));
      assertEquals(9007199254740995L, verified.getNotUnsettableLong());
      assertEquals(initialDate, verified.getNotUnsettableDate());
      assertSame(VAT.VAT15, verified.getNotUnsettableVAT());
      assertTrue(Double.isNaN(verified.getNotUnsettableDouble()));
      assertEquals(Float.POSITIVE_INFINITY, verified.getNotUnsettableFloat());
      assertEquals("München, 雪", verified.getNotUnsettableString()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testUUIDObjectIDsRemainOpaqueRoundTrippableStrings() throws Exception
  {
    CDOID uuidID = CDOIDUtil.createUUID();
    String wireID = idString(uuidID);
    assertEquals(uuidID, CDOIDUtil.read(wireID));

    TestResponse response = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + wireID, null, null); //$NON-NLS-1$
    assertEquals(404, response.status);
    assertTrue(response.body().contains("unknown-object")); //$NON-NLS-1$
  }

  private static TestResponse invokeAfterBarrier(CDORestService service, String body, CountDownLatch ready, CountDownLatch start) throws Exception
  {
    ready.countDown();

    if (!start.await(10, TimeUnit.SECONDS))
    {
      throw new IllegalStateException("The concurrent REST test was not released"); //$NON-NLS-1$
    }

    TestResponse response = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", body, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    if (StoreThreadLocal.hasSession())
    {
      throw new AssertionError("The request thread retained its store session after completing the REST call"); //$NON-NLS-1$
    }

    return response;
  }

  private static TestResponse invokeAfterStart(CDORestService service, CDOID objectID, String userID, CountDownLatch ready, CountDownLatch start)
      throws Exception
  {
    ready.countDown();

    if (!start.await(10, TimeUnit.SECONDS))
    {
      throw new IllegalStateException("The concurrent permission test was not released"); //$NON-NLS-1$
    }

    String path = "/api/cdo/v1/repositories/test/objects/" + idString(objectID); //$NON-NLS-1$
    CDORestRequest request = new CDORestRequest("GET", path, "metadata=permission", null, null, //$NON-NLS-1$
        Map.of("Authorization", List.of("Bearer " + userID))); //$NON-NLS-1$
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  public void testDetachingAContainedSubgraphLeavesNonContainmentTargetsAttached() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID orderID;
    CDOID detailID;
    CDOID productID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/detach")); //$NON-NLS-1$
      SalesOrder order = getModel1Factory().createSalesOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      Product1 product = getModel1Factory().createProduct1();
      detail.setOrder(order);
      detail.setProduct(product);
      resource.getContents().add(order);
      resource.getContents().add(product);
      transaction.commit();

      orderID = CDOUtil.getCDOObject(order).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String batch = "{\"operations\":[{\"op\":\"detach\",\"object\":\"" + idString(orderID) + "\"}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(commit.body(), 200, commit.status);

    CDORestService service = service();
    assertEquals(404, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(orderID), null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(detailID), null, null).status); //$NON-NLS-1$
    assertEquals(200, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), null, null).status); //$NON-NLS-1$
  }

  public void testReparentingDescendantBeforeDetachingItsFormerAncestor() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID oldOrderID;
    CDOID newOrderID;
    CDOID detailID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/reparent-before-detach")); //$NON-NLS-1$
      SalesOrder oldOrder = getModel1Factory().createSalesOrder();
      SalesOrder newOrder = getModel1Factory().createSalesOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      detail.setOrder(oldOrder);
      resource.getContents().add(oldOrder);
      resource.getContents().add(newOrder);
      transaction.commit();

      oldOrderID = CDOUtil.getCDOObject(oldOrder).cdoID();
      newOrderID = CDOUtil.getCDOObject(newOrder).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String batch = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(detailID) //$NON-NLS-1$
        + "\",\"feature\":\"order\",\"value\":{\"$ref\":\"" + idString(newOrderID) + "\"}},{\"op\":\"detach\",\"object\":\"" //$NON-NLS-1$ //$NON-NLS-2$
        + idString(oldOrderID) + "\"}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, commit.status);

    CDORestService service = service();
    assertEquals(404, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(oldOrderID), null, null).status); //$NON-NLS-1$
    assertEquals(200, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(newOrderID), null, null).status); //$NON-NLS-1$
    assertEquals(200, invoke(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(detailID), null, null).status); //$NON-NLS-1$

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      SalesOrder newOrder = (SalesOrder)CDOUtil.getEObject(verification.getObject(newOrderID));
      OrderDetail detail = (OrderDetail)CDOUtil.getEObject(verification.getObject(detailID));
      assertTrue(newOrder.getOrderDetails().contains(detail));
      assertSame(newOrder, detail.getOrder());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testCreatedObjectCanBeDetachedWithinTheSameBatch() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    CDOID productID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/create-detach")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Before"); //$NON-NLS-1$
      resource.getContents().add(product);
      transaction.commit();

      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      productID = CDOUtil.getCDOObject(product).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    List<String> operations = new ArrayList<>();
    operations.add(createResourceObjectOperation("tmp:discarded", getModel1Package().getNsURI(), "Product1", idString(resourceID))); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setOperation("tmp:discarded", "name", "Discarded")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"detach\",\"object\":\"tmp:discarded\"}"); //$NON-NLS-1$
    operations.add(setOperation(idString(productID), "name", "After")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);
    assertFalse(commit.body().contains("tmp:discarded")); //$NON-NLS-1$

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      Product1 product = (Product1)CDOUtil.getEObject(verification.getObject(productID));
      assertEquals("After", product.getName()); //$NON-NLS-1$
      assertEquals(1, verification.getResource(getResourcePath("/create-detach")).getContents().size()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  public void testInvalidContainmentCycleIsRejectedBeforeCommit() throws Exception
  {
    List<String> operations = new ArrayList<>();
    String rootResourceID = idString(getRepository().getRootResourceID());
    operations.add(createOperation("tmp:cycle", EresourcePackage.eNS_URI, "CDOResourceFolder", rootResourceID, "contents")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setOperation("tmp:cycle", "name", "cycle")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"tmp:cycle\",\"feature\":\"nodes\",\"value\":{\"$ref\":\"tmp:cycle\"}}"); //$NON-NLS-1$

    TestResponse rejected = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(422, rejected.status);
    assertTrue(rejected.body(), rejected.body().contains("containment-cycle")); //$NON-NLS-1$
  }

  public void testRejectedListAndNamespaceBatchLeavesCachedRevisionUnchanged() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    CDOID firstID;
    CDOID secondID;
    CDOID folderID;
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/data")); //$NON-NLS-1$
      transaction.createResource(getResourcePath("/duplicate")); //$NON-NLS-1$
      Product1 first = getModel1Factory().createProduct1();
      Product1 second = getModel1Factory().createProduct1();
      first.setName("first"); //$NON-NLS-1$
      second.setName("second"); //$NON-NLS-1$
      resource.getContents().add(first);
      resource.getContents().add(second);
      transaction.commit();

      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      firstID = CDOUtil.getCDOObject(first).cdoID();
      secondID = CDOUtil.getCDOObject(second).cdoID();
      folderID = CDOUtil.getCDOObject(transaction.getResourceFolder(getResourcePath(null))).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    List<String> operations = new ArrayList<>();
    operations.add("{\"op\":\"move\",\"object\":\"" + idString(resourceID) + "\",\"feature\":\"contents\",\"from\":0,\"to\":1}"); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(createOperation("tmp:duplicate", EresourcePackage.eNS_URI, "CDOResource", idString(folderID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setOperation("tmp:duplicate", "name", "duplicate")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse rejected = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(409, rejected.status);

    TestResponse graph = invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + getResourcePath("/data"), null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(graph.body(), 200, graph.status);
    assertTrue(graph.body().indexOf(idString(firstID)) < graph.body().indexOf(idString(secondID)));
  }

  private CDORestService service()
  {
    if (restService == null)
    {
      Map<String, IRepository> repositories = new HashMap<>();
      repositories.put("test", getRepository()); //$NON-NLS-1$
      restService = new CDORestService(repositories);
      LifecycleUtil.activate(restService);
    }

    return restService;
  }

  @Override
  protected void doTearDown() throws Exception
  {
    try
    {
      if (restService != null)
      {
        Exception failure = LifecycleUtil.deactivate(restService);
        if (failure != null)
        {
          throw failure;
        }
      }
    }
    finally
    {
      super.doTearDown();
    }
  }

  private String rootResourceID(CDORestService service) throws IOException
  {
    TestResponse root = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", "path=/", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, root.status);
    Matcher matcher = Pattern.compile("\"\\$ref\"\\s*:\\s*\"([^\"]+)\"").matcher(root.body()); //$NON-NLS-1$
    assertTrue("The root resource response must expose its Object ID", matcher.find()); //$NON-NLS-1$
    return matcher.group(1);
  }

  private List<String> createResourcePathOperations(String resourcePath, String resourceTemporaryID, String rootID)
  {
    List<String> operations = new ArrayList<>();
    String[] segments = resourcePath.substring(1).split("/"); //$NON-NLS-1$
    String parentID = rootID;
    String parentFeature = "contents"; //$NON-NLS-1$

    for (int i = 0; i < segments.length - 1; i++)
    {
      String folderID = "tmp:folder-" + i; //$NON-NLS-1$
      operations.add(createOperation(folderID, EresourcePackage.eNS_URI, "CDOResourceFolder", parentID, parentFeature)); //$NON-NLS-1$
      operations.add(setOperation(folderID, "name", segments[i])); //$NON-NLS-1$
      parentID = folderID;
      parentFeature = "nodes"; //$NON-NLS-1$
    }

    operations.add(createOperation(resourceTemporaryID, EresourcePackage.eNS_URI, "CDOResource", parentID, parentFeature)); //$NON-NLS-1$
    operations.add(setOperation(resourceTemporaryID, "name", segments[segments.length - 1])); //$NON-NLS-1$
    return operations;
  }

  private static String createOperation(String id, String packageURI, String typeName, String container, String feature)
  {
    return "{\"op\":\"create\",\"id\":" + jsonString(id) + ",\"type\":{\"package\":" + jsonString(packageURI) //$NON-NLS-1$
        + ",\"name\":" + jsonString(typeName) + "},\"container\":" + jsonString(container) + ",\"feature\":" //$NON-NLS-1$
        + jsonString(feature) + "}"; //$NON-NLS-1$
  }

  private static String createResourceObjectOperation(String id, String packageURI, String typeName, String resource)
  {
    return "{\"op\":\"create\",\"id\":" + jsonString(id) + ",\"type\":{\"package\":" + jsonString(packageURI) //$NON-NLS-1$
        + ",\"name\":" + jsonString(typeName) + "},\"resource\":" + jsonString(resource) + "}"; //$NON-NLS-1$
  }

  private static String setOperation(String object, String feature, String value)
  {
    return "{\"op\":\"set\",\"object\":" + jsonString(object) + ",\"feature\":" + jsonString(feature) + ",\"value\":" //$NON-NLS-1$
        + jsonString(value) + "}"; //$NON-NLS-1$
  }

  private static String setRawOperation(String object, String feature, String jsonValue)
  {
    return "{\"op\":\"set\",\"object\":" + jsonString(object) + ",\"feature\":" + jsonString(feature) + ",\"value\":" //$NON-NLS-1$ //$NON-NLS-2$
        + jsonValue + "}"; //$NON-NLS-1$
  }

  private static String batch(List<String> operations)
  {
    return "{\"operations\":[" + String.join(",", operations) + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static String jsonString(String value)
  {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
  }

  private static CDOID mappedID(String response, String temporaryID)
  {
    String pattern = "\"" + Pattern.quote(temporaryID) + "\"\\s*:\\s*\"([^\"]+)\""; //$NON-NLS-1$
    Matcher matcher = Pattern.compile(pattern).matcher(response);
    return matcher.find() ? CDOIDUtil.read(matcher.group(1)) : null;
  }

  private static TestResponse invoke(CDORestService service, String method, String path, String body, String contentType) throws IOException
  {
    byte[] bytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    CDORestRequest request = new CDORestRequest(method, path, null, contentType, bytes == null ? null : new ByteArrayInputStream(bytes));
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static TestResponse invokeWithHeaders(CDORestService service, String method, String path, String body, String contentType,
      Map<String, List<String>> headers) throws IOException
  {
    byte[] bytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    CDORestRequest request = new CDORestRequest(method, path, null, contentType, bytes == null ? null : new ByteArrayInputStream(bytes), headers);
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static TestResponse invokeWithQueryAndHeaders(CDORestService service, String method, String path, String query, String body, String contentType,
      Map<String, List<String>> headers) throws IOException
  {
    byte[] bytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    CDORestRequest request = new CDORestRequest(method, path, query, contentType, bytes == null ? null : new ByteArrayInputStream(bytes), headers);
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static TestResponse invokeWithQuery(CDORestService service, String method, String path, String query, String body, String contentType)
      throws IOException
  {
    byte[] bytes = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    CDORestRequest request = new CDORestRequest(method, path, query, contentType, bytes == null ? null : new ByteArrayInputStream(bytes));
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static void assertSystemMetadata(String body, CDORevision revision)
  {
    assertTrue(body.contains("\"version\":" + revision.getVersion())); //$NON-NLS-1$
    assertTrue(body.contains("\"branch\":" + jsonString(revision.getBranch().getPathName()))); //$NON-NLS-1$
    assertTrue(body.contains("\"created\":" + revision.getTimeStamp())); //$NON-NLS-1$
    if (revision.getRevised() == CDORevision.UNSPECIFIED_DATE)
    {
      assertFalse(body.contains("\"revised\":")); //$NON-NLS-1$
    }
    else
    {
      assertTrue(body.contains("\"revised\":" + revision.getRevised())); //$NON-NLS-1$
    }
    CDOID resourceID = revision.data().getResourceID();
    String resourceValue = CDOIDUtil.isNull(resourceID) ? "null" : jsonString(idString(resourceID)); //$NON-NLS-1$
    assertTrue(body.contains("\"resource\":" + resourceValue)); //$NON-NLS-1$

    Object containerID = revision.data().getContainerID();
    if (containerID instanceof CDOID)
    {
      assertTrue(body.contains("\"container\":" + jsonString(idString((CDOID)containerID)))); //$NON-NLS-1$
    }
  }

  private static String idString(CDOID id)
  {
    StringBuilder builder = new StringBuilder();
    CDOIDUtil.write(builder, id);
    return builder.toString();
  }

  /**
   * Captures a direct service response for transaction integration checks.
   *
   * @author Eike Stepper
   */
  private static class TestResponse implements CDORestResponse
  {
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private final Map<String, String> headers = new HashMap<>();

    private int status;

    public TestResponse()
    {
    }

    @Override
    public void setStatus(int status)
    {
      this.status = status;
    }

    @Override
    public void setHeader(String name, String value)
    {
      headers.put(name, value);
    }

    @Override
    public OutputStream getOutputStream()
    {
      return output;
    }

    @Override
    public boolean isCommitted()
    {
      return output.size() > 0;
    }

    private String body()
    {
      return output.toString(StandardCharsets.UTF_8);
    }
  }
}
