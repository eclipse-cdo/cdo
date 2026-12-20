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
import org.eclipse.emf.cdo.eresource.EresourcePackage;
import org.eclipse.emf.cdo.security.Access;
import org.eclipse.emf.cdo.security.PatternStyle;
import org.eclipse.emf.cdo.security.Role;
import org.eclipse.emf.cdo.security.SecurityFactory;
import org.eclipse.emf.cdo.security.User;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.security.SecurityManagerUtil;
import org.eclipse.emf.cdo.server.spi.security.InternalSecurityManager;
import org.eclipse.emf.cdo.server.spi.security.PermissionCache;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.config.impl.ConfigTest.CleanRepositoriesAfter;
import org.eclipse.emf.cdo.tests.config.impl.ConfigTest.CleanRepositoriesBefore;
import org.eclipse.emf.cdo.tests.config.impl.RepositoryConfig;
import org.eclipse.emf.cdo.tests.model1.Category;
import org.eclipse.emf.cdo.tests.model1.Product1;
import org.eclipse.emf.cdo.tests.util.RestJSONTestUtil;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;

import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.security.PasswordCredentials;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verifies that REST identity retention shares the built-in SecurityManager state with ordinary CDO sessions.
 *
 * @author Eike Stepper
 */
@CleanRepositoriesBefore(reason = "TEST_SECURITY_MANAGER")
@CleanRepositoriesAfter(reason = "TEST_SECURITY_MANAGER")
public class CDORestSecurityIntegrationTest extends AbstractCDOTest
{
  private static final String USER_ID = "RESTCacheUser"; //$NON-NLS-1$

  private static final PasswordCredentials CREDENTIALS = new PasswordCredentials(USER_ID, "secret"); //$NON-NLS-1$

  private final CountingCreator permissionCacheCreator = new CountingCreator();

  private InternalSecurityManager securityManager;

  private String resourcePath;

  @Override
  protected void doSetUp() throws Exception
  {
    super.doSetUp();

    resourcePath = getResourcePath("rest-cache-sharing"); //$NON-NLS-1$
    securityManager = (InternalSecurityManager)SecurityManagerUtil.createSecurityManager("/security", getServerContainer()); //$NON-NLS-1$
    securityManager.setPermissionCacheCreator(permissionCacheCreator);
    getTestProperties().put(RepositoryConfig.PROP_TEST_SECURITY_MANAGER, securityManager);
    getRepository();

    securityManager.modify(realm -> {
      Role role = realm.addRole("REST Cache Sharing"); //$NON-NLS-1$
      role.getPermissions().add(SecurityFactory.eINSTANCE.createFilterPermission(Access.READ,
          SecurityFactory.eINSTANCE.createResourceFilter(resourcePath, PatternStyle.EXACT, true)));
      role.getPermissions()
          .add(SecurityFactory.eINSTANCE.createFilterPermission(Access.WRITE, SecurityFactory.eINSTANCE.createClassFilter(getModel1Package().getCategory())));
      role.getPermissions()
          .add(SecurityFactory.eINSTANCE.createFilterPermission(Access.WRITE,
              SecurityFactory.eINSTANCE.createAndFilter(SecurityFactory.eINSTANCE.createClassFilter(EresourcePackage.Literals.CDO_RESOURCE_NODE),
                  SecurityFactory.eINSTANCE.createResourceFilter("/", PatternStyle.TREE, true)))); //$NON-NLS-1$
      realm.setDefaultAccess(Access.WRITE);
      User user = realm.addUser(CREDENTIALS);
      user.getRoles().add(role);
    });
  }

