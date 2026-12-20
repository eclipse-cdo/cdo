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
package org.eclipse.emf.cdo.tests.plain;

import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.internal.server.mem.MEMStoreFactory;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IRepositoryFactory;
import org.eclipse.emf.cdo.server.IRepositoryProvider;
import org.eclipse.emf.cdo.server.ITransaction;
import org.eclipse.emf.cdo.server.IView;
import org.eclipse.emf.cdo.server.StoreThreadLocal;
import org.eclipse.emf.cdo.server.internal.rest.bundle.RestRepositoryConfiguratorExtension;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.rest.CDORestTransport;
import org.eclipse.emf.cdo.server.rest.jetty.CDORestJettyServer;
import org.eclipse.emf.cdo.server.spi.rest.StaticBearerTokenAuthenticator;
import org.eclipse.emf.cdo.spi.server.ContainerRepositoryProvider;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.MapRepositoryProvider;
import org.eclipse.emf.cdo.spi.server.PooledViews;
import org.eclipse.emf.cdo.spi.server.RepositoryConfigurator;
import org.eclipse.emf.cdo.spi.server.RepositoryFactory;
import org.eclipse.emf.cdo.tests.config.impl.PlainTest;
import org.eclipse.emf.cdo.tests.util.RestJSONTestUtil;

import org.eclipse.net4j.util.container.ContainerEventAdapter;
import org.eclipse.net4j.util.container.ContainerUtil;
import org.eclipse.net4j.util.container.IContainer;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.factory.AnnotationFactory;
import org.eclipse.net4j.util.factory.Factory;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.OMPlatform;
import org.eclipse.net4j.util.om.log.OMLogHandler;
import org.eclipse.net4j.util.om.log.OMLogger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Exercises repository-provider enumeration and shared REST service provisioning through plain Java configuration.
 *
 * @author Eike Stepper
 */
