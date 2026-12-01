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
package org.eclipse.emf.cdo.tests.offline;

import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfoManager;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.protocol.CDODataOutput;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.internal.net4j.protocol.CDOClientProtocol;
import org.eclipse.emf.cdo.internal.net4j.protocol.CommitDelegationRequest;
import org.eclipse.emf.cdo.security.Access;
import org.eclipse.emf.cdo.security.PatternStyle;
import org.eclipse.emf.cdo.security.Role;
import org.eclipse.emf.cdo.security.SecurityFactory;
import org.eclipse.emf.cdo.security.User;
import org.eclipse.emf.cdo.server.IPermissionManager;
import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.ISession;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.security.SecurityManagerUtil;
import org.eclipse.emf.cdo.server.spi.security.InternalSecurityManager;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionConfiguration;
import org.eclipse.emf.cdo.session.CDOSessionConfigurationFactory;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalRepositorySynchronizer;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.cdo.spi.server.InternalSynchronizableRepository;
import org.eclipse.emf.cdo.tests.AbstractSyncingTest;
import org.eclipse.emf.cdo.tests.config.impl.SessionConfig;
import org.eclipse.emf.cdo.tests.model1.Product1;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;

import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.security.PasswordCredentials;
import org.eclipse.net4j.util.security.PasswordCredentialsProvider;

import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.spi.cdo.InternalCDOSession;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.InternalCDOCommitContext;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Exercises authenticated REST commits, raw commit delegation, and the synchronization relay to a protected master.
 *
 * @author Eike Stepper
 */
public class OfflineDelegatedCommitTest extends AbstractSyncingTest
{
  private static final String SERVICE_USER_ID = "RESTSyncService"; //$NON-NLS-1$

  private static final PasswordCredentials SERVICE_CREDENTIALS = new PasswordCredentials(SERVICE_USER_ID, "service-secret"); //$NON-NLS-1$

  private static final String WRITER_A = "DelegatedWriterA"; //$NON-NLS-1$

  private static final PasswordCredentials WRITER_A_CREDENTIALS = new PasswordCredentials(WRITER_A, "writer-a-secret"); //$NON-NLS-1$

  private static final String WRITER_B = "DelegatedWriterB"; //$NON-NLS-1$

  private static final PasswordCredentials WRITER_B_CREDENTIALS = new PasswordCredentials(WRITER_B, "writer-b-secret"); //$NON-NLS-1$

  private static final String READER = "DelegatedReader"; //$NON-NLS-1$

  private static final PasswordCredentials READER_CREDENTIALS = new PasswordCredentials(READER, "reader-secret"); //$NON-NLS-1$

  private static final String LOCKED = "DelegatedLocked"; //$NON-NLS-1$

  private static final PasswordCredentials LOCKED_CREDENTIALS = new PasswordCredentials(LOCKED, "locked-secret"); //$NON-NLS-1$

  private static final Map<String, String> AUTHENTICATED_TOKENS = Map.of("Bearer token-a", WRITER_A, "Bearer token-b", WRITER_B, "Bearer token-reader", READER, //$NON-NLS-3$
      "Bearer token-locked", LOCKED, "Bearer token-unknown", "UnknownDelegatedUser", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      "Bearer token-system", IRepository.SYSTEM_USER_ID); //$NON-NLS-1$

  private static final Pattern TIMESTAMP_PATTERN = Pattern.compile("\"timestamp\"\\s*:\\s*(\\d+)"); //$NON-NLS-1$

  private InternalRepository master;

  private InternalSynchronizableRepository clone;

  private CDOID[] productIDs;

  private long initialCommitTimeStamp;

  private InternalSecurityManager securityManager;

  private TrackingPermissionManager permissionManager;

  private CDORestService restService;

  @Override
  protected boolean isRawReplication()
  {
    return false;
  }

  @Override
  protected void doSetUp() throws Exception
  {
    super.doSetUp();

    master = getRepository("master");
    productIDs = createProductsOnMaster();
    clone = getRepository();

    CDOSession cloneSession = openSession();
    try
    {
      waitForOnline(cloneSession.getRepositoryInfo());
      assertTrue("The clone must receive the initial master commit", cloneSession.waitForUpdate(initialCommitTimeStamp, DEFAULT_TIMEOUT)); //$NON-NLS-1$
    }
    finally
    {
      closeSession(cloneSession);
    }

    securityManager = (InternalSecurityManager)SecurityManagerUtil.createSecurityManager("/security", getServerContainer()); //$NON-NLS-1$
    securityManager.setRepository(master);
    LifecycleUtil.activate(securityManager);
    createUsersAndPermissions();

    InternalSessionManager sessionManager = master.getSessionManager();
    permissionManager = new TrackingPermissionManager(sessionManager.getPermissionManager(), getModel1Package().getProduct1(), initialCommitTimeStamp);
    sessionManager.setPermissionManager(permissionManager);

    configureAuthenticatedSynchronizer();
    createRESTService();
  }