  public void testRestIdentityRetentionReusesOrdinarySessionPermissionCache() throws Exception
  {
    InternalRepository repository = getRepository();
    IPermissionManager previousPermissionManager = repository.getSessionManager().getPermissionManager();
    CDOSession session = openSession(CREDENTIALS);
    CDOSession lockedSession = null;
    CDORestService service = null;
    try
    {
      CDOID productID;
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(resourcePath);
      Category root = getModel1Factory().createCategory();
      Product1 product = getModel1Factory().createProduct1();
      root.getProducts().add(product);
      resource.getContents().add(root);
      transaction.commit();
      productID = CDOUtil.getCDOObject(product).cdoID();
      transaction.close();

      securityManager.modify(realm -> realm.setDefaultAccess(null));
      try (CDOTransaction reader = session.openTransaction())
      {
        Product1 loaded = (Product1)CDOUtil.getEObject(reader.getObject(productID));
        assertEquals(CDOPermission.READ, CDOUtil.getCDOObject(loaded).cdoRevision().getPermission());
      }

      assertEquals(1, permissionCacheCreator.generations.get());
      CountingCache cache = permissionCacheCreator.cache;
      assertNotNull(cache);

      CountDownLatch restIdentityRetained = new CountDownLatch(1);
      CountDownLatch allowRestRead = new CountDownLatch(1);
      IPermissionManager gatedPermissionManager = new IPermissionManager()
      {
        @Override
        @Deprecated
        public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
        {
          return previousPermissionManager.getPermission(revision, securityContext, userID);
        }

        @Override
        public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
        {
          return previousPermissionManager.getPermission(revision, securityContext, session);
        }

        @Override
        public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
        {
          return previousPermissionManager.hasAnyRule(session, rules);
        }

        @Override
        public void validateUserID(String userID)
        {
          previousPermissionManager.validateUserID(userID);
        }

        @Override
        public void retainUserID(String userID)
        {
          previousPermissionManager.retainUserID(userID);
          if (USER_ID.equals(userID))
          {
            restIdentityRetained.countDown();
            try
            {
              if (!allowRestRead.await(10, TimeUnit.SECONDS))
              {
                throw new IllegalStateException("The retained REST request was not released"); //$NON-NLS-1$
              }
            }
            catch (InterruptedException ex)
            {
              Thread.currentThread().interrupt();
              throw new IllegalStateException("The retained REST request was interrupted", ex); //$NON-NLS-1$
            }
          }
        }

        @Override
        public void releaseUserID(String userID)
        {
          previousPermissionManager.releaseUserID(userID);
        }
      };
      repository.getSessionManager().setPermissionManager(gatedPermissionManager);

      CDORestAuthenticator authenticator = (request, addressedRepository) -> USER_ID;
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

      service = new CDORestService(provider);
      LifecycleUtil.activate(service);

      CDORestService activeService = service;
      ExecutorService restExecutor = Executors.newSingleThreadExecutor();
      try
      {
        Future<TestResponse> activeRESTRead = restExecutor.submit(() -> readObject(activeService, productID));
        assertTrue(restIdentityRetained.await(10, TimeUnit.SECONDS));
        closeSession(session);
        session = null;
        allowRestRead.countDown();

        TestResponse firstRESTRead = activeRESTRead.get(10, TimeUnit.SECONDS);
        assertEquals(firstRESTRead.body(), 200, firstRESTRead.status);
        assertEquals("READ", permission(firstRESTRead.body())); //$NON-NLS-1$
      }
      finally
      {
        allowRestRead.countDown();
        restExecutor.shutdownNow();
      }

      assertEquals(1, permissionCacheCreator.generations.get());

      TestResponse retainedRESTRead = readObject(service, productID);
      assertEquals(retainedRESTRead.body(), 200, retainedRESTRead.status);
      assertEquals("READ", permission(retainedRESTRead.body())); //$NON-NLS-1$
      assertEquals("The REST identity must retain the same permission cache after the CDO session closes", 1, permissionCacheCreator.generations.get());
      assertSame(cache, permissionCacheCreator.cache);

      lockedSession = openSession(CREDENTIALS);
      securityManager.modify(realm -> {
        User user = realm.getAllUsers().stream().filter(candidate -> USER_ID.equals(candidate.getId())).findFirst().orElseThrow();
        user.setLocked(true);
      });

      try (CDOTransaction lockedSessionRead = lockedSession.openTransaction())
      {
        Product1 loaded = (Product1)CDOUtil.getEObject(lockedSessionRead.getObject(productID));
        assertEquals(CDOPermission.READ, CDOUtil.getCDOObject(loaded).cdoRevision().getPermission());
      }

      TestResponse lockedUserRead = readObject(service, productID);
      assertEquals(403, lockedUserRead.status);
      closeSession(lockedSession);
      lockedSession = null;

      securityManager.modify(realm -> realm.removeUser(USER_ID));
      TestResponse deletedUserRead = readObject(service, productID);
      assertEquals(403, deletedUserRead.status);
    }
    finally
    {
      try
      {
        if (service != null)
        {
          Exception failure = LifecycleUtil.deactivate(service);
          if (failure != null)
          {
            throw failure;
          }
        }

        if (session != null)
        {
          closeSession(session);
        }

        if (lockedSession != null)
        {
          closeSession(lockedSession);
        }
      }
      finally
      {
        repository.getSessionManager().setPermissionManager(previousPermissionManager);
      }
    }
  }

  private static TestResponse readObject(CDORestService service, CDOID id) throws IOException
  {
    StringBuilder idString = new StringBuilder();
    CDOIDUtil.write(idString, id);
    CDORestRequest request = new CDORestRequest("GET", "/api/cdo/v1/repositories/test/objects/" + idString, "metadata=permission", null, null, //$NON-NLS-1$ //$NON-NLS-2$
        Map.of("Authorization", List.of("Bearer " + USER_ID))); //$NON-NLS-1$
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static String permission(String json) throws IOException
  {
    Map<String, Object> document = RestJSONTestUtil.readDocument(json);
    Map<?, ?> object = (Map<?, ?>)((List<?>)document.get("$objects")).get(0); //$NON-NLS-1$
    Map<?, ?> metadata = (Map<?, ?>)object.get("$meta"); //$NON-NLS-1$
    return (String)metadata.get("permission"); //$NON-NLS-1$
  }

  /**
   * Counts permission-cache generations created by the built-in security manager.
   *
   * @author Eike Stepper
   */
  private static final class CountingCreator implements PermissionCache.Creator
  {
    private final AtomicInteger generations = new AtomicInteger();

    private volatile CountingCache cache;

    @Override
    public PermissionCache create(IRepository repository, String userID, CDOBranch branch)
    {
      generations.incrementAndGet();
      cache = new CountingCache();
      return cache;
    }
  }

  /**
   * Preserves permission-cache key and value behavior for the sharing test.
   *
   * @author Eike Stepper
   */
  private static final class CountingCache implements PermissionCache
  {
    private final Map<String, CDOPermission> permissions = new ConcurrentHashMap<>();

    @Override
    public CDOPermission get(CDOID resourceNodeID, boolean resourceNode)
    {
      return permissions.get(key(resourceNodeID, resourceNode));
    }

    @Override
    public void put(CDOID resourceNodeID, boolean resourceNode, CDOPermission permission)
    {
      permissions.put(key(resourceNodeID, resourceNode), permission);
    }

    private static String key(CDOID id, boolean resourceNode)
    {
      return id + ":" + resourceNode; //$NON-NLS-1$
    }
  }

  /**
   * Captures the status and JSON response body for one in-process REST request.
   *
   * @author Eike Stepper
   */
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

    public String body()
    {
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }
}