@SuppressWarnings("restriction")
public class CDORestProvisioningTest extends PlainTest
{
  public void testContainerAndMapProvidersEnumerateLookupAliases() throws Exception
  {
    IManagedContainer container = ContainerUtil.createInitializedContainer();
    try
    {
      IRepository first = repository("actual-one");
      container.putElement(IRepositoryFactory.PRODUCT_GROUP, RepositoryFactory.TYPE, "alias-one", first); //$NON-NLS-1$
      ContainerRepositoryProvider provider = new ContainerRepositoryProvider(container);

      Set<String> snapshot = provider.getRepositoryNames();
      assertEquals(Set.of("alias-one"), snapshot); //$NON-NLS-1$
      assertSame(first, provider.getRepository("alias-one")); //$NON-NLS-1$

      IRepository second = repository("actual-two");
      container.putElement(IRepositoryFactory.PRODUCT_GROUP, RepositoryFactory.TYPE, "alias-two", second); //$NON-NLS-1$
      assertEquals(Set.of("alias-one"), snapshot); //$NON-NLS-1$
      assertEquals(Set.of("alias-one", "alias-two"), provider.getRepositoryNames()); //$NON-NLS-1$ //$NON-NLS-2$
      assertSame(second, provider.getRepository("alias-two")); //$NON-NLS-1$

      Map<String, IRepository> aliases = new LinkedHashMap<>();
      aliases.put("public-name", first); //$NON-NLS-1$
      MapRepositoryProvider mapProvider = new MapRepositoryProvider(aliases);
      aliases.put("later-change", second); //$NON-NLS-1$
      Set<String> mapNames = mapProvider.getRepositoryNames();
      assertEquals(Set.of("public-name"), mapNames); //$NON-NLS-1$
      try
      {
        mapNames.clear();
        fail("Map repository names must be immutable"); //$NON-NLS-1$
      }
      catch (UnsupportedOperationException expected)
      {
      }

      assertSame(first, mapProvider.getRepository("public-name")); //$NON-NLS-1$
      assertNull(mapProvider.getRepository("later-change")); //$NON-NLS-1$

      MapRepositoryProvider emptyProvider = new MapRepositoryProvider(Map.of());
      assertTrue(emptyProvider.getRepositoryNames().isEmpty());

      IRepositoryProvider lambdaProvider = name -> null;
      try
      {
        lambdaProvider.getRepositoryNames();
        fail("A lookup-only provider must report unsupported enumeration"); //$NON-NLS-1$
      }
      catch (UnsupportedOperationException expected)
      {
      }
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testPooledViewsReuseIDsAfterViewsAndTransactionsClose() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    InternalSession session = null;
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("pooled", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      session = repository.getSessionManager().openSession(null);
      CDOBranchPoint head = repository.getBranchManager().getMainBranch().getHead();

      try (PooledViews pooledViews = new PooledViews(session))
      {
        CDOBranchPoint invalid = head.getBranch().getPoint(CDOBranchPoint.INVALID_DATE);
        try
        {
          pooledViews.openView(invalid);
          fail("A view at an invalid timestamp must fail to open"); //$NON-NLS-1$
        }
        catch (IllegalArgumentException expected)
        {
        }

        IView view = pooledViews.openView(head);
        int viewID = view.getViewID();
        assertTrue(viewID > 0);
        assertSame(view, session.getView(viewID));
        Exception failure = LifecycleUtil.deactivate(view);
        if (failure != null)
        {
          throw failure;
        }
        assertNull(session.getView(viewID));

        for (int i = 0; i < 25; i++)
        {
          IView reused = pooledViews.openView(head);
          assertEquals(viewID, reused.getViewID());
          failure = LifecycleUtil.deactivate(reused);
          if (failure != null)
          {
            throw failure;
          }
          assertNull(session.getView(viewID));
        }

        IView concurrentView = pooledViews.openView(head);
        ITransaction transaction = pooledViews.openTransaction(head);
        assertTrue(concurrentView.getViewID() > 0);
        assertTrue(transaction.getViewID() > 0);
        assertTrue(concurrentView.getViewID() != transaction.getViewID());

        int transactionID = transaction.getViewID();
        failure = LifecycleUtil.deactivate(transaction);
        if (failure != null)
        {
          throw failure;
        }
        assertNull(session.getView(transactionID));

        ITransaction reusedTransaction = pooledViews.openTransaction(head);
        assertEquals(transactionID, reusedTransaction.getViewID());
        failure = LifecycleUtil.deactivate(reusedTransaction);
        if (failure != null)
        {
          throw failure;
        }

        failure = LifecycleUtil.deactivate(concurrentView);
        if (failure != null)
        {
          throw failure;
        }
      }
    }
    finally
    {
      if (session != null)
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testPooledViewsReclaimsIDAfterReentrantCloseDuringOpen() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    InternalSession session = null;
    PooledViews pooledViews = null;
    IListener closeOnAdd = new ContainerEventAdapter<IView>()
    {
      @Override
      protected void onAdded(IContainer<IView> container, IView view)
      {
        Exception failure = LifecycleUtil.deactivate(view);
        if (failure != null)
        {
          throw new IllegalStateException(failure);
        }
      }
    };

    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("pooled-reentrant", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      session = repository.getSessionManager().openSession(null);
      CDOBranchPoint head = repository.getBranchManager().getMainBranch().getHead();
      session.addListener(closeOnAdd);
      pooledViews = new PooledViews(session);

      try
      {
        pooledViews.openView(head);
        fail("A view closed reentrantly during registration must not be returned as open"); //$NON-NLS-1$
      }
      catch (IllegalStateException expected)
      {
      }

      session.removeListener(closeOnAdd);
      IView reused = pooledViews.openView(head);
      assertEquals(1, reused.getViewID());
      Exception failure = LifecycleUtil.deactivate(reused);
      if (failure != null)
      {
        throw failure;
      }
    }
    finally
    {
      if (pooledViews != null)
      {
        pooledViews.close();
      }

      if (session != null)
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testPooledViewsCloseDuringOpenClosesRegisteredView() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    InternalSession session = null;
    PooledViews pooledViews = null;
    ExecutorService executor = Executors.newSingleThreadExecutor();
    CountDownLatch added = new CountDownLatch(1);
    CountDownLatch finishAdd = new CountDownLatch(1);
    IListener blockingListener = new ContainerEventAdapter<IView>()
    {
      @Override
      protected void onAdded(IContainer<IView> container, IView view)
      {
        added.countDown();
        try
        {
          if (!finishAdd.await(10, TimeUnit.SECONDS))
          {
            throw new AssertionError("The view registration callback was not released"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(ex);
        }
      }
    };

    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("pooled-close-race", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      session = repository.getSessionManager().openSession(null);
      CDOBranchPoint head = repository.getBranchManager().getMainBranch().getHead();
      pooledViews = new PooledViews(session);
      session.addListener(blockingListener);

      PooledViews closingPool = pooledViews;
      Future<IView> opening = executor.submit(() -> closingPool.openView(head));
      assertTrue("The view was not registered", added.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      pooledViews.close();
      pooledViews = null;
      finishAdd.countDown();

      try
      {
        opening.get(10, TimeUnit.SECONDS);
        fail("Closing the allocator during registration must reject the newly opened view"); //$NON-NLS-1$
      }
      catch (ExecutionException ex)
      {
        assertTrue(ex.getCause() instanceof IllegalStateException);
      }

      assertNull(session.getView(1));
      session.removeListener(blockingListener);
    }
    finally
    {
      finishAdd.countDown();
      executor.shutdown();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      if (!terminated)
      {
        executor.shutdownNow();
      }

      if (pooledViews != null)
      {
        pooledViews.close();
      }

      if (session != null)
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue("The pooled view opening worker did not terminate", terminated); //$NON-NLS-1$
    }
  }

  public void testPooledViewsSkipExistingSessionIDsAndAllocateConcurrently() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    InternalSession session = null;
    ExecutorService executor = Executors.newFixedThreadPool(4);
    CountDownLatch ready = new CountDownLatch(4);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch opened = new CountDownLatch(4);
    CountDownLatch release = new CountDownLatch(1);
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("pooled-concurrent", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      session = repository.getSessionManager().openSession(null);
      CDOBranchPoint head = repository.getBranchManager().getMainBranch().getHead();
      IView external = session.openView(1, head);

      try (PooledViews pooledViews = new PooledViews(session))
      {
        IView managed = pooledViews.openView(head);
        assertTrue(external.getViewID() != managed.getViewID());
        Exception failure = LifecycleUtil.deactivate(managed);
        if (failure != null)
        {
          throw failure;
        }

        failure = LifecycleUtil.deactivate(external);
        if (failure != null)
        {
          throw failure;
        }

        Set<Integer> activeIDs = ConcurrentHashMap.newKeySet();
        Set<Integer> allocatedIDs = ConcurrentHashMap.newKeySet();
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 4; i++)
        {
          futures.add(executor.submit(() -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS))
            {
              throw new AssertionError("Concurrent view allocation was not released"); //$NON-NLS-1$
            }

            IView view = pooledViews.openView(head);
            int viewID = view.getViewID();
            allocatedIDs.add(viewID);
            if (!activeIDs.add(viewID))
            {
              throw new AssertionError("Two pooled views shared an active ID"); //$NON-NLS-1$
            }

            opened.countDown();
            try
            {
              if (!release.await(10, TimeUnit.SECONDS))
              {
                throw new AssertionError("Concurrent view closure was not released"); //$NON-NLS-1$
              }
            }
            finally
            {
              activeIDs.remove(viewID);
              Exception closeFailure = LifecycleUtil.deactivate(view);
              if (closeFailure != null)
              {
                throw closeFailure;
              }
            }

            return viewID;
          }));
        }

        assertTrue("Concurrent view workers did not become ready", ready.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        start.countDown();
        assertTrue("Concurrent views did not all open", opened.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
        release.countDown();
        for (Future<Integer> future : futures)
        {
          assertTrue(allocatedIDs.contains(future.get(10, TimeUnit.SECONDS)));
        }

        assertEquals(4, allocatedIDs.size());
        int firstID = allocatedIDs.iterator().next();
        for (int i = 0; i < 25; i++)
        {
          IView view = pooledViews.openView(head);
          assertTrue(allocatedIDs.contains(view.getViewID()));
          Exception closeFailure = LifecycleUtil.deactivate(view);
          if (closeFailure != null)
          {
            throw closeFailure;
          }
        }

        assertTrue(allocatedIDs.contains(firstID));
      }
    }
    finally
    {
      start.countDown();
      release.countDown();
      executor.shutdown();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      if (!terminated)
      {
        executor.shutdownNow();
      }

      if (session != null)
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue("Pooled view allocation workers did not terminate", terminated); //$NON-NLS-1$
    }
  }

  public void testPooledViewsRejectNewViewsAfterSessionShutdown() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    InternalSession session = null;
    PooledViews pooledViews = null;
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("pooled-shutdown", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      session = repository.getSessionManager().openSession(null);
      pooledViews = new PooledViews(session);
      CDOBranchPoint head = repository.getBranchManager().getMainBranch().getHead();
      pooledViews.openView(head);

      Exception failure = LifecycleUtil.deactivate(session);
      session = null;
      if (failure != null)
      {
        throw failure;
      }

      try
      {
        pooledViews.openView(head);
        fail("A closed session must reject new pooled views"); //$NON-NLS-1$
      }
      catch (IllegalStateException expected)
      {
      }
    }
    finally
    {
      if (pooledViews != null)
      {
        pooledViews.close();
      }

      if (session != null)
      {
        Exception failure = LifecycleUtil.deactivate(session);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testXMLConfiguredRepositoriesShareOneHTTPListener() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String transport = transport(port, "/shared"); //$NON-NLS-1$
      String xml = "<cdoServer>" //$NON-NLS-1$
          + repositoryConfig("xml-one", restConfig("shared", "alpha", transport)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + repositoryConfig("xml-two", restConfig("shared", "beta", transport)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + repositoryConfig("ordinary", "") //$NON-NLS-1$ //$NON-NLS-2$
          + "</cdoServer>"; //$NON-NLS-1$
      IRepository[] configured = configure(container, xml);
      assertEquals(3, configured.length);

      HttpResponse<String> listing = get(port, "/shared/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, listing.statusCode());
      List<?> repositories = (List<?>)RestJSONTestUtil.readDocument(listing.body()).get("repositories"); //$NON-NLS-1$
      Set<String> repositoryNames = repositories.stream().map(entry -> (String)((Map<?, ?>)entry).get("name")).collect(Collectors.toSet()); //$NON-NLS-1$
      assertEquals(Set.of("alpha", "beta"), repositoryNames); //$NON-NLS-1$

      HttpResponse<String> alphaRoot = get(port, "/shared/api/cdo/v1/repositories/alpha/resources?path=/"); //$NON-NLS-1$
      HttpResponse<String> betaRoot = get(port, "/shared/api/cdo/v1/repositories/beta/resources?path=/"); //$NON-NLS-1$
      assertEquals(200, alphaRoot.statusCode());
      assertEquals(200, betaRoot.statusCode());

      ContainerRepositoryProvider allRepositories = new ContainerRepositoryProvider(container);
      assertNotNull(allRepositories.getRepository("ordinary")); //$NON-NLS-1$
      assertEquals(Set.of("ordinary", "xml-one", "xml-two"), allRepositories.getRepositoryNames()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

      Exception failure = LifecycleUtil.deactivate(configured[0]);
      if (failure != null)
      {
        throw failure;
      }

      HttpResponse<String> removedAlpha = get(port, "/shared/api/cdo/v1/repositories/alpha/resources?path=/"); //$NON-NLS-1$
      HttpResponse<String> retainedBeta = get(port, "/shared/api/cdo/v1/repositories/beta/resources?path=/"); //$NON-NLS-1$
      assertEquals(404, removedAlpha.statusCode());
      assertEquals(200, retainedBeta.statusCode());
      assertNull(allRepositories.getRepository("xml-one")); //$NON-NLS-1$

      failure = LifecycleUtil.deactivate(configured[1]);
      if (failure != null)
      {
        throw failure;
      }

      HttpResponse<String> emptyListing = get(port, "/shared/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, emptyListing.statusCode());
      assertEquals(List.of(), RestJSONTestUtil.readDocument(emptyListing.body()).get("repositories")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertConnectionClosed(port, "/shared/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testDuplicateAliasContributionPreservesExistingExposure() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String transport = transport(port, "/duplicate"); //$NON-NLS-1$
      String first = "<cdoServer>" + repositoryConfig("duplicate-one", restConfig("duplicate-service", "shared-alias", transport)) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      configure(container, first);

      String second = "<cdoServer>" + repositoryConfig("duplicate-two", restConfig("duplicate-service", "shared-alias", transport)) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      try
      {
        configure(container, second);
        fail("A shared service must reject duplicate aliases"); //$NON-NLS-1$
      }
      catch (IllegalArgumentException expected)
      {
        assertTrue(expected.getMessage().contains("already configured")); //$NON-NLS-1$
      }

      HttpResponse<String> listing = get(port, "/duplicate/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, listing.statusCode());
      List<?> repositories = (List<?>)RestJSONTestUtil.readDocument(listing.body()).get("repositories"); //$NON-NLS-1$
      assertEquals(1, repositories.size());
      assertEquals("shared-alias", ((Map<?, ?>)repositories.get(0)).get("name")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertConnectionClosed(port, "/duplicate/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testConcurrentRepositoryDeactivationKeepsSharedListenerActive() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try
    {
      String transport = transport(port, "/concurrent"); //$NON-NLS-1$
      String xml = "<cdoServer>" //$NON-NLS-1$
          + repositoryConfig("concurrent-one", restConfig("concurrent-service", "first", transport)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + repositoryConfig("concurrent-two", restConfig("concurrent-service", "second", transport)) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + "</cdoServer>"; //$NON-NLS-1$
      IRepository[] configured = configure(container, xml);
      assertEquals(2, configured.length);

      Future<Exception> first = executor.submit(() -> {
        ready.countDown();

        if (!start.await(10, TimeUnit.SECONDS))
        {
          throw new AssertionError("Concurrent deactivation was not released"); //$NON-NLS-1$
        }

        return LifecycleUtil.deactivate(configured[0]);
      });
      Future<Exception> second = executor.submit(() -> {
        ready.countDown();

        if (!start.await(10, TimeUnit.SECONDS))
        {
          throw new AssertionError("Concurrent deactivation was not released"); //$NON-NLS-1$
        }

        return LifecycleUtil.deactivate(configured[1]);
      });

      assertTrue("Repository deactivation workers did not become ready", ready.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      start.countDown();
      Exception failure = first.get(10, TimeUnit.SECONDS);
      if (failure != null)
      {
        throw failure;
      }

      failure = second.get(10, TimeUnit.SECONDS);
      if (failure != null)
      {
        throw failure;
      }

      HttpResponse<String> listing = get(port, "/concurrent/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, listing.statusCode());
      assertEquals(List.of(), RestJSONTestUtil.readDocument(listing.body()).get("repositories")); //$NON-NLS-1$
      HttpResponse<String> removed = get(port, "/concurrent/api/cdo/v1/repositories/first/resources?path=/"); //$NON-NLS-1$
      assertEquals(404, removed.statusCode());
    }
    finally
    {
      start.countDown();
      executor.shutdown();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      if (!terminated)
      {
        executor.shutdownNow();
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue("Repository deactivation workers did not terminate", terminated); //$NON-NLS-1$
    }

    assertConnectionClosed(port, "/concurrent/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testConflictingSharedServiceConfigurationPreservesExistingListener() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String transport = transport(port, "/conflict"); //$NON-NLS-1$
      String first = "<cdoServer>" + repositoryConfig("first", restConfig("conflicted", "first", transport)) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      configure(container, first);

      String second = "<cdoServer>" + repositoryConfig("second", restConfig("conflicted", "second", "maxOperations=\"5\"", transport)) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      try
      {
        configure(container, second);
        fail("Conflicting effective settings for one shared service must fail configuration"); //$NON-NLS-1$
      }
      catch (IllegalArgumentException expected)
      {
        assertTrue(expected.getMessage().contains("Conflicting REST service configuration")); //$NON-NLS-1$
      }

      HttpResponse<String> listing = get(port, "/conflict/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, listing.statusCode());
      List<?> repositories = (List<?>)RestJSONTestUtil.readDocument(listing.body()).get("repositories"); //$NON-NLS-1$
      assertEquals(List.of("first"), repositories.stream().map(repository -> ((Map<?, ?>)repository).get("name")).collect(Collectors.toList())); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertConnectionClosed(port, "/conflict/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testSingleRepositoryConfigurationUsesDefaultServiceAndAlias() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String transport = transport(port, "/single"); //$NON-NLS-1$
      String rest = "<rest maxOperations=\"7\" defaultCollectionLimit=\"-1\" maxCollectionLimit=\"-1\">" + transport + "</rest>"; //$NON-NLS-1$ //$NON-NLS-2$
      String xml = "<cdoServer>" + repositoryConfig("single", rest) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$
      configure(container, xml);

      HttpResponse<String> listing = get(port, "/single/api/cdo/v1/repositories"); //$NON-NLS-1$
      assertEquals(200, listing.statusCode());
      List<?> repositories = (List<?>)RestJSONTestUtil.readDocument(listing.body()).get("repositories"); //$NON-NLS-1$
      assertEquals("single", ((Map<?, ?>)repositories.get(0)).get("name")); //$NON-NLS-1$

      HttpResponse<String> root = get(port, "/single/api/cdo/v1/repositories/single/resources?path=/"); //$NON-NLS-1$
      assertEquals(200, root.statusCode());
      assertFalse(RestJSONTestUtil.readDocument(root.body()).containsKey("nextOffset")); //$NON-NLS-1$

      HttpResponse<String> capabilities = get(port, "/single/api/cdo/v1/capabilities"); //$NON-NLS-1$
      assertEquals(200, capabilities.statusCode());
      Map<String, Object> capabilitiesDocument = RestJSONTestUtil.readDocument(capabilities.body());
      Map<?, ?> limits = (Map<?, ?>)capabilitiesDocument.get("limits"); //$NON-NLS-1$
      assertEquals(7, limits.get("maxOperations")); //$NON-NLS-1$
      assertEquals(-1, limits.get("defaultCollectionLimit")); //$NON-NLS-1$
      assertEquals(-1, limits.get("maxCollectionLimit")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertConnectionClosed(port, "/single/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testXMLConfigurationCreatesBearerAuthenticator() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String rest = "<rest service=\"bearer-service\" alias=\"protected-alias\">" //$NON-NLS-1$
          + "<authenticator type=\"bearer\"><token value=\"configured-token\" userID=\"xml-user\"/></authenticator>" //$NON-NLS-1$
          + transport(port, "/bearer") + "</rest>"; //$NON-NLS-1$
      configure(container, "<cdoServer>" + repositoryConfig("bearer-repository", rest) + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$

      HttpResponse<String> rejected = get(port, "/bearer/api/cdo/v1/repositories/protected-alias/resources?path=/"); //$NON-NLS-1$
      assertEquals(401, rejected.statusCode());
      assertEquals("Bearer", rejected.headers().firstValue("WWW-Authenticate").orElse(null)); //$NON-NLS-1$

      URI uri = URI.create("http://127.0.0.1:" + port + "/bearer/api/cdo/v1/repositories/protected-alias/resources?path=/"); //$NON-NLS-1$
      HttpRequest request = HttpRequest.newBuilder(uri).header("Authorization", "Bearer configured-token").GET().build(); //$NON-NLS-1$ //$NON-NLS-2$
      HttpResponse<String> accepted = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, accepted.statusCode());

      HttpResponse<String> openAPI = get(port, "/bearer/api/cdo/v1/openapi.json"); //$NON-NLS-1$
      assertEquals(200, openAPI.statusCode());
      Map<?, ?> authentication = (Map<?, ?>)RestJSONTestUtil.readDocument(openAPI.body()).get("x-cdo-repository-authentication"); //$NON-NLS-1$
      Map<?, ?> protectedAlias = (Map<?, ?>)authentication.get("protected-alias"); //$NON-NLS-1$
      assertEquals(Boolean.TRUE, protectedAlias.get("authenticationConfigured")); //$NON-NLS-1$
      assertFalse(RestJSONTestUtil.containsValue(authentication, "configured-token")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

    assertConnectionClosed(port, "/bearer/.well-known/cdo-rest"); //$NON-NLS-1$
  }

  public void testInvalidUserIDRetentionTimeoutIsRejected() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String rest = "<rest service=\"invalid-retention\" alias=\"invalid\" userIDRetentionTimeout=\"-2\">" //$NON-NLS-1$
          + transport(0, "/invalid-retention") + "</rest>"; //$NON-NLS-1$
      String xml = "<cdoServer>" + repositoryConfig("invalid-retention", rest) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$
      try
      {
        configure(container, xml);
        fail("A retention timeout below -1 must be rejected"); //$NON-NLS-1$
      }
      catch (IllegalArgumentException expected)
      {
        assertTrue(expected.getMessage().contains("userIDRetentionTimeout")); //$NON-NLS-1$
      }
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testNonLoopbackHTTPTransportCanStartWithoutTLS() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    try
    {
      String transport = "<transport type=\"jetty\" host=\"0.0.0.0\" port=\"0\" path=\"/public\" tls=\"false\"/>"; //$NON-NLS-1$
      String xml = "<cdoServer>" + repositoryConfig("public", restConfig("public-service", "public", transport)) + "</cdoServer>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      IRepository[] configured = configure(container, xml);
      assertEquals(1, configured.length);
      assertTrue(configured[0].isActive());
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }

  }

  public void testDynamicLookupWorksWithoutRepositoryEnumeration() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("actual-name", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
    AtomicReference<IRepository> activeRepository = new AtomicReference<>(configured[0]);
    IRepositoryProvider provider = name -> "alias".equals(name) ? activeRepository.get() : null; //$NON-NLS-1$
    CDORestService service = new CDORestService(provider);
    try
    {
      LifecycleUtil.activate(service);

      TestResponse discovery = invoke(service, "GET", "/.well-known/cdo-rest", null, null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(200, discovery.status);
      assertNull(RestJSONTestUtil.readDocument(discovery.body()).get("historicalRead")); //$NON-NLS-1$

      TestResponse capabilities = invoke(service, "GET", "/api/cdo/v1/capabilities", null, null); //$NON-NLS-1$
      assertEquals(200, capabilities.status);
      Map<String, Object> capabilitiesDocument = RestJSONTestUtil.readDocument(capabilities.body());
      assertEquals(Boolean.FALSE, capabilitiesDocument.get("repositoryEnumeration")); //$NON-NLS-1$
      assertNull(capabilitiesDocument.get("historicalRead")); //$NON-NLS-1$

      TestResponse listing = invoke(service, "GET", "/api/cdo/v1/repositories", null, null); //$NON-NLS-1$
      assertEquals(501, listing.status);
      assertTrue(listing.body().contains("repository-enumeration-unsupported")); //$NON-NLS-1$

      TestResponse directLookup = invoke(service, "GET", "/api/cdo/v1/repositories/alias/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(directLookup.body(), 200, directLookup.status);

      TestResponse unknown = invoke(service, "GET", "/api/cdo/v1/repositories/missing/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(404, unknown.status);
      assertTrue(unknown.body().contains("unknown-repository")); //$NON-NLS-1$

      activeRepository.set(null);
      TestResponse removed = invoke(service, "GET", "/api/cdo/v1/repositories/alias/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(404, removed.status);
      assertTrue(removed.body().contains("unknown-repository")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(service);
      Exception containerFailure = LifecycleUtil.deactivate(container);
      if (failure == null)
      {
        failure = containerFailure;
      }
      else if (containerFailure != null)
      {
        failure.addSuppressed(containerFailure);
      }

      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testHistoricalReadCapabilityAggregatesRepositories() throws Exception
  {
    int port = freePort();
    IManagedContainer container = createRestConfiguredContainer();

    try
    {
      String transport = transport(port, "/historical-capability"); //$NON-NLS-1$
      String xml = "<cdoServer>" //$NON-NLS-1$
          + repositoryConfig("historical-audits", restConfig("historical-capability", "audited", transport), true) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + repositoryConfig("historical-no-audits", restConfig("historical-capability", "not-audited", transport), false) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
          + "</cdoServer>"; //$NON-NLS-1$
      configure(container, xml);

      HttpResponse<String> discovery = get(port, "/historical-capability/.well-known/cdo-rest"); //$NON-NLS-1$
      assertEquals(200, discovery.statusCode());
      Map<String, Object> discoveryDocument = RestJSONTestUtil.readDocument(discovery.body());
      Map<?, ?> discoveryCapabilities = (Map<?, ?>)discoveryDocument.get("capabilities"); //$NON-NLS-1$
      assertEquals(Boolean.TRUE, discoveryCapabilities.get("historicalRead")); //$NON-NLS-1$

      HttpResponse<String> capabilities = get(port, "/historical-capability/api/cdo/v1/capabilities"); //$NON-NLS-1$
      assertEquals(200, capabilities.statusCode());
      assertEquals(Boolean.TRUE, RestJSONTestUtil.readDocument(capabilities.body()).get("historicalRead")); //$NON-NLS-1$
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testLongLivedRepositoryContextIsSharedAcrossAliasesAndClosedWithService() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    ExecutorService executor = Executors.newFixedThreadPool(4);
    CDORestService service = null;

    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("shared-context", "") //$NON-NLS-1$ //$NON-NLS-2$
          + repositoryConfig("independent-context", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(2, configured.length);
      InternalRepository repository = (InternalRepository)configured[0];
      InternalRepository independentRepository = (InternalRepository)configured[1];
      int originalSessionCount = repository.getSessionManager().getSessions().length;
      int independentSessionCount = independentRepository.getSessionManager().getSessions().length;
      Map<String, IRepository> aliases = new LinkedHashMap<>();
      aliases.put("first", repository); //$NON-NLS-1$
      aliases.put("second", repository); //$NON-NLS-1$
      aliases.put("independent", independentRepository); //$NON-NLS-1$
      CDORestService activeService = new CDORestService(aliases);
      service = activeService;
      LifecycleUtil.activate(activeService);

      TestResponse first = invoke(activeService, "GET", "/api/cdo/v1/repositories/first/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(first.body(), 200, first.status);
      assertFalse(StoreThreadLocal.hasSession());
      assertEquals(originalSessionCount + 1, repository.getSessionManager().getSessions().length);
      assertEquals(independentSessionCount, independentRepository.getSessionManager().getSessions().length);

      TestResponse second = invoke(activeService, "GET", "/api/cdo/v1/repositories/second/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(second.body(), 200, second.status);
      assertFalse(StoreThreadLocal.hasSession());
      assertEquals(originalSessionCount + 1, repository.getSessionManager().getSessions().length);

      TestResponse independent = invoke(activeService, "GET", "/api/cdo/v1/repositories/independent/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(independent.body(), 200, independent.status);
      assertFalse(StoreThreadLocal.hasSession());
      assertEquals(independentSessionCount + 1, independentRepository.getSessionManager().getSessions().length);

      List<Future<Boolean>> requests = new ArrayList<>();
      for (int i = 0; i < 8; i++)
      {
        requests.add(executor.submit(() -> {
          TestResponse response = invoke(activeService, "GET", "/api/cdo/v1/repositories/first/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
          return response.status == 200 && !StoreThreadLocal.hasSession();
        }));
      }

      for (Future<Boolean> request : requests)
      {
        assertTrue(request.get(10, TimeUnit.SECONDS));
      }

      assertEquals(originalSessionCount + 1, repository.getSessionManager().getSessions().length);
      assertEquals(independentSessionCount + 1, independentRepository.getSessionManager().getSessions().length);

      Exception failure = LifecycleUtil.deactivate(service);
      service = null;
      if (failure != null)
      {
        throw failure;
      }

      assertEquals(originalSessionCount, repository.getSessionManager().getSessions().length);
      assertEquals(independentSessionCount, independentRepository.getSessionManager().getSessions().length);
    }
    finally
    {
      executor.shutdownNow();
      assertTrue("REST repository context executor did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS)); //$NON-NLS-1$

      if (service != null)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testRepositoryDeactivationRemovesRESTContextWithoutLoggingFailure() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    CDORestService service = null;
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("rest-shutdown", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      AtomicReference<IRepository> activeRepository = new AtomicReference<>(repository);
      CDORestRepositoryProvider provider = new CDORestRepositoryProvider()
      {
        @Override
        public IRepository getRepository(String name)
        {
          return "shutdown".equals(name) ? activeRepository.get() : null; //$NON-NLS-1$
        }

        @Override
        public Set<String> getRepositoryNames()
        {
          return activeRepository.get() == null ? Set.of() : Set.of("shutdown"); //$NON-NLS-1$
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
      service = new CDORestService(provider);
      LifecycleUtil.activate(service);

      TestResponse initialized = invoke(service, "GET", "/api/cdo/v1/repositories/shutdown/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(initialized.body(), 200, initialized.status);
      assertEquals(1, repository.getSessionManager().getSessions().length);

      AtomicReference<Throwable> loggedFailure = new AtomicReference<>();
      OMLogHandler logHandler = new OMLogHandler()
      {
        @Override
        public void logged(OMLogger logger, OMLogger.Level level, String message, Throwable throwable)
        {
          if (throwable != null)
          {
            loggedFailure.compareAndSet(null, throwable);
          }
        }
      };

      try
      {
        OMPlatform.INSTANCE.addLogHandler(logHandler);
        Exception failure = LifecycleUtil.deactivate(repository);
        if (failure != null)
        {
          throw failure;
        }
      }
      finally
      {
        OMPlatform.INSTANCE.removeLogHandler(logHandler);
      }

      assertNull("Repository lifecycle callbacks must not log listener exceptions", loggedFailure.get()); //$NON-NLS-1$
      assertEquals(0, repository.getSessionManager().getSessions().length);

      TestResponse removed = invoke(service, "GET", "/api/cdo/v1/repositories/shutdown/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(503, removed.status);
      assertTrue(removed.body().contains("repository-unavailable")); //$NON-NLS-1$
      activeRepository.set(null);
      TestResponse noAliases = invoke(service, "GET", "/api/cdo/v1/repositories", null, null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(200, noAliases.status);
      assertEquals(List.of(), RestJSONTestUtil.readDocument(noAliases.body()).get("repositories")); //$NON-NLS-1$

      TestResponse unknownAlias = invoke(service, "GET", "/api/cdo/v1/repositories/shutdown/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(404, unknownAlias.status);
      assertTrue(unknownAlias.body().contains("unknown-repository")); //$NON-NLS-1$
      assertEquals(0, repository.getSessionManager().getSessions().length);
    }
    finally
    {
      if (service != null)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testRepositoryDeactivationOverlapsAnOutstandingRESTRequestLease() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    CDORestService service = null;
    BlockingResponse response = new BlockingResponse();
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("rest-lease-shutdown", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository repository = (InternalRepository)configured[0];
      Map<String, IRepository> aliases = new LinkedHashMap<>();
      aliases.put("shutdown", repository); //$NON-NLS-1$
      service = new CDORestService(aliases);
      LifecycleUtil.activate(service);

      CDORestService activeService = service;
      Future<?> request = executor.submit(() -> {
        activeService.service(new CDORestRequest("GET", "/api/cdo/v1/repositories/shutdown/resources", "path=/", null, null), response); //$NON-NLS-1$ //$NON-NLS-2$
        return null;
      });
      assertTrue("The REST request did not reach response serialization", response.writeStarted.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertEquals(1, repository.getSessionManager().getSessions().length);

      AtomicReference<Throwable> loggedFailure = new AtomicReference<>();
      OMLogHandler logHandler = new OMLogHandler()
      {
        @Override
        public void logged(OMLogger logger, OMLogger.Level level, String message, Throwable throwable)
        {
          if (throwable != null)
          {
            loggedFailure.compareAndSet(null, throwable);
          }
        }
      };

      OMPlatform.INSTANCE.addLogHandler(logHandler);
      try
      {
        Exception failure = LifecycleUtil.deactivate(repository);
        if (failure != null)
        {
          throw failure;
        }

        response.release.countDown();
        request.get(10, TimeUnit.SECONDS);
      }
      finally
      {
        response.release.countDown();
        OMPlatform.INSTANCE.removeLogHandler(logHandler);
      }

      assertNull("Repository lifecycle callbacks must not log listener exceptions", loggedFailure.get()); //$NON-NLS-1$
      assertEquals(0, repository.getSessionManager().getSessions().length);
      assertEquals(200, response.status);
    }
    finally
    {
      response.release.countDown();
      executor.shutdown();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      if (!terminated)
      {
        executor.shutdownNow();
      }

      if (service != null)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue("REST request worker did not terminate", terminated); //$NON-NLS-1$
    }
  }

  public void testReplacingDynamicRepositoryAliasClosesThePreviousContext() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    CDORestService service = null;
    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("replace-first", "") //$NON-NLS-1$ //$NON-NLS-2$
          + repositoryConfig("replace-second", "") + "</cdoServer>"); //$NON-NLS-1$ //$NON-NLS-2$
      InternalRepository firstRepository = (InternalRepository)configured[0];
      InternalRepository secondRepository = (InternalRepository)configured[1];
      int firstSessionCount = firstRepository.getSessionManager().getSessions().length;
      int secondSessionCount = secondRepository.getSessionManager().getSessions().length;
      AtomicReference<IRepository> activeRepository = new AtomicReference<>(firstRepository);
      IRepositoryProvider provider = name -> "alias".equals(name) ? activeRepository.get() : null; //$NON-NLS-1$
      CDORestService activeService = new CDORestService(provider);
      service = activeService;
      LifecycleUtil.activate(activeService);

      TestResponse first = invoke(activeService, "GET", "/api/cdo/v1/repositories/alias/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(first.body(), 200, first.status);
      assertEquals(firstSessionCount + 1, firstRepository.getSessionManager().getSessions().length);
      assertEquals(secondSessionCount, secondRepository.getSessionManager().getSessions().length);

      activeRepository.set(secondRepository);
      TestResponse replacement = invoke(activeService, "GET", "/api/cdo/v1/repositories/alias/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(replacement.body(), 200, replacement.status);
      assertEquals(firstSessionCount, firstRepository.getSessionManager().getSessions().length);
      assertEquals(secondSessionCount + 1, secondRepository.getSessionManager().getSessions().length);

      Exception failure = LifecycleUtil.deactivate(activeService);
      service = null;
      if (failure != null)
      {
        throw failure;
      }

      assertEquals(firstSessionCount, firstRepository.getSessionManager().getSessions().length);
      assertEquals(secondSessionCount, secondRepository.getSessionManager().getSessions().length);
    }
    finally
    {
      if (service != null)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testStaleRepositoryEnumerationDoesNotReplaceConcurrentAliasUpdate() throws Exception
  {
    IManagedContainer container = createRestConfiguredContainer();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    CDORestService service = null;
    CountDownLatch enumerationPaused = new CountDownLatch(1);
    CountDownLatch finishEnumeration = new CountDownLatch(1);

    try
    {
      IRepository[] configured = configure(container, "<cdoServer>" + repositoryConfig("enumeration-first", "") //$NON-NLS-1$ //$NON-NLS-2$
          + repositoryConfig("enumeration-second", "") + "</cdoServer>"); //$NON-NLS-1$
      InternalRepository firstRepository = (InternalRepository)configured[0];
      InternalRepository secondRepository = (InternalRepository)configured[1];
      int secondSessionCount = secondRepository.getSessionManager().getSessions().length;
      AtomicReference<IRepository> activeRepository = new AtomicReference<>(firstRepository);
      AtomicInteger namesCalls = new AtomicInteger();
      ThreadLocal<Boolean> enumeratingAlias = new ThreadLocal<>();
      IRepositoryProvider provider = new IRepositoryProvider()
      {
        @Override
        public IRepository getRepository(String name)
        {
          if (!"alias".equals(name)) //$NON-NLS-1$
          {
            return null;
          }

          IRepository repository = activeRepository.get();
          if (Boolean.TRUE.equals(enumeratingAlias.get()))
          {
            enumeratingAlias.remove();
            enumerationPaused.countDown();
            try
            {
              if (!finishEnumeration.await(10, TimeUnit.SECONDS))
              {
                throw new IllegalStateException("Repository enumeration was not released"); //$NON-NLS-1$
              }
            }
            catch (InterruptedException ex)
            {
              Thread.currentThread().interrupt();
              throw new IllegalStateException(ex);
            }
          }

          return repository;
        }

        @Override
        public Set<String> getRepositoryNames()
        {
          if (namesCalls.incrementAndGet() > 1)
          {
            enumeratingAlias.set(Boolean.TRUE);
          }

          return Set.of("alias"); //$NON-NLS-1$
        }
      };

      service = new CDORestService(provider);
      LifecycleUtil.activate(service);
      CDORestService activeService = service;
      Future<TestResponse> listing = executor.submit(() -> invoke(activeService, "GET", "/api/cdo/v1/repositories", null, null)); //$NON-NLS-1$ //$NON-NLS-2$
      assertTrue("The repository enumeration did not pause at its stale lookup", enumerationPaused.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$

      activeRepository.set(secondRepository);
      TestResponse replacement = invoke(activeService, "GET", "/api/cdo/v1/repositories/alias/resources", "path=/", null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(200, replacement.status);
      assertEquals(secondSessionCount + 1, secondRepository.getSessionManager().getSessions().length);

      finishEnumeration.countDown();
      TestResponse staleListing = listing.get(10, TimeUnit.SECONDS);
      assertEquals(200, staleListing.status);
      assertTrue(staleListing.body().contains("enumeration-first")); //$NON-NLS-1$
      assertEquals(secondSessionCount + 1, secondRepository.getSessionManager().getSessions().length);
    }
    finally
    {
      finishEnumeration.countDown();
      executor.shutdown();
      boolean terminated = executor.awaitTermination(10, TimeUnit.SECONDS);
      if (!terminated)
      {
        executor.shutdownNow();
      }

      if (service != null)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }

      Exception failure = LifecycleUtil.deactivate(container);
      if (failure != null)
      {
        throw failure;
      }

      assertTrue("Repository enumeration worker did not terminate", terminated); //$NON-NLS-1$
    }
  }

  public void testReusableDispatcherHandlesConcurrentRequests() throws Exception
  {
    CDORestService service = new CDORestService(Map.of());
    ExecutorService executor = Executors.newFixedThreadPool(8);
    List<Future<TestResponse>> responses = new ArrayList<>();
    try
    {
      LifecycleUtil.activate(service);

      for (int i = 0; i < 64; i++)
      {
        responses.add(executor.submit(() -> invoke(service, "GET", "/api/cdo/v1/capabilities", null, null))); //$NON-NLS-1$
      }

      String expectedBody = null;
      for (Future<TestResponse> future : responses)
      {
        TestResponse response = future.get();
        assertEquals(200, response.status);
        if (expectedBody == null)
        {
          expectedBody = response.body();
        }
        else
        {
          assertEquals(expectedBody, response.body());
        }
      }
    }
    finally
    {
      executor.shutdown();
      try
      {
        assertTrue("REST request executor did not terminate", executor.awaitTermination(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      }
      finally
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          throw failure;
        }
      }
    }
  }

  private IRepository[] configure(IManagedContainer container, String xml) throws Exception
  {
    RepositoryConfigurator configurator = new RepositoryConfigurator(container);
    RepositoryFactory repositoryFactory = new RepositoryFactory();
    configurator.getRepositoryFactories().put(repositoryFactory.getRepositoryType(), repositoryFactory);
    MEMStoreFactory storeFactory = new MEMStoreFactory();
    configurator.getStoreFactories().put(storeFactory.getStoreType(), storeFactory);
    return configurator.configure(new StringReader(xml));
  }

  private static TestResponse invoke(CDORestService service, String method, String path, String query, String contentType) throws IOException
  {
    TestResponse response = new TestResponse();
    service.service(new CDORestRequest(method, path, query, contentType, null), response);
    return response;
  }

  private static IManagedContainer createRestConfiguredContainer()
  {
    IManagedContainer container = ContainerUtil.createInitializedContainer();
    container.registerFactory(new Factory(RepositoryConfigurator.Extension.PRODUCT_GROUP, "rest") //$NON-NLS-1$
    {
      @Override
      public Object create(String description)
      {
        return new RestRepositoryConfiguratorExtension();
      }
    });
    container.registerFactory(new AnnotationFactory<>(CDORestJettyServer.class, CDORestTransport.PRODUCT_GROUP, "jetty")); //$NON-NLS-1$
    container.registerFactory(new AnnotationFactory<>(StaticBearerTokenAuthenticator.class, StaticBearerTokenAuthenticator.PRODUCT_GROUP,
        StaticBearerTokenAuthenticator.FACTORY_TYPE));
    return container;
  }

  private static IRepository repository(String name)
  {
    InternalRepository repository = (InternalRepository)new RepositoryFactory().createRepository();
    repository.setName(name);
    return repository;
  }

  private static String repositoryConfig(String name, String rest)
  {
    return "<repository name=\"" + name + "\"><store type=\"mem\"/>" + rest + "</repository>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
  }

  private static String repositoryConfig(String name, String rest, boolean supportingAudits)
  {
    return "<repository name=\"" + name + "\"><property name=\"supportingAudits\" value=\"" + supportingAudits //$NON-NLS-1$ //$NON-NLS-2$
        + "\"/><store type=\"mem\"/>" + rest + "</repository>"; //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static String restConfig(String service, String alias, String transport)
  {
    return restConfig(service, alias, "", transport); //$NON-NLS-1$
  }

  private static String restConfig(String service, String alias, String settings, String transport)
  {
    return "<rest service=\"" + service + "\" alias=\"" + alias + "\" " + settings + ">" //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
        + transport + "</rest>"; //$NON-NLS-1$
  }

  private static String transport(int port, String path)
  {
    return "<transport type=\"jetty\" host=\"127.0.0.1\" port=\"" + port + "\" path=\"" + path + "\" tls=\"false\"/>"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
  }

  private static int freePort() throws IOException
  {
    try (ServerSocket socket = new ServerSocket(0))
    {
      return socket.getLocalPort();
    }
  }

  private static HttpResponse<String> get(int port, String path) throws Exception
  {
    URI uri = URI.create("http://127.0.0.1:" + port + path); //$NON-NLS-1$
    HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static void assertConnectionClosed(int port, String path) throws Exception
  {
    try
    {
      get(port, path);
      fail("The owned REST listener must stop with its managed server"); //$NON-NLS-1$
    }
    catch (IOException expected)
    {
    }
  }

  private static final class TestResponse implements CDORestResponse
  {
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private int status;

    @Override
    public void setStatus(int status)
    {
      this.status = status;
    }

    @Override
    public void setHeader(String name, String value)
    {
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
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class BlockingResponse implements CDORestResponse
  {
    public final CountDownLatch release = new CountDownLatch(1);

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private final CountDownLatch writeStarted = new CountDownLatch(1);

    private int status;

    public BlockingResponse()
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
    }

    @Override
    public OutputStream getOutputStream()
    {
      return new OutputStream()
      {
        @Override
        public void write(int value) throws IOException
        {
          awaitRelease();
          output.write(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException
        {
          awaitRelease();
          output.write(bytes, offset, length);
        }

        private void awaitRelease() throws IOException
        {
          writeStarted.countDown();
          try
          {
            if (!release.await(10, TimeUnit.SECONDS))
            {
              throw new IOException("The blocking REST response was not released"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IOException(ex);
          }
        }
      };
    }

    @Override
    public boolean isCommitted()
    {
      return output.size() > 0;
    }
  }
}