  @Override
  protected void doTearDown() throws Exception
  {
    try
    {
      if (restService != null)
      {
        LifecycleUtil.deactivate(restService);
        restService = null;
      }

      if (securityManager != null)
      {
        Exception failure = LifecycleUtil.deactivate(securityManager);
        securityManager = null;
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

  public void testRESTDelegationAuthorizationAndCleanup() throws Exception
  {
    TestResponse successfulCommit = commitREST("token-a", productIDs[0], "Authorized REST write"); //$NON-NLS-1$
    assertEquals(successfulCommit.body(), 200, successfulCommit.status);
    assertCommitUser(successfulCommit, WRITER_A);
    assertTrue("The delegated response must project permissions under the forwarded identity", permissionManager.projectedUserIDs.contains(WRITER_A)); //$NON-NLS-1$
    assertEquals(CDOPermission.WRITE, permissionManager.projectedPermissions.get(WRITER_A));
    assertTrue("The REST identity must have been retained for the delegated response", permissionManager.getRetainCount(WRITER_A) > 0); //$NON-NLS-1$

    long lastCommitTimeStamp = master.getLastCommitTimeStamp();
    TestResponse unauthorizedCommit = commitREST("token-reader", productIDs[1], "Rejected REST write"); //$NON-NLS-1$
    assertEquals(403, unauthorizedCommit.status);
    assertEquals(lastCommitTimeStamp, master.getLastCommitTimeStamp());

    TestResponse unknownUser = commitREST("token-unknown", productIDs[2], "Unknown identity"); //$NON-NLS-1$
    assertEquals(403, unknownUser.status);
    assertEquals(lastCommitTimeStamp, master.getLastCommitTimeStamp());

    TestResponse lockedUser = commitREST("token-locked", productIDs[2], "Locked identity"); //$NON-NLS-1$
    assertEquals(403, lockedUser.status);
    assertEquals(lastCommitTimeStamp, master.getLastCommitTimeStamp());

    TestResponse systemUser = commitREST("token-system", productIDs[2], "System identity"); //$NON-NLS-1$
    assertEquals(403, systemUser.status);
    assertEquals(lastCommitTimeStamp, master.getLastCommitTimeStamp());

    assertTrue(permissionManager.getRetainCount(READER) > 0);
    assertEquals(permissionManager.getRetainCount(READER), permissionManager.getReleaseCount(READER));
    assertEquals(0, permissionManager.getActiveRetentions());
    assertEquals(SERVICE_USER_ID, permissionManager.senderSession.getUserID());
  }

  public void testConcurrentRESTDelegationKeepsIdentityAndAttributionIsolated() throws Exception
  {
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);

    try
    {
      Future<TestResponse> first = executor.submit(() -> {
        start.await();
        return commitREST("token-a", productIDs[0], "Concurrent writer A"); //$NON-NLS-1$
      });
      Future<TestResponse> second = executor.submit(() -> {
        start.await();
        return commitREST("token-b", productIDs[1], "Concurrent writer B"); //$NON-NLS-1$
      });
      start.countDown();

      TestResponse firstResponse = first.get(20, TimeUnit.SECONDS);
      TestResponse secondResponse = second.get(20, TimeUnit.SECONDS);
      assertEquals(firstResponse.body(), 200, firstResponse.status);
      assertEquals(secondResponse.body(), 200, secondResponse.status);
      assertCommitUser(firstResponse, WRITER_A);
      assertCommitUser(secondResponse, WRITER_B);

      assertTrue(permissionManager.projectedUserIDs.contains(WRITER_A));
      assertTrue(permissionManager.projectedUserIDs.contains(WRITER_B));
      assertEquals(0, permissionManager.getActiveRetentions());
      assertEquals(SERVICE_USER_ID, permissionManager.senderSession.getUserID());
    }
    finally
    {
      executor.shutdownNow();
    }
  }

  public void testOrdinaryClientsCannotImpersonateThroughEitherDelegationBoundary() throws Exception
  {
    long previousCommitTimeStamp = master.getLastCommitTimeStamp();

    CDOSession forgedCloneSession = null;
    CDOTransaction forgedCloneTransaction = null;
    try
    {
      CDOSessionConfiguration configuration = ((SessionConfig)getSessionConfig()).createSessionConfiguration(clone.getName());
      configuration.setUserID(SERVICE_USER_ID);
      forgedCloneSession = getSessionConfig().openSession(configuration);
      assertEquals("The client-selected clone session identity must be present before relay is rejected", SERVICE_USER_ID, forgedCloneSession.getUserID()); //$NON-NLS-1$
      forgedCloneTransaction = forgedCloneSession.openTransaction();
      Product1 product = (Product1)CDOUtil.getEObject(forgedCloneTransaction.getObject(productIDs[3]));
      product.setName("Forged clone identity"); //$NON-NLS-1$

      boolean cloneRelayRejected = false;
      try
      {
        forgedCloneTransaction.commit();
      }
      catch (Exception expected)
      {
        assertTrue("The clone relay must fail with an authorization denial", isAccessDenied(expected)); //$NON-NLS-1$
        cloneRelayRejected = true;
      }

      assertTrue("An unauthenticated client identity must not be relayed by the authenticated synchronizer", cloneRelayRejected); //$NON-NLS-1$
      assertEquals(previousCommitTimeStamp, master.getLastCommitTimeStamp());
    }
    finally
    {
      if (forgedCloneTransaction != null)
      {
        forgedCloneTransaction.close();
      }

      if (forgedCloneSession != null)
      {
        closeSession(forgedCloneSession);
      }
    }

    CDOSession ordinaryMasterSession = openAuthenticatedSession(master.getName(), WRITER_A_CREDENTIALS);
    CDOTransaction ordinaryMasterTransaction = ordinaryMasterSession.openTransaction();
    try
    {
      Product1 product = (Product1)CDOUtil.getEObject(ordinaryMasterTransaction.getObject(productIDs[4]));
      product.setName("Direct signal spoof"); //$NON-NLS-1$

      InternalCDOTransaction internalTransaction = (InternalCDOTransaction)ordinaryMasterTransaction;
      InternalCDOCommitContext commitContext = internalTransaction.createCommitContext();
      commitContext.preCommit();

      InternalCDOSession internalSession = (InternalCDOSession)ordinaryMasterSession;
      CDOClientProtocol protocol = (CDOClientProtocol)internalSession.getSessionProtocol();
      SpoofedCommitDelegationRequest request = new SpoofedCommitDelegationRequest(protocol, commitContext, SERVICE_USER_ID);

      boolean directSignalRejected = false;
      try
      {
        request.send();
      }
      catch (RuntimeException expected)
      {
        assertTrue("The raw signal must fail with an authorization denial", isAccessDenied(expected)); //$NON-NLS-1$
        directSignalRejected = true;
      }

      assertTrue("An ordinary CDO client must not impersonate the synchronization service through the raw signal", directSignalRejected); //$NON-NLS-1$
      assertEquals(previousCommitTimeStamp, master.getLastCommitTimeStamp());
      assertEquals(0, permissionManager.getActiveRetentions());
    }
    finally
    {
      ordinaryMasterTransaction.close();
      closeSession(ordinaryMasterSession);
    }
  }

  private CDOID[] createProductsOnMaster() throws Exception
  {
    CDOSession session = openSession(master.getName());
    CDOTransaction transaction = session.openTransaction();
    try
    {
      CDOResource resource = transaction.createResource(getResourcePath("/delegated-products")); //$NON-NLS-1$
      Product1[] products = new Product1[5];
      for (int i = 0; i < products.length; i++)
      {
        Product1 product = getModel1Factory().createProduct1();
        product.setName("Initial product " + i); //$NON-NLS-1$
        products[i] = product;
        resource.getContents().add(product);
      }

      CDOCommitInfo commitInfo = transaction.commit();
      initialCommitTimeStamp = commitInfo.getTimeStamp();

      CDOID[] ids = new CDOID[products.length];
      for (int i = 0; i < products.length; i++)
      {
        ids[i] = CDOUtil.getCDOObject(products[i]).cdoID();
      }

      return ids;
    }
    finally
    {
      transaction.close();
      closeSession(session);
    }
  }

  private void createUsersAndPermissions() throws Exception
  {
    String resourcePath = getResourcePath("/delegated-products"); //$NON-NLS-1$
    securityManager.modify(realm -> {
      realm.setDefaultAccess(Access.READ);

      Role administrator = realm.addRole("Delegated Commit Administrators"); //$NON-NLS-1$
      administrator.getPermissions().add(SecurityFactory.eINSTANCE.createFilterPermission(Access.WRITE,
          SecurityFactory.eINSTANCE.createResourceFilter("/security", PatternStyle.EXACT, true))); //$NON-NLS-1$
      User service = realm.addUser(SERVICE_CREDENTIALS);
      service.getRoles().add(administrator);

      Role writer = realm.addRole("Delegated Product Writers"); //$NON-NLS-1$
      writer.getPermissions()
          .add(SecurityFactory.eINSTANCE.createFilterPermission(Access.WRITE,
              SecurityFactory.eINSTANCE.createAndFilter(SecurityFactory.eINSTANCE.createClassFilter(getModel1Package().getProduct1()),
                  SecurityFactory.eINSTANCE.createResourceFilter(resourcePath, PatternStyle.EXACT, true))));
      realm.addUser(WRITER_A_CREDENTIALS).getRoles().add(writer);
      realm.addUser(WRITER_B_CREDENTIALS).getRoles().add(writer);
      realm.addUser(LOCKED_CREDENTIALS).setLocked(true);
      realm.addUser(READER_CREDENTIALS);
    });
  }

  private void configureAuthenticatedSynchronizer() throws Exception
  {
    InternalRepositorySynchronizer synchronizer = clone.getSynchronizer();
    CDOSessionConfigurationFactory oldFactory = synchronizer.getRemoteSessionConfigurationFactory();
    CountDownLatch authenticatedSessionOpened = new CountDownLatch(1);

    synchronizer.setRemoteSessionConfigurationFactory(() -> {
      CDOSessionConfiguration configuration = oldFactory.createSessionConfiguration();
      configuration.setCredentialsProvider(new PasswordCredentialsProvider(SERVICE_CREDENTIALS));
      configuration.addListener(event -> {
        if (event instanceof CDOSessionConfiguration.SessionOpenedEvent)
        {
          CDOSession session = ((CDOSessionConfiguration.SessionOpenedEvent)event).getOpenedSession();
          if (SERVICE_USER_ID.equals(session.getUserID()))
          {
            authenticatedSessionOpened.countDown();
          }
        }
      });
      return configuration;
    });

    synchronizer.getRemoteSession().close();
    assertTrue("The synchronizer must reconnect with authenticated service credentials", authenticatedSessionOpened.await(20, TimeUnit.SECONDS)); //$NON-NLS-1$
    assertEquals(SERVICE_USER_ID, synchronizer.getRemoteSession().getUserID());
  }

  private void createRESTService()
  {
    CDORestAuthenticator authenticator = (request, repository) -> {
      List<String> authorization = request.getHeaderValues("Authorization"); //$NON-NLS-1$
      String token = authorization.isEmpty() ? null : authorization.get(0);
      String userID = AUTHENTICATED_TOKENS.get(token);
      if (userID == null)
      {
        throw new CDORestAuthenticationException("Invalid test credentials"); //$NON-NLS-1$
      }

      return userID;
    };

    CDORestRepositoryProvider provider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String alias)
      {
        return "synchronized".equals(alias) ? clone : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("synchronized"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "synchronized".equals(alias) ? authenticator : null; //$NON-NLS-1$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    restService = new CDORestService(provider);
    LifecycleUtil.activate(restService);
  }

  private TestResponse commitREST(String token, CDOID productID, String name) throws IOException
  {
    String body = "{\"operations\":[{\"op\":\"set\",\"object\":\"" + idString(productID) + "\",\"feature\":\"name\",\"value\":\"" + name + "\"}]}"; //$NON-NLS-3$
    Map<String, List<String>> headers = Map.of("Authorization", List.of("Bearer " + token)); //$NON-NLS-1$
    CDORestRequest request = new CDORestRequest("POST", "/api/cdo/v1/repositories/synchronized/commits", null, "application/json", //$NON-NLS-1$ //$NON-NLS-2$
        new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), headers);
    TestResponse response = new TestResponse();
    restService.service(request, response);
    return response;
  }

  private void assertCommitUser(TestResponse response, String userID)
  {
    Matcher matcher = TIMESTAMP_PATTERN.matcher(response.body());
    assertTrue("The commit response must contain a timestamp", matcher.find()); //$NON-NLS-1$
    long timeStamp = Long.parseLong(matcher.group(1));
    CDOCommitInfoManager commitInfoManager = master.getCommitInfoManager();
    CDOCommitInfo commitInfo = commitInfoManager.getCommitInfo(timeStamp);
    assertNotNull(commitInfo);
    assertEquals(userID, commitInfo.getUserID());
  }

  private CDOSession openAuthenticatedSession(String repositoryName, PasswordCredentials credentials)
  {
    CDOSessionConfiguration configuration = ((SessionConfig)getSessionConfig()).createSessionConfiguration(repositoryName);
    configuration.setCredentialsProvider(new PasswordCredentialsProvider(credentials));
    return getSessionConfig().openSession(configuration);
  }

  private static String idString(CDOID id)
  {
    StringBuilder builder = new StringBuilder();
    CDOIDUtil.write(builder, id);
    return builder.toString();
  }

  private static boolean isAccessDenied(Throwable failure)
  {
    while (failure != null)
    {
      String message = failure.getMessage();
      if (failure instanceof SecurityException || message != null && message.contains("Access denied")) //$NON-NLS-1$
      {
        return true;
      }

      failure = failure.getCause();
    }

    return false;
  }

  /**
   * Captures a direct REST response without starting an HTTP server.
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
      return output.toString(StandardCharsets.UTF_8);
    }
  }

  /**
   * Sends a commit delegation signal with a caller-selected forwarded identity.
   *
   * @author Eike Stepper
   */
  private static final class SpoofedCommitDelegationRequest extends CommitDelegationRequest
  {
    private final CDOBranch branch;

    private final String forwardedUserID;

    private SpoofedCommitDelegationRequest(CDOClientProtocol protocol, InternalCDOCommitContext context, String forwardedUserID)
    {
      super(protocol, context);
      branch = context.getBranch();
      this.forwardedUserID = forwardedUserID;
    }

    @Override
    protected void requestingTransactionInfo(CDODataOutput out) throws IOException
    {
      out.writeCDOBranch(branch);
      out.writeString(forwardedUserID);
    }
  }

  /**
   * Records the sender identity, permission projection identities, and retained user references observed during commits.
   *
   * @author Eike Stepper
   */
  private static final class TrackingPermissionManager implements IPermissionManager
  {
    private final IPermissionManager delegate;

    private final EClass productClass;

    private final long initialCommitTimeStamp;

    private final ConcurrentMap<String, AtomicInteger> retained = new ConcurrentHashMap<>();

    private final ConcurrentMap<String, AtomicInteger> released = new ConcurrentHashMap<>();

    private final Set<String> projectedUserIDs = ConcurrentHashMap.newKeySet();

    private final ConcurrentMap<String, CDOPermission> projectedPermissions = new ConcurrentHashMap<>();

    private volatile InternalSession senderSession;

    private TrackingPermissionManager(IPermissionManager delegate, EClass productClass, long initialCommitTimeStamp)
    {
      this.delegate = delegate;
      this.productClass = productClass;
      this.initialCommitTimeStamp = initialCommitTimeStamp;
    }

    @Override
    @Deprecated
    public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
    {
      return delegate.getPermission(revision, securityContext, userID);
    }

    @Override
    public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession session)
    {
      String userID = session.getUserID();
      CDOPermission permission = delegate.getPermission(revision, securityContext, session);
      if (userID != null && productClass.equals(revision.getEClass()) && revision.getTimeStamp() > initialCommitTimeStamp)
      {
        projectedUserIDs.add(userID);
        projectedPermissions.put(userID, permission);
      }

      return permission;
    }

    @Override
    public boolean hasAnyRule(ISession session, Set<? extends Object> rules)
    {
      return delegate.hasAnyRule(session, rules);
    }

    @Override
    public void validateUserID(String userID)
    {
      delegate.validateUserID(userID);
    }

    @Override
    public void authorizeCommitDelegation(ISession session, String userID)
    {
      senderSession = (InternalSession)session;
      delegate.authorizeCommitDelegation(session, userID);
    }

    @Override
    public void retainUserID(String userID)
    {
      delegate.retainUserID(userID);
      retained.computeIfAbsent(userID, key -> new AtomicInteger()).incrementAndGet();
    }

    @Override
    public void releaseUserID(String userID)
    {
      delegate.releaseUserID(userID);
      released.computeIfAbsent(userID, key -> new AtomicInteger()).incrementAndGet();
    }

    private int getRetainCount(String userID)
    {
      AtomicInteger count = retained.get(userID);
      return count == null ? 0 : count.get();
    }

    private int getReleaseCount(String userID)
    {
      AtomicInteger count = released.get(userID);
      return count == null ? 0 : count.get();
    }

    private int getActiveRetentions()
    {
      int count = 0;
      for (String userID : retained.keySet())
      {
        count += getRetainCount(userID) - getReleaseCount(userID);
      }

      return count;
    }
  }
}
