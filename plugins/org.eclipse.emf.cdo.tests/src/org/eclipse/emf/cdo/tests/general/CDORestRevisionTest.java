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

import static org.junit.Assume.assumeFalse;

import org.eclipse.emf.cdo.CDOObjectReference;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchPoint;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDExternal;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.model.CDOClassifierRef;
import org.eclipse.emf.cdo.common.model.CDOPackageUnit;
import org.eclipse.emf.cdo.common.model.EMFUtil;
import org.eclipse.emf.cdo.common.protocol.CDOProtocolConstants;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevision;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDOFeatureDelta;
import org.eclipse.emf.cdo.common.security.CDOPermission;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.eresource.CDOResourceFolder;
import org.eclipse.emf.cdo.eresource.CDOResourceNode;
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
import org.eclipse.emf.cdo.server.internal.rest.ChangeDocument;
import org.eclipse.emf.cdo.server.internal.rest.MergeApplicationPlanner;
import org.eclipse.emf.cdo.server.internal.rest.RestWorkBudget;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticationException;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestRequest;
import org.eclipse.emf.cdo.server.rest.CDORestResponse;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.session.CDOSessionInvalidationEvent;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranch;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager;
import org.eclipse.emf.cdo.spi.common.branch.InternalCDOBranchManager.BranchLoader;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevisionDelta;
import org.eclipse.emf.cdo.spi.server.InternalCommitContext;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.InternalSession;
import org.eclipse.emf.cdo.spi.server.InternalSessionManager;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.config.IRepositoryConfig;
import org.eclipse.emf.cdo.tests.model1.Address;
import org.eclipse.emf.cdo.tests.model1.Category;
import org.eclipse.emf.cdo.tests.model1.Company;
import org.eclipse.emf.cdo.tests.model1.Customer;
import org.eclipse.emf.cdo.tests.model1.OrderDetail;
import org.eclipse.emf.cdo.tests.model1.Product1;
import org.eclipse.emf.cdo.tests.model1.PurchaseOrder;
import org.eclipse.emf.cdo.tests.model1.SalesOrder;
import org.eclipse.emf.cdo.tests.model1.Supplier;
import org.eclipse.emf.cdo.tests.model1.VAT;
import org.eclipse.emf.cdo.tests.model2.NotUnsettable;
import org.eclipse.emf.cdo.tests.model3.File;
import org.eclipse.emf.cdo.tests.model3.Image;
import org.eclipse.emf.cdo.tests.model3.MultiLob;
import org.eclipse.emf.cdo.tests.model4.RefSingleNonContained;
import org.eclipse.emf.cdo.tests.model4.SingleNonContainedElement;
import org.eclipse.emf.cdo.tests.model6.ContainmentObject;
import org.eclipse.emf.cdo.tests.model6.EmptyStringDefaultUnsettable;
import org.eclipse.emf.cdo.tests.model6.HasNillableAttribute;
import org.eclipse.emf.cdo.tests.model6.MyEnum;
import org.eclipse.emf.cdo.tests.model6.MyEnumListUnsettable;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;
import org.eclipse.emf.cdo.util.ObjectNotFoundException;
import org.eclipse.emf.cdo.view.CDOQuery;

import org.eclipse.net4j.util.HexUtil;
import org.eclipse.net4j.util.event.IEvent;
import org.eclipse.net4j.util.event.IListener;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;
import org.eclipse.net4j.util.om.monitor.OMMonitor;

import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EGenericType;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.impl.EPackageRegistryImpl;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

  public void testNativeRepositoryQueries() throws Exception
  {
    CDOSession session = openSession();
    CDOTransaction view = session.openTransaction();

    try
    {
      CDOResource queryResource = view.createResource(getResourcePath("/rest-query-interop")); //$NON-NLS-1$
      Supplier supplier = getModel1Factory().createSupplier();
      PurchaseOrder purchaseOrder = getModel1Factory().createPurchaseOrder();
      Address address = getModel1Factory().createAddress();
      Company company = getModel1Factory().createCompany();
      Customer customer = getModel1Factory().createCustomer();
      supplier.getPurchaseOrders().add(purchaseOrder);
      queryResource.getContents().add(supplier);
      queryResource.getContents().add(purchaseOrder);
      queryResource.getContents().add(address);
      queryResource.getContents().add(company);
      queryResource.getContents().add(customer);
      view.commit();

      List<CDOResourceNode> resources = view.queryResources(null, null, false);
      String resourceQuery = "{\"name\":null,\"exactMatch\":false}"; //$NON-NLS-1$
      TestResponse resourceResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/resources", resourceQuery, "application/json"); //$NON-NLS-1$
      assertEquals(resourceResponse.body(), 200, resourceResponse.status);
      List<String> resourceIDs = readQueryResultIDs(resourceResponse.body());
      assertEquals(resources.size(), resourceIDs.size());

      for (CDOResourceNode resource : resources)
      {
        assertTrue(resourceIDs.contains(idString(resource.cdoID())));
      }

      EPackage modelPackage = supplier.eClass().getEPackage();
      EClass supplierType = supplier.eClass();
      List<? extends EObject> objects = view.queryInstances(supplierType);
      assertNotNull(objects);
      String instanceQuery = "{\"namespaceURI\":\"" + modelPackage.getNsURI() //$NON-NLS-1$
          + "\",\"classifier\":\"" + supplierType.getName() + "\"}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse instanceResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/instances", instanceQuery, "application/json"); //$NON-NLS-1$
      assertEquals(instanceResponse.body(), 200, instanceResponse.status);
      List<String> instanceIDs = readQueryResultIDs(instanceResponse.body());
      assertEquals(instanceResponse.body(), objects.size(), instanceIDs.size());
      assertTrue(instanceIDs.contains(idString(CDOUtil.getCDOObject(supplier).cdoID())));

      TestResponse graphInstanceResponse = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/queries/instances", //$NON-NLS-1$
          "includeGraph=true&metadata=identity", instanceQuery, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(graphInstanceResponse.body(), 200, graphInstanceResponse.status);
      Map<String, Object> queryDocument = readJSONDocument(graphInstanceResponse.body());
      Map<?, ?> queryGraph = (Map<?, ?>)queryDocument.get("graph"); //$NON-NLS-1$
      Map<String, Object> regularDocument = readJSONDocument(invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" //$NON-NLS-1$
          + idString(CDOUtil.getCDOObject(supplier).cdoID()), "metadata=identity", null, null).body()); //$NON-NLS-1$
      Map<?, ?> queryObject = null;
      for (Object value : (List<?>)queryGraph.get("$objects")) //$NON-NLS-1$
      {
        if (value instanceof Map<?, ?> && idString(CDOUtil.getCDOObject(supplier).cdoID()).equals(((Map<?, ?>)value).get("$id"))) //$NON-NLS-1$
        {
          queryObject = (Map<?, ?>)value;
          break;
        }
      }

      assertNotNull(queryObject);
      Map<?, ?> regularObject = (Map<?, ?>)((List<?>)regularDocument.get("$objects")).get(0); //$NON-NLS-1$
      assertEquals(regularObject.get("$type"), queryObject.get("$type")); //$NON-NLS-1$
      assertEquals(regularObject.get("$meta"), queryObject.get("$meta")); //$NON-NLS-1$
      assertEquals(regularObject.get("$features"), queryObject.get("$features")); //$NON-NLS-1$

      EClass addressType = getModel1Package().getAddress();
      List<? extends EObject> nativeAddressInstances = view.queryInstances(addressType);
      Set<String> nativeAddressIDs = new HashSet<>();
      Set<String> nativeExactAddressIDs = new HashSet<>();

      for (EObject object : nativeAddressInstances)
      {
        String id = idString(CDOUtil.getCDOObject(object).cdoID());
        nativeAddressIDs.add(id);
        if (object.eClass() == addressType)
        {
          nativeExactAddressIDs.add(id);
        }
      }

      assertTrue(nativeAddressIDs.size() > nativeExactAddressIDs.size());
      String subtypeQuery = "{\"namespaceURI\":\"" + modelPackage.getNsURI() //$NON-NLS-1$
          + "\",\"classifier\":\"Address\",\"exact\":false}"; //$NON-NLS-1$
      TestResponse subtypeResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/instances", subtypeQuery, "application/json"); //$NON-NLS-1$
      assertEquals(subtypeResponse.body(), 200, subtypeResponse.status);
      assertEquals(nativeAddressIDs, new HashSet<>(readQueryResultIDs(subtypeResponse.body())));

      String exactQuery = "{\"namespaceURI\":\"" + modelPackage.getNsURI() //$NON-NLS-1$
          + "\",\"classifier\":\"Address\",\"exact\":true}"; //$NON-NLS-1$
      TestResponse exactResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/instances", exactQuery, "application/json"); //$NON-NLS-1$
      assertEquals(exactResponse.body(), 200, exactResponse.status);
      assertEquals(nativeExactAddressIDs, new HashSet<>(readQueryResultIDs(exactResponse.body())));

      List<CDOObjectReference> nativeReferences = view.queryXRefs(CDOUtil.getCDOObject(supplier));
      assertEquals(1, nativeReferences.size());
      EClass sourceType = nativeReferences.get(0).getSourceReference().getEContainingClass();
      String sourceFeature = nativeReferences.get(0).getSourceReference().getName();
      String xrefsQuery = "{\"targets\":[{\"$ref\":\"" + idString(CDOUtil.getCDOObject(supplier).cdoID()) //$NON-NLS-1$
          + "\"}],\"sourceReferences\":[{\"declaredBy\":{\"package\":\"" + sourceType.getEPackage().getNsURI() + "\",\"name\":\"" //$NON-NLS-1$ //$NON-NLS-2$
          + sourceType.getName() + "\"},\"name\":\"" + sourceFeature + "\"}]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse xrefsResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/xrefs", xrefsQuery, "application/json"); //$NON-NLS-1$
      assertEquals(xrefsResponse.body(), 200, xrefsResponse.status);
      List<String> sourceIDs = readXRefSourceIDs(xrefsResponse.body());
      assertEquals(nativeReferences.size(), sourceIDs.size());
      assertEquals(idString(nativeReferences.get(0).getSourceObject().cdoID()), sourceIDs.get(0));

      String mismatchedTargetQuery = "{\"targets\":[{\"$ref\":\"" + idString(CDOUtil.getCDOObject(supplier).cdoID()) //$NON-NLS-1$
          + "\",\"namespaceURI\":\"" + modelPackage.getNsURI() + "\",\"classifier\":\"PurchaseOrder\"}]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse mismatchResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/xrefs", mismatchedTargetQuery, //$NON-NLS-1$
          "application/json"); //$NON-NLS-1$
      assertEquals(mismatchResponse.body(), 400, mismatchResponse.status);
      assertEquals("target-type-mismatch", readStringField(mismatchResponse.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
    }
    finally
    {
      LifecycleUtil.deactivate(view);
      LifecycleUtil.deactivate(session);
    }
  }

  public void testNativeQueryCandidateAndAuthorizedResultLimits() throws Exception
  {
    CDOSession session = openSession();
    int supplierCount;
    int purchaseOrderCount;
    CDOID deniedSupplierID;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      int suppliersBefore = transaction.queryInstances(getModel1Package().getSupplier()).size();
      int purchaseOrdersBefore = transaction.queryInstances(getModel1Package().getPurchaseOrder()).size();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-query-limit")); //$NON-NLS-1$
      Supplier deniedSupplier = null;

      for (int i = 0; i < 3; i++)
      {
        Supplier supplier = getModel1Factory().createSupplier();

        if (i == 0)
        {
          deniedSupplier = supplier;
        }

        resource.getContents().add(supplier);
      }

      resource.getContents().add(getModel1Factory().createPurchaseOrder());

      transaction.commit();
      supplierCount = transaction.queryInstances(getModel1Package().getSupplier()).size();
      purchaseOrderCount = transaction.queryInstances(getModel1Package().getPurchaseOrder()).size();
      deniedSupplierID = CDOUtil.getCDOObject(deniedSupplier).cdoID();
      assertEquals(suppliersBefore + 3, supplierCount);
      assertEquals(purchaseOrdersBefore + 1, purchaseOrderCount);
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }

    String body = "{\"namespaceURI\":\"" + getModel1Package().getNsURI() + "\",\"classifier\":\"Supplier\"}"; //$NON-NLS-1$ //$NON-NLS-2$
    CDORestConfiguration candidateConfiguration = new CDORestConfiguration();
    candidateConfiguration.setMaxQueryCandidates(1);
    candidateConfiguration.setMaxQueryResults(10);
    CDORestService candidateLimitedService = new CDORestService(Map.of("test", getRepository()), candidateConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(candidateLimitedService);
      TestResponse response = invoke(candidateLimitedService, "POST", "/api/cdo/v1/repositories/test/queries/instances", body, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(response.body(), 200, response.status);
      assertEquals(1, readQueryResultIDs(response.body()).size());
      assertTrue(response.body(), readBooleanField(response.body(), "truncated")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(candidateLimitedService);
    }

    int authorizedSupplierCount = supplierCount - 1;
    assertTrue(authorizedSupplierCount > 1);
    InternalSessionManager sessionManager = getRepository().getSessionManager();
    IPermissionManager previousPermissionManager = sessionManager.getPermissionManager();

    CDORestRepositoryProvider queryProvider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String alias)
      {
        return "test".equals(alias) ? CDORestRevisionTest.this.getRepository() : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "test".equals(alias) ? (request, repository) -> "query-reader" : null; //$NON-NLS-1$ //$NON-NLS-2$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    Map<String, List<String>> queryHeaders = Map.of("Authorization", List.of("Bearer query-reader")); //$NON-NLS-1$ //$NON-NLS-2$

    IPermissionManager permissionManager = new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        return deniedSupplierID.equals(revision.getID()) ? CDOPermission.NONE : CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession permissionSession)
      {
        return getPermission(revision, securityContext, permissionSession.getUserID());
      }

      @Override
      public void validateUserID(String userID)
      {
      }

      @Override
      public boolean hasAnyRule(ISession permissionSession, Set<? extends Object> rules)
      {
        return false;
      }
    };

    sessionManager.setPermissionManager(permissionManager);

    try
    {
      CDORestConfiguration resultConfiguration = new CDORestConfiguration();
      resultConfiguration.setMaxQueryCandidates(supplierCount);
      resultConfiguration.setMaxQueryResults(1);
      CDORestService resultLimitedService = new CDORestService(queryProvider, resultConfiguration);

      try
      {
        LifecycleUtil.activate(resultLimitedService);
        TestResponse response = invokeWithQueryAndHeaders(resultLimitedService, "POST", "/api/cdo/v1/repositories/test/queries/instances", null, body, //$NON-NLS-1$
            "application/json", queryHeaders); //$NON-NLS-1$
        assertEquals(response.body(), 200, response.status);
        List<String> resultIDs = readQueryResultIDs(response.body());
        assertEquals(1, resultIDs.size());
        assertFalse(resultIDs.contains(idString(deniedSupplierID)));
        assertTrue(readBooleanField(response.body(), "truncated")); //$NON-NLS-1$
      }
      finally
      {
        LifecycleUtil.deactivate(resultLimitedService);
      }

      CDORestConfiguration exactLimitConfiguration = new CDORestConfiguration();
      exactLimitConfiguration.setMaxQueryCandidates(supplierCount);
      exactLimitConfiguration.setMaxQueryResults(authorizedSupplierCount);
      CDORestService exactLimitService = new CDORestService(queryProvider, exactLimitConfiguration);

      try
      {
        LifecycleUtil.activate(exactLimitService);

        TestResponse exactLimitResponse = invokeWithQueryAndHeaders(exactLimitService, "POST", "/api/cdo/v1/repositories/test/queries/instances", null, body, //$NON-NLS-1$
            "application/json", queryHeaders); //$NON-NLS-1$
        assertEquals(exactLimitResponse.body(), 200, exactLimitResponse.status);
        List<String> exactResultIDs = readQueryResultIDs(exactLimitResponse.body());
        assertEquals(authorizedSupplierCount, exactResultIDs.size());
        assertFalse(exactResultIDs.contains(idString(deniedSupplierID)));
        assertFalse(exactLimitResponse.body(), readBooleanField(exactLimitResponse.body(), "truncated")); //$NON-NLS-1$
      }
      finally
      {
        LifecycleUtil.deactivate(exactLimitService);
      }
    }
    finally
    {
      sessionManager.setPermissionManager(previousPermissionManager);
    }
  }

  public void testConcurrentLargeObjectCommitsSurviveStageExpiration() throws Exception
  {
    byte[] content = "rest-concurrent-expiring-lob".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    CDOSession session = openSession();
    CDOID firstImageID;
    CDOID secondImageID;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-concurrent-lob")); //$NON-NLS-1$
      Image firstImage = getModel3Factory().createImage();
      firstImage.setData(session.newBlob("first".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      resource.getContents().add(firstImage);
      Image secondImage = getModel3Factory().createImage();
      secondImage.setData(session.newBlob("second".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      resource.getContents().add(secondImage);
      transaction.commit();
      firstImageID = CDOUtil.getCDOObject(firstImage).cdoID();
      secondImageID = CDOUtil.getCDOObject(secondImage).cdoID();
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }

    Map<String, IRepository> repositories = new HashMap<>();
    repositories.put("test", getRepository()); //$NON-NLS-1$
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setLobStagingTimeoutMillis(1000);
    CDORestService concurrentService = new CDORestService(repositories, configuration);
    LifecycleUtil.activate(concurrentService);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try
    {
      TestResponse upload = invokeBytes(concurrentService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", content, "application/octet-stream"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(upload.body(), 201, upload.status);
      String lob = upload.body();
      String firstBody = batch(List.of(setRawOperation(idString(firstImageID), "data", lob))); //$NON-NLS-1$
      String secondBody = batch(List.of(setRawOperation(idString(secondImageID), "data", lob))); //$NON-NLS-1$
      CountDownLatch bothReading = new CountDownLatch(2);
      CountDownLatch release = new CountDownLatch(1);
      BlockingInputStream firstInput = new BlockingInputStream(firstBody.getBytes(StandardCharsets.UTF_8), bothReading, release);
      BlockingInputStream secondInput = new BlockingInputStream(secondBody.getBytes(StandardCharsets.UTF_8), bothReading, release);
      Future<TestResponse> firstCommit = executor.submit(() -> invokeBlockingCommit(concurrentService, firstInput));
      Future<TestResponse> secondCommit = executor.submit(() -> invokeBlockingCommit(concurrentService, secondInput));
      assertTrue("Both commits must acquire their request bodies", bothReading.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      Thread.sleep(1500);
      release.countDown();
      TestResponse firstResult = firstCommit.get(10, TimeUnit.SECONDS);
      TestResponse secondResult = secondCommit.get(10, TimeUnit.SECONDS);
      assertEquals(firstResult.body(), 200, firstResult.status);
      assertEquals(secondResult.body(), 200, secondResult.status);

      String lobID = readLOBID(lob);
      CDOSession verificationSession = openSession();

      try
      {
        CDOTransaction verification = verificationSession.openTransaction();
        Image first = (Image)CDOUtil.getEObject(verification.getObject(firstImageID));
        Image second = (Image)CDOUtil.getEObject(verification.getObject(secondImageID));
        assertTrue(Arrays.equals(content, first.getData().getBytes()));
        assertTrue(Arrays.equals(content, second.getData().getBytes()));
        assertEquals(lobID, HexUtil.bytesToHex(first.getData().getID()));
        assertEquals(lobID, HexUtil.bytesToHex(second.getData().getID()));
        verification.close();
      }
      finally
      {
        closeSession(verificationSession);
      }

    }
    finally
    {
      executor.shutdownNow();
      LifecycleUtil.deactivate(concurrentService);
    }
  }

  public void testLargeObjectDownloadUsesCurrentPermissionContext() throws Exception
  {
    CDOSession session = openSession();
    CDOID imageID;
    int imageVersion;
    long oldRevisionTime;
    long restrictionTime;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-lob-permission")); //$NON-NLS-1$
      Image image = getModel3Factory().createImage();
      image.setData(session.newBlob("permission-context-lob".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      resource.getContents().add(image);
      transaction.commit();
      imageID = CDOUtil.getCDOObject(image).cdoID();
      CDORevision imageRevision = CDOUtil.getCDOObject(image).cdoRevision();
      imageVersion = imageRevision.getVersion();
      oldRevisionTime = imageRevision.getTimeStamp();

      transaction.createResource(getResourcePath("/rest-lob-permission-advance")); //$NON-NLS-1$
      restrictionTime = transaction.commit().getTimeStamp();
      transaction.close();
    }
    finally
    {
      closeSession(session);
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
        if (imageID.equals(revision.getID())
            && (securityContext.getTimeStamp() == CDOBranchPoint.UNSPECIFIED_DATE || securityContext.getTimeStamp() >= restrictionTime))
        {
          return CDOPermission.NONE;
        }

        return CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession permissionSession)
      {
        return getPermission(revision, securityContext, permissionSession.getUserID());
      }

      @Override
      public boolean hasAnyRule(ISession permissionSession, Set<? extends Object> rules)
      {
        return false;
      }
    };

    sessionManager.setPermissionManager(permissionManager);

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
        return "test".equals(alias) ? (request, addressedRepository) -> "lob-reader" : null; //$NON-NLS-1$ //$NON-NLS-2$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    CDORestService permissionService = new CDORestService(provider);

    try
    {
      LifecycleUtil.activate(permissionService);
      String lobPath = "/api/cdo/v1/repositories/test/objects/" + idString(imageID) + "/lobs/data"; //$NON-NLS-1$
      Map<String, List<String>> headers = Map.of("Authorization", List.of("Bearer lob-reader")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse currentDownload = invokeWithQueryAndHeaders(permissionService, "GET", lobPath, "branch=MAIN", null, null, headers); //$NON-NLS-1$
      assertEquals(currentDownload.body(), 403, currentDownload.status);

      TestResponse historicalDownload = invokeWithQueryAndHeaders(permissionService, "GET", lobPath, "branch=MAIN&timestamp=" + oldRevisionTime, null, null, //$NON-NLS-1$
          headers);

      if (getRepository().isSupportingAudits())
      {
        assertEquals(historicalDownload.body(), 200, historicalDownload.status);
        assertEquals("permission-context-lob", historicalDownload.body()); //$NON-NLS-1$
      }
      else
      {
        assertEquals(historicalDownload.body(), 501, historicalDownload.status);
        assertTrue(historicalDownload.body().contains("auditing-unavailable")); //$NON-NLS-1$
      }

      TestResponse exactHistoricalDownload = invokeWithQueryAndHeaders(permissionService, "GET", lobPath, "branch=MAIN&version=" + imageVersion, null, null, //$NON-NLS-1$
          headers);

      if (getRepository().isSupportingAudits())
      {
        assertEquals(exactHistoricalDownload.body(), 200, exactHistoricalDownload.status);
        assertEquals("permission-context-lob", exactHistoricalDownload.body()); //$NON-NLS-1$
      }
      else
      {
        assertEquals(exactHistoricalDownload.body(), 501, exactHistoricalDownload.status);
        assertTrue(exactHistoricalDownload.body().contains("auditing-unsupported")); //$NON-NLS-1$
      }

      assertTrue(oldRevisionTime < restrictionTime);
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(permissionService);
      sessionManager.setPermissionManager(previousPermissionManager);

      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testRepositoryInformation() throws Exception
  {
    TestResponse response = invoke(service(), "GET", "/api/cdo/v1/repositories/test", null, null); //$NON-NLS-1$
    assertEquals(response.body(), 200, response.status);
    Map<String, Object> repositoryInfo = readJSONDocument(response.body());
    assertEquals("test", repositoryInfo.get("lookupName")); //$NON-NLS-1$
    assertTrue(repositoryInfo.get("uuid") instanceof String);
    assertEquals(getRepository().getName(), repositoryInfo.get("repositoryName")); //$NON-NLS-1$
    assertTrue(repositoryInfo.get("creationTimestamp") instanceof Number);
    assertTrue(repositoryInfo.get("objectIdTypes") instanceof List<?>);
    assertTrue(repositoryInfo.get("storeType") instanceof String);
    assertTrue(repositoryInfo.get("nativeAuthentication") instanceof Boolean);
    assertTrue(repositoryInfo.get("auditing") instanceof Boolean);
    assertTrue(repositoryInfo.get("branching") instanceof Boolean);
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestConsolidatedSelectorsMetadataAndCommitIdentities() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    long headTimestamp;
    int featureBranchID;
    String featureBranchPath;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-consolidated-identities")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("consolidation"); //$NON-NLS-1$
      resource.getContents().add(customer);
      CDOCommitInfo commit = transaction.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      headTimestamp = commit.getTimeStamp();
      transaction.close();

      CDOBranch featureBranch = session.getBranchManager().getMainBranch().createBranch(getBranchName("rest-consolidated-feature"), headTimestamp); //$NON-NLS-1$
      featureBranchID = featureBranch.getID();
      featureBranchPath = featureBranch.getPathName();
    }
    finally
    {
      closeSession(session);
    }

    String objectPath = "/api/cdo/v1/repositories/test/objects/" + idString(customerID); //$NON-NLS-1$
    TestResponse legacyGraph = invokeWithQuery(service(), "GET", objectPath, "branch=MAIN&metadata=identity", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse idGraph = invokeWithQuery(service(), "GET", objectPath, "branchId=0&metadata=identity", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse pathGraph = invokeWithQuery(service(), "GET", objectPath, "branchPath=MAIN&metadata=identity", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(legacyGraph.body(), 200, legacyGraph.status);
    assertEquals(idGraph.body(), 200, idGraph.status);
    assertEquals(pathGraph.body(), 200, pathGraph.status);

    Map<String, Object> legacyDocument = readJSONDocument(legacyGraph.body());
    Map<String, Object> idDocument = readJSONDocument(idGraph.body());
    Map<String, Object> pathDocument = readJSONDocument(pathGraph.body());
    assertEquals(((Map<?, ?>)legacyDocument.get("$snapshot")).get("branchPoint"), ((Map<?, ?>)idDocument.get("$snapshot")).get("branchPoint")); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(((Map<?, ?>)legacyDocument.get("$snapshot")).get("branchPoint"), ((Map<?, ?>)pathDocument.get("$snapshot")).get("branchPoint")); //$NON-NLS-1$ //$NON-NLS-2$

    @SuppressWarnings("unchecked")
    Map<String, Object> legacyObject = (Map<String, Object>)((List<?>)legacyDocument.get("$objects")).get(0); //$NON-NLS-1$
    @SuppressWarnings("unchecked")
    Map<String, Object> identity = (Map<String, Object>)((Map<?, ?>)legacyObject.get("$meta")).get("identity"); //$NON-NLS-1$
    assertEquals(idString(customerID), identity.get("objectId")); //$NON-NLS-1$
    assertEquals(headTimestamp, ((Number)((Map<?, ?>)identity.get("branchPoint")).get("timestamp")).longValue()); //$NON-NLS-1$

    Map<String, Object> defaultDocument = readJSONDocument(invoke(service(), "GET", objectPath, null, null).body()); //$NON-NLS-1$
    Map<?, ?> defaultMeta = (Map<?, ?>)((Map<?, ?>)((List<?>)defaultDocument.get("$objects")).get(0)).get("$meta"); //$NON-NLS-1$
    assertTrue(defaultMeta.containsKey("version")); //$NON-NLS-1$
    assertFalse(defaultMeta.containsKey("identity")); //$NON-NLS-1$

    Map<String, Object> noneDocument = readJSONDocument(invokeWithQuery(service(), "GET", objectPath, "metadata=none", null, null).body()); //$NON-NLS-1$ //$NON-NLS-2$
    assertFalse(((Map<?, ?>)((List<?>)noneDocument.get("$objects")).get(0)).containsKey("$meta")); //$NON-NLS-1$

    Map<String, Object> allDocument = readJSONDocument(invokeWithQuery(service(), "GET", objectPath, "metadata=all", null, null).body()); //$NON-NLS-1$ //$NON-NLS-2$
    Map<?, ?> allMeta = (Map<?, ?>)((Map<?, ?>)((List<?>)allDocument.get("$objects")).get(0)).get("$meta"); //$NON-NLS-1$
    assertTrue(allMeta.containsKey("identity")); //$NON-NLS-1$
    assertTrue(allMeta.containsKey("permission")); //$NON-NLS-1$

    TestResponse historicalHead = invokeWithQuery(service(), "GET", objectPath, "branchPath=MAIN&timestamp=" + headTimestamp, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(historicalHead.body(), 200, historicalHead.status);

    TestResponse ambiguous = invokeWithQuery(service(), "GET", objectPath, "branch=MAIN&branchId=0", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(ambiguous.body(), 400, ambiguous.status);
    assertEquals("ambiguous-branch-selector", readStringField(ambiguous.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$

    String operation = setOperation(idString(customerID), "name", "canonical commit by id"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse branchIDCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", "branchId=" + featureBranchID, //$NON-NLS-1$ //$NON-NLS-2$
        batch(List.of(operation)), "application/json"); //$NON-NLS-1$
    assertEquals(branchIDCommit.body(), 200, branchIDCommit.status);
    Map<String, Object> branchIDDocument = readJSONDocument(branchIDCommit.body());
    Map<?, ?> branchIDPoint = (Map<?, ?>)branchIDDocument.get("branchPoint"); //$NON-NLS-1$
    Map<?, ?> branchID = (Map<?, ?>)branchIDPoint.get("branch"); //$NON-NLS-1$
    assertEquals(featureBranchID, ((Number)branchID.get("id")).intValue()); //$NON-NLS-1$
    assertEquals(featureBranchPath, branchID.get("path")); //$NON-NLS-1$
    assertEquals(branchIDDocument.get("branch"), branchID.get("path")); //$NON-NLS-1$
    assertEquals(branchIDDocument.get("timestamp"), branchIDPoint.get("timestamp")); //$NON-NLS-1$
    Map<?, ?> branchIDRevision = (Map<?, ?>)((List<?>)branchIDDocument.get("revisions")).get(0); //$NON-NLS-1$
    assertEquals(branchIDRevision.get("id"), branchIDRevision.get("objectId")); //$NON-NLS-1$
    assertEquals(branchIDRevision.get("branch"), ((Map<?, ?>)((Map<?, ?>)branchIDRevision.get("branchPoint")).get("branch")).get("path")); //$NON-NLS-1$

    operation = setOperation(idString(customerID), "name", "canonical commit by path"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse branchPathCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", "branchPath=" + encode(featureBranchPath), //$NON-NLS-1$ //$NON-NLS-2$
        batch(List.of(operation)), "application/json"); //$NON-NLS-1$
    assertEquals(branchPathCommit.body(), 200, branchPathCommit.status);
    Map<String, Object> branchPathDocument = readJSONDocument(branchPathCommit.body());
    Map<?, ?> branchPathPoint = (Map<?, ?>)branchPathDocument.get("branchPoint"); //$NON-NLS-1$
    Map<?, ?> branchPathBranch = (Map<?, ?>)branchPathPoint.get("branch"); //$NON-NLS-1$
    assertEquals(featureBranchID, ((Number)branchPathBranch.get("id")).intValue()); //$NON-NLS-1$
    assertEquals(featureBranchPath, branchPathBranch.get("path")); //$NON-NLS-1$
    assertEquals(branchPathDocument.get("branch"), branchPathBranch.get("path")); //$NON-NLS-1$
    assertEquals(branchPathDocument.get("timestamp"), branchPathPoint.get("timestamp")); //$NON-NLS-1$

    TestResponse repositoryList = invoke(service(), "GET", "/api/cdo/v1/repositories", null, null); //$NON-NLS-1$
    assertEquals(repositoryList.body(), 200, repositoryList.status);
    Map<?, ?> repositoryEntry = null;
    for (Object entry : (List<?>)readJSONDocument(repositoryList.body()).get("repositories")) //$NON-NLS-1$
    {
      if (entry instanceof Map<?, ?> && "test".equals(((Map<?, ?>)entry).get("lookupName"))) //$NON-NLS-1$ //$NON-NLS-2$
      {
        repositoryEntry = (Map<?, ?>)entry;
        break;
      }
    }

    assertNotNull(repositoryEntry);
    assertEquals(repositoryEntry.get("lookupName"), repositoryEntry.get("name")); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(repositoryEntry.get("repositoryName"), repositoryEntry.get("repository")); //$NON-NLS-1$ //$NON-NLS-2$
  }

  public void testRestHistoricalTimestampAtHead() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    long headTimestamp;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-historical-head")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("historical-head"); //$NON-NLS-1$
      resource.getContents().add(customer);
      CDOCommitInfo commit = transaction.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      headTimestamp = commit.getTimeStamp();
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }

    String objectPath = "/api/cdo/v1/repositories/test/objects/" + idString(customerID); //$NON-NLS-1$
    TestResponse historicalHead = invokeWithQuery(service(), "GET", objectPath, "branchPath=MAIN&timestamp=" + headTimestamp, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    if (getRepositoryConfig().supportingAudits())
    {
      assertEquals(historicalHead.body(), 200, historicalHead.status);
    }
    else
    {
      assertEquals(historicalHead.body(), 501, historicalHead.status);
      assertEquals("auditing-unavailable", readStringField(historicalHead.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
    }
  }

  public void testMergeRequestRejectsInvalidExplicitValues() throws Exception
  {
    String mergePath = "/api/cdo/v1/repositories/test/merges/resolve"; //$NON-NLS-1$
    String coordinates = "\"source\":{\"branch\":{\"path\":\"MAIN\"},\"timestamp\":0}," //$NON-NLS-1$
        + "\"target\":{\"branch\":{\"path\":\"MAIN\"},\"timestamp\":0}"; //$NON-NLS-1$

    TestResponse nonStringBaseMode = invoke(service(), "POST", mergePath, "{" + coordinates + ",\"baseMode\":1}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(nonStringBaseMode.body(), 400, nonStringBaseMode.status);
    assertEquals("invalid-merge-base-mode", readStringField(nonStringBaseMode.body(), "code")); //$NON-NLS-1$

    TestResponse nullBaseMode = invoke(service(), "POST", mergePath, "{" + coordinates + ",\"baseMode\":null}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(nullBaseMode.body(), 400, nullBaseMode.status);
    assertEquals("invalid-merge-base-mode", readStringField(nullBaseMode.body(), "code")); //$NON-NLS-1$

    TestResponse unknownProperty = invoke(service(), "POST", mergePath, "{" + coordinates + ",\"unexpected\":true}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(unknownProperty.body(), 400, unknownProperty.status);
    assertEquals("invalid-merge-request", readStringField(unknownProperty.body(), "code")); //$NON-NLS-1$
  }

  public void testBranchDiscovery() throws Exception
  {
    TestResponse branches = invoke(service(), "GET", "/api/cdo/v1/repositories/test/branches", null, null); //$NON-NLS-1$
    assertEquals(branches.body(), 200, branches.status);
    Map<String, Object> branchesDocument = readJSONDocument(branches.body());
    assertTrue(branchesDocument.containsKey("branches")); //$NON-NLS-1$
    List<?> branchEntries = (List<?>)branchesDocument.get("branches"); //$NON-NLS-1$
    assertEquals("MAIN", ((Map<?, ?>)branchEntries.get(0)).get("path")); //$NON-NLS-1$

    TestResponse mainBranch = invoke(service(), "GET", "/api/cdo/v1/repositories/test/branches/by-id/0", null, null); //$NON-NLS-1$
    assertEquals(mainBranch.body(), 200, mainBranch.status);
    Map<String, Object> mainBranchDocument = readJSONDocument(mainBranch.body());
    assertEquals(Boolean.TRUE, mainBranchDocument.get("main")); //$NON-NLS-1$
    assertEquals("HEAD", mainBranchDocument.get("head")); //$NON-NLS-1$

    TestResponse tags = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/tags", "branchPath=MAIN&limit=5", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(tags.body(), 200, tags.status);
    assertTrue(readJSONDocument(tags.body()).containsKey("tags")); //$NON-NLS-1$

    TestResponse adminOperation = invoke(service(), "POST", "/api/cdo/v1/repositories/test/branches", //$NON-NLS-1$
        "{\"name\":\"rest-branch\",\"baseBranch\":\"MAIN\",\"baseTimestamp\":0}", "application/json"); //$NON-NLS-1$
    assertEquals(adminOperation.body(), 403, adminOperation.status);
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testTagListUsesStructuredResponse() throws Exception
  {
    TestResponse response = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/tags", "branchPath=MAIN&limit=100", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(response.body(), 200, response.status);
    Map<String, Object> tagList = readJSONDocument(response.body());
    assertTrue(tagList.get("tags") instanceof List<?>); //$NON-NLS-1$
    assertTrue(tagList.get("total") instanceof Number); //$NON-NLS-1$
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testBranchEnumerationPagesWithoutSkippingBranches() throws Exception
  {
    CDOSession session = openSession();

    try
    {
      CDOBranch mainBranch = session.getBranchManager().getMainBranch();
      CDOBranch deletedFirst = mainBranch.createBranch(getBranchName("rest-page-deleted-a")); //$NON-NLS-1$
      CDOBranch deletedSecond = mainBranch.createBranch(getBranchName("rest-page-deleted-b")); //$NON-NLS-1$
      CDOBranch live = mainBranch.createBranch(getBranchName("rest-page-live-a")); //$NON-NLS-1$
      mainBranch.createBranch(getBranchName("rest-page-live-b")); //$NON-NLS-1$
      deletedFirst.delete(null);
      deletedSecond.delete(null);

      Set<Integer> expectedIDs = new HashSet<>();
      expectedIDs.add(CDOBranch.MAIN_BRANCH_ID);
      session.getBranchManager().getBranches(1, 0, branch -> expectedIDs.add(branch.getID()));
      assertFalse(expectedIDs.contains(deletedFirst.getID()));
      assertFalse(expectedIDs.contains(deletedSecond.getID()));
      assertTrue(expectedIDs.contains(live.getID()));

      TestResponse emptyPage = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/branches", //$NON-NLS-1$
          "fromId=" + deletedFirst.getID() + "&limit=2", null, null); //$NON-NLS-1$
      assertEquals(emptyPage.body(), 200, emptyPage.status);
      Map<String, Object> emptyPageDocument = readJSONDocument(emptyPage.body());
      assertEquals(List.of(), emptyPageDocument.get("branches")); //$NON-NLS-1$
      assertEquals(live.getID(), ((Number)emptyPageDocument.get("nextFromId")).longValue()); //$NON-NLS-1$

      Set<Integer> actualIDs = new HashSet<>();
      int fromID = 0;
      int pageCount = 0;

      while (true)
      {
        TestResponse page = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/branches", //$NON-NLS-1$
            "fromId=" + fromID + "&limit=2", null, null); //$NON-NLS-1$
        assertEquals(page.body(), 200, page.status);

        Matcher branchIDs = Pattern
            .compile("\\{\\\"id\\\"\\s*:\\s*(\\d+),\\\"name\\\"\\s*:\\s*\\\"[^\\\"]*\\\",\\\"path\\\"\\s*:\\s*\\\"[^\\\"]*\\\",\\\"main\\\"") //$NON-NLS-1$
            .matcher(page.body());
        while (branchIDs.find())
        {
          assertTrue("Branch was returned more than once: " + branchIDs.group(1), //$NON-NLS-1$
              actualIDs.add(Integer.valueOf(branchIDs.group(1))));
        }

        Matcher next = Pattern.compile("\\\"nextFromId\\\"\\s*:\\s*(\\d+)").matcher(page.body()); //$NON-NLS-1$
        if (!next.find())
        {
          break;
        }

        int nextFromID = Integer.parseInt(next.group(1));
        assertTrue("Branch page cursor did not advance", nextFromID > fromID); //$NON-NLS-1$
        fromID = nextFromID;
        assertTrue("Branch pagination did not terminate", ++pageCount < 10000); //$NON-NLS-1$
      }

      assertEquals(expectedIDs, actualIDs);

      TestResponse maximumIDPage = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/branches", //$NON-NLS-1$
          "fromId=" + Integer.MAX_VALUE + "&limit=2", null, null); //$NON-NLS-1$
      assertEquals(maximumIDPage.body(), 200, maximumIDPage.status);
      assertFalse(maximumIDPage.body().contains("nextFromId")); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testNativeBranchIDRangeBoundariesAndLocalBranches() throws Exception
  {
    CDOSession session = openSession();

    try
    {
      InternalCDOBranchManager branchManager = (InternalCDOBranchManager)session.getBranchManager();
      InternalCDOBranch mainBranch = branchManager.getMainBranch();
      CDOBranch first = mainBranch.createBranch(getBranchName("rest-range-a")); //$NON-NLS-1$
      CDOBranch second = mainBranch.createBranch(getBranchName("rest-range-b")); //$NON-NLS-1$

      Set<Integer> exactRange = new HashSet<>();
      int exactCount = branchManager.getBranches(first.getID(), first.getID(), branch -> exactRange.add(branch.getID()));
      assertEquals(1, exactCount);
      assertEquals(Set.of(first.getID()), exactRange);

      Set<Integer> openEndedRange = new HashSet<>();
      int openEndedCount = branchManager.getBranches(second.getID(), 0, branch -> openEndedRange.add(branch.getID()));
      assertTrue(openEndedCount >= 1);
      assertTrue(openEndedRange.contains(second.getID()));

      Set<Integer> reversedRange = new HashSet<>();
      assertEquals(0, branchManager.getBranches(second.getID(), first.getID(), branch -> reversedRange.add(branch.getID())));
      assertTrue(reversedRange.isEmpty());

      InternalCDOBranch localBranch = branchManager.createBranch(BranchLoader.NEW_LOCAL_BRANCH, getBranchName("rest-range-local"), mainBranch, 0);
      Set<Integer> localRange = new HashSet<>();
      int localCount = branchManager.getBranches(localBranch.getID(), localBranch.getID(), branch -> localRange.add(branch.getID()));
      assertEquals(1, localCount);
      assertEquals(Set.of(localBranch.getID()), localRange);
    }
    finally
    {
      closeSession(session);
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
  public void testAuthenticatedAdministrationFailsClosedWithoutNativeOperationAuthorization() throws Exception
  {
    IRepository repository = getRepository();
    assumeFalse("This test requires a repository without native operation authorizers", repository.isAuthorizingOperations()); //$NON-NLS-1$

    CDORestAuthenticator authenticator = (request, addressedRepository) -> "rest-admin-test-user"; //$NON-NLS-1$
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

    CDORestService authenticatedService = new CDORestService(provider);
    LifecycleUtil.activate(authenticatedService);

    try
    {
      Map<String, List<String>> headers = Map.of("Authorization", List.of("Bearer test-token")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse createBranch = invokeWithHeaders(authenticatedService, "POST", "/api/cdo/v1/repositories/test/branches", //$NON-NLS-1$
          "{\"name\":\"rest-admin-denied\",\"baseBranch\":\"MAIN\",\"baseTimestamp\":0}", "application/json", headers); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(createBranch.body(), 403, createBranch.status);

      TestResponse createTag = invokeWithHeaders(authenticatedService, "POST", "/api/cdo/v1/repositories/test/tags", //$NON-NLS-1$
          "{\"name\":\"rest-admin-denied\",\"branch\":{\"path\":\"MAIN\"},\"timestamp\":0}", "application/json", headers); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(createTag.body(), 403, createTag.status);
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(authenticatedService);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  public void testReadOnlySchemaRegistry() throws Exception
  {
    CDOSession session = openSession();

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-schema")); //$NON-NLS-1$
      resource.getContents().add(getModel1Factory().createCustomer());
      resource.getContents().add(getModel2Factory().createSpecialPurchaseOrder());
      transaction.commit();
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }

    String nsURI = getModel1Package().getNsURI();
    String encodedNsURI = URLEncoder.encode(nsURI, StandardCharsets.UTF_8);
    TestResponse packageUnits = invoke(service(), "GET", "/api/cdo/v1/repositories/test/schema/package-units", null, null); //$NON-NLS-1$
    assertEquals(packageUnits.body(), 200, packageUnits.status);
    assertTrue(packageUnits.body().contains("\"packageUnits\"")); //$NON-NLS-1$
    assertTrue(packageUnits.body().contains("\"timestamp\":")); //$NON-NLS-1$
    assertFalse(packageUnits.body().contains("\"timeStamp\":")); //$NON-NLS-1$

    TestResponse packages = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/schema/packages", "nsURI=" + encodedNsURI, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(packages.body(), 200, packages.status);
    assertTrue(packages.body().contains("\"nsURI\":\"" + nsURI + "\"")); //$NON-NLS-1$
    assertTrue(packages.body(), packages.body().contains("\"name\":\"Customer\"")); //$NON-NLS-1$

    TestResponse ecore = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/schema/package-units/ecore", "nsURI=" + encodedNsURI, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(ecore.body(), 200, ecore.status);
    assertTrue(ecore.headers.get("Content-Type").startsWith("application/ecore+xml")); //$NON-NLS-1$
    assertTrue(ecore.body().contains(nsURI));

    CDOPackageUnit unit = getRepository().getPackageRegistry().getPackageUnit(nsURI);
    EPackage topLevelPackage = unit.getTopLevelPackageInfo().getEPackage(true);
    Resource originalResource = topLevelPackage.eResource();
    EObject originalContainer = topLevelPackage.eContainer();
    ResourceSet independentResourceSet = new ResourceSetImpl();
    independentResourceSet.setPackageRegistry(new EPackageRegistryImpl());
    independentResourceSet.getPackageRegistry().put(EcorePackage.eNS_URI, EcorePackage.eINSTANCE);

    for (CDOPackageUnit packageUnit : getRepository().getPackageRegistry().getPackageUnits())
    {
      String topLevelURI = packageUnit.getID();
      if (EcorePackage.eNS_URI.equals(topLevelURI))
      {
        continue;
      }

      TestResponse unitEcore = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/schema/package-units/ecore", //$NON-NLS-1$
          "nsURI=" + URLEncoder.encode(topLevelURI, StandardCharsets.UTF_8), null, null); //$NON-NLS-1$
      assertEquals(unitEcore.body(), 200, unitEcore.status);
      EPackage importedPackage = EMFUtil.createEPackage(topLevelURI, unitEcore.body().getBytes(StandardCharsets.UTF_8), independentResourceSet, false);
      independentResourceSet.getPackageRegistry().put(importedPackage.getNsURI(), importedPackage);
    }

    EcoreUtil.resolveAll(independentResourceSet);
    EPackage importedTopLevelPackage = independentResourceSet.getPackageRegistry().getEPackage(unit.getID());
    assertNotNull(importedTopLevelPackage);
    assertEquals(unit.getPackageInfos().length, countPackages(importedTopLevelPackage));

    EPackage importedModel1 = independentResourceSet.getPackageRegistry().getEPackage(getModel1Package().getNsURI());
    EPackage importedModel2 = independentResourceSet.getPackageRegistry().getEPackage(getModel2Package().getNsURI());
    assertNotNull(importedModel1);
    assertNotNull(importedModel2);
    EClass importedPurchaseOrder = (EClass)importedModel1.getEClassifier("PurchaseOrder"); //$NON-NLS-1$
    EClass importedSpecialPurchaseOrder = (EClass)importedModel2.getEClassifier("SpecialPurchaseOrder"); //$NON-NLS-1$
    assertTrue(importedSpecialPurchaseOrder.getESuperTypes().contains(importedPurchaseOrder));
    assertSame(importedModel1.getEClassifier("Address"), importedSpecialPurchaseOrder.getEStructuralFeature("shippingAddress").getEType()); //$NON-NLS-1$ //$NON-NLS-2$
    assertSame(originalResource, topLevelPackage.eResource());
    assertSame(originalContainer, topLevelPackage.eContainer());

    for (CDOPackageUnit packageUnit : getRepository().getPackageRegistry().getPackageUnits())
    {
      EPackage importedPackage = independentResourceSet.getPackageRegistry().getEPackage(packageUnit.getID());
      if (importedPackage == null)
      {
        continue;
      }

      for (TreeIterator<EObject> it = importedPackage.eAllContents(); it.hasNext();)
      {
        EObject element = it.next();
        for (EObject reference : element.eCrossReferences())
        {
          assertFalse("Unresolved Ecore cross-reference " + reference, reference.eIsProxy()); //$NON-NLS-1$
        }
      }
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_EXTERNAL_REFS)
  public void testExternalReferenceWithOppositeRoundTripsWithoutDereferencing() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID orderID;

    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-external-reference")); //$NON-NLS-1$
      SalesOrder order = getModel1Factory().createSalesOrder();
      resource.getContents().add(order);
      transaction.commit();
      orderID = CDOUtil.getCDOObject(order).cdoID();
      transaction.close();
    }
    finally
    {
      closeSession(setupSession);
    }

    String uri = "https://example.org/models/customer#customer-42"; //$NON-NLS-1$
    String operation = "{\"op\":\"set\",\"object\":\"" + idString(orderID) + "\",\"feature\":\"customer\",\"value\":{\"$uri\":\"" + uri //$NON-NLS-1$
        + "\"}}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"operations\":[" + operation + "]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    CDOSession verificationSession = openSession();

    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDORevision orderRevision = verificationSession.getRevisionManager().request().getRevision(orderID, verification.getBranch().getHead());
      CDOIDExternal externalID = (CDOIDExternal)orderRevision.data().get(getModel1Package().getSalesOrder_Customer(), 0);
      assertEquals(uri, externalID.getURI());

      TestResponse graph = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(orderID), null, null); //$NON-NLS-1$
      assertEquals(graph.body(), 200, graph.status);
      assertTrue(graph.body().contains("\"$uri\":\"" + uri + "\"")); //$NON-NLS-1$ //$NON-NLS-2$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }

    CDOSession nativeSession = openSession();
    CDOID nativeOrderID;
    String nativeURI;

    try
    {
      CDOTransaction transaction = nativeSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-external-reference-native")); //$NON-NLS-1$
      SalesOrder order = getModel1Factory().createSalesOrder();
      Customer customer = getModel1Factory().createCustomer();
      Resource externalResource = new ResourceImpl(URI.createURI("urn:cdo-rest-external-native")); //$NON-NLS-1$
      transaction.getResourceSet().getResources().add(externalResource);
      externalResource.getContents().add(customer);
      order.setCustomer(customer);
      resource.getContents().add(order);
      nativeURI = EcoreUtil.getURI(customer).toString();
      transaction.commit();
      nativeOrderID = CDOUtil.getCDOObject(order).cdoID();
      transaction.close();
    }
    finally
    {
      closeSession(nativeSession);
    }

    TestResponse nativeGraph = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(nativeOrderID), null, null); //$NON-NLS-1$
    assertEquals(nativeGraph.body(), 200, nativeGraph.status);
    assertTrue(nativeGraph.body().contains("\"$uri\":\"" + nativeURI + "\"")); //$NON-NLS-1$ //$NON-NLS-2$

    CDOSession xrefsSession = openSession();

    try
    {
      CDOTransaction transaction = xrefsSession.openTransaction();
      CDOIDExternal targetID = CDOIDUtil.createExternal(nativeURI);
      String nativeQueryString = "e" + targetID.toURIFragment() + "|" + new CDOClassifierRef(getModel1Package().getCustomer()).getURI(); //$NON-NLS-1$
      CDOQuery nativeQuery = transaction.createQuery(CDOProtocolConstants.QUERY_LANGUAGE_XREFS, nativeQueryString);
      List<CDOObjectReference> nativeReferences = nativeQuery.getResult(CDOObjectReference.class);
      assertEquals(1, nativeReferences.size());

      EClass sourceType = nativeReferences.get(0).getSourceReference().getEContainingClass();
      String sourceFeature = nativeReferences.get(0).getSourceReference().getName();
      String xrefsBody = "{\"targets\":[{\"$uri\":\"" + nativeURI + "\",\"namespaceURI\":\"" //$NON-NLS-1$ //$NON-NLS-2$
          + getModel1Package().getNsURI() + "\",\"classifier\":\"Customer\"}],\"sourceReferences\":[{\"declaredBy\":{\"package\":\"" //$NON-NLS-1$
          + sourceType.getEPackage().getNsURI() + "\",\"name\":\"" + sourceType.getName() + "\"},\"name\":\"" //$NON-NLS-1$ //$NON-NLS-2$
          + sourceFeature + "\"}]}"; //$NON-NLS-1$
      TestResponse xrefsResponse = invoke(service(), "POST", "/api/cdo/v1/repositories/test/queries/xrefs", xrefsBody, "application/json"); //$NON-NLS-1$
      assertEquals(xrefsResponse.body(), 200, xrefsResponse.status);
      List<String> sourceIDs = readXRefSourceIDs(xrefsResponse.body());
      assertEquals(nativeReferences.size(), sourceIDs.size());
      assertEquals(idString(nativeOrderID), sourceIDs.get(0));
      transaction.close();
    }
    finally
    {
      closeSession(xrefsSession);
    }
  }

  public void testLargeObjectGraphValuesExposeOnlyMetadata() throws Exception
  {
    byte[] content = "rest-large-object-content-\u0000\u00e9-\ud83d\ude03".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    String text = "rest-large-object-text-\u00e9-\ud83d\ude03"; //$NON-NLS-1$
    CDOSession session = openSession();
    CDOID imageID;
    CDOID fileID;
    CDOID multiLobID;
    int imageVersion;
    String lobID;
    String clobID;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-large-object")); //$NON-NLS-1$
      Image image = getModel3Factory().createImage();
      image.setData(session.newBlob(content));
      resource.getContents().add(image);
      File file = getModel3Factory().createFile();
      file.setName("large-object-text.txt"); //$NON-NLS-1$
      file.setData(session.newClob(text));
      resource.getContents().add(file);
      MultiLob multiLob = getModel3Factory().createMultiLob();
      multiLob.setName("multiple large objects"); //$NON-NLS-1$
      multiLob.getBlobs().add(session.newBlob("first multi blob".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      multiLob.getBlobs().add(session.newBlob("second multi blob".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      multiLob.getClobs().add(session.newClob("multi clob \ud83d\ude03")); //$NON-NLS-1$
      resource.getContents().add(multiLob);
      lobID = HexUtil.bytesToHex(image.getData().getID());
      clobID = HexUtil.bytesToHex(file.getData().getID());
      transaction.commit();
      imageID = CDOUtil.getCDOObject(image).cdoID();
      fileID = CDOUtil.getCDOObject(file).cdoID();
      multiLobID = CDOUtil.getCDOObject(multiLob).cdoID();
      imageVersion = session.getRevisionManager().request().getRevision(imageID, transaction.getBranch().getHead()).getVersion();
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }

    TestResponse response = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(imageID), null, null); //$NON-NLS-1$
    assertEquals(response.body(), 200, response.status);
    assertTrue(response.body(), response.body().contains("\"$lob\"")); //$NON-NLS-1$
    assertTrue(response.body().contains("\"kind\":\"blob\"")); //$NON-NLS-1$
    assertTrue(response.body().contains("\"id\":\"" + lobID + "\"")); //$NON-NLS-1$
    assertTrue(response.body().contains("\"size\":" + content.length)); //$NON-NLS-1$
    assertFalse(response.body().contains(HexUtil.bytesToHex(content)));

    TestResponse blobDownload = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(imageID) + "/lobs/data", //$NON-NLS-1$
        null, null);
    assertEquals(blobDownload.body(), 200, blobDownload.status);
    assertEquals(Long.toString(content.length), blobDownload.headers.get("Content-Length")); //$NON-NLS-1$
    assertEquals(Long.toString(content.length), blobDownload.headers.get("X-CDO-LOB-Size")); //$NON-NLS-1$
    assertTrue(Arrays.equals(content, blobDownload.bytes()));

    TestResponse textResponse = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(fileID), null, null); //$NON-NLS-1$
    assertEquals(textResponse.body(), 200, textResponse.status);
    assertTrue(textResponse.body().contains("\"kind\":\"clob\"")); //$NON-NLS-1$
    assertTrue(textResponse.body().contains("\"id\":\"" + clobID + "\"")); //$NON-NLS-1$
    assertTrue(textResponse.body().contains("\"size\":" + text.length())); //$NON-NLS-1$
    assertFalse(textResponse.body().contains(text));

    TestResponse clobDownload = invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(fileID) + "/lobs/data", //$NON-NLS-1$
        null, null);
    assertEquals(clobDownload.body(), 200, clobDownload.status);
    assertEquals(text, clobDownload.body());
    assertEquals(Integer.toString(text.length()), clobDownload.headers.get("X-CDO-LOB-Size")); //$NON-NLS-1$
    assertFalse(clobDownload.headers.containsKey("Content-Length")); //$NON-NLS-1$

    TestResponse historicalBlobDownload = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(imageID) + "/lobs/data", //$NON-NLS-1$
        "branch=MAIN&version=" + imageVersion, null, null); //$NON-NLS-1$

    if (getRepository().isSupportingAudits())
    {
      assertEquals(historicalBlobDownload.body(), 200, historicalBlobDownload.status);
      assertTrue(Arrays.equals(content, historicalBlobDownload.bytes()));
    }
    else
    {
      assertEquals(historicalBlobDownload.body(), 501, historicalBlobDownload.status);
      assertTrue(historicalBlobDownload.body().contains("auditing-unsupported")); //$NON-NLS-1$
    }

    TestResponse multiBlobDownload = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(multiLobID) + "/lobs/blobs", //$NON-NLS-1$
        "branch=MAIN&index=1", null, null); //$NON-NLS-1$
    assertEquals(multiBlobDownload.body(), 200, multiBlobDownload.status);
    assertTrue(Arrays.equals("second multi blob".getBytes(StandardCharsets.UTF_8), multiBlobDownload.bytes())); //$NON-NLS-1$
    TestResponse multiClobDownload = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(multiLobID) + "/lobs/clobs", //$NON-NLS-1$
        "branch=MAIN&index=0", null, null); //$NON-NLS-1$
    assertEquals(multiClobDownload.body(), 200, multiClobDownload.status);
    assertEquals("multi clob \ud83d\ude03", multiClobDownload.body()); //$NON-NLS-1$
    assertEquals(400, invoke(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(multiLobID) + "/lobs/blobs", null, null).status); //$NON-NLS-1$
    assertEquals(404, invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(multiLobID) + "/lobs/blobs", //$NON-NLS-1$
        "index=99", null, null).status); //$NON-NLS-1$
    assertEquals(400, invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/objects/" + idString(imageID) + "/lobs/data", //$NON-NLS-1$
        "index=0", null, null).status); //$NON-NLS-1$

    byte[] uploadedBlob = new byte[2 * 1024 * 1024];

    for (int i = 0; i < uploadedBlob.length; i++)
    {
      uploadedBlob[i] = (byte)(i * 31);
    }

    TestResponse blobUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", uploadedBlob, "application/octet-stream"); //$NON-NLS-1$
    assertEquals(blobUpload.body(), 201, blobUpload.status);
    TestResponse duplicateBlobUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", uploadedBlob, //$NON-NLS-1$
        "application/octet-stream");
    assertEquals(duplicateBlobUpload.body(), 201, duplicateBlobUpload.status);
    assertEquals(readLOBID(blobUpload.body()), readLOBID(duplicateBlobUpload.body()));

    TestResponse emptyBlobUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[0], "application/octet-stream"); //$NON-NLS-1$
    assertEquals(emptyBlobUpload.body(), 201, emptyBlobUpload.status);
    assertTrue(emptyBlobUpload.body().contains("\"size\":0")); //$NON-NLS-1$

    byte[] stalePayload = "stale-upload-content".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    TestResponse staleUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", stalePayload, "application/octet-stream"); //$NON-NLS-1$
    String staleBatch = "{\"expectedVersions\":{\"" + idString(imageID) + "\":2147483647},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
        + setRawOperation(idString(imageID), "data", staleUpload.body()) + "]}"; //$NON-NLS-1$
    TestResponse staleCommit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", staleBatch, "application/json"); //$NON-NLS-1$
    assertEquals(staleCommit.body(), 409, staleCommit.status);
    TestResponse consumedStaleUpload = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        batch(List.of(setRawOperation(idString(imageID), "data", staleUpload.body()))), "application/json"); //$NON-NLS-1$
    assertEquals(consumedStaleUpload.body(), 403, consumedStaleUpload.status);

    String uploadedText = "REST \u03bb\u00e9 \ud83d\ude03"; //$NON-NLS-1$
    TestResponse clobUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/clob", //$NON-NLS-1$
        uploadedText.getBytes(StandardCharsets.UTF_8), "text/plain; charset=utf-8"); //$NON-NLS-1$
    assertEquals(clobUpload.body(), 201, clobUpload.status);

    TestResponse emptyClobUpload = invokeBytes(service(), "POST", "/api/cdo/v1/repositories/test/commits/lobs/clob", new byte[0], //$NON-NLS-1$
        "text/plain; charset=utf-8"); //$NON-NLS-1$
    assertEquals(emptyClobUpload.body(), 201, emptyClobUpload.status);
    assertTrue(emptyClobUpload.body().contains("\"size\":0")); //$NON-NLS-1$

    String wrongKindReference = blobUpload.body().replace("\"kind\":\"blob\"", "\"kind\":\"clob\""); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse invalidLobType = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        batch(List.of(setRawOperation(idString(imageID), "data", wrongKindReference))), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(invalidLobType.body(), 422, invalidLobType.status);

    TestResponse digestOnlyDownload = invoke(service(), "GET", "/api/cdo/v1/repositories/test/commits/lobs/" + readLOBID(blobUpload.body()), null, null); //$NON-NLS-1$
    assertEquals(405, digestOnlyDownload.status);

    String uploadBatch = batch(List.of(setRawOperation(idString(imageID), "data", blobUpload.body()), //$NON-NLS-1$
        setRawOperation(idString(fileID), "data", clobUpload.body()))); //$NON-NLS-1$
    TestResponse committed = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", uploadBatch, "application/json"); //$NON-NLS-1$
    assertEquals(committed.body(), 200, committed.status);

    String removeMultiLobValue = "{\"op\":\"remove\",\"object\":" + jsonString(idString(multiLobID)) //$NON-NLS-1$
        + ",\"feature\":\"blobs\",\"index\":0}"; //$NON-NLS-1$
    TestResponse removedMultiLobValue = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        batch(List.of(removeMultiLobValue)), "application/json"); //$NON-NLS-1$
    assertEquals(removedMultiLobValue.body(), 200, removedMultiLobValue.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction();
      Image verifiedImage = (Image)CDOUtil.getEObject(verify.getObject(imageID));
      File verifiedFile = (File)CDOUtil.getEObject(verify.getObject(fileID));
      MultiLob verifiedMultiLob = (MultiLob)CDOUtil.getEObject(verify.getObject(multiLobID));
      assertTrue(Arrays.equals(uploadedBlob, verifiedImage.getData().getBytes()));
      assertEquals(readLOBID(blobUpload.body()), HexUtil.bytesToHex(verifiedImage.getData().getID()));
      assertEquals(uploadedText, verifiedFile.getData().getString());
      assertEquals(readLOBID(clobUpload.body()), HexUtil.bytesToHex(verifiedFile.getData().getID()));
      assertEquals(1, verifiedMultiLob.getBlobs().size());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  public void testLargeObjectUploadLimit() throws Exception
  {
    CDORestService limitedService = createLobLimitService(1, CDORestConfiguration.UNLIMITED);

    try
    {
      TestResponse response = invokeBytes(limitedService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[2], //$NON-NLS-1$
          "application/octet-stream"); //$NON-NLS-1$
      assertEquals(response.body(), 413, response.status);
      assertEquals("lob-upload-limit", readStringField(response.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
    }
    finally
    {
      LifecycleUtil.deactivate(limitedService);
    }
  }

  public void testLargeObjectStagedAggregateLimit() throws Exception
  {
    CDORestService limitedService = createLobLimitService(CDORestConfiguration.UNLIMITED, 1);

    try
    {
      TestResponse first = invokeBytes(limitedService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[] { 1 }, //$NON-NLS-1$
          "application/octet-stream"); //$NON-NLS-1$
      assertEquals(first.body(), 201, first.status);

      TestResponse second = invokeBytes(limitedService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[] { 2 }, //$NON-NLS-1$
          "application/octet-stream"); //$NON-NLS-1$
      assertEquals(second.body(), 413, second.status);
      assertEquals("lob-staging-limit", readStringField(second.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
    }
    finally
    {
      LifecycleUtil.deactivate(limitedService);
    }
  }

  public void testRepeatedLargeObjectStorageLimitFailuresDoNotExhaustBudget() throws Exception
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setMaxLobStorageBytes(4);
    CDORestService limitedService = new CDORestService(Map.of("test", getRepository()), configuration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(limitedService);

      for (int i = 0; i < 3; i++)
      {
        TestResponse rejected = invokeBytes(limitedService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[5], //$NON-NLS-1$
            "application/octet-stream"); //$NON-NLS-1$
        assertEquals(rejected.body(), 413, rejected.status);
        assertEquals("lob-storage-limit", readStringField(rejected.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
      }

      TestResponse accepted = invokeBytes(limitedService, "POST", "/api/cdo/v1/repositories/test/commits/lobs/blob", new byte[] { 1 }, //$NON-NLS-1$
          "application/octet-stream"); //$NON-NLS-1$
      assertEquals(accepted.body(), 201, accepted.status);
    }
    finally
    {
      LifecycleUtil.deactivate(limitedService);
    }
  }

  public void testBoundedCommitHistory() throws Exception
  {
    CDOSession session = openSession();
    List<Long> timestamps = new ArrayList<>();

    try
    {
      for (int i = 0; i < 4; i++)
      {
        CDOTransaction transaction = session.openTransaction();
        transaction.createResource(getResourcePath("/rest-commit-history-" + i)); //$NON-NLS-1$
        transaction.setCommitComment("rest-history-" + i); //$NON-NLS-1$
        transaction.commit();
        timestamps.add(Long.valueOf(getRepository().getCommitInfoManager().getLastCommit()));
        transaction.close();
      }
    }
    finally
    {
      closeSession(session);
    }

    long commitTime = timestamps.get(timestamps.size() - 1).longValue();
    TestResponse history = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", "branchPath=MAIN&limit=2", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(history.body(), 200, history.status);
    Map<String, Object> historyDocument = readJSONDocument(history.body());
    Map<?, ?> historyBranch = (Map<?, ?>)historyDocument.get("branch"); //$NON-NLS-1$
    assertEquals("MAIN", historyBranch.get("path")); //$NON-NLS-1$
    List<?> historyCommits = (List<?>)historyDocument.get("commits"); //$NON-NLS-1$
    Map<?, ?> latestCommit = (Map<?, ?>)historyCommits.get(0);
    Map<?, ?> latestBranchPoint = (Map<?, ?>)latestCommit.get("branchPoint"); //$NON-NLS-1$
    assertEquals(Long.valueOf(commitTime), Long.valueOf(((Number)latestBranchPoint.get("timestamp")).longValue())); //$NON-NLS-1$
    assertEquals("rest-history-3", latestCommit.get("comment")); //$NON-NLS-1$
    Map<?, ?> latestBranch = (Map<?, ?>)latestBranchPoint.get("branch"); //$NON-NLS-1$
    assertEquals("MAIN", latestBranch.get("path")); //$NON-NLS-1$
    List<Long> firstPage = getCommitTimestamps(history.body());
    assertEquals(List.of(timestamps.get(3), timestamps.get(2)), firstPage);
    long nextBefore = readLongField(history.body(), "nextBefore"); //$NON-NLS-1$

    TestResponse secondPage = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=MAIN&from=" + timestamps.get(0) + "&before=" + nextBefore + "&limit=2", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(secondPage.body(), 200, secondPage.status);
    assertEquals(List.of(timestamps.get(1), timestamps.get(0)), getCommitTimestamps(secondPage.body()));
    assertFalse(readJSONDocument(secondPage.body()).containsKey("nextBefore")); //$NON-NLS-1$

    TestResponse fromPage = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=MAIN&from=" + timestamps.get(1) + "&limit=2", null, null); //$NON-NLS-1$
    assertEquals(fromPage.body(), 200, fromPage.status);
    assertEquals(List.of(timestamps.get(3), timestamps.get(2)), getCommitTimestamps(fromPage.body()));
    long fromNextBefore = readLongField(fromPage.body(), "nextBefore"); //$NON-NLS-1$
    TestResponse fromLastPage = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=MAIN&from=" + timestamps.get(1) + "&before=" + fromNextBefore + "&limit=2", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(fromLastPage.body(), 200, fromLastPage.status);
    assertEquals(List.of(timestamps.get(1)), getCommitTimestamps(fromLastPage.body()));
    assertFalse(readJSONDocument(fromLastPage.body()).containsKey("nextBefore")); //$NON-NLS-1$

    TestResponse commit = invoke(service(), "GET", "/api/cdo/v1/repositories/test/commits/" + commitTime, null, null); //$NON-NLS-1$
    assertEquals(commit.body(), 200, commit.status);
    Map<String, Object> commitDocument = readJSONDocument(commit.body());
    Map<?, ?> commitPoint = (Map<?, ?>)commitDocument.get("branchPoint"); //$NON-NLS-1$
    assertEquals(Long.valueOf(commitTime), Long.valueOf(((Number)commitPoint.get("timestamp")).longValue())); //$NON-NLS-1$
    assertEquals("rest-history-3", commitDocument.get("comment")); //$NON-NLS-1$
    assertTrue(commitDocument.containsKey("previousBranchPoint")); //$NON-NLS-1$
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testObjectRevisionHistoryAndComparisonCommit() throws Exception
  {
    assertTrue(getRepository().isSupportingAudits());
    assertTrue(getRepository().isSupportingBranches());

    CDOSession session = openSession();
    CDOID customerID;
    CDOBranch reviewBranch;
    CDOBranch applyBranch;
    CDORevision firstRevision;
    CDORevision originRevision;
    CDORevision destinationRevision;

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-object-revision-comparison")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("Origin name"); //$NON-NLS-1$
      resource.getContents().add(customer);
      transaction.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      firstRevision = session.getRevisionManager().request().getRevision(customerID, transaction.getBranch().getHead());
      customer.setName("Origin name v2"); //$NON-NLS-1$
      transaction.commit();
      originRevision = session.getRevisionManager().request().getRevision(customerID, transaction.getBranch().getHead());
      reviewBranch = transaction.getBranch().createBranch(getBranchName("rest-object-comparison"), originRevision.getTimeStamp()); //$NON-NLS-1$
      transaction.close();

      CDOTransaction review = session.openTransaction(reviewBranch);
      Customer changedCustomer = (Customer)CDOUtil.getEObject(review.getObject(customerID));
      changedCustomer.setName("Destination name"); //$NON-NLS-1$
      review.commit();
      destinationRevision = session.getRevisionManager().request().getRevision(customerID, reviewBranch.getHead());
      review.close();
      applyBranch = session.getBranchManager().getMainBranch().createBranch(getBranchName("rest-object-apply"), originRevision.getTimeStamp()); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String objectPath = "/api/cdo/v1/repositories/test/objects/" + idString(customerID); //$NON-NLS-1$
    TestResponse history = invokeWithQuery(service(), "GET", objectPath + "/history", //$NON-NLS-1$
        "branchPath=" + encode(reviewBranch.getPathName()) + "&limit=1", null, null); //$NON-NLS-1$
    assertEquals(history.body(), 200, history.status);
    List<Map<String, Object>> firstHistoryPage = readRevisionEntries(history.body());
    assertEquals(1, firstHistoryPage.size());
    assertEquals(reviewBranch.getPathName(), readRevisionBranchPath(firstHistoryPage.get(0)));
    assertEquals(Integer.valueOf(destinationRevision.getVersion()), readRevisionVersion(firstHistoryPage.get(0)));
    assertEquals(reviewBranch.getPathName(), readSelectedBranchPath(firstHistoryPage.get(0)));
    assertTrue(readBooleanField(history.body(), "hasMore")); //$NON-NLS-1$
    String historyCursor = readStringField(history.body(), "nextCursor"); //$NON-NLS-1$

    TestResponse secondHistoryPage = invokeWithQuery(service(), "GET", objectPath + "/history", //$NON-NLS-1$
        "branchPath=" + encode(reviewBranch.getPathName()) + "&limit=1&cursor=" + encode(historyCursor), null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(secondHistoryPage.body(), 200, secondHistoryPage.status);
    List<Map<String, Object>> secondEntries = readRevisionEntries(secondHistoryPage.body());
    assertEquals(1, secondEntries.size());
    assertEquals("MAIN", readRevisionBranchPath(secondEntries.get(0))); //$NON-NLS-1$
    assertEquals(Integer.valueOf(originRevision.getVersion()), readRevisionVersion(secondEntries.get(0)));
    assertEquals(reviewBranch.getPathName(), readSelectedBranchPath(secondEntries.get(0)));
    assertTrue(readBooleanField(secondHistoryPage.body(), "hasMore")); //$NON-NLS-1$

    TestResponse thirdHistoryPage = invokeWithQuery(service(), "GET", objectPath + "/history", //$NON-NLS-1$
        "branchPath=" + encode(reviewBranch.getPathName()) + "&limit=1&cursor=" + encode(readStringField(secondHistoryPage.body(), "nextCursor")), //$NON-NLS-1$ //$NON-NLS-2$
        null, null);
    assertEquals(thirdHistoryPage.body(), 200, thirdHistoryPage.status);
    Map<String, Object> historyDocument = readJSONDocument(thirdHistoryPage.body());
    Map<?, ?> selectedBranch = (Map<?, ?>)historyDocument.get("branch"); //$NON-NLS-1$
    assertEquals(reviewBranch.getPathName(), selectedBranch.get("path")); //$NON-NLS-1$
    assertTrue(historyDocument.get("hasMore") instanceof Boolean); //$NON-NLS-1$
    List<Map<String, Object>> thirdEntries = readRevisionEntries(thirdHistoryPage.body());
    assertEquals(1, thirdEntries.size());
    assertEquals("MAIN", readRevisionBranchPath(thirdEntries.get(0))); //$NON-NLS-1$
    assertEquals(Integer.valueOf(firstRevision.getVersion()), readRevisionVersion(thirdEntries.get(0)));
    assertFalse(readBooleanField(thirdHistoryPage.body(), "hasMore")); //$NON-NLS-1$

    TestResponse originGraph = invokeWithQuery(service(), "GET", objectPath, //$NON-NLS-1$
        "branchPath=MAIN&timestamp=" + originRevision.getTimeStamp() + "&metadata=all", null, null); //$NON-NLS-1$
    assertEquals(originGraph.body(), 200, originGraph.status);
    assertTrue(originGraph.body().contains("Origin name")); //$NON-NLS-1$

    TestResponse destinationGraph = invokeWithQuery(service(), "GET", objectPath, //$NON-NLS-1$
        "branchPath=" + encode(reviewBranch.getPathName()) + "&timestamp=" + destinationRevision.getTimeStamp() + "&metadata=all", null, null); //$NON-NLS-1$
    assertEquals(destinationGraph.body(), 200, destinationGraph.status);
    assertTrue(destinationGraph.body().contains("Destination name")); //$NON-NLS-1$

    String comparisonQuery = "originBranchPath=MAIN&originVersion=" + originRevision.getVersion() + "&destinationBranchPath="
        + encode(reviewBranch.getPathName()) + "&destinationVersion=" + destinationRevision.getVersion(); //$NON-NLS-1$
    TestResponse comparison = invokeWithQuery(service(), "GET", objectPath + "/compare", comparisonQuery, null, null); //$NON-NLS-1$
    assertEquals(comparison.body(), 200, comparison.status);
    assertTrue(readBooleanField(comparison.body(), "executable")); //$NON-NLS-1$
    Map<String, Object> comparisonDocument = readJSONDocument(comparison.body());
    assertComparisonSide(comparisonDocument, "origin", idString(customerID), "MAIN", originRevision.getVersion()); //$NON-NLS-1$ //$NON-NLS-2$
    assertComparisonSide(comparisonDocument, "destination", idString(customerID), reviewBranch.getPathName(), destinationRevision.getVersion()); //$NON-NLS-1$
    String changeDocument = extractChangeDocument(comparison.body());
    assertTrue(changeDocument.contains("\"expectedVersions\"")); //$NON-NLS-1$
    assertTrue(changeDocument.contains("\"operations\"")); //$NON-NLS-1$
    assertTrue(comparison.body().contains("Destination name")); //$NON-NLS-1$

    CDORestConfiguration responseLimitedConfiguration = new CDORestConfiguration();
    responseLimitedConfiguration.setMaxCalculationResponseBytes(32);
    CDORestService responseLimitedService = new CDORestService(Map.of("test", getRepository()), responseLimitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(responseLimitedService);
      TestResponse responseLimited = invokeWithQuery(responseLimitedService, "GET", objectPath + "/compare", comparisonQuery, null, null); //$NON-NLS-1$
      assertEquals(responseLimited.body(), 200, responseLimited.status);
      assertFalse(readBooleanField(responseLimited.body(), "executable")); //$NON-NLS-1$
      assertTrue(responseLimited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(responseLimited.body(), "limitations").contains("document-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(responseLimitedService);
    }

    CDORestConfiguration workLimitedConfiguration = new CDORestConfiguration();
    workLimitedConfiguration.setMaxProcessingWork(1);
    CDORestService workLimitedService = new CDORestService(Map.of("test", getRepository()), workLimitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(workLimitedService);
      TestResponse workLimited = invokeWithQuery(workLimitedService, "GET", objectPath + "/compare", comparisonQuery, null, null); //$NON-NLS-1$
      assertEquals(workLimited.body(), 200, workLimited.status);
      assertFalse(readBooleanField(workLimited.body(), "executable")); //$NON-NLS-1$
      assertTrue(readStringArrayField(workLimited.body(), "limitations").contains("processing-work-limit")); //$NON-NLS-1$
      assertTrue(workLimited.body(), workLimited.body().contains("\"timestamp\":" + originRevision.getTimeStamp())); //$NON-NLS-1$
      assertTrue(workLimited.body(), workLimited.body().contains("\"timestamp\":" + destinationRevision.getTimeStamp())); //$NON-NLS-1$

      String unknownRevisionQuery = "originBranchPath=MAIN&originVersion=" + Integer.MAX_VALUE + "&destinationBranchPath=" //$NON-NLS-1$
          + encode(reviewBranch.getPathName()) + "&destinationVersion=" + destinationRevision.getVersion(); //$NON-NLS-1$
      TestResponse unknownRevision = invokeWithQuery(workLimitedService, "GET", objectPath + "/compare", unknownRevisionQuery, null, null); //$NON-NLS-1$
      assertEquals(404, unknownRevision.status);
    }
    finally
    {
      LifecycleUtil.deactivate(workLimitedService);
    }

    CDORestConfiguration fullResponseLimit = new CDORestConfiguration();
    fullResponseLimit.setMaxCalculationResponseBytes(changeDocument.getBytes(StandardCharsets.UTF_8).length + 1);
    CDORestService fullResponseLimitedService = new CDORestService(Map.of("test", getRepository()), fullResponseLimit); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(fullResponseLimitedService);
      TestResponse responseTooLarge = invokeWithQuery(fullResponseLimitedService, "GET", objectPath + "/compare", comparisonQuery, null, null); //$NON-NLS-1$
      assertEquals(responseTooLarge.body(), 200, responseTooLarge.status);
      assertFalse(readBooleanField(responseTooLarge.body(), "executable")); //$NON-NLS-1$
      assertTrue(responseTooLarge.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(responseTooLarge.body(), "limitations").contains("calculation-response-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(fullResponseLimitedService);
    }

    CDORestConfiguration requestBodyLimit = new CDORestConfiguration();
    requestBodyLimit.setMaxRequestBytes(32);
    CDORestService requestBodyLimitedService = new CDORestService(Map.of("test", getRepository()), requestBodyLimit); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(requestBodyLimitedService);
      TestResponse notDirectlyApplicable = invokeWithQuery(requestBodyLimitedService, "GET", objectPath + "/compare", comparisonQuery, null, null); //$NON-NLS-1$
      assertEquals(notDirectlyApplicable.body(), 200, notDirectlyApplicable.status);
      assertFalse(readBooleanField(notDirectlyApplicable.body(), "executable")); //$NON-NLS-1$
      assertTrue(notDirectlyApplicable.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(notDirectlyApplicable.body(), "limitations").contains("document-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(requestBodyLimitedService);
    }

    String reverseQuery = "originBranchPath=" + encode(reviewBranch.getPathName()) + "&originVersion=" + destinationRevision.getVersion() //$NON-NLS-1$
        + "&destinationBranchPath=MAIN&destinationVersion=" + originRevision.getVersion(); //$NON-NLS-1$
    TestResponse reverse = invokeWithQuery(service(), "GET", objectPath + "/compare", reverseQuery, null, null); //$NON-NLS-1$
    assertEquals(reverse.body(), 200, reverse.status);
    assertTrue(reverse.body().contains("Origin name v2")); //$NON-NLS-1$

    TestResponse unchanged = invokeWithQuery(service(), "GET", objectPath + "/compare", //$NON-NLS-1$
        "originBranchPath=MAIN&originVersion=" + originRevision.getVersion() + "&destinationBranchPath=MAIN&destinationVersion=" //$NON-NLS-1$ //$NON-NLS-2$
            + originRevision.getVersion(),
        null, null);
    assertEquals(unchanged.body(), 200, unchanged.status);
    assertFalse(readBooleanField(unchanged.body(), "executable")); //$NON-NLS-1$
    assertTrue(unchanged.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
    assertTrue(readStringArrayField(unchanged.body(), "limitations").contains("no-changes")); //$NON-NLS-1$

    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$
    assertEquals(comparison.body() + " Applied: " + applied.body(), 200, applied.status); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      Customer verifiedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      assertEquals("Destination name", verifiedCustomer.getName()); //$NON-NLS-1$
      assertEquals(customerID, CDOUtil.getCDOObject(verifiedCustomer).cdoID());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @SuppressWarnings("restriction")
  public void testUnlimitedOperationCountHasNoFormerThousandOperationFallback()
  {
    ChangeDocument document = new ChangeDocument();

    for (int i = 0; i < 1001; i++)
    {
      document.addOperation(CDORestConfiguration.UNLIMITED, "op", "set", "object", Integer.toString(i)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    assertEquals(1001, document.getOperations().size());
    assertFalse(document.isOperationLimitExceeded());
  }

  @Requires({ IRepositoryConfig.CAPABILITY_BRANCHING })
  @SuppressWarnings("restriction")
  public void testDetachClosureStopsAtAggregateWorkBudget() throws Exception
  {
    CDOSession session = openSession();

    try
    {
      CDOTransaction transaction = session.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/rest-planner-detach-budget")); //$NON-NLS-1$
      Company company = getModel1Factory().createCompany();
      resource.getContents().add(company);
      List<Customer> customers = new ArrayList<>();

      for (int i = 0; i < 64; i++)
      {
        Customer customer = getModel1Factory().createCustomer();
        company.getCustomers().add(customer);
        customers.add(customer);
      }

      transaction.commit();
      Map<CDOID, InternalCDORevision> revisions = new HashMap<>();
      InternalCDORevision companyRevision = (InternalCDORevision)CDOUtil.getCDOObject(company).cdoRevision();
      revisions.put(companyRevision.getID(), companyRevision);

      for (Customer customer : customers)
      {
        InternalCDORevision revision = (InternalCDORevision)CDOUtil.getCDOObject(customer).cdoRevision();
        revisions.put(revision.getID(), revision);
      }

      List<CDOIDAndVersion> detached = List.of(CDOIDUtil.createIDAndVersion(companyRevision.getID(), companyRevision.getVersion()));
      CDOChangeSetData goalData = CDORevisionUtil.createChangeSetData(Collections.emptyList(), Collections.emptyList(), detached);
      CDOChangeSetData expectedGoalData = goalData.copy();
      Map<CDOID, InternalCDORevision> expectedRevisions = new HashMap<>();

      for (Map.Entry<CDOID, InternalCDORevision> entry : revisions.entrySet())
      {
        expectedRevisions.put(entry.getKey(), entry.getValue().copy());
      }

      CDOID expectedRootID = companyRevision.getID();
      int expectedRootVersion = companyRevision.getVersion();
      long expectedRootTimeStamp = companyRevision.getTimeStamp();
      EStructuralFeature customersFeature = ((EClass)getModel1Package().getEClassifier("Company")).getEStructuralFeature("customers"); //$NON-NLS-1$ //$NON-NLS-2$
      Object[] expectedRootCustomers = companyRevision.data().toArray(customersFeature);
      int[] providerLookups = { 0 };

      CDORevisionProvider provider = id -> {
        ++providerLookups[0];
        return revisions.get(id);
      };

      int[] preparedRevisions = { 0 };
      RestWorkBudget workBudget = new RestWorkBudget(10);

      try
      {
        MergeApplicationPlanner.plan(goalData, provider, provider, provider, revisions.keySet(), transaction.getBranch().getHead(), (revision, features) -> {
          ++preparedRevisions[0];
          return revision.copy();
        }, workBudget);

        fail("Expected the aggregate work budget to stop detach-closure discovery"); //$NON-NLS-1$
      }
      catch (RestWorkBudget.LimitExceededException ex)
      {
        assertEquals("processing-work-limit", ex.getLimitation()); //$NON-NLS-1$
      }

      assertEquals(expectedGoalData.getNewObjects(), goalData.getNewObjects());
      assertEquals(expectedGoalData.getChangedObjects(), goalData.getChangedObjects());
      assertEquals(expectedGoalData.getDetachedObjects(), goalData.getDetachedObjects());
      assertEquals(expectedRootID, revisions.get(expectedRootID).getID());
      assertEquals(expectedRootVersion, revisions.get(expectedRootID).getVersion());
      assertEquals(expectedRootTimeStamp, revisions.get(expectedRootID).getTimeStamp());
      assertEquals(Arrays.asList(expectedRootCustomers), Arrays.asList(revisions.get(expectedRootID).data().toArray(customersFeature)));

      for (Map.Entry<CDOID, InternalCDORevision> entry : expectedRevisions.entrySet())
      {
        InternalCDORevision actual = revisions.get(entry.getKey());
        InternalCDORevision expected = entry.getValue();
        assertEquals(expected.getID(), actual.getID());
        assertEquals(expected.getVersion(), actual.getVersion());
        assertEquals(expected.getTimeStamp(), actual.getTimeStamp());
        assertEquals(expected.data().getContainerID(), actual.data().getContainerID());
        assertEquals(expected.data().getContainerFeatureID(), actual.data().getContainerFeatureID());
      }

      assertTrue(providerLookups[0] < revisions.size());
      assertEquals(1, preparedRevisions[0]);
      assertTrue(workBudget.getConsumed() <= workBudget.getMaximum());
      transaction.close();
    }
    finally
    {
      closeSession(session);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testMergeDetachCollectionLimitReturnsNonExecutableResult() throws Exception
  {
    CDOSession session = openSession();
    CDOID rootID;
    CDOID resourceID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-lazy-target-fallback-limit")); //$NON-NLS-1$
      ContainmentObject root = getModel6Factory().createContainmentObject();
      ContainmentObject child = getModel6Factory().createContainmentObject();

      for (int i = 0; i < 4; i++)
      {
        child.getContainmentList().add(getModel6Factory().createContainmentObject());
      }

      root.getContainmentList().add(child);
      resource.getContents().add(root);
      long baseTimeStamp = setup.commit().getTimeStamp();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      rootID = CDOUtil.getCDOObject(root).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-lazy-target-fallback-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-lazy-target-fallback-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().remove(source.getObject(rootID));
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();
      targetTimeStamp = baseTimeStamp;
    }
    finally
    {
      closeSession(session);
    }

    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setMaxCollectionLimit(1);
    CDORestService limitedService = new CDORestService(Map.of("test", getRepository()), configuration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(limitedService);
      String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
          + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
      TestResponse limited = invokeWithQuery(limitedService, "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
      assertEquals(limited.body(), 200, limited.status);
      assertFalse(readBooleanField(limited.body(), "executable")); //$NON-NLS-1$
      assertTrue(limited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(limited.body(), "limitations").contains("collection-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(limitedService);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testExplicitDetachIncludesPersistedContainerPrecondition() throws Exception
  {
    CDOSession session = openSession();
    CDOID orderID;
    CDOID detailID;
    CDOBranch destinationBranch;
    long originTimeStamp;
    long destinationTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-explicit-detach-dependency")); //$NON-NLS-1$
      SalesOrder order = getModel1Factory().createSalesOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      detail.setOrder(order);
      resource.getContents().add(order);
      setup.commit();
      orderID = CDOUtil.getCDOObject(order).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
      originTimeStamp = setup.getBranch().getHead().getTimeStamp();
      destinationBranch = setup.getBranch().createBranch(getBranchName("rest-explicit-detach-destination"), originTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction destination = session.openTransaction(destinationBranch);
      OrderDetail detachedDetail = (OrderDetail)CDOUtil.getEObject(destination.getObject(detailID));
      detachedDetail.setOrder(null);
      destinationTimeStamp = destination.commit().getTimeStamp();
      destination.close();
    }
    finally
    {
      closeSession(session);
    }

    String query = "originBranchPath=MAIN&originTimestamp=" + originTimeStamp + "&destinationBranchPath=" //$NON-NLS-1$
        + encode(destinationBranch.getPathName()) + "&destinationTimestamp=" + destinationTimeStamp; //$NON-NLS-1$
    TestResponse changeSet = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
    assertEquals(changeSet.body(), 200, changeSet.status);
    assertTrue(changeSet.body(), readBooleanField(changeSet.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(changeSet.body());
    assertTrue(document, hasExpectedVersion(document, detailID, "MAIN", 1)); //$NON-NLS-1$
    assertTrue(document, hasExpectedVersion(document, orderID, "MAIN", 1)); //$NON-NLS-1$
    assertTrue(document, document.contains("\"op\":\"detach\",\"object\":\"" + idString(detailID) + "\"")); //$NON-NLS-1$ //$NON-NLS-2$
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  @SuppressWarnings("deprecation")
  public void testContainmentOwnerContextsUseSelectedBranchPoints() throws Exception
  {
    CDOSession session = openSession();
    CDOID previousOwnerID;
    CDOID prospectiveOwnerID;
    CDOID customerID;
    CDOBranch originBranch;
    CDOBranch destinationBranch;
    CDOBranch historicalApplyBranch;
    long baseTimeStamp;
    long originTimeStamp;
    long destinationTimeStamp;
    int destinationCustomerVersion;
    int selectedPreviousOwnerVersion;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-containment-owner-contexts")); //$NON-NLS-1$
      Company previousOwner = getModel1Factory().createCompany();
      previousOwner.setName("previous-owner"); //$NON-NLS-1$
      Company prospectiveOwner = getModel1Factory().createCompany();
      prospectiveOwner.setName("prospective-owner"); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("moving-customer"); //$NON-NLS-1$
      previousOwner.getCustomers().add(customer);
      resource.getContents().add(previousOwner);
      resource.getContents().add(prospectiveOwner);
      baseTimeStamp = setup.commit().getTimeStamp();
      previousOwnerID = CDOUtil.getCDOObject(previousOwner).cdoID();
      prospectiveOwnerID = CDOUtil.getCDOObject(prospectiveOwner).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      originBranch = setup.getBranch().createBranch(getBranchName("rest-containment-origin"), baseTimeStamp); //$NON-NLS-1$
      destinationBranch = setup.getBranch().createBranch(getBranchName("rest-containment-destination"), baseTimeStamp); //$NON-NLS-1$
      historicalApplyBranch = setup.getBranch().createBranch(getBranchName("rest-containment-historical-apply"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction origin = session.openTransaction(originBranch);
      Company selectedPreviousOwner = (Company)CDOUtil.getEObject(origin.getObject(previousOwnerID));
      selectedPreviousOwner.setCity("selected-origin-state"); //$NON-NLS-1$
      originTimeStamp = origin.commit().getTimeStamp();
      selectedPreviousOwnerVersion = CDOUtil.getCDOObject(selectedPreviousOwner).cdoRevision().getVersion();
      Customer inheritedCustomer = (Customer)CDOUtil.getEObject(origin.getObject(customerID));
      assertEquals("MAIN", CDOUtil.getCDOObject(inheritedCustomer).cdoRevision().getBranch().getPathName()); //$NON-NLS-1$
      assertEquals(originBranch.getPathName(), CDOUtil.getCDOObject(selectedPreviousOwner).cdoRevision().getBranch().getPathName());
      assertTrue(
          CDOUtil.getCDOObject(selectedPreviousOwner).cdoRevision().getTimeStamp() > CDOUtil.getCDOObject(inheritedCustomer).cdoRevision().getTimeStamp());
      origin.close();

      CDOTransaction destination = session.openTransaction(destinationBranch);
      Company destinationPreviousOwner = (Company)CDOUtil.getEObject(destination.getObject(previousOwnerID));
      Company destinationProspectiveOwner = (Company)CDOUtil.getEObject(destination.getObject(prospectiveOwnerID));
      Customer destinationCustomer = (Customer)CDOUtil.getEObject(destination.getObject(customerID));
      destinationPreviousOwner.getCustomers().remove(destinationCustomer);
      destinationProspectiveOwner.getCustomers().add(destinationCustomer);
      destinationTimeStamp = destination.commit().getTimeStamp();
      destinationCustomerVersion = CDOUtil.getCDOObject(destinationCustomer).cdoRevision().getVersion();
      destination.close();
    }
    finally
    {
      closeSession(session);
    }

    String objectPath = "/api/cdo/v1/repositories/test/objects/" + idString(customerID); //$NON-NLS-1$
    TestResponse originGraph = invokeWithQuery(service(), "GET", objectPath,
        "branchPath=" + encode(originBranch.getPathName()) + "&timestamp=" + originTimeStamp + "&metadata=all", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(originGraph.body(), 200, originGraph.status);
    TestResponse destinationGraph = invokeWithQuery(service(), "GET", objectPath,
        "branchPath=" + encode(destinationBranch.getPathName()) + "&timestamp=" + destinationTimeStamp + "&metadata=all", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(destinationGraph.body(), 200, destinationGraph.status);
    String compareQuery = "originBranchPath=MAIN&originVersion=1&destinationBranchPath=" //$NON-NLS-1$
        + encode(destinationBranch.getPathName()) + "&destinationVersion=" + destinationCustomerVersion; //$NON-NLS-1$
    TestResponse comparison = invokeWithQuery(service(), "GET", objectPath + "/compare", compareQuery, null, null); //$NON-NLS-1$
    assertEquals(comparison.body(), 200, comparison.status);
    assertTrue(comparison.body(), readBooleanField(comparison.body(), "executable")); //$NON-NLS-1$
    String changeDocument = extractChangeDocument(comparison.body());
    assertTrue(changeDocument, hasExpectedVersion(changeDocument, previousOwnerID, "MAIN", 1)); //$NON-NLS-1$
    assertTrue(changeDocument, hasExpectedVersion(changeDocument, prospectiveOwnerID, "MAIN", 1)); //$NON-NLS-1$

    TestResponse historicalApply = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(historicalApplyBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$
    assertEquals(historicalApply.body(), 200, historicalApply.status);

    CDOSession historicalVerifySession = openSession();

    try
    {
      CDOTransaction historicalVerify = historicalVerifySession.openTransaction(historicalApplyBranch);
      Company historicalProspectiveOwner = (Company)CDOUtil.getEObject(historicalVerify.getObject(prospectiveOwnerID));
      Customer historicalCustomer = (Customer)CDOUtil.getEObject(historicalVerify.getObject(customerID));
      assertTrue(historicalProspectiveOwner.getCustomers().contains(historicalCustomer));
      historicalVerify.close();
    }
    finally
    {
      closeSession(historicalVerifySession);
    }

    String changeSetQuery = "originBranchPath=" + encode(originBranch.getPathName()) + "&originTimestamp=" + originTimeStamp //$NON-NLS-1$
        + "&destinationBranchPath=" + encode(destinationBranch.getPathName()) + "&destinationTimestamp=" + destinationTimeStamp; //$NON-NLS-1$
    TestResponse changeSet = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", changeSetQuery, null, null); //$NON-NLS-1$
    assertEquals(changeSet.body(), 200, changeSet.status);
    assertTrue(changeSet.body(), readBooleanField(changeSet.body(), "executable")); //$NON-NLS-1$
    String changeSetDocument = extractChangeDocument(changeSet.body());
    // The prospective owner's list delta already carries the moved child, so the child's duplicate container operation
    // is parent-covered.
    assertTrue(changeSetDocument, hasExpectedVersion(changeSetDocument, previousOwnerID, originBranch.getPathName(), selectedPreviousOwnerVersion));
    assertTrue(changeSetDocument, hasExpectedVersion(changeSetDocument, prospectiveOwnerID, "MAIN", 1)); //$NON-NLS-1$

    CDOSession laterOwnerSession = openSession();

    try
    {
      CDOTransaction laterMain = laterOwnerSession.openTransaction();
      Company laterMainPreviousOwner = (Company)CDOUtil.getEObject(laterMain.getObject(previousOwnerID));
      laterMainPreviousOwner.setCity("later-main-state"); //$NON-NLS-1$
      laterMain.commit();
      laterMain.close();

      CDOTransaction laterOrigin = laterOwnerSession.openTransaction(originBranch);
      Company laterPreviousOwner = (Company)CDOUtil.getEObject(laterOrigin.getObject(previousOwnerID));
      laterPreviousOwner.setCity("later-origin-state"); //$NON-NLS-1$
      laterOrigin.commit();
      laterOrigin.close();

      CDOTransaction laterDestination = laterOwnerSession.openTransaction(destinationBranch);
      Company laterProspectiveOwner = (Company)CDOUtil.getEObject(laterDestination.getObject(prospectiveOwnerID));
      laterProspectiveOwner.setCity("later-destination-state"); //$NON-NLS-1$
      laterDestination.commit();
      laterDestination.close();
    }
    finally
    {
      closeSession(laterOwnerSession);
    }

    List<String> historicalOwnerPermissions = new ArrayList<>();
    Set<CDOID> deniedHistoricalOwnerIDs = new HashSet<>();

    IPermissionManager historicalPermissionPolicy = new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        if (previousOwnerID.equals(revision.getID()) || prospectiveOwnerID.equals(revision.getID()))
        {
          boolean historicalOrigin = "MAIN".equals(securityContext.getBranch().getPathName()) && securityContext.getTimeStamp() == baseTimeStamp; //$NON-NLS-1$
          boolean historicalDestination = prospectiveOwnerID.equals(revision.getID())
              && destinationBranch.getPathName().equals(securityContext.getBranch().getPathName()) && securityContext.getTimeStamp() == destinationTimeStamp;
          boolean historical = previousOwnerID.equals(revision.getID()) && historicalOrigin
              || prospectiveOwnerID.equals(revision.getID()) && (historicalOrigin || historicalDestination);
          boolean readable = historical && !deniedHistoricalOwnerIDs.contains(revision.getID());
          historicalOwnerPermissions.add(idString(revision.getID()) + "@" + revision.getBranch().getPathName() + ":" //$NON-NLS-1$ //$NON-NLS-2$
              + revision.getVersion() + "/" + securityContext.getBranch().getPathName() + "@" + securityContext.getTimeStamp() + "=" //$NON-NLS-1$ //$NON-NLS-2$
              + (readable ? "READ" : "NONE")); //$NON-NLS-1$
          return readable ? CDOPermission.READ : CDOPermission.NONE;
        }

        return CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession permissionSession)
      {
        return getPermission(revision, securityContext, permissionSession.getUserID());
      }

      @Override
      public boolean hasAnyRule(ISession permissionSession, Set<? extends Object> rules)
      {
        return false;
      }

      @Override
      public void validateUserID(String userID)
      {
      }
    };

    int historicalPreviousOwnerVersion;
    int historicalProspectiveOwnerOriginVersion;
    int historicalProspectiveOwnerVersion;
    CDOSession policySession = openSession();

    try
    {
      CDOBranch mainBranch = policySession.getBranchManager().getMainBranch();
      CDOBranchPoint historicalOriginPoint = mainBranch.getPoint(baseTimeStamp);
      CDORevision historicalPreviousOwner = policySession.getRevisionManager().request().getRevision(previousOwnerID, historicalOriginPoint);
      CDORevision currentPreviousOwner = policySession.getRevisionManager().request().getRevision(previousOwnerID, mainBranch.getHead());
      CDORevision historicalProspectiveOwnerAtOrigin = policySession.getRevisionManager().request().getRevision(prospectiveOwnerID, historicalOriginPoint);
      CDORevision historicalProspectiveOwner = policySession.getRevisionManager().request().getRevision(prospectiveOwnerID,
          destinationBranch.getPoint(destinationTimeStamp));
      CDORevision currentProspectiveOwner = policySession.getRevisionManager().request().getRevision(prospectiveOwnerID, destinationBranch.getHead());
      historicalPreviousOwnerVersion = historicalPreviousOwner.getVersion();
      historicalProspectiveOwnerOriginVersion = historicalProspectiveOwnerAtOrigin.getVersion();
      historicalProspectiveOwnerVersion = historicalProspectiveOwner.getVersion();
      assertEquals(CDOPermission.READ, historicalPermissionPolicy.getPermission(historicalPreviousOwner, historicalOriginPoint, "test")); //$NON-NLS-1$
      assertEquals(CDOPermission.NONE, historicalPermissionPolicy.getPermission(currentPreviousOwner, mainBranch.getHead(), "test")); //$NON-NLS-1$
      assertEquals(CDOPermission.READ, historicalPermissionPolicy.getPermission(historicalProspectiveOwnerAtOrigin, historicalOriginPoint, "test")); //$NON-NLS-1$
      assertEquals(CDOPermission.READ,
          historicalPermissionPolicy.getPermission(historicalProspectiveOwner, destinationBranch.getPoint(destinationTimeStamp), "test")); //$NON-NLS-1$
      assertEquals(CDOPermission.NONE, historicalPermissionPolicy.getPermission(currentProspectiveOwner, destinationBranch.getHead(), "test")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(), historicalOwnerPermissions
          .contains(idString(previousOwnerID) + "@MAIN:" + historicalPreviousOwner.getVersion() + "/MAIN@" + baseTimeStamp + "=READ")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(),
          historicalOwnerPermissions.contains(idString(currentPreviousOwner.getID()) + "@MAIN:" + currentPreviousOwner.getVersion() + "/MAIN@" //$NON-NLS-1$
              + mainBranch.getHead().getTimeStamp() + "=NONE")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(), historicalOwnerPermissions.contains(idString(prospectiveOwnerID) + "@" //$NON-NLS-1$
          + destinationBranch.getPathName() + ":" + historicalProspectiveOwner.getVersion() + "/" + destinationBranch.getPathName() + "@" //$NON-NLS-1$ //$NON-NLS-2$
          + destinationTimeStamp + "=READ")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(), historicalOwnerPermissions.contains(idString(currentProspectiveOwner.getID()) + "@" //$NON-NLS-1$
          + destinationBranch.getPathName() + ":" + currentProspectiveOwner.getVersion() + "/" + destinationBranch.getPathName() + "@" //$NON-NLS-1$ //$NON-NLS-2$
          + destinationBranch.getHead().getTimeStamp() + "=NONE")); //$NON-NLS-1$
    }
    finally
    {
      closeSession(policySession);
    }

    InternalRepository historicalRepository = getRepository();
    InternalSessionManager historicalSessionManager = historicalRepository.getSessionManager();
    IPermissionManager previousHistoricalPermissionManager = historicalSessionManager.getPermissionManager();
    CDORestAuthenticator historicalAuthenticator = (request, addressedRepository) -> "history-reader"; //$NON-NLS-1$
    CDORestRepositoryProvider historicalProvider = new CDORestRepositoryProvider()
    {
      @Override
      public IRepository getRepository(String alias)
      {
        return "test".equals(alias) ? historicalRepository : null; //$NON-NLS-1$
      }

      @Override
      public Set<String> getRepositoryNames()
      {
        return Set.of("test"); //$NON-NLS-1$
      }

      @Override
      public CDORestAuthenticator getAuthenticator(String alias)
      {
        return "test".equals(alias) ? historicalAuthenticator : null; //$NON-NLS-1$
      }

      @Override
      public long getUserIDRetentionTimeout(String alias)
      {
        return -1;
      }
    };

    CDORestService historicalService = new CDORestService(historicalProvider);
    Map<String, List<String>> historicalHeaders = Map.of("Authorization", List.of("Bearer history-reader")); //$NON-NLS-1$ //$NON-NLS-2$
    historicalOwnerPermissions.clear();
    historicalSessionManager.setPermissionManager(historicalPermissionPolicy);

    try
    {
      LifecycleUtil.activate(historicalService);
      TestResponse historicalComparison = invokeWithQueryAndHeaders(historicalService, "GET", objectPath + "/compare", compareQuery, null, null, //$NON-NLS-1$
          historicalHeaders);
      assertEquals(historicalOwnerPermissions + " " + historicalComparison.body(), 200, historicalComparison.status); //$NON-NLS-1$
      assertTrue(historicalComparison.body(), readBooleanField(historicalComparison.body(), "executable")); //$NON-NLS-1$
      String historicalDocument = extractChangeDocument(historicalComparison.body());
      assertEquals(changeDocument, historicalDocument);
      assertTrue(historicalOwnerPermissions.toString(),
          historicalOwnerPermissions.contains(idString(previousOwnerID) + "@MAIN:" + historicalPreviousOwnerVersion + "/MAIN@" + baseTimeStamp + "=READ")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(), historicalOwnerPermissions
          .contains(idString(prospectiveOwnerID) + "@MAIN:" + historicalProspectiveOwnerOriginVersion + "/MAIN@" + baseTimeStamp + "=READ")); //$NON-NLS-1$
      assertTrue(historicalOwnerPermissions.toString(), historicalOwnerPermissions.contains(idString(prospectiveOwnerID) + "@" //$NON-NLS-1$
          + destinationBranch.getPathName() + ":" + historicalProspectiveOwnerVersion + "/" + destinationBranch.getPathName() + "@" //$NON-NLS-1$ //$NON-NLS-2$
          + destinationTimeStamp + "=READ")); //$NON-NLS-1$

      for (String permission : historicalOwnerPermissions)
      {
        assertFalse(historicalOwnerPermissions.toString(), permission.endsWith("=NONE")); //$NON-NLS-1$
      }

      deniedHistoricalOwnerIDs.add(previousOwnerID);
      historicalOwnerPermissions.clear();
      TestResponse deniedHistoricalComparison = invokeWithQueryAndHeaders(historicalService, "GET", objectPath + "/compare", compareQuery, null, null, //$NON-NLS-1$
          historicalHeaders);
      assertEquals(deniedHistoricalComparison.body(), 403, deniedHistoricalComparison.status);
      assertTrue(historicalOwnerPermissions.toString(),
          historicalOwnerPermissions.contains(idString(previousOwnerID) + "@MAIN:" + historicalPreviousOwnerVersion + "/MAIN@" + baseTimeStamp + "=NONE")); //$NON-NLS-1$
    }
    finally
    {
      try
      {
        Exception failure = LifecycleUtil.deactivate(historicalService);
        if (failure != null)
        {
          throw failure;
        }
      }
      finally
      {
        historicalSessionManager.setPermissionManager(previousHistoricalPermissionManager);
      }
    }

    InternalRepository repository = getRepository();
    InternalSessionManager sessionManager = repository.getSessionManager();
    IPermissionManager previousPermissionManager = sessionManager.getPermissionManager();
    sessionManager.setPermissionManager(new IPermissionManager()
    {
      @Override
      @Deprecated
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, String userID)
      {
        return previousOwnerID.equals(revision.getID()) && originBranch.equals(securityContext.getBranch()) ? CDOPermission.NONE : CDOPermission.WRITE;
      }

      @Override
      public CDOPermission getPermission(CDORevision revision, CDOBranchPoint securityContext, ISession permissionSession)
      {
        return getPermission(revision, securityContext, permissionSession.getUserID());
      }

      @Override
      public boolean hasAnyRule(ISession permissionSession, Set<? extends Object> rules)
      {
        return false;
      }
    });

    try
    {
      TestResponse deniedChangeSet = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", changeSetQuery, null, null); //$NON-NLS-1$
      assertEquals(deniedChangeSet.body(), 403, deniedChangeSet.status);

      TestResponse deniedCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + encode(originBranch.getPathName()), changeSetDocument, "application/json"); //$NON-NLS-1$
      assertEquals(deniedCommit.body(), 403, deniedCommit.status);
    }
    finally
    {
      sessionManager.setPermissionManager(previousPermissionManager);
    }

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(originBranch);
      Company previousOwner = (Company)CDOUtil.getEObject(verify.getObject(previousOwnerID));
      Company prospectiveOwner = (Company)CDOUtil.getEObject(verify.getObject(prospectiveOwnerID));
      Customer customer = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      assertTrue(previousOwner.getCustomers().contains(customer));
      assertFalse(prospectiveOwner.getCustomers().contains(customer));
      assertEquals("later-origin-state", previousOwner.getCity()); //$NON-NLS-1$
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }

  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRepositoryChangeSetIntegratesPersistentIdentities() throws Exception
  {
    InternalRepository repository = getRepository();
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID customerID;
    CDOID supplierID;
    CDOID orderID;
    CDOID imageID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch reverseApplyBranch;
    CDORevision originCustomer;
    CDORevision destinationCustomer;
    CDORevision destinationSupplier;
    InternalCDORevision serverCustomerRevision;
    EStructuralFeature salesOrdersFeature;
    Object[] originSalesOrders;
    byte[] blob = "repository-change-set-blob".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    CDOChangeSetData nativeChangeSet;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-repository-changeset")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("Before repository change set"); //$NON-NLS-1$
      SalesOrder firstSalesOrder = getModel1Factory().createSalesOrder();
      SalesOrder secondSalesOrder = getModel1Factory().createSalesOrder();
      SalesOrder thirdSalesOrder = getModel1Factory().createSalesOrder();
      customer.getSalesOrders().add(firstSalesOrder);
      customer.getSalesOrders().add(secondSalesOrder);
      customer.getSalesOrders().add(thirdSalesOrder);
      resource.getContents().add(customer);
      resource.getContents().add(firstSalesOrder);
      resource.getContents().add(secondSalesOrder);
      resource.getContents().add(thirdSalesOrder);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      originCustomer = session.getRevisionManager().request().getRevision(customerID, setup.getBranch().getHead());
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-repository-changeset-source"), originCustomer.getTimeStamp()); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-repository-changeset-target"), originCustomer.getTimeStamp()); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer changedCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      changedCustomer.setName("After repository change set"); //$NON-NLS-1$
      changedCustomer.getSalesOrders().remove(1);
      Supplier supplier = getModel1Factory().createSupplier();
      PurchaseOrder order = getModel1Factory().createPurchaseOrder();
      Image image = getModel3Factory().createImage();
      image.setData(session.newBlob(blob));
      supplier.getPurchaseOrders().add(order);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().add(supplier);
      sourceResource.getContents().add(order);
      sourceResource.getContents().add(image);
      source.commit();
      supplierID = CDOUtil.getCDOObject(supplier).cdoID();
      orderID = CDOUtil.getCDOObject(order).cdoID();
      imageID = CDOUtil.getCDOObject(image).cdoID();
      destinationCustomer = session.getRevisionManager().request().getRevision(customerID, sourceBranch.getHead());
      destinationSupplier = session.getRevisionManager().request().getRevision(supplierID, sourceBranch.getHead());
      nativeChangeSet = session.compareRevisions(targetBranch.getPoint(originCustomer.getTimeStamp()),
          sourceBranch.getPoint(destinationCustomer.getTimeStamp()));
      CDOBranch serverMainBranch = repository.getBranchManager().getBranch(setup.getBranch().getID());
      CDOBranchPoint originPoint = serverMainBranch.getPoint(originCustomer.getTimeStamp());
      serverCustomerRevision = StoreThreadLocal.wrap(repository.getSessionManager().getSession(session.getSessionID()),
          () -> StoreThreadLocal.getAccessor().readRevision(customerID, originPoint, CDORevision.UNCHUNKED, repository.getRevisionManager())).call();
      assertNotNull("The repository store should load the origin customer revision used by REST comparison.", serverCustomerRevision); //$NON-NLS-1$
      salesOrdersFeature = serverCustomerRevision.getEClass().getEStructuralFeature("salesOrders"); //$NON-NLS-1$
      originSalesOrders = serverCustomerRevision.data().toArray(salesOrdersFeature);
      reverseApplyBranch = sourceBranch.createBranch(getBranchName("rest-repository-changeset-reverse"), destinationCustomer.getTimeStamp()); //$NON-NLS-1$
      source.close();
    }
    finally
    {
      closeSession(session);
    }

    String query = "originBranchPath=" + encode(targetBranch.getPathName()) + "&originTimestamp=" + originCustomer.getTimeStamp() //$NON-NLS-1$
        + "&destinationBranchPath=" + encode(sourceBranch.getPathName()) + "&destinationTimestamp=" + destinationCustomer.getTimeStamp(); //$NON-NLS-1$
    TestResponse comparison = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
    assertEquals(comparison.body(), 200, comparison.status);
    assertTrue("Repository change-set comparison modified the cached server-side origin collection.", //$NON-NLS-1$
        Arrays.equals(originSalesOrders, serverCustomerRevision.data().toArray(salesOrdersFeature)));
    assertTrue(comparison.body(), readBooleanField(comparison.body(), "executable")); //$NON-NLS-1$
    String changeDocument = extractChangeDocument(comparison.body());
    assertTrue(changeDocument, changeDocument.contains("\"identitySource\"")); //$NON-NLS-1$
    assertTrue(changeDocument, changeDocument.contains(idString(supplierID)));
    assertTrue(changeDocument, changeDocument.contains(idString(orderID)));
    assertTrue(changeDocument, changeDocument.contains(idString(imageID)));
    assertEquals(3, nativeChangeSet.getNewObjects().size());
    assertEquals(3, nativeChangeSet.getChangedObjects().size());
    assertEquals(0, nativeChangeSet.getDetachedObjects().size());

    for (CDOID affectedID : nativeChangeSet.getAffectedIDs())
    {
      assertTrue("The REST change document omitted native affected ID " + affectedID, changeDocument.contains(idString(affectedID))); //$NON-NLS-1$
    }

    CDORestConfiguration unlimitedOperationConfiguration = new CDORestConfiguration();
    unlimitedOperationConfiguration.setMaxOperations(CDORestConfiguration.UNLIMITED);
    CDORestService unlimitedOperationService = new CDORestService(Map.of("test", getRepository()), unlimitedOperationConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(unlimitedOperationService);
      TestResponse unlimitedOperations = invokeWithQuery(unlimitedOperationService, "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
      assertEquals(unlimitedOperations.body(), 200, unlimitedOperations.status);
      assertTrue(unlimitedOperations.body(), readBooleanField(unlimitedOperations.body(), "executable")); //$NON-NLS-1$
      List<String> operationNames = readOperationNames(extractChangeDocument(unlimitedOperations.body()));
      assertTrue(operationNames.toString(), operationNames.contains("create")); //$NON-NLS-1$
      assertTrue(operationNames.toString(), operationNames.contains("remove")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(unlimitedOperationService);
    }

    TestResponse empty = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", //$NON-NLS-1$
        "originBranchPath=" + encode(targetBranch.getPathName()) + "&originTimestamp=" + originCustomer.getTimeStamp() //$NON-NLS-1$
            + "&destinationBranchPath=" + encode(targetBranch.getPathName()) + "&destinationTimestamp=" + originCustomer.getTimeStamp(),
        null, null);
    assertEquals(empty.body(), 200, empty.status);
    assertFalse(readBooleanField(empty.body(), "executable")); //$NON-NLS-1$
    assertTrue(empty.body().contains("\"changeDocument\":null")); //$NON-NLS-1$

    CDORestConfiguration limitedConfiguration = new CDORestConfiguration();
    limitedConfiguration.setMaxAffectedObjects(1);
    CDORestService limitedService = new CDORestService(Map.of("test", getRepository()), limitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(limitedService);
      TestResponse limited = invokeWithQuery(limitedService, "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
      assertEquals(limited.body(), 200, limited.status);
      assertFalse(readBooleanField(limited.body(), "executable")); //$NON-NLS-1$
      assertTrue(limited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(limited.body(), "limitations").contains("affected-object-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(limitedService);
    }

    CDORestConfiguration workLimitedConfiguration = new CDORestConfiguration();
    workLimitedConfiguration.setMaxProcessingWork(1);
    workLimitedConfiguration.setMaxCollectionLimit(CDORestConfiguration.UNLIMITED);
    CDORestService workLimitedService = new CDORestService(Map.of("test", getRepository()), workLimitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(workLimitedService);
      TestResponse workLimited = invokeWithQuery(workLimitedService, "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
      assertEquals(workLimited.body(), 200, workLimited.status);
      assertFalse(readBooleanField(workLimited.body(), "executable")); //$NON-NLS-1$
      assertTrue(workLimited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(workLimited.body(), "limitations").contains("processing-work-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(workLimitedService);
    }

    CDORestConfiguration unlimitedCollectionConfiguration = new CDORestConfiguration();
    unlimitedCollectionConfiguration.setMaxCollectionLimit(CDORestConfiguration.UNLIMITED);
    CDORestService unlimitedCollectionService = new CDORestService(Map.of("test", getRepository()), unlimitedCollectionConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(unlimitedCollectionService);
      TestResponse unlimitedCollection = invokeWithQuery(unlimitedCollectionService, "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
      assertEquals(unlimitedCollection.body(), 200, unlimitedCollection.status);
      assertTrue(unlimitedCollection.body(), readBooleanField(unlimitedCollection.body(), "executable")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(unlimitedCollectionService);
    }

    CDORestConfiguration fullResponseLimitConfiguration = new CDORestConfiguration();
    fullResponseLimitConfiguration.setMaxCalculationResponseBytes(changeDocument.getBytes(StandardCharsets.UTF_8).length + 1);
    CDORestService fullResponseLimitedService = new CDORestService(Map.of("test", getRepository()), fullResponseLimitConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(fullResponseLimitedService);
      TestResponse responseTooLarge = invokeWithQuery(fullResponseLimitedService, "GET", "/api/cdo/v1/repositories/test/changesets", query, null, null); //$NON-NLS-1$
      assertEquals(responseTooLarge.body(), 200, responseTooLarge.status);
      assertFalse(readBooleanField(responseTooLarge.body(), "executable")); //$NON-NLS-1$
      assertTrue(responseTooLarge.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(responseTooLarge.body(), "limitations").contains("calculation-response-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(fullResponseLimitedService);
    }

    String invalidChangeDocument = "{\"operations\":[{\"op\":\"create\",\"id\":\"" + idString(supplierID) //$NON-NLS-1$
        + "\",\"type\":{\"package\":\"" + getModel1Package().getNsURI() + "\",\"name\":\"Supplier\"},\"identitySource\":{\"branch\":\"" //$NON-NLS-1$ //$NON-NLS-2$
        + destinationSupplier.getBranch().getPathName() + "\",\"timestamp\":" + destinationSupplier.getTimeStamp() + ",\"version\":2147483647}}]}"; //$NON-NLS-1$
    TestResponse rejectedIdentity = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetBranch.getPathName()), invalidChangeDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(rejectedIdentity.body(), 409, rejectedIdentity.status);

    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(comparison.body() + " Applied: " + applied.body(), 200, applied.status); //$NON-NLS-1$

    String duplicateIntegration = "{\"operations\":[{\"op\":\"create\",\"id\":\"" + idString(supplierID) //$NON-NLS-1$
        + "\",\"type\":{\"package\":\"" + getModel1Package().getNsURI() + "\",\"name\":\"Supplier\"},\"identitySource\":{\"branch\":\"" //$NON-NLS-1$ //$NON-NLS-2$
        + destinationSupplier.getBranch().getPathName() + "\",\"timestamp\":" + destinationSupplier.getTimeStamp() + ",\"version\":" //$NON-NLS-1$ //$NON-NLS-2$
        + destinationSupplier.getVersion() + "}}]}"; //$NON-NLS-1$
    TestResponse collision = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetBranch.getPathName()), duplicateIntegration, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(collision.body(), 409, collision.status);

    String reverseQuery = "originBranchPath=" + encode(sourceBranch.getPathName()) + "&originTimestamp=" + destinationCustomer.getTimeStamp() //$NON-NLS-1$
        + "&destinationBranchPath=" + encode(targetBranch.getPathName()) + "&destinationTimestamp=" + originCustomer.getTimeStamp(); //$NON-NLS-1$
    TestResponse reverse = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/changesets", reverseQuery, null, null); //$NON-NLS-1$
    assertEquals(reverse.body(), 200, reverse.status);
    assertTrue(reverse.body(), readBooleanField(reverse.body(), "executable")); //$NON-NLS-1$
    TestResponse reverseApplied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(reverseApplyBranch.getPathName()), extractChangeDocument(reverse.body()), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(reverse.body() + " Applied: " + reverseApplied.body(), 200, reverseApplied.status); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(targetBranch);
      Customer verifiedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      Supplier verifiedSupplier = (Supplier)CDOUtil.getEObject(verify.getObject(supplierID));
      PurchaseOrder verifiedOrder = (PurchaseOrder)CDOUtil.getEObject(verify.getObject(orderID));
      Image verifiedImage = (Image)CDOUtil.getEObject(verify.getObject(imageID));
      CDOResource verifiedResource = (CDOResource)CDOUtil.getEObject(verify.getObject(resourceID));
      assertEquals("After repository change set", verifiedCustomer.getName()); //$NON-NLS-1$
      assertEquals(supplierID, CDOUtil.getCDOObject(verifiedSupplier).cdoID());
      assertEquals(orderID, CDOUtil.getCDOObject(verifiedOrder).cdoID());
      assertTrue(verifiedSupplier.getPurchaseOrders().contains(verifiedOrder));
      assertSame(verifiedSupplier, verifiedOrder.getSupplier());
      assertTrue(Arrays.equals(blob, verifiedImage.getData().getBytes()));
      assertTrue(verifiedResource.getContents().contains(verifiedSupplier));
      assertTrue(verifiedResource.getContents().contains(verifiedOrder));
      verify.close();

      CDOTransaction reverseVerify = verifySession.openTransaction(reverseApplyBranch);
      Customer reversedCustomer = (Customer)CDOUtil.getEObject(reverseVerify.getObject(customerID));
      CDOResource reversedResource = (CDOResource)CDOUtil.getEObject(reverseVerify.getObject(resourceID));
      assertEquals("Before repository change set", reversedCustomer.getName()); //$NON-NLS-1$
      assertFalse(reversedResource.getContents().stream().anyMatch(object -> supplierID.equals(CDOUtil.getCDOObject(object).cdoID())));
      assertFalse(reversedResource.getContents().stream().anyMatch(object -> orderID.equals(CDOUtil.getCDOObject(object).cdoID())));
      assertFalse(reversedResource.getContents().stream().anyMatch(object -> imageID.equals(CDOUtil.getCDOObject(object).cdoID())));
      reverseVerify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testNativeMergeChangeDocumentAppliesAndMatchesNativeMerge() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID customerID;
    CDOID targetProductID;
    CDOID sourceProductID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch nativeTargetBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-native-merge")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("base-name"); //$NON-NLS-1$
      customer.setCity("base-city"); //$NON-NLS-1$
      customer.setStreet("base-street"); //$NON-NLS-1$
      resource.getContents().add(customer);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(customer).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-native-merge-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-native-merge-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("source-name"); //$NON-NLS-1$
      Product1 sourceProduct = getModel1Factory().createProduct1();
      sourceProduct.setName("source-product"); //$NON-NLS-1$
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().add(sourceProduct);
      sourceTimeStamp = source.commit().getTimeStamp();
      sourceProductID = CDOUtil.getCDOObject(sourceProduct).cdoID();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      targetCustomer.setCity("target-city"); //$NON-NLS-1$
      Product1 targetProduct = getModel1Factory().createProduct1();
      targetProduct.setName("target-product"); //$NON-NLS-1$
      CDOResource targetResource = (CDOResource)CDOUtil.getEObject(target.getObject(resourceID));
      targetResource.getContents().add(targetProduct);
      targetTimeStamp = target.commit().getTimeStamp();
      targetProductID = CDOUtil.getCDOObject(targetProduct).cdoID();
      nativeTargetBranch = targetBranch.createBranch(getBranchName("rest-native-merge-native-target"), targetTimeStamp); //$NON-NLS-1$
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    String mergeQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse staleMerge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", mergeQuery, null, null); //$NON-NLS-1$
    assertEquals(staleMerge.body(), 200, staleMerge.status);
    assertTrue(staleMerge.body(), readBooleanField(staleMerge.body(), "executable")); //$NON-NLS-1$
    String staleDocument = extractChangeDocument(staleMerge.body());

    CDOSession advanceSession = openSession();

    try
    {
      CDOTransaction targetAdvance = advanceSession.openTransaction(targetBranch);
      Customer changed = (Customer)CDOUtil.getEObject(targetAdvance.getObject(customerID));
      changed.setStreet("late-target-street"); //$NON-NLS-1$
      targetAdvance.commit();
      targetAdvance.close();

      CDOTransaction nativeAdvance = advanceSession.openTransaction(nativeTargetBranch);
      Customer nativeChanged = (Customer)CDOUtil.getEObject(nativeAdvance.getObject(customerID));
      nativeChanged.setStreet("late-target-street"); //$NON-NLS-1$
      nativeAdvance.commit();
      nativeAdvance.close();
    }
    finally
    {
      closeSession(advanceSession);
    }

    TestResponse staleApply = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetBranch.getPathName()), staleDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(staleApply.body(), 409, staleApply.status);

    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", //$NON-NLS-1$
        "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp + "&targetBranchPath=" //$NON-NLS-1$
            + encode(targetBranch.getPathName()),
        null, null);
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String changeDocument = extractChangeDocument(merge.body());
    assertTrue(changeDocument, changeDocument.contains("\"identitySource\"")); //$NON-NLS-1$
    assertTrue(changeDocument, changeDocument.contains(idString(sourceProductID)));

    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(merge.body() + " Applied: " + applied.body(), 200, applied.status); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction nativeTarget = verifySession.openTransaction(nativeTargetBranch);
      nativeTarget.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      nativeTarget.commit();
      nativeTarget.close();

      CDOTransaction actual = verifySession.openTransaction(targetBranch);
      Customer actualCustomer = (Customer)CDOUtil.getEObject(actual.getObject(customerID));
      CDOResource actualResource = (CDOResource)CDOUtil.getEObject(actual.getObject(resourceID));
      List<CDOID> actualContents = new ArrayList<>();

      for (EObject object : actualResource.getContents())
      {
        actualContents.add(CDOUtil.getCDOObject(object).cdoID());
      }

      String actualName = actualCustomer.getName();
      String actualCity = actualCustomer.getCity();
      String actualStreet = actualCustomer.getStreet();
      assertEquals("source-name", actualName); //$NON-NLS-1$
      assertEquals("target-city", actualCity); //$NON-NLS-1$
      assertEquals("late-target-street", actualStreet); //$NON-NLS-1$
      assertTrue(actualContents.contains(targetProductID));
      assertTrue(actualContents.contains(sourceProductID));
      assertEquals(sourceProductID, CDOUtil.getCDOObject(CDOUtil.getEObject(actual.getObject(sourceProductID))).cdoID());
      actual.close();

      CDOTransaction equivalent = verifySession.openTransaction(nativeTargetBranch);
      Customer equivalentCustomer = (Customer)CDOUtil.getEObject(equivalent.getObject(customerID));
      CDOResource equivalentResource = (CDOResource)CDOUtil.getEObject(equivalent.getObject(resourceID));
      List<CDOID> equivalentContents = new ArrayList<>();

      for (EObject object : equivalentResource.getContents())
      {
        equivalentContents.add(CDOUtil.getCDOObject(object).cdoID());
      }

      assertEquals(actualContents, equivalentContents);
      assertEquals(actualName, equivalentCustomer.getName());
      assertEquals(actualCity, equivalentCustomer.getCity());
      assertEquals(actualStreet, equivalentCustomer.getStreet());
      equivalent.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testNativeEmptyMergeDoesNotPersistHistory() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    long sourceTimeStamp;
    long baseTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-empty-history-merge")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("original"); //$NON-NLS-1$
      resource.getContents().add(customer);
      baseTimeStamp = setup.commit().getTimeStamp();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-empty-history-merge-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-empty-history-merge-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("intermediate"); //$NON-NLS-1$
      source.commit();
      sourceCustomer.setName("original"); //$NON-NLS-1$
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      assertEquals("original", targetCustomer.getName()); //$NON-NLS-1$
      CDOChangeSetData nativeMerge = target.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue("The merge has no object changes because source and target values match", nativeMerge.isEmpty()); //$NON-NLS-1$
      CDOCommitInfo mergeCommit = target.commit();
      assertNotNull("Native CDO returns the selected source endpoint on the local transaction result", mergeCommit); //$NON-NLS-1$
      assertNotNull("The local transaction result retains merge-source metadata", mergeCommit.getMergeSource()); //$NON-NLS-1$
      assertEquals(sourceBranch.getPathName(), mergeCommit.getMergeSource().getBranch().getPathName());
      assertEquals(sourceTimeStamp, mergeCommit.getMergeSource().getTimeStamp());
      target.close();

      CDOSession verificationSession = openSession();

      try
      {
        CDOBranch verificationTargetBranch = verificationSession.getBranchManager().getBranch(targetBranch.getID());
        assertEquals("An ineffective merge must not create a durable target branch commit", 0L, //$NON-NLS-1$
            verificationSession.getCommitInfoManager().getLastCommitOfBranch(verificationTargetBranch, true));
        assertEquals(0L, verificationTargetBranch.getHead().getTimeStamp());
      }
      finally
      {
        closeSession(verificationSession);
      }

      String coordinates = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
          + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + baseTimeStamp; //$NON-NLS-1$
      TestResponse calculation = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", coordinates, null, null); //$NON-NLS-1$
      assertEquals(calculation.body(), 200, calculation.status);
      Map<String, Object> calculationResult = readJSONDocument(calculation.body());
      assertEquals(calculation.body(), "empty", calculationResult.get("status")); //$NON-NLS-1$
      assertEquals(Boolean.FALSE, calculationResult.get("executable")); //$NON-NLS-1$
      assertNull(calculationResult.get("changeDocument")); //$NON-NLS-1$
      assertNull(calculationResult.get("commit")); //$NON-NLS-1$
      assertTrue(((List<?>)calculationResult.get("limitations")).isEmpty()); //$NON-NLS-1$

      TestResponse application = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", coordinates, //$NON-NLS-1$
          "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(application.body(), 200, application.status);
      Map<String, Object> applicationResult = readJSONDocument(application.body());
      assertEquals("empty", applicationResult.get("status")); //$NON-NLS-1$
      assertEquals(Boolean.FALSE, applicationResult.get("executable")); //$NON-NLS-1$
      assertNull(applicationResult.get("changeDocument")); //$NON-NLS-1$
      assertNull(applicationResult.get("commit")); //$NON-NLS-1$
      assertTrue(((List<?>)applicationResult.get("limitations")).isEmpty()); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestAutomaticMergeApplicationPersistsNativeHistoryAndRemerges() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch nativeTargetBranch;
    CDOBranch ordinaryTargetBranch;
    long sourceTimeStamp;
    long sourceSecondTimeStamp;
    long sourceThirdTimeStamp;
    long targetTimeStamp;
    long ordinaryTargetTimeStamp;
    long baseTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-automatic-merge")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("base-name"); //$NON-NLS-1$
      customer.setCity("base-city"); //$NON-NLS-1$
      customer.setStreet("base-street"); //$NON-NLS-1$
      resource.getContents().add(customer);
      baseTimeStamp = setup.commit().getTimeStamp();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-automatic-merge-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-automatic-merge-target"), baseTimeStamp); //$NON-NLS-1$
      ordinaryTargetBranch = setup.getBranch().createBranch(getBranchName("rest-ordinary-merge-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("source-name"); //$NON-NLS-1$
      sourceTimeStamp = source.commit().getTimeStamp();
      sourceCustomer.setStreet("source-street"); //$NON-NLS-1$
      sourceSecondTimeStamp = source.commit().getTimeStamp();
      sourceCustomer.setCity("source-city"); //$NON-NLS-1$
      sourceThirdTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      targetCustomer.setCity("target-city"); //$NON-NLS-1$
      targetTimeStamp = target.commit().getTimeStamp();
      nativeTargetBranch = targetBranch.createBranch(getBranchName("rest-native-first-merge-target"), targetTimeStamp); //$NON-NLS-1$
      target.close();

      CDOTransaction ordinaryTarget = session.openTransaction(ordinaryTargetBranch);
      Customer ordinaryCustomer = (Customer)CDOUtil.getEObject(ordinaryTarget.getObject(customerID));
      ordinaryCustomer.setCity("ordinary-target-city"); //$NON-NLS-1$
      ordinaryTargetTimeStamp = ordinaryTarget.commit().getTimeStamp();
      ordinaryTarget.close();
    }
    finally
    {
      closeSession(session);
    }

    String source = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp; //$NON-NLS-1$
    String firstApplyQuery = source + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
        + "&baseMode=auto&apply=true"; //$NON-NLS-1$

    String firstInspectionQuery = source + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
        + "&baseMode=auto"; //$NON-NLS-1$
    TestResponse firstInspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", firstInspectionQuery, null, null); //$NON-NLS-1$
    assertEquals(firstInspection.body(), 200, firstInspection.status);
    assertTrue(firstInspection.body(), readBooleanField(firstInspection.body(), "executable")); //$NON-NLS-1$
    assertTrue(readStringArrayField(firstInspection.body(), "limitations").isEmpty()); //$NON-NLS-1$
    String firstMergeDocument = extractChangeDocument(firstInspection.body());

    CDORestConfiguration responseLimitedApplyConfiguration = new CDORestConfiguration();
    responseLimitedApplyConfiguration.setMaxCalculationResponseBytes(firstMergeDocument.getBytes(StandardCharsets.UTF_8).length + 1);
    CDORestService responseLimitedApplyService = new CDORestService(Map.of("test", getRepository()), responseLimitedApplyConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(responseLimitedApplyService);
      TestResponse responseLimitedApply = invokeMergeWithCoordinates(responseLimitedApplyService, "apply", "/api/cdo/v1/repositories/test/merges/apply", //$NON-NLS-1$
          firstApplyQuery, "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$
      assertEquals(responseLimitedApply.body(), 200, responseLimitedApply.status);
      assertFalse(readBooleanField(responseLimitedApply.body(), "executable")); //$NON-NLS-1$
      assertTrue(responseLimitedApply.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(responseLimitedApply.body(), "limitations").contains("calculation-response-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(responseLimitedApplyService);
    }

    IRepository.WriteAccessHandler failedMergeApplication = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        if (commitContext.getCommitMergeSource() != null)
        {
          throw new IllegalStateException("private merge persistence detail"); //$NON-NLS-1$
        }
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    getRepository().addHandler(failedMergeApplication);

    try
    {
      TestResponse failedApplication = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", firstApplyQuery, //$NON-NLS-1$
          "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(failedApplication.body(), 500, failedApplication.status);
      assertEquals("commit-failed", readStringField(failedApplication.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
      assertFalse(failedApplication.body(), failedApplication.body().contains("private merge persistence detail")); //$NON-NLS-1$
    }
    finally
    {
      getRepository().removeHandler(failedMergeApplication);
    }

    CDOSession failedApplyVerificationSession = openSession();

    try
    {
      CDOBranch verificationTargetBranch = failedApplyVerificationSession.getBranchManager().getBranch(targetBranch.getID());
      assertEquals(targetTimeStamp, failedApplyVerificationSession.getCommitInfoManager().getLastCommitOfBranch(verificationTargetBranch, true));
      assertNull(failedApplyVerificationSession.getCommitInfoManager().getCommitInfo(targetTimeStamp, true).getMergeSource());
    }
    finally
    {
      closeSession(failedApplyVerificationSession);
    }

    CDOSession preflightVerificationSession = openSession();

    try
    {
      CDOBranch verificationTargetBranch = preflightVerificationSession.getBranchManager().getBranch(targetBranch.getID());
      assertEquals(targetTimeStamp, preflightVerificationSession.getCommitInfoManager().getLastCommitOfBranch(verificationTargetBranch, true));
      assertNull(preflightVerificationSession.getCommitInfoManager().getCommitInfo(targetTimeStamp, true).getMergeSource());
      CDOTransaction preflightVerification = preflightVerificationSession.openTransaction(targetBranch);
      Customer preflightCustomer = (Customer)CDOUtil.getEObject(preflightVerification.getObject(customerID));
      assertEquals("base-name", preflightCustomer.getName()); //$NON-NLS-1$
      assertEquals("target-city", preflightCustomer.getCity()); //$NON-NLS-1$
      assertEquals("base-street", preflightCustomer.getStreet()); //$NON-NLS-1$
      preflightVerification.close();
    }
    finally
    {
      closeSession(preflightVerificationSession);
    }

    TestResponse firstApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", firstApplyQuery, //$NON-NLS-1$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(firstApply.body(), 200, firstApply.status);
    assertMergeApplied(firstApply.body());
    long firstMergeTimeStamp = readCommitTimeStamp(firstApply.body());

    TestResponse firstHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=" + encode(targetBranch.getPathName()) + "&limit=1", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(firstHistory.body(), 200, firstHistory.status);
    assertMergeSource(firstHistory.body(), sourceBranch.getPathName(), sourceTimeStamp);

    String autoInspectionQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&targetBranchPath=" + encode(targetBranch.getPathName()) //$NON-NLS-1$
        + "&baseMode=auto"; //$NON-NLS-1$
    TestResponse autoInspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", autoInspectionQuery, null, null); //$NON-NLS-1$
    assertEquals(autoInspection.body(), 200, autoInspection.status);
    assertTrue(autoInspection.body(), autoInspection.body().contains("\"baseMode\":\"auto\"")); //$NON-NLS-1$
    assertEquals(sourceTimeStamp, readPointTimeStamp(autoInspection.body(), "sourceBase")); //$NON-NLS-1$
    assertEquals(firstMergeTimeStamp, readPointTimeStamp(autoInspection.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(firstMergeTimeStamp, readPointTimeStamp(autoInspection.body(), "resultBase")); //$NON-NLS-1$

    String secondApplyQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" //$NON-NLS-1$
        + sourceSecondTimeStamp + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + firstMergeTimeStamp //$NON-NLS-1$ //$NON-NLS-2$
        + "&baseMode=auto&apply=true"; //$NON-NLS-1$
    TestResponse secondApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", secondApplyQuery, //$NON-NLS-1$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(secondApply.body(), 200, secondApply.status);
    long secondMergeTimeStamp = readCommitTimeStamp(secondApply.body());

    CDOSession nativeMergeSession = openSession();
    long nativeMergeTimeStamp;

    try
    {
      CDOTransaction nativeMerge = nativeMergeSession.openTransaction(nativeTargetBranch);
      nativeMerge.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      nativeMergeTimeStamp = nativeMerge.commit().getTimeStamp();
      nativeMerge.close();
    }
    finally
    {
      closeSession(nativeMergeSession);
    }

    String restAfterNativeQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceSecondTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(nativeTargetBranch.getPathName()) + "&targetTimestamp=" + nativeMergeTimeStamp + "&baseMode=auto&apply=true"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse restAfterNative = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", restAfterNativeQuery, //$NON-NLS-1$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(restAfterNative.body(), 200, restAfterNative.status);
    long restAfterNativeTimeStamp = readCommitTimeStamp(restAfterNative.body());

    TestResponse ordinaryMerge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", //$NON-NLS-1$
        "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceThirdTimeStamp //$NON-NLS-1$
            + "&targetBranchPath=" + encode(ordinaryTargetBranch.getPathName()) + "&targetTimestamp=" + ordinaryTargetTimeStamp //$NON-NLS-1$
            + "&baseMode=asymmetric&targetBaseBranchPath=MAIN&targetBaseTimestamp=" + baseTimeStamp + "&sourceBaseBranchPath=" //$NON-NLS-1$
            + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + baseTimeStamp, //$NON-NLS-1$
        null, null);
    assertEquals(ordinaryMerge.body(), 200, ordinaryMerge.status);
    assertFalse(ordinaryMerge.body(), readBooleanField(ordinaryMerge.body(), "executable")); //$NON-NLS-1$
    assertTrue(ordinaryMerge.body(), ordinaryMerge.body().contains("source-city")); //$NON-NLS-1$
    assertTrue(ordinaryMerge.body(), ordinaryMerge.body().contains("ordinary-target-city")); //$NON-NLS-1$
    assertTrue(ordinaryMerge.body(), ordinaryMerge.body().contains("\"baseMode\":\"asymmetric\"")); //$NON-NLS-1$
    assertEquals(baseTimeStamp, readPointTimeStamp(ordinaryMerge.body(), "sourceBase")); //$NON-NLS-1$
    assertTrue(ordinaryMerge.body(), ordinaryMerge.body().contains("\"targetBase\"")); //$NON-NLS-1$
    String asymmetricQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceThirdTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(ordinaryTargetBranch.getPathName()) + "&targetTimestamp=" + ordinaryTargetTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&targetBaseBranchPath=MAIN&targetBaseTimestamp=" + baseTimeStamp + "&sourceBaseBranchPath=" //$NON-NLS-1$
        + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + baseTimeStamp; //$NON-NLS-1$
    String asymmetricResolution = "{\"resolutions\":[" + resolution(customerID, getModel1Package().getNsURI(), "city", "TARGET_OVER_SOURCE") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    TestResponse asymmetricResolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", asymmetricQuery, //$NON-NLS-1$
        asymmetricResolution, "application/json"); //$NON-NLS-1$
    assertEquals(asymmetricResolved.body(), 200, asymmetricResolved.status);
    assertTrue(asymmetricResolved.body(), readBooleanField(asymmetricResolved.body(), "executable")); //$NON-NLS-1$
    TestResponse ordinaryApply = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(ordinaryTargetBranch.getPathName()), extractChangeDocument(asymmetricResolved.body()), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(ordinaryApply.body(), 200, ordinaryApply.status);
    long ordinaryTimeStamp = readLongField(ordinaryApply.body(), "timestamp"); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(firstMergeTimeStamp, true).getMergeSource().getTimeStamp());
      assertEquals(sourceBranch.getPathName(),
          verifySession.getCommitInfoManager().getCommitInfo(firstMergeTimeStamp, true).getMergeSource().getBranch().getPathName());
      assertEquals(sourceSecondTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(secondMergeTimeStamp, true).getMergeSource().getTimeStamp());
      assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(nativeMergeTimeStamp, true).getMergeSource().getTimeStamp());
      assertEquals(sourceSecondTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(restAfterNativeTimeStamp, true).getMergeSource().getTimeStamp());
      assertNull(verifySession.getCommitInfoManager().getCommitInfo(ordinaryTimeStamp, true).getMergeSource());

      CDOTransaction verify = verifySession.openTransaction(targetBranch);
      Customer actual = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      assertEquals("source-name", actual.getName()); //$NON-NLS-1$
      assertEquals("target-city", actual.getCity()); //$NON-NLS-1$
      assertEquals("source-street", actual.getStreet()); //$NON-NLS-1$
      verify.close();

      CDOTransaction nativeClient = verifySession.openTransaction(targetBranch);
      CDOChangeSetData alreadyMerged = nativeClient.merge(sourceBranch.getPoint(sourceSecondTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue(alreadyMerged.isEmpty());
      assertFalse(nativeClient.isDirty());
      nativeClient.close();

      CDOTransaction verifyNativeThenRest = verifySession.openTransaction(nativeTargetBranch);
      Customer afterNativeThenRest = (Customer)CDOUtil.getEObject(verifyNativeThenRest.getObject(customerID));
      assertEquals("source-name", afterNativeThenRest.getName()); //$NON-NLS-1$
      assertEquals("target-city", afterNativeThenRest.getCity()); //$NON-NLS-1$
      assertEquals("source-street", afterNativeThenRest.getStreet()); //$NON-NLS-1$
      CDOChangeSetData nativeAlreadyMerged = verifyNativeThenRest.merge(sourceBranch.getPoint(sourceSecondTimeStamp),
          new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue(nativeAlreadyMerged.isEmpty());
      verifyNativeThenRest.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestAutomaticMergeUsesReciprocalNativeMergeHistoryResultBase() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch nativeTargetBranch;
    long commonBaseTimeStamp;
    long targetMergeSourceTimeStamp;
    long sourceMergeTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-reciprocal-merge-history")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("common-name"); //$NON-NLS-1$
      customer.setCity("common-city"); //$NON-NLS-1$
      customer.setStreet("common-street"); //$NON-NLS-1$
      resource.getContents().add(customer);
      commonBaseTimeStamp = setup.commit().getTimeStamp();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-reciprocal-source"), commonBaseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-reciprocal-target"), commonBaseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("source-name"); //$NON-NLS-1$
      source.commit();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      targetCustomer.setCity("target-first-city"); //$NON-NLS-1$
      targetMergeSourceTimeStamp = target.commit().getTimeStamp();
      target.close();

      CDOTransaction reciprocalSource = session.openTransaction(sourceBranch);
      reciprocalSource.merge(targetBranch.getPoint(targetMergeSourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      sourceMergeTimeStamp = reciprocalSource.commit().getTimeStamp();
      reciprocalSource.close();

      CDOTransaction laterTarget = session.openTransaction(targetBranch);
      Customer laterTargetCustomer = (Customer)CDOUtil.getEObject(laterTarget.getObject(customerID));
      laterTargetCustomer.setStreet("target-later-street"); //$NON-NLS-1$
      targetTimeStamp = laterTarget.commit().getTimeStamp();
      nativeTargetBranch = laterTarget.getBranch().createBranch(getBranchName("native-reciprocal-target"), targetTimeStamp); //$NON-NLS-1$
      laterTarget.close();
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceMergeTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp + "&baseMode=auto"; //$NON-NLS-1$
    TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(inspection.body(), 200, inspection.status);
    assertTrue(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
    assertEquals(commonBaseTimeStamp, readPointTimeStamp(inspection.body(), "sourceBase")); //$NON-NLS-1$
    assertEquals(targetMergeSourceTimeStamp, readPointTimeStamp(inspection.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(commonBaseTimeStamp, readPointTimeStamp(inspection.body(), "resultBase")); //$NON-NLS-1$

    TestResponse applied = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", query + "&apply=true", //$NON-NLS-1$ //$NON-NLS-2$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(applied.body(), 200, applied.status);
    long restMergeTimeStamp = readCommitTimeStamp(applied.body());

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(targetBranch);
      Customer actual = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      assertEquals("source-name", actual.getName()); //$NON-NLS-1$
      assertEquals("target-first-city", actual.getCity()); //$NON-NLS-1$
      assertEquals("target-later-street", actual.getStreet()); //$NON-NLS-1$
      assertEquals(sourceBranch.getPathName(),
          verifySession.getCommitInfoManager().getCommitInfo(restMergeTimeStamp, true).getMergeSource().getBranch().getPathName());
      assertEquals(sourceMergeTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(restMergeTimeStamp, true).getMergeSource().getTimeStamp());
      assertTrue(verify.merge(sourceBranch.getPoint(sourceMergeTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued()).isEmpty());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }

    CDOSession nativeSession = openSession();

    try
    {
      CDOTransaction nativeMerge = nativeSession.openTransaction(nativeTargetBranch);
      CDOChangeSetData nativeMergeData = nativeMerge.merge(sourceBranch.getPoint(sourceMergeTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertFalse(nativeMergeData.isEmpty());
      long nativeMergeTimeStamp = nativeMerge.commit().getTimeStamp();
      nativeMerge.close();

      CDOTransaction verifyNative = nativeSession.openTransaction(nativeTargetBranch);
      Customer actual = (Customer)CDOUtil.getEObject(verifyNative.getObject(customerID));
      assertEquals("source-name", actual.getName()); //$NON-NLS-1$
      assertEquals("target-first-city", actual.getCity()); //$NON-NLS-1$
      assertEquals("target-later-street", actual.getStreet()); //$NON-NLS-1$
      assertEquals(sourceMergeTimeStamp, nativeSession.getCommitInfoManager().getCommitInfo(nativeMergeTimeStamp, true).getMergeSource().getTimeStamp());
      verifyNative.close();
    }
    finally
    {
      closeSession(nativeSession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testCompleteMergeUsesNativeOptimisticConcurrencyAfterTargetHeadValidation() throws Exception
  {
    assumeFalse("The race characterization requires overlapping repository commit execution", getRepository().isSerializingCommits()); //$NON-NLS-1$

    CDOSession session = openSession();
    CDOID representedCustomerID;
    CDOID changedCustomerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch nativeTargetBranch;
    long baseTimeStamp;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-merge-concurrent-native")); //$NON-NLS-1$
      Customer representedCustomer = getModel1Factory().createCustomer();
      representedCustomer.setName("represented-base"); //$NON-NLS-1$
      Customer changedCustomer = getModel1Factory().createCustomer();
      changedCustomer.setName("unchanged-base"); //$NON-NLS-1$
      resource.getContents().add(representedCustomer);
      resource.getContents().add(changedCustomer);
      setup.commit();
      representedCustomerID = CDOUtil.getCDOObject(representedCustomer).cdoID();
      changedCustomerID = CDOUtil.getCDOObject(changedCustomer).cdoID();
      baseTimeStamp = CDOUtil.getCDOObject(representedCustomer).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-merge-concurrent-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-merge-concurrent-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceRepresentedCustomer = (Customer)CDOUtil.getEObject(source.getObject(representedCustomerID));
      Customer sourceChangedCustomer = (Customer)CDOUtil.getEObject(source.getObject(changedCustomerID));
      sourceRepresentedCustomer.setName("represented-source"); //$NON-NLS-1$
      sourceChangedCustomer.setName("changed-source"); //$NON-NLS-1$
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetRepresentedCustomer = (Customer)CDOUtil.getEObject(target.getObject(representedCustomerID));
      targetRepresentedCustomer.setName("represented-source"); //$NON-NLS-1$
      targetTimeStamp = target.commit().getTimeStamp();
      nativeTargetBranch = targetBranch.createBranch(getBranchName("native-merge-concurrent-target"), targetTimeStamp); //$NON-NLS-1$
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    CountDownLatch restCommitAtWriteAccess = new CountDownLatch(1);
    CountDownLatch releaseRestCommit = new CountDownLatch(1);
    AtomicReference<Set<CDOID>> restCommitDirtyIDs = new AtomicReference<>();
    AtomicReference<InternalCommitContext> restCommitContext = new AtomicReference<>();
    AtomicBoolean commitGateTimedOut = new AtomicBoolean();
    IRepository.WriteAccessHandler commitGate = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        if (transaction.getBranch().getID() == targetBranch.getID() && commitContext.getCommitMergeSource() != null)
        {
          restCommitContext.set((InternalCommitContext)commitContext);
          Set<CDOID> dirtyIDs = new HashSet<>();
          for (InternalCDORevisionDelta delta : commitContext.getDirtyObjectDeltas())
          {
            dirtyIDs.add(delta.getID());
          }

          restCommitDirtyIDs.set(dirtyIDs);
          restCommitAtWriteAccess.countDown();
          try
          {
            if (!releaseRestCommit.await(10, TimeUnit.SECONDS))
            {
              commitGateTimedOut.set(true);
              throw new IllegalStateException("Timed out waiting to release the REST merge commit."); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while holding the REST merge commit.", ex); //$NON-NLS-1$
          }
        }
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    getRepository().addHandler(commitGate);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try
    {
      String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
          + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
          + "&baseBranchPath=MAIN&baseTimestamp=" + baseTimeStamp + "&apply=true"; //$NON-NLS-1$
      String inspectionQuery = query.replace("&apply=true", ""); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", inspectionQuery, null, null); //$NON-NLS-1$
      assertEquals(inspection.body(), 200, inspection.status);
      assertTrue(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
      String changeDocument = extractChangeDocument(inspection.body());
      assertFalse("The represented source object must be absent from the REST application document", //$NON-NLS-1$
          changeDocument.contains(idString(representedCustomerID)));
      assertTrue("The independently changed source object must occur in the REST application document", //$NON-NLS-1$
          changeDocument.contains(idString(changedCustomerID)));

      Future<TestResponse> restMerge = executor.submit(() -> invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", query, //$NON-NLS-1$
          "{\"resolutions\":[]}", "application/json")); //$NON-NLS-1$ //$NON-NLS-2$

      assertTrue("The REST merge must reach the native write phase after its target-head check", //$NON-NLS-1$
          restCommitAtWriteAccess.await(10, TimeUnit.SECONDS));
      assertFalse("The represented object is not part of the REST commit write set", //$NON-NLS-1$
          restCommitDirtyIDs.get().contains(representedCustomerID));
      assertTrue("The independent source change is part of the REST commit write set", //$NON-NLS-1$
          restCommitDirtyIDs.get().contains(changedCustomerID));

      CountDownLatch concurrentNativeCommitStarted = new CountDownLatch(1);
      Future<Long> concurrentNativeCommit = executor.submit(() -> {
        CDOSession concurrentSession = openSession();

        try
        {
          CDOTransaction concurrent = concurrentSession.openTransaction(targetBranch);
          Customer representedCustomer = (Customer)CDOUtil.getEObject(concurrent.getObject(representedCustomerID));
          representedCustomer.setName("concurrent-native-value"); //$NON-NLS-1$
          concurrentNativeCommitStarted.countDown();
          long timeStamp = concurrent.commit().getTimeStamp();
          concurrent.close();
          return timeStamp;
        }
        finally
        {
          closeSession(concurrentSession);
        }
      });

      assertTrue("The concurrent native commit must reach commit execution", concurrentNativeCommitStarted.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      releaseRestCommit.countDown();
      TestResponse response = restMerge.get(10, TimeUnit.SECONDS);
      assertFalse("The native write-access test gate must not time out", commitGateTimedOut.get()); //$NON-NLS-1$
      long concurrentTimeStamp = concurrentNativeCommit.get(10, TimeUnit.SECONDS);
      assertTrue(targetTimeStamp < concurrentTimeStamp);
      assertEquals(response.body(), 200, response.status);
      long restMergeTimeStamp = readCommitTimeStamp(response.body());
      InternalCommitContext failedCommitContext = restCommitContext.get();
      assertNotNull("The REST merge must reach its native commit context", failedCommitContext); //$NON-NLS-1$
      assertNull(failedCommitContext.getFailure());
      assertNull(failedCommitContext.getRollbackMessage());

      CDOSession verifySession = openSession();

      try
      {
        assertNull(verifySession.getCommitInfoManager().getCommitInfo(concurrentTimeStamp, true).getMergeSource());

        CDOTransaction verify = verifySession.openTransaction(targetBranch);
        Customer representedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(representedCustomerID));
        Customer changedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(changedCustomerID));
        assertEquals("concurrent-native-value", representedCustomer.getName()); //$NON-NLS-1$
        assertEquals("changed-source", changedCustomer.getName()); //$NON-NLS-1$
        assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(restMergeTimeStamp, true).getMergeSource().getTimeStamp());
        CDOChangeSetData subsequentMerge = verify.merge(sourceBranch.getPoint(sourceTimeStamp),
            new DefaultCDOMerger.PerFeature.ManyValued(DefaultCDOMerger.ResolutionPreference.TARGET_OVER_SOURCE));
        assertTrue("Native merge history treats the recorded source endpoint as integrated", subsequentMerge.isEmpty()); //$NON-NLS-1$
        verify.close();
      }
      finally
      {
        closeSession(verifySession);
      }

      CDOSession nativeSession = openSession();

      try
      {
        CDOTransaction nativeMerge = nativeSession.openTransaction(nativeTargetBranch);
        CDOChangeSetData nativeMergeData = nativeMerge.merge(sourceBranch.getPoint(sourceTimeStamp),
            new DefaultCDOMerger.PerFeature.ManyValued(DefaultCDOMerger.ResolutionPreference.TARGET_OVER_SOURCE));
        assertFalse(nativeMergeData.isEmpty());

        CDOTransaction nativeConcurrent = nativeSession.openTransaction(nativeTargetBranch);
        Customer nativeRepresentedCustomer = (Customer)CDOUtil.getEObject(nativeConcurrent.getObject(representedCustomerID));
        nativeRepresentedCustomer.setName("native-concurrent-value"); //$NON-NLS-1$
        long nativeConcurrentTimeStamp = nativeConcurrent.commit().getTimeStamp();
        nativeConcurrent.close();

        long nativeMergeTimeStamp = nativeMerge.commit().getTimeStamp();
        nativeMerge.close();
        assertNull(nativeSession.getCommitInfoManager().getCommitInfo(nativeConcurrentTimeStamp, true).getMergeSource());
        assertEquals(sourceTimeStamp, nativeSession.getCommitInfoManager().getCommitInfo(nativeMergeTimeStamp, true).getMergeSource().getTimeStamp());

        CDOTransaction verifyNative = nativeSession.openTransaction(nativeTargetBranch);
        assertEquals("native-concurrent-value", ((Customer)CDOUtil.getEObject(verifyNative.getObject(representedCustomerID))).getName()); //$NON-NLS-1$
        assertEquals("changed-source", ((Customer)CDOUtil.getEObject(verifyNative.getObject(changedCustomerID))).getName()); //$NON-NLS-1$
        assertTrue(verifyNative.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued()).isEmpty());
        verifyNative.close();
      }
      finally
      {
        closeSession(nativeSession);
      }
    }
    finally
    {
      releaseRestCommit.countDown();
      getRepository().removeHandler(commitGate);
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testExplicitAsymmetricMergeHistoryUsesSelectedSourceEndpoint() throws Exception
  {
    CDOSession session = openSession();
    CDOID firstCustomerID;
    CDOID secondCustomerID;
    CDOBranch sourceBranch;
    CDOBranch restTargetBranch;
    CDOBranch nativeTargetBranch;
    long commonBaseTimeStamp;
    long selectedSourceBaseTimeStamp;
    long sourceTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-explicit-base-history")); //$NON-NLS-1$
      Customer firstCustomer = getModel1Factory().createCustomer();
      firstCustomer.setName("first-base"); //$NON-NLS-1$
      Customer secondCustomer = getModel1Factory().createCustomer();
      secondCustomer.setName("second-base"); //$NON-NLS-1$
      resource.getContents().add(firstCustomer);
      resource.getContents().add(secondCustomer);
      commonBaseTimeStamp = setup.commit().getTimeStamp();
      firstCustomerID = CDOUtil.getCDOObject(firstCustomer).cdoID();
      secondCustomerID = CDOUtil.getCDOObject(secondCustomer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-explicit-base-source"), commonBaseTimeStamp); //$NON-NLS-1$
      restTargetBranch = setup.getBranch().createBranch(getBranchName("rest-explicit-base-target"), commonBaseTimeStamp); //$NON-NLS-1$
      nativeTargetBranch = setup.getBranch().createBranch(getBranchName("native-explicit-base-target"), commonBaseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer firstSourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(firstCustomerID));
      firstSourceCustomer.setName("first-source-skipped-by-base"); //$NON-NLS-1$
      selectedSourceBaseTimeStamp = source.commit().getTimeStamp();
      Customer secondSourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(secondCustomerID));
      secondSourceCustomer.setName("second-source-merged-after-base"); //$NON-NLS-1$
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();
    }
    finally
    {
      closeSession(session);
    }

    String asymmetricQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(restTargetBranch.getPathName()) + "&targetTimestamp=" + commonBaseTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&targetBaseBranchPath=MAIN&targetBaseTimestamp=" + commonBaseTimeStamp //$NON-NLS-1$
        + "&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + selectedSourceBaseTimeStamp; //$NON-NLS-1$
    TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", asymmetricQuery, null, null); //$NON-NLS-1$
    assertEquals(inspection.body(), 200, inspection.status);
    assertTrue(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
    assertEquals(commonBaseTimeStamp, readPointTimeStamp(inspection.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(selectedSourceBaseTimeStamp, readPointTimeStamp(inspection.body(), "sourceBase")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("second-source-merged-after-base")); //$NON-NLS-1$
    assertFalse(inspection.body(), inspection.body().contains("first-source-skipped-by-base")); //$NON-NLS-1$

    String movingBaseQuery = asymmetricQuery.replace("sourceBaseTimestamp=" + selectedSourceBaseTimeStamp, "sourceBaseTimestamp=HEAD"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse movingBase = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", movingBaseQuery, null, null); //$NON-NLS-1$
    assertEquals(movingBase.body(), 400, movingBase.status);

    String movingTargetBaseQuery = asymmetricQuery.replace("targetBaseTimestamp=" + commonBaseTimeStamp, "targetBaseTimestamp=HEAD"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse movingTargetBase = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", movingTargetBaseQuery, null, null); //$NON-NLS-1$
    assertEquals(movingTargetBase.body(), 400, movingTargetBase.status);

    String movingCommonBaseQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(restTargetBranch.getPathName()) + "&targetTimestamp=" + commonBaseTimeStamp //$NON-NLS-1$
        + "&baseBranchPath=MAIN&baseTimestamp=HEAD"; //$NON-NLS-1$
    TestResponse movingCommonBase = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", movingCommonBaseQuery, null, null); //$NON-NLS-1$
    assertEquals(movingCommonBase.body(), 400, movingCommonBase.status);

    String restApplyQuery = asymmetricQuery + "&apply=true"; //$NON-NLS-1$
    TestResponse restApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", restApplyQuery, //$NON-NLS-1$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(restApply.body(), 200, restApply.status);
    long restMergeTimeStamp = readCommitTimeStamp(restApply.body());
    TestResponse restHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=" + encode(restTargetBranch.getPathName()) + "&limit=1", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(restHistory.body(), 200, restHistory.status);
    assertMergeSource(restHistory.body(), sourceBranch.getPathName(), sourceTimeStamp);

    CDOSession nativeSession = openSession();
    long nativeMergeTimeStamp;

    try
    {
      CDOTransaction nativeTarget = nativeSession.openTransaction(nativeTargetBranch);
      nativeTarget.merge(sourceBranch.getPoint(sourceTimeStamp), sourceBranch.getPoint(selectedSourceBaseTimeStamp),
          nativeSession.getBranchManager().getMainBranch().getPoint(commonBaseTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      nativeMergeTimeStamp = nativeTarget.commit().getTimeStamp();
      nativeTarget.close();

      CDOTransaction nativeAutoMerge = nativeSession.openTransaction(nativeTargetBranch);
      CDOChangeSetData nativeAutoResult = nativeAutoMerge.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue(nativeAutoResult.isEmpty());
      nativeAutoMerge.close();

      CDOTransaction restAutoMerge = nativeSession.openTransaction(restTargetBranch);
      CDOChangeSetData restAutoResult = restAutoMerge.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue(restAutoResult.isEmpty());
      Customer firstAfterRestMerge = (Customer)CDOUtil.getEObject(restAutoMerge.getObject(firstCustomerID));
      Customer secondAfterRestMerge = (Customer)CDOUtil.getEObject(restAutoMerge.getObject(secondCustomerID));
      assertEquals("first-base", firstAfterRestMerge.getName()); //$NON-NLS-1$
      assertEquals("second-source-merged-after-base", secondAfterRestMerge.getName()); //$NON-NLS-1$
      assertEquals(firstCustomerID, CDOUtil.getCDOObject(firstAfterRestMerge).cdoID());
      assertEquals(secondCustomerID, CDOUtil.getCDOObject(secondAfterRestMerge).cdoID());
      restAutoMerge.close();

      assertEquals(sourceTimeStamp, nativeSession.getCommitInfoManager().getCommitInfo(restMergeTimeStamp, true).getMergeSource().getTimeStamp());
      assertEquals(sourceTimeStamp, nativeSession.getCommitInfoManager().getCommitInfo(nativeMergeTimeStamp, true).getMergeSource().getTimeStamp());
    }
    finally
    {
      closeSession(nativeSession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestAsymmetricMergePreservesIndependentManyValuedListChanges() throws Exception
  {
    CDOSession session = openSession();
    CDOID companyID;
    CDOID firstCustomerID;
    CDOID secondCustomerID;
    CDOID thirdCustomerID;
    CDOID fourthCustomerID;
    CDOID fifthCustomerID;
    CDOID insertedCustomerID;
    CDOID targetInsertedCustomerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    long sourceBaseTimeStamp;
    long sourceTimeStamp;
    long targetBaseTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-asymmetric-list-merge")); //$NON-NLS-1$
      Company company = getModel1Factory().createCompany();
      company.setName("common-base-name"); //$NON-NLS-1$
      Customer firstCustomer = getModel1Factory().createCustomer();
      firstCustomer.setName("first"); //$NON-NLS-1$
      Customer secondCustomer = getModel1Factory().createCustomer();
      secondCustomer.setName("second"); //$NON-NLS-1$
      Customer thirdCustomer = getModel1Factory().createCustomer();
      thirdCustomer.setName("third"); //$NON-NLS-1$
      Customer fourthCustomer = getModel1Factory().createCustomer();
      fourthCustomer.setName("fourth"); //$NON-NLS-1$
      Customer fifthCustomer = getModel1Factory().createCustomer();
      fifthCustomer.setName("fifth"); //$NON-NLS-1$
      company.getCustomers().addAll(List.of(firstCustomer, secondCustomer, thirdCustomer, fourthCustomer, fifthCustomer));
      resource.getContents().add(company);
      long commonBaseTimeStamp = setup.commit().getTimeStamp();
      companyID = CDOUtil.getCDOObject(company).cdoID();
      firstCustomerID = CDOUtil.getCDOObject(firstCustomer).cdoID();
      secondCustomerID = CDOUtil.getCDOObject(secondCustomer).cdoID();
      thirdCustomerID = CDOUtil.getCDOObject(thirdCustomer).cdoID();
      fourthCustomerID = CDOUtil.getCDOObject(fourthCustomer).cdoID();
      fifthCustomerID = CDOUtil.getCDOObject(fifthCustomer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-asymmetric-list-source"), commonBaseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-asymmetric-list-target"), commonBaseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Company sourceCompany = (Company)CDOUtil.getEObject(source.getObject(companyID));
      sourceCompany.setName("source-selected-base-name"); //$NON-NLS-1$
      sourceBaseTimeStamp = source.commit().getTimeStamp();
      sourceCompany.getCustomers().remove(1);
      Customer insertedCustomer = getModel1Factory().createCustomer();
      insertedCustomer.setName("inserted-source-customer"); //$NON-NLS-1$
      sourceCompany.getCustomers().add(2, insertedCustomer);
      sourceCompany.getCustomers().move(0, 4);
      sourceTimeStamp = source.commit().getTimeStamp();
      insertedCustomerID = CDOUtil.getCDOObject(insertedCustomer).cdoID();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Company targetCompany = (Company)CDOUtil.getEObject(target.getObject(companyID));
      targetCompany.setName("target-selected-base-name"); //$NON-NLS-1$
      targetBaseTimeStamp = target.commit().getTimeStamp();
      Customer targetInsertedCustomer = getModel1Factory().createCustomer();
      targetInsertedCustomer.setName("inserted-target-customer"); //$NON-NLS-1$
      targetCompany.getCustomers().add(targetInsertedCustomer);
      targetTimeStamp = target.commit().getTimeStamp();
      targetInsertedCustomerID = CDOUtil.getCDOObject(targetInsertedCustomer).cdoID();
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp //$NON-NLS-1$
        + "&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + sourceBaseTimeStamp; //$NON-NLS-1$
    TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(inspection.body(), 200, inspection.status);
    assertTrue(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
    assertEquals(sourceBaseTimeStamp, readPointTimeStamp(inspection.body(), "sourceBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(inspection.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(inspection.body(), "resultBase")); //$NON-NLS-1$

    CDORestConfiguration unlimitedOperationConfiguration = new CDORestConfiguration();
    unlimitedOperationConfiguration.setMaxOperations(CDORestConfiguration.UNLIMITED);
    CDORestService unlimitedOperationService = new CDORestService(Map.of("test", getRepository()), unlimitedOperationConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(unlimitedOperationService);
      TestResponse unlimitedOperations = invokeWithQuery(unlimitedOperationService, "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
      assertEquals(unlimitedOperations.body(), 200, unlimitedOperations.status);
      assertTrue(unlimitedOperations.body(), readBooleanField(unlimitedOperations.body(), "executable")); //$NON-NLS-1$
      List<String> operationNames = readOperationNames(extractChangeDocument(unlimitedOperations.body()));
      assertTrue(operationNames.toString(), operationNames.contains("move")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(unlimitedOperationService);
    }

    String mergeDocument = extractChangeDocument(inspection.body());
    CDORestConfiguration fullResponseLimitConfiguration = new CDORestConfiguration();
    fullResponseLimitConfiguration.setMaxCalculationResponseBytes(mergeDocument.getBytes(StandardCharsets.UTF_8).length + 1);
    CDORestService fullResponseLimitedService = new CDORestService(Map.of("test", getRepository()), fullResponseLimitConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(fullResponseLimitedService);
      TestResponse responseTooLarge = invokeWithQuery(fullResponseLimitedService, "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
      assertEquals(responseTooLarge.body(), 200, responseTooLarge.status);
      assertFalse(readBooleanField(responseTooLarge.body(), "executable")); //$NON-NLS-1$
      assertTrue(responseTooLarge.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(responseTooLarge.body(), "limitations").contains("calculation-response-size-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(fullResponseLimitedService);
    }

    CDORestConfiguration collectionLimitedConfiguration = new CDORestConfiguration();
    collectionLimitedConfiguration.setMaxCollectionLimit(4);
    CDORestService collectionLimitedService = new CDORestService(Map.of("test", getRepository()), collectionLimitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(collectionLimitedService);
      TestResponse collectionLimited = invokeWithQuery(collectionLimitedService, "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
      assertEquals(collectionLimited.body(), 200, collectionLimited.status);
      assertFalse(readBooleanField(collectionLimited.body(), "executable")); //$NON-NLS-1$
      assertTrue(collectionLimited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(collectionLimited.body(), "limitations").contains("collection-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(collectionLimitedService);
    }

    CDOSession limitSession = openSession();
    CDOBranch smallSourceEndpoint;
    CDOBranch smallTargetEndpoint;
    long smallSourceTimeStamp;
    long smallTargetTimeStamp;

    try
    {
      smallSourceEndpoint = limitSession.getBranchManager().getBranch(sourceBranch.getID())
          .createBranch(getBranchName("rest-asymmetric-selected-base-source-endpoint"), sourceBaseTimeStamp); //$NON-NLS-1$
      smallTargetEndpoint = limitSession.getBranchManager().getBranch(targetBranch.getID())
          .createBranch(getBranchName("rest-asymmetric-selected-base-target-endpoint"), targetBaseTimeStamp); //$NON-NLS-1$

      CDOTransaction smallSource = limitSession.openTransaction(smallSourceEndpoint);
      Company smallSourceCompany = (Company)CDOUtil.getEObject(smallSource.getObject(companyID));
      assertEquals(5, smallSourceCompany.getCustomers().size());
      smallSourceCompany.getCustomers().remove(0);
      smallSourceCompany.getCustomers().remove(0);
      assertEquals(3, smallSourceCompany.getCustomers().size());
      smallSourceTimeStamp = smallSource.commit().getTimeStamp();
      smallSource.close();

      CDOTransaction smallTarget = limitSession.openTransaction(smallTargetEndpoint);
      Company smallTargetCompany = (Company)CDOUtil.getEObject(smallTarget.getObject(companyID));
      assertEquals(5, smallTargetCompany.getCustomers().size());
      smallTargetCompany.getCustomers().remove(0);
      smallTargetCompany.getCustomers().remove(0);
      assertEquals(3, smallTargetCompany.getCustomers().size());
      smallTargetTimeStamp = smallTarget.commit().getTimeStamp();
      smallTarget.close();
    }
    finally
    {
      closeSession(limitSession);
    }

    String selectedBaseLimitQuery = "sourceBranchPath=" + encode(smallSourceEndpoint.getPathName()) + "&sourceTimestamp=" + smallSourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(smallTargetEndpoint.getPathName()) + "&targetTimestamp=" + smallTargetTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp //$NON-NLS-1$
        + "&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + sourceBaseTimeStamp; //$NON-NLS-1$
    CDORestService selectedBaseLimitedService = new CDORestService(Map.of("test", getRepository()), collectionLimitedConfiguration); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(selectedBaseLimitedService);
      TestResponse selectedBaseCollectionLimited = invokeWithQuery(selectedBaseLimitedService, "GET", "/api/cdo/v1/repositories/test/merges", //$NON-NLS-1$
          selectedBaseLimitQuery, null, null);
      assertEquals(selectedBaseCollectionLimited.body(), 200, selectedBaseCollectionLimited.status);
      assertFalse(readBooleanField(selectedBaseCollectionLimited.body(), "executable")); //$NON-NLS-1$
      assertTrue(selectedBaseCollectionLimited.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(selectedBaseCollectionLimited.body(), "limitations").contains("collection-limit")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(selectedBaseLimitedService);
    }

    TestResponse applied = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", query + "&apply=true", //$NON-NLS-1$ //$NON-NLS-2$
        "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(applied.body(), 200, applied.status);
    long mergeTimeStamp = readCommitTimeStamp(applied.body());

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(targetBranch);
      Company actualCompany = (Company)CDOUtil.getEObject(verify.getObject(companyID));
      assertEquals("target-selected-base-name", actualCompany.getName()); //$NON-NLS-1$
      assertEquals(6, actualCompany.getCustomers().size());
      assertEquals("fifth", actualCompany.getCustomers().get(0).getName()); //$NON-NLS-1$
      assertEquals(fifthCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(0)).cdoID());
      assertEquals("first", actualCompany.getCustomers().get(1).getName()); //$NON-NLS-1$
      assertEquals(firstCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(1)).cdoID());
      assertEquals("third", actualCompany.getCustomers().get(2).getName()); //$NON-NLS-1$
      assertEquals(thirdCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(2)).cdoID());
      assertEquals("inserted-source-customer", actualCompany.getCustomers().get(3).getName()); //$NON-NLS-1$
      assertEquals(insertedCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(3)).cdoID());
      assertEquals("fourth", actualCompany.getCustomers().get(4).getName()); //$NON-NLS-1$
      assertEquals(fourthCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(4)).cdoID());
      assertEquals("inserted-target-customer", actualCompany.getCustomers().get(5).getName()); //$NON-NLS-1$
      assertEquals(targetInsertedCustomerID, CDOUtil.getCDOObject(actualCompany.getCustomers().get(5)).cdoID());
      assertFalse(actualCompany.getCustomers().stream().anyMatch(customer -> CDOUtil.getCDOObject(customer).cdoID().equals(secondCustomerID)));
      assertEquals(sourceBranch.getPathName(),
          verifySession.getCommitInfoManager().getCommitInfo(mergeTimeStamp, true).getMergeSource().getBranch().getPathName());
      assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(mergeTimeStamp, true).getMergeSource().getTimeStamp());
      CDOChangeSetData subsequentMerge = verify.merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued());
      assertTrue(subsequentMerge.isEmpty());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestAsymmetricManyValuedOrderingCycleMatchesNativeLimitation() throws Exception
  {
    CDOSession session = openSession();
    CDOID companyID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch nativeTargetBranch;
    long commonBaseTimeStamp;
    long sourceTimeStamp;
    long targetBaseTimeStamp;
    long targetTimeStamp;
    long nativeTargetBaseTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-asymmetric-list-conflict")); //$NON-NLS-1$
      Company company = getModel1Factory().createCompany();
      Customer firstCustomer = getModel1Factory().createCustomer();
      firstCustomer.setName("first"); //$NON-NLS-1$
      Customer secondCustomer = getModel1Factory().createCustomer();
      secondCustomer.setName("second"); //$NON-NLS-1$
      Customer thirdCustomer = getModel1Factory().createCustomer();
      thirdCustomer.setName("third"); //$NON-NLS-1$
      Customer fourthCustomer = getModel1Factory().createCustomer();
      fourthCustomer.setName("fourth"); //$NON-NLS-1$
      company.getCustomers().addAll(List.of(firstCustomer, secondCustomer, thirdCustomer, fourthCustomer));
      resource.getContents().add(company);
      commonBaseTimeStamp = setup.commit().getTimeStamp();
      companyID = CDOUtil.getCDOObject(company).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-asymmetric-list-conflict-source"), commonBaseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-asymmetric-list-conflict-target"), commonBaseTimeStamp); //$NON-NLS-1$
      nativeTargetBranch = setup.getBranch().createBranch(getBranchName("native-asymmetric-list-conflict-target"), commonBaseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Company sourceCompany = (Company)CDOUtil.getEObject(source.getObject(companyID));
      sourceCompany.getCustomers().move(0, 2);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Company targetCompany = (Company)CDOUtil.getEObject(target.getObject(companyID));
      targetCompany.getCustomers().move(0, 1);
      targetBaseTimeStamp = target.commit().getTimeStamp();
      targetCompany.getCustomers().move(3, 2);
      targetTimeStamp = target.commit().getTimeStamp();
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    CDOSession nativeProbeSession = openSession();

    try
    {
      CDOTransaction nativeTarget = nativeProbeSession.openTransaction(nativeTargetBranch);
      Company nativeTargetCompany = (Company)CDOUtil.getEObject(nativeTarget.getObject(companyID));
      nativeTargetCompany.getCustomers().move(0, 1);
      nativeTargetBaseTimeStamp = nativeTarget.commit().getTimeStamp();
      nativeTargetCompany.getCustomers().move(3, 2);
      nativeTarget.commit();
      CDOBranch nativeBranch = nativeTarget.getBranch();
      nativeTarget.close();

      CDOTransaction nativeProbe = nativeProbeSession.openTransaction(nativeTargetBranch);

      try
      {
        nativeProbe.merge(sourceBranch.getPoint(sourceTimeStamp), sourceBranch.getPoint(commonBaseTimeStamp), nativeBranch.getPoint(nativeTargetBaseTimeStamp),
            new DefaultCDOMerger.PerFeature.ManyValued());
        fail("The native default list merger must expose the ordering cycle for these incompatible moves."); //$NON-NLS-1$
      }
      catch (IllegalStateException expected)
      {
        assertTrue(expected.getMessage(), expected.getMessage().contains("Ordering constraint")); //$NON-NLS-1$
      }

      nativeProbe.close();

      CDOTransaction nativeResolvedProbe = nativeProbeSession.openTransaction(nativeTargetBranch);

      try
      {
        nativeResolvedProbe.merge(sourceBranch.getPoint(sourceTimeStamp), sourceBranch.getPoint(commonBaseTimeStamp),
            nativeBranch.getPoint(nativeTargetBaseTimeStamp),
            new DefaultCDOMerger.PerFeature.ManyValued(DefaultCDOMerger.ResolutionPreference.SOURCE_OVER_TARGET));
        fail("The native list merger cannot resolve this cycle even with SOURCE_OVER_TARGET."); //$NON-NLS-1$
      }
      catch (IllegalStateException expected)
      {
        assertTrue(expected.getMessage(), expected.getMessage().contains("Ordering constraint")); //$NON-NLS-1$
      }

      nativeResolvedProbe.close();
    }
    finally
    {
      closeSession(nativeProbeSession);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp //$NON-NLS-1$
        + "&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + commonBaseTimeStamp; //$NON-NLS-1$
    String choices = "{\"resolutions\":[" + resolution(companyID, getModel1Package().getNsURI(), "customers", "SOURCE_OVER_TARGET") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse resolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", query, choices, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(resolved.body(), 500, resolved.status);
    assertTrue(resolved.body(), resolved.body().contains("\"code\":\"internal-error\"")); //$NON-NLS-1$
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeReattachesDescendantWhileDetachingFormerContainer() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID formerCompanyID;
    CDOID currentCompanyID;
    CDOID customerID;
    CDOID secondCustomerID;
    CDOID supplierID;
    CDOID targetCustomerID;
    int targetCurrentCompanyVersion;
    CDOID categoryID;
    CDOID productID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-merge-reattach-descendant")); //$NON-NLS-1$
      Company formerCompany = getModel1Factory().createCompany();
      formerCompany.setName("former-company"); //$NON-NLS-1$
      Company currentCompany = getModel1Factory().createCompany();
      currentCompany.setName("current-company"); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("moving-customer"); //$NON-NLS-1$
      Customer secondCustomer = getModel1Factory().createCustomer();
      secondCustomer.setName("second-moving-customer"); //$NON-NLS-1$
      Supplier supplier = getModel1Factory().createSupplier();
      supplier.setName("moving-supplier"); //$NON-NLS-1$
      Category category = getModel1Factory().createCategory();
      Product1 product = getModel1Factory().createProduct1();
      product.setName("nested-product"); //$NON-NLS-1$
      category.getProducts().add(product);
      formerCompany.getCustomers().add(customer);
      formerCompany.getCustomers().add(secondCustomer);
      formerCompany.getSuppliers().add(supplier);
      formerCompany.getCategories().add(category);
      resource.getContents().add(formerCompany);
      resource.getContents().add(currentCompany);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      formerCompanyID = CDOUtil.getCDOObject(formerCompany).cdoID();
      currentCompanyID = CDOUtil.getCDOObject(currentCompany).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      secondCustomerID = CDOUtil.getCDOObject(secondCustomer).cdoID();
      supplierID = CDOUtil.getCDOObject(supplier).cdoID();
      categoryID = CDOUtil.getCDOObject(category).cdoID();
      productID = CDOUtil.getCDOObject(product).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(customer).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-reattach-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-reattach-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Company sourceFormerCompany = (Company)CDOUtil.getEObject(source.getObject(formerCompanyID));
      Company sourceCurrentCompany = (Company)CDOUtil.getEObject(source.getObject(currentCompanyID));
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      Customer sourceSecondCustomer = (Customer)CDOUtil.getEObject(source.getObject(secondCustomerID));
      Supplier sourceSupplier = (Supplier)CDOUtil.getEObject(source.getObject(supplierID));
      Category sourceCategory = (Category)CDOUtil.getEObject(source.getObject(categoryID));
      sourceCurrentCompany.setName("merged-current-company"); //$NON-NLS-1$
      sourceCurrentCompany.getCustomers().add(sourceCustomer);
      sourceCurrentCompany.getCustomers().add(sourceSecondCustomer);
      sourceCurrentCompany.getSuppliers().add(sourceSupplier);
      sourceCurrentCompany.getCategories().add(sourceCategory);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().remove(sourceFormerCompany);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Company targetCurrentCompany = (Company)CDOUtil.getEObject(target.getObject(currentCompanyID));
      targetCurrentCompany.setCity("target-city"); //$NON-NLS-1$
      Customer targetCustomer = getModel1Factory().createCustomer();
      targetCustomer.setName("target-customer"); //$NON-NLS-1$
      targetCurrentCompany.getCustomers().add(targetCustomer);
      targetTimeStamp = target.commit().getTimeStamp();
      targetCurrentCompanyVersion = CDOUtil.getCDOObject(targetCurrentCompany).cdoRevision().getVersion();
      targetCustomerID = CDOUtil.getCDOObject(targetCustomer).cdoID();
      target.close();

      applyBranch = targetBranch.createBranch(getBranchName("rest-reattach-apply"), targetTimeStamp); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(merge.body());
    assertTrue(document, hasExpectedVersion(document, currentCompanyID, targetBranch.getPathName(), targetCurrentCompanyVersion));
    assertTrue(document, document.contains(idString(customerID)));
    assertTrue(document, document.contains(idString(secondCustomerID)));
    assertTrue(document, document.contains(idString(supplierID)));
    assertTrue(document, document.contains(idString(categoryID)));
    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), document, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(document + " " + applied.body(), 200, applied.status); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction actual = verifySession.openTransaction(applyBranch);
      CDOResource actualResource = (CDOResource)CDOUtil.getEObject(actual.getObject(resourceID));
      Company actualCompany = (Company)CDOUtil.getEObject(actual.getObject(currentCompanyID));
      Customer actualCustomer = (Customer)CDOUtil.getEObject(actual.getObject(customerID));
      Customer actualSecondCustomer = (Customer)CDOUtil.getEObject(actual.getObject(secondCustomerID));
      Supplier actualSupplier = (Supplier)CDOUtil.getEObject(actual.getObject(supplierID));
      Category actualCategory = (Category)CDOUtil.getEObject(actual.getObject(categoryID));
      Product1 actualProduct = (Product1)CDOUtil.getEObject(actual.getObject(productID));
      List<CDOID> actualContents = new ArrayList<>();

      for (EObject object : actualResource.getContents())
      {
        actualContents.add(CDOUtil.getCDOObject(object).cdoID());
      }

      assertEquals(Collections.singletonList(currentCompanyID), actualContents);
      assertEquals("moving-customer", actualCustomer.getName()); //$NON-NLS-1$
      assertEquals("second-moving-customer", actualSecondCustomer.getName()); //$NON-NLS-1$
      assertEquals("moving-supplier", actualSupplier.getName()); //$NON-NLS-1$
      assertEquals("nested-product", actualProduct.getName()); //$NON-NLS-1$
      assertEquals("merged-current-company", actualCompany.getName()); //$NON-NLS-1$
      assertEquals("target-city", actualCompany.getCity()); //$NON-NLS-1$
      List<CDOID> actualCustomerIDs = new ArrayList<>();

      for (Customer actualCompanyCustomer : actualCompany.getCustomers())
      {
        actualCustomerIDs.add(CDOUtil.getCDOObject(actualCompanyCustomer).cdoID());
      }

      assertEquals(List.of(customerID, secondCustomerID, targetCustomerID), actualCustomerIDs);
      assertEquals(1, actualCompany.getSuppliers().size());
      assertEquals(supplierID, CDOUtil.getCDOObject(actualCompany.getSuppliers().get(0)).cdoID());
      assertEquals(1, actualCompany.getCategories().size());
      assertEquals(categoryID, CDOUtil.getCDOObject(actualCompany.getCategories().get(0)).cdoID());
      assertEquals(productID, CDOUtil.getCDOObject(actualCategory.getProducts().get(0)).cdoID());
      actual.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeMovesNestedDetailOutOfDetachedCompany() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID formerCompanyID;
    CDOID currentCompanyID;
    CDOID currentOrderID;
    CDOID detailID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-merge-nested-order-detail")); //$NON-NLS-1$
      Company formerCompany = getModel1Factory().createCompany();
      formerCompany.setName("former-company"); //$NON-NLS-1$
      Company currentCompany = getModel1Factory().createCompany();
      currentCompany.setName("current-company"); //$NON-NLS-1$
      PurchaseOrder formerOrder = getModel1Factory().createPurchaseOrder();
      PurchaseOrder currentOrder = getModel1Factory().createPurchaseOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      detail.setPrice(12.5f);
      formerOrder.getOrderDetails().add(detail);
      formerCompany.getPurchaseOrders().add(formerOrder);
      currentCompany.getPurchaseOrders().add(currentOrder);
      resource.getContents().add(formerCompany);
      resource.getContents().add(currentCompany);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      formerCompanyID = CDOUtil.getCDOObject(formerCompany).cdoID();
      currentCompanyID = CDOUtil.getCDOObject(currentCompany).cdoID();
      currentOrderID = CDOUtil.getCDOObject(currentOrder).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(detail).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-nested-detail-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-nested-detail-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Company sourceFormerCompany = (Company)CDOUtil.getEObject(source.getObject(formerCompanyID));
      PurchaseOrder sourceCurrentOrder = (PurchaseOrder)CDOUtil.getEObject(source.getObject(currentOrderID));
      OrderDetail sourceDetail = (OrderDetail)CDOUtil.getEObject(source.getObject(detailID));
      sourceCurrentOrder.getOrderDetails().add(sourceDetail);
      sourceDetail.setPrice(19.5f);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().remove(sourceFormerCompany);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      targetTimeStamp = baseTimeStamp;
      applyBranch = targetBranch.createBranch(getBranchName("rest-nested-detail-apply"), targetTimeStamp); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(merge.body());
    assertTrue(document, document.contains(idString(detailID)));
    String detailAdd = "\"op\":\"add\",\"object\":\"" + idString(currentOrderID) + "\",\"feature\":\"orderDetails\""; //$NON-NLS-1$ //$NON-NLS-2$
    int detailAddIndex = document.indexOf(detailAdd);
    assertTrue(document, detailAddIndex >= 0);
    assertEquals(document, -1, document.indexOf(detailAdd, detailAddIndex + detailAdd.length()));
    TestResponse repeatedMerge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(repeatedMerge.body(), 200, repeatedMerge.status);
    assertEquals(document, extractChangeDocument(repeatedMerge.body()));
    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), document, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(document + " " + applied.body(), 200, applied.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction untouchedTarget = verifySession.openTransaction(targetBranch);
      CDOResource targetResource = (CDOResource)CDOUtil.getEObject(untouchedTarget.getObject(resourceID));
      Company targetFormerCompany = (Company)CDOUtil.getEObject(untouchedTarget.getObject(formerCompanyID));
      OrderDetail targetDetail = (OrderDetail)CDOUtil.getEObject(untouchedTarget.getObject(detailID));
      assertEquals(2, targetResource.getContents().size());
      assertEquals(formerCompanyID, CDOUtil.getCDOObject(targetResource.getContents().get(0)).cdoID());
      assertEquals(detailID, CDOUtil.getCDOObject(targetFormerCompany.getPurchaseOrders().get(0).getOrderDetails().get(0)).cdoID());
      assertEquals(12.5f, targetDetail.getPrice());
      untouchedTarget.close();

      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      CDOResource actualResource = (CDOResource)CDOUtil.getEObject(verify.getObject(resourceID));
      Company actualCompany = (Company)CDOUtil.getEObject(verify.getObject(currentCompanyID));
      PurchaseOrder actualCurrentOrder = (PurchaseOrder)CDOUtil.getEObject(verify.getObject(currentOrderID));
      OrderDetail actualDetail = (OrderDetail)CDOUtil.getEObject(verify.getObject(detailID));
      assertEquals(1, actualResource.getContents().size());
      assertEquals(currentCompanyID, CDOUtil.getCDOObject(actualResource.getContents().get(0)).cdoID());
      assertEquals(1, actualCompany.getPurchaseOrders().size());
      assertEquals(currentOrderID, CDOUtil.getCDOObject(actualCompany.getPurchaseOrders().get(0)).cdoID());
      assertEquals(1, actualCurrentOrder.getOrderDetails().size());
      assertEquals(detailID, CDOUtil.getCDOObject(actualCurrentOrder.getOrderDetails().get(0)).cdoID());
      assertSame(actualCurrentOrder, actualDetail.getOrder());
      assertEquals(19.5f, actualDetail.getPrice());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeMovesDirectResourceMemberOutOfDetachedResource() throws Exception
  {
    CDOSession session = openSession();
    CDOID formerResourceID;
    CDOID destinationResourceID;
    CDOID movingCompanyID;
    CDOID untouchedCompanyID;
    CDOID orderID;
    CDOID detailID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    long sourceTimeStamp;
    long targetTimeStamp;
    String formerResourcePath = getResourcePath("/rest-merge-resource-member-former"); //$NON-NLS-1$
    String destinationResourcePath = getResourcePath("/rest-merge-resource-member-destination"); //$NON-NLS-1$

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource formerResource = setup.createResource(formerResourcePath);
      CDOResource destinationResource = setup.createResource(destinationResourcePath);
      Company movingCompany = getModel1Factory().createCompany();
      Company untouchedCompany = getModel1Factory().createCompany();
      PurchaseOrder order = getModel1Factory().createPurchaseOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      detail.setPrice(8.5f);
      order.getOrderDetails().add(detail);
      movingCompany.getPurchaseOrders().add(order);
      formerResource.getContents().add(movingCompany);
      formerResource.getContents().add(untouchedCompany);
      setup.commit();
      formerResourceID = CDOUtil.getCDOObject(formerResource).cdoID();
      destinationResourceID = CDOUtil.getCDOObject(destinationResource).cdoID();
      movingCompanyID = CDOUtil.getCDOObject(movingCompany).cdoID();
      untouchedCompanyID = CDOUtil.getCDOObject(untouchedCompany).cdoID();
      orderID = CDOUtil.getCDOObject(order).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(movingCompany).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-resource-member-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-resource-member-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      CDOResource sourceFormerResource = (CDOResource)CDOUtil.getEObject(source.getObject(formerResourceID));
      CDOResource sourceDestinationResource = (CDOResource)CDOUtil.getEObject(source.getObject(destinationResourceID));
      Company sourceMovingCompany = (Company)CDOUtil.getEObject(source.getObject(movingCompanyID));
      sourceDestinationResource.getContents().add(sourceMovingCompany);
      EcoreUtil.remove(sourceFormerResource);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      targetTimeStamp = baseTimeStamp;
      applyBranch = targetBranch.createBranch(getBranchName("rest-resource-member-apply"), targetTimeStamp); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(merge.body());
    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), document, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(document + " " + applied.body(), 200, applied.status); //$NON-NLS-1$

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      CDOResource destinationResource = (CDOResource)CDOUtil.getEObject(verify.getObject(destinationResourceID));
      Company movingCompany = (Company)CDOUtil.getEObject(verify.getObject(movingCompanyID));
      PurchaseOrder order = (PurchaseOrder)CDOUtil.getEObject(verify.getObject(orderID));
      OrderDetail detail = (OrderDetail)CDOUtil.getEObject(verify.getObject(detailID));
      assertSame(destinationResource, movingCompany.eResource());
      assertEquals(1, destinationResource.getContents().size());
      assertEquals(movingCompanyID, CDOUtil.getCDOObject(destinationResource.getContents().get(0)).cdoID());
      assertSame(order, movingCompany.getPurchaseOrders().get(0));
      assertSame(detail, order.getOrderDetails().get(0));
      assertEquals(8.5f, detail.getPrice());

      try
      {
        verify.getObject(untouchedCompanyID);
        fail("The company left in the detached resource must also be detached."); //$NON-NLS-1$
      }
      catch (ObjectNotFoundException expected)
      {
        // Expected: the untouched root remains inside the deleted resource.
      }

      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeReattachesThroughSingleValuedContainment() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID formerContainerID;
    CDOID currentContainerID;
    CDOID childID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-merge-single-containment")); //$NON-NLS-1$
      ContainmentObject formerContainer = getModel6Factory().createContainmentObject();
      formerContainer.setAttributeRequired("former-container"); //$NON-NLS-1$
      ContainmentObject currentContainer = getModel6Factory().createContainmentObject();
      currentContainer.setAttributeRequired("current-container"); //$NON-NLS-1$
      ContainmentObject child = getModel6Factory().createContainmentObject();
      child.setAttributeRequired("reattached-child"); //$NON-NLS-1$
      formerContainer.setContainmentOptional(child);
      resource.getContents().add(formerContainer);
      resource.getContents().add(currentContainer);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      formerContainerID = CDOUtil.getCDOObject(formerContainer).cdoID();
      currentContainerID = CDOUtil.getCDOObject(currentContainer).cdoID();
      childID = CDOUtil.getCDOObject(child).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(child).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-single-containment-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-single-containment-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      ContainmentObject sourceFormerContainer = (ContainmentObject)CDOUtil.getEObject(source.getObject(formerContainerID));
      ContainmentObject sourceCurrentContainer = (ContainmentObject)CDOUtil.getEObject(source.getObject(currentContainerID));
      ContainmentObject sourceChild = (ContainmentObject)CDOUtil.getEObject(source.getObject(childID));
      sourceCurrentContainer.setContainmentOptional(sourceChild);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().remove(sourceFormerContainer);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      targetTimeStamp = baseTimeStamp;
      applyBranch = targetBranch.createBranch(getBranchName("rest-single-containment-apply"), targetTimeStamp); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(merge.body());
    assertTrue(document, document.contains(idString(childID)));
    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), document, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(applied.body(), 200, applied.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      CDOResource actualResource = (CDOResource)CDOUtil.getEObject(verify.getObject(resourceID));
      ContainmentObject actualCurrentContainer = (ContainmentObject)CDOUtil.getEObject(verify.getObject(currentContainerID));
      ContainmentObject actualChild = (ContainmentObject)CDOUtil.getEObject(verify.getObject(childID));
      assertEquals(1, actualResource.getContents().size());
      assertEquals(currentContainerID, CDOUtil.getCDOObject(actualResource.getContents().get(0)).cdoID());
      assertSame(actualChild, actualCurrentContainer.getContainmentOptional());
      assertEquals("reattached-child", actualChild.getAttributeRequired()); //$NON-NLS-1$
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeReattachesThroughOppositeContainment() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID formerOrderID;
    CDOID currentOrderID;
    CDOID detailID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-merge-opposite-containment")); //$NON-NLS-1$
      PurchaseOrder formerOrder = getModel1Factory().createPurchaseOrder();
      PurchaseOrder currentOrder = getModel1Factory().createPurchaseOrder();
      OrderDetail detail = getModel1Factory().createOrderDetail();
      detail.setPrice(17.5f);
      formerOrder.getOrderDetails().add(detail);
      resource.getContents().add(formerOrder);
      resource.getContents().add(currentOrder);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      formerOrderID = CDOUtil.getCDOObject(formerOrder).cdoID();
      currentOrderID = CDOUtil.getCDOObject(currentOrder).cdoID();
      detailID = CDOUtil.getCDOObject(detail).cdoID();
      long baseTimeStamp = CDOUtil.getCDOObject(detail).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-opposite-containment-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-opposite-containment-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      PurchaseOrder sourceFormerOrder = (PurchaseOrder)CDOUtil.getEObject(source.getObject(formerOrderID));
      PurchaseOrder sourceCurrentOrder = (PurchaseOrder)CDOUtil.getEObject(source.getObject(currentOrderID));
      OrderDetail sourceDetail = (OrderDetail)CDOUtil.getEObject(source.getObject(detailID));
      sourceCurrentOrder.getOrderDetails().add(sourceDetail);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().remove(sourceFormerOrder);
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      targetTimeStamp = baseTimeStamp;
      applyBranch = targetBranch.createBranch(getBranchName("rest-opposite-containment-apply"), targetTimeStamp); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse merge = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(merge.body(), 200, merge.status);
    assertTrue(merge.body(), readBooleanField(merge.body(), "executable")); //$NON-NLS-1$
    String document = extractChangeDocument(merge.body());
    assertTrue(document, document.contains(idString(detailID)));
    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), document, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(applied.body(), 200, applied.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      CDOResource actualResource = (CDOResource)CDOUtil.getEObject(verify.getObject(resourceID));
      PurchaseOrder actualOrder = (PurchaseOrder)CDOUtil.getEObject(verify.getObject(currentOrderID));
      OrderDetail actualDetail = (OrderDetail)CDOUtil.getEObject(verify.getObject(detailID));
      assertEquals(1, actualResource.getContents().size());
      assertEquals(currentOrderID, CDOUtil.getCDOObject(actualResource.getContents().get(0)).cdoID());
      assertSame(actualOrder, actualDetail.getOrder());
      assertEquals(17.5f, actualDetail.getPrice());
      assertEquals(detailID, CDOUtil.getCDOObject(actualOrder.getOrderDetails().get(0)).cdoID());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testBodyBasedMergeResolutionAndApplication() throws Exception
  {
    CDOSession session = openSession();
    CDOID customerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    long sourceTimestamp;
    long targetTimestamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-body-merge")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("base"); //$NON-NLS-1$
      customer.setCity("base-city"); //$NON-NLS-1$
      resource.getContents().add(customer);
      long baseTimestamp = setup.commit().getTimeStamp();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-body-merge-source"), baseTimestamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-body-merge-target"), baseTimestamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("source"); //$NON-NLS-1$
      sourceTimestamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      targetCustomer.setCity("target-city"); //$NON-NLS-1$
      targetTimestamp = target.commit().getTimeStamp();
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    String mergeBody = "{\"source\":{\"branch\":{\"id\":" + sourceBranch.getID() + "},\"timestamp\":" + sourceTimestamp //$NON-NLS-1$ //$NON-NLS-2$
        + "},\"target\":{\"branch\":{\"path\":\"" + targetBranch.getPathName() + "\"},\"timestamp\":" + targetTimestamp //$NON-NLS-1$ //$NON-NLS-2$
        + "},\"baseMode\":\"common\"}"; //$NON-NLS-1$
    TestResponse calculated = invoke(service(), "POST", "/api/cdo/v1/repositories/test/merges/resolve", mergeBody, "application/json"); //$NON-NLS-1$
    assertEquals(calculated.body(), 200, calculated.status);
    assertEquals("ready", readStringField(calculated.body(), "status")); //$NON-NLS-1$ //$NON-NLS-2$
    assertTrue(calculated.body().contains("\"commit\":null")); //$NON-NLS-1$

    String applyBody = mergeBody.substring(0, mergeBody.length() - 1) + ",\"comment\":\"body merge test\"}"; //$NON-NLS-1$
    TestResponse applied = invoke(service(), "POST", "/api/cdo/v1/repositories/test/merges/apply", applyBody, "application/json"); //$NON-NLS-1$
    assertEquals(applied.body(), 200, applied.status);
    assertEquals("applied", readStringField(applied.body(), "status")); //$NON-NLS-1$ //$NON-NLS-2$
    assertTrue(applied.body().contains("\"comment\":\"body merge test\"")); //$NON-NLS-1$
    assertTrue(applied.body().contains("\"commit\":{\"branchPoint\":")); //$NON-NLS-1$

    TestResponse invalidSelector = invoke(service(), "POST", "/api/cdo/v1/repositories/test/merges/resolve", //$NON-NLS-1$
        "{\"source\":{\"branch\":{\"id\":0,\"path\":\"MAIN\"},\"timestamp\":0},\"target\":{\"branch\":{\"id\":0},\"timestamp\":0}}", //$NON-NLS-1$
        "application/json"); //$NON-NLS-1$
    assertEquals(invalidSelector.body(), 400, invalidSelector.status);
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testNativeMergeConflictInspectionResolutionAndApplication() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID customerID;
    CDOID sourceOrderID;
    CDOID targetOrderID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch sourceChoiceBranch;
    CDOBranch sourceChoiceNativeBranch;
    CDOBranch completeApplyBranch;
    CDOBranch targetChoiceBranch;
    CDOBranch targetChoiceNativeBranch;
    CDOBranch staleTargetChoiceBranch;
    long baseTimeStamp;
    long sourceTimeStamp;
    long targetTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-native-merge-conflicts")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("base-name"); //$NON-NLS-1$
      customer.setCity("base-city"); //$NON-NLS-1$
      customer.setStreet("base-street"); //$NON-NLS-1$
      resource.getContents().add(customer);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      baseTimeStamp = CDOUtil.getCDOObject(customer).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-native-merge-conflict-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-native-merge-conflict-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      sourceCustomer.setName("source-name"); //$NON-NLS-1$
      sourceCustomer.setCity("source-city"); //$NON-NLS-1$
      sourceCustomer.setStreet("source-street"); //$NON-NLS-1$
      SalesOrder sourceOrder = getModel1Factory().createSalesOrder();
      sourceCustomer.getSalesOrders().add(sourceOrder);
      CDOResource sourceResource = (CDOResource)CDOUtil.getEObject(source.getObject(resourceID));
      sourceResource.getContents().add(sourceOrder);
      sourceTimeStamp = source.commit().getTimeStamp();
      sourceOrderID = CDOUtil.getCDOObject(sourceOrder).cdoID();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Customer targetCustomer = (Customer)CDOUtil.getEObject(target.getObject(customerID));
      targetCustomer.setName("target-name"); //$NON-NLS-1$
      targetCustomer.setCity("target-city"); //$NON-NLS-1$
      SalesOrder targetOrder = getModel1Factory().createSalesOrder();
      targetCustomer.getSalesOrders().add(targetOrder);
      CDOResource targetResource = (CDOResource)CDOUtil.getEObject(target.getObject(resourceID));
      targetResource.getContents().add(targetOrder);
      targetTimeStamp = target.commit().getTimeStamp();
      targetOrderID = CDOUtil.getCDOObject(targetOrder).cdoID();
      sourceChoiceBranch = targetBranch.createBranch(getBranchName("rest-merge-source-choice"), targetTimeStamp); //$NON-NLS-1$
      sourceChoiceNativeBranch = targetBranch.createBranch(getBranchName("native-merge-source-choice"), targetTimeStamp); //$NON-NLS-1$
      completeApplyBranch = targetBranch.createBranch(getBranchName("rest-merge-complete-apply"), targetTimeStamp); //$NON-NLS-1$
      targetChoiceBranch = targetBranch.createBranch(getBranchName("rest-merge-target-choice"), targetTimeStamp); //$NON-NLS-1$
      targetChoiceNativeBranch = targetBranch.createBranch(getBranchName("native-merge-target-choice"), targetTimeStamp); //$NON-NLS-1$
      staleTargetChoiceBranch = targetBranch.createBranch(getBranchName("rest-merge-stale-target-choice"), targetTimeStamp); //$NON-NLS-1$
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    String baseQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetTimestamp=" + targetTimeStamp + "&baseBranchPath=MAIN&baseTimestamp=" + baseTimeStamp; //$NON-NLS-1$
    String inspectionQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", inspectionQuery, null, null); //$NON-NLS-1$
    assertEquals(inspection.body(), 200, inspection.status);
    assertFalse(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("changed-in-source-and-target")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("base-name")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("source-name")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("target-name")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("\"package\":\"" + getModel1Package().getNsURI() + "\"")); //$NON-NLS-1$ //$NON-NLS-2$

    CDORestConfiguration conflictResponseLimit = new CDORestConfiguration();
    conflictResponseLimit.setMaxCalculationResponseBytes(128);
    CDORestService conflictLimitedService = new CDORestService(Map.of("test", getRepository()), conflictResponseLimit); //$NON-NLS-1$

    try
    {
      LifecycleUtil.activate(conflictLimitedService);
      TestResponse limitedConflicts = invokeWithQuery(conflictLimitedService, "GET", "/api/cdo/v1/repositories/test/merges", inspectionQuery, null, null); //$NON-NLS-1$
      assertEquals(limitedConflicts.body(), 200, limitedConflicts.status);
      assertFalse(readBooleanField(limitedConflicts.body(), "executable")); //$NON-NLS-1$
      assertTrue(limitedConflicts.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
      assertTrue(readStringArrayField(limitedConflicts.body(), "limitations").contains("conflict-response-size-limit")); //$NON-NLS-1$
      assertTrue(limitedConflicts.body().contains("\"conflicts\":[]")); //$NON-NLS-1$
    }
    finally
    {
      LifecycleUtil.deactivate(conflictLimitedService);
    }

    String nameChoice = resolution(customerID, getModel1Package().getNsURI(), "name", "SOURCE_OVER_TARGET"); //$NON-NLS-1$
    String cityChoice = resolution(customerID, getModel1Package().getNsURI(), "city", "TARGET_OVER_SOURCE"); //$NON-NLS-1$
    String partialQuery = baseQuery + "&targetBranchPath=" + encode(sourceChoiceBranch.getPathName()); //$NON-NLS-1$
    String partialBody = "{\"resolutions\":[" + nameChoice + "]}"; //$NON-NLS-1$
    TestResponse partial = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", partialQuery, partialBody, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(partial.body(), 200, partial.status);
    assertFalse(partial.body(), readBooleanField(partial.body(), "executable")); //$NON-NLS-1$
    assertTrue(partial.body(), partial.body().contains("\"changeDocument\":null")); //$NON-NLS-1$
    assertTrue(partial.body(), partial.body().contains("\"city\"")); //$NON-NLS-1$
    assertFalse(partial.body(), partial.body().contains("\"name\":\"name\"")); //$NON-NLS-1$

    String invalidBody = "{\"resolutions\":[" + resolution(customerID, getModel1Package().getNsURI(), "name", "KEEP_BOTH") + "]}"; //$NON-NLS-1$
    TestResponse invalid = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", partialQuery, invalidBody, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(invalid.body(), 400, invalid.status);

    String staleBaseQuery = baseQuery.replace("baseTimestamp=" + baseTimeStamp, "baseTimestamp=" + (baseTimeStamp + 1)); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse staleBase = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", //$NON-NLS-1$
        staleBaseQuery + "&targetBranchPath=" + encode(sourceChoiceBranch.getPathName()), "{\"resolutions\":[]}", "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(staleBase.body(), 400, staleBase.status);

    String sourceChoices = "{\"resolutions\":[" + nameChoice + "," + cityChoice + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse sourceResolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", partialQuery, sourceChoices, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(sourceResolved.body(), 200, sourceResolved.status);
    assertTrue(sourceResolved.body(), readBooleanField(sourceResolved.body(), "executable")); //$NON-NLS-1$
    String sourceDocument = extractChangeDocument(sourceResolved.body());

    String completeApplyHistoryQuery = "branchPath=" + encode(completeApplyBranch.getPathName()) + "&limit=1"; //$NON-NLS-1$
    TestResponse initialCompleteApplyHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", completeApplyHistoryQuery, null, //$NON-NLS-1$
        null);
    assertEquals(initialCompleteApplyHistory.body(), 200, initialCompleteApplyHistory.status);
    assertTrue(initialCompleteApplyHistory.body(), initialCompleteApplyHistory.body().contains("\"commits\":[]")); //$NON-NLS-1$
    String completeApplyQuery = baseQuery + "&targetBranchPath=" + encode(completeApplyBranch.getPathName()) + "&apply=true"; //$NON-NLS-1$
    TestResponse unresolvedApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", completeApplyQuery, partialBody,
        "application/json"); //$NON-NLS-1$
    assertEquals(unresolvedApply.body(), 200, unresolvedApply.status);
    assertFalse(unresolvedApply.body(), readBooleanField(unresolvedApply.body(), "executable")); //$NON-NLS-1$
    assertFalse(unresolvedApply.body(), unresolvedApply.body().contains("\"mergeSource\"")); //$NON-NLS-1$
    TestResponse unresolvedHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", completeApplyHistoryQuery, null, null); //$NON-NLS-1$
    assertEquals(unresolvedHistory.body(), 200, unresolvedHistory.status);
    assertEquals(initialCompleteApplyHistory.body(), unresolvedHistory.body());
    assertFalse(unresolvedHistory.body(), unresolvedHistory.body().contains("\"mergeSource\"")); //$NON-NLS-1$

    IRepository.WriteAccessHandler deniedMergeHandler = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        if (commitContext.getCommitMergeSource() != null)
        {
          throw new SecurityException("Complete merge application is denied for this test."); //$NON-NLS-1$
        }
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    getRepository().addHandler(deniedMergeHandler);

    try
    {
      TestResponse deniedApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", completeApplyQuery, sourceChoices, //$NON-NLS-1$
          "application/json"); //$NON-NLS-1$
      assertEquals(deniedApply.body(), 403, deniedApply.status);
      TestResponse deniedHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", completeApplyHistoryQuery, null, null); //$NON-NLS-1$
      assertEquals(deniedHistory.body(), 200, deniedHistory.status);
      assertEquals(initialCompleteApplyHistory.body(), deniedHistory.body());
    }
    finally
    {
      getRepository().removeHandler(deniedMergeHandler);
    }

    CDOSession preApplySession = openSession();

    try
    {
      CDOTransaction stillUnmerged = preApplySession.openTransaction(completeApplyBranch);
      Customer stillUnmergedCustomer = (Customer)CDOUtil.getEObject(stillUnmerged.getObject(customerID));
      assertEquals("target-name", stillUnmergedCustomer.getName()); //$NON-NLS-1$
      assertEquals("target-city", stillUnmergedCustomer.getCity()); //$NON-NLS-1$
      assertEquals("base-street", stillUnmergedCustomer.getStreet()); //$NON-NLS-1$
      assertFalse(stillUnmerged
          .merge(sourceBranch.getPoint(sourceTimeStamp), new DefaultCDOMerger.PerFeature.ManyValued(DefaultCDOMerger.ResolutionPreference.TARGET_OVER_SOURCE))
          .isEmpty());
      stillUnmerged.close();
    }
    finally
    {
      closeSession(preApplySession);
    }

    TestResponse completeApply = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", completeApplyQuery, sourceChoices,
        "application/json"); //$NON-NLS-1$
    assertEquals(completeApply.body(), 200, completeApply.status);
    long completeMergeTimeStamp = readCommitTimeStamp(completeApply.body());
    TestResponse completeMergeHistory = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branchPath=" + encode(completeApplyBranch.getPathName()) + "&limit=1", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(completeMergeHistory.body(), 200, completeMergeHistory.status);
    assertMergeSource(completeMergeHistory.body(), sourceBranch.getPathName(), sourceTimeStamp);

    CDOSession completeVerifySession = openSession();

    try
    {
      assertEquals(sourceTimeStamp, completeVerifySession.getCommitInfoManager().getCommitInfo(completeMergeTimeStamp, true).getMergeSource().getTimeStamp());
    }
    finally
    {
      closeSession(completeVerifySession);
    }

    String targetQuery = baseQuery + "&targetBranchPath=" + encode(targetChoiceBranch.getPathName()); //$NON-NLS-1$
    String targetChoices = "{\"resolutions\":[" //$NON-NLS-1$
        + resolution(customerID, getModel1Package().getNsURI(), "name", "TARGET_OVER_SOURCE") + "," //$NON-NLS-1$ //$NON-NLS-2$
        + resolution(customerID, getModel1Package().getNsURI(), "city", "SOURCE_OVER_TARGET") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse targetResolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", targetQuery, targetChoices, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(targetResolved.body(), 200, targetResolved.status);
    assertTrue(targetResolved.body(), readBooleanField(targetResolved.body(), "executable")); //$NON-NLS-1$

    String staleTargetQuery = baseQuery + "&targetBranchPath=" + encode(staleTargetChoiceBranch.getPathName()); //$NON-NLS-1$
    TestResponse staleTargetResolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", staleTargetQuery, //$NON-NLS-1$ //$NON-NLS-2$
        targetChoices, "application/json");
    assertEquals(staleTargetResolved.body(), 200, staleTargetResolved.status);
    assertTrue(staleTargetResolved.body(), readBooleanField(staleTargetResolved.body(), "executable")); //$NON-NLS-1$

    CDOSession staleTargetSession = openSession();

    try
    {
      CDOTransaction staleTarget = staleTargetSession.openTransaction(staleTargetChoiceBranch);
      Customer staleTargetCustomer = (Customer)CDOUtil.getEObject(staleTarget.getObject(customerID));
      staleTargetCustomer.setStreet("concurrent-target-update"); //$NON-NLS-1$
      staleTarget.commit();
      staleTarget.close();
    }
    finally
    {
      closeSession(staleTargetSession);
    }

    TestResponse staleTargetCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(staleTargetChoiceBranch.getPathName()), extractChangeDocument(staleTargetResolved.body()), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(staleTargetCommit.body(), 409, staleTargetCommit.status);

    TestResponse staleMergeApplication = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", //$NON-NLS-1$
        staleTargetQuery + "&apply=true", targetChoices, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(staleMergeApplication.body(), 409, staleMergeApplication.status);

    TestResponse sourceApplied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(sourceChoiceBranch.getPathName()), sourceDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(sourceApplied.body(), 200, sourceApplied.status);
    TestResponse targetApplied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(targetChoiceBranch.getPathName()), extractChangeDocument(targetResolved.body()), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(targetApplied.body(), 200, targetApplied.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction sourceNative = verifySession.openTransaction(sourceChoiceNativeBranch);
      sourceNative.merge(sourceBranch.getPoint(sourceTimeStamp), createMixedResolutionMerger(true));
      sourceNative.commit();
      sourceNative.close();

      CDOTransaction targetNative = verifySession.openTransaction(targetChoiceNativeBranch);
      targetNative.merge(sourceBranch.getPoint(sourceTimeStamp), createMixedResolutionMerger(false));
      targetNative.commit();
      targetNative.close();

      assertMergeConflictResult(verifySession, sourceChoiceBranch, sourceChoiceNativeBranch, customerID, resourceID, sourceOrderID, targetOrderID,
          "source-name", "target-city"); //$NON-NLS-1$ //$NON-NLS-2$
      assertMergeConflictResult(verifySession, targetChoiceBranch, targetChoiceNativeBranch, customerID, resourceID, targetOrderID, sourceOrderID,
          "target-name", "source-city"); //$NON-NLS-1$ //$NON-NLS-2$
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testRestMergeDetachConflictResolutionPreservesPersistentIdentity() throws Exception
  {
    CDOSession session = openSession();
    CDOID resourceID;
    CDOID companyID;
    CDOID customerID;
    CDOID leftAnchorCustomerID;
    CDOID anchorCustomerID;
    CDOID rightAnchorCustomerID;
    CDOID secondCustomerID;
    CDOID targetCustomerID;
    CDOBranch sourceBranch;
    CDOBranch targetBranch;
    CDOBranch applyBranch;
    CDOBranch emptyApplyBranch;
    CDOBranch incompatibleApplyBranch;
    long baseTimeStamp;
    long sourceBaseTimeStamp;
    long sourceTimeStamp;
    long targetBaseTimeStamp;
    long targetTimeStamp;
    long incompatibleTimeStamp;
    long emptyTimeStamp;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-native-merge-detach-conflict")); //$NON-NLS-1$
      Company company = getModel1Factory().createCompany();
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("base-customer"); //$NON-NLS-1$
      Customer leftAnchorCustomer = getModel1Factory().createCustomer();
      leftAnchorCustomer.setName("left-anchor-customer"); //$NON-NLS-1$
      Customer secondCustomer = getModel1Factory().createCustomer();
      secondCustomer.setName("base-second-customer"); //$NON-NLS-1$
      Customer anchorCustomer = getModel1Factory().createCustomer();
      anchorCustomer.setName("surviving-anchor-customer"); //$NON-NLS-1$
      Customer rightAnchorCustomer = getModel1Factory().createCustomer();
      rightAnchorCustomer.setName("right-anchor-customer"); //$NON-NLS-1$
      company.getCustomers().add(leftAnchorCustomer);
      company.getCustomers().add(customer);
      company.getCustomers().add(anchorCustomer);
      company.getCustomers().add(secondCustomer);
      company.getCustomers().add(rightAnchorCustomer);
      resource.getContents().add(company);
      setup.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      companyID = CDOUtil.getCDOObject(company).cdoID();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      leftAnchorCustomerID = CDOUtil.getCDOObject(leftAnchorCustomer).cdoID();
      anchorCustomerID = CDOUtil.getCDOObject(anchorCustomer).cdoID();
      rightAnchorCustomerID = CDOUtil.getCDOObject(rightAnchorCustomer).cdoID();
      secondCustomerID = CDOUtil.getCDOObject(secondCustomer).cdoID();
      baseTimeStamp = CDOUtil.getCDOObject(customer).cdoRevision().getTimeStamp();
      sourceBranch = setup.getBranch().createBranch(getBranchName("rest-detach-conflict-source"), baseTimeStamp); //$NON-NLS-1$
      targetBranch = setup.getBranch().createBranch(getBranchName("rest-detach-conflict-target"), baseTimeStamp); //$NON-NLS-1$
      setup.close();

      CDOTransaction source = session.openTransaction(sourceBranch);
      Customer sourceCustomer = (Customer)CDOUtil.getEObject(source.getObject(customerID));
      Customer sourceSecondCustomer = (Customer)CDOUtil.getEObject(source.getObject(secondCustomerID));
      Customer sourceLeftAnchorCustomer = (Customer)CDOUtil.getEObject(source.getObject(leftAnchorCustomerID));
      sourceLeftAnchorCustomer.setStreet("source-base-left-anchor"); //$NON-NLS-1$
      sourceBaseTimeStamp = source.commit().getTimeStamp();
      sourceCustomer.setName("source-customer"); //$NON-NLS-1$
      sourceSecondCustomer.setName("source-second-customer"); //$NON-NLS-1$
      sourceTimeStamp = source.commit().getTimeStamp();
      source.close();

      CDOTransaction target = session.openTransaction(targetBranch);
      Company targetCompany = (Company)CDOUtil.getEObject(target.getObject(companyID));
      Customer targetRightAnchorCustomer = (Customer)CDOUtil.getEObject(target.getObject(rightAnchorCustomerID));
      targetRightAnchorCustomer.setStreet("target-base-right-anchor"); //$NON-NLS-1$
      targetBaseTimeStamp = target.commit().getTimeStamp();
      targetCompany.getCustomers().remove(1);
      targetCompany.getCustomers().remove(2);
      Customer targetCustomer = getModel1Factory().createCustomer();
      targetCustomer.setName("independent-target-customer"); //$NON-NLS-1$
      targetCompany.getCustomers().add(targetCustomer);
      targetTimeStamp = target.commit().getTimeStamp();
      targetCustomerID = CDOUtil.getCDOObject(targetCustomer).cdoID();
      applyBranch = targetBranch.createBranch(getBranchName("rest-detach-conflict-apply"), targetTimeStamp); //$NON-NLS-1$

      CDOBranch incompatibleTargetBranch = targetBranch.createBranch(getBranchName("rest-detach-conflict-incompatible"), targetTimeStamp); //$NON-NLS-1$
      CDOTransaction incompatibleTarget = session.openTransaction(incompatibleTargetBranch);
      Company incompatibleCompany = (Company)CDOUtil.getEObject(incompatibleTarget.getObject(companyID));
      incompatibleCompany.getCustomers().move(0, 2);
      incompatibleCompany.getCustomers().move(1, 2);
      incompatibleTimeStamp = incompatibleTarget.commit().getTimeStamp();
      incompatibleApplyBranch = incompatibleTargetBranch.createBranch(getBranchName("rest-detach-conflict-incompatible-apply"), incompatibleTimeStamp); //$NON-NLS-1$
      incompatibleTarget.close();

      CDOBranch emptyTargetBranch = targetBranch.createBranch(getBranchName("rest-detach-conflict-empty"), targetTimeStamp); //$NON-NLS-1$
      CDOTransaction emptyTarget = session.openTransaction(emptyTargetBranch);
      Company emptyCompany = (Company)CDOUtil.getEObject(emptyTarget.getObject(companyID));
      emptyCompany.getCustomers().clear();
      emptyTimeStamp = emptyTarget.commit().getTimeStamp();
      emptyApplyBranch = emptyTargetBranch.createBranch(getBranchName("rest-detach-conflict-empty-apply"), emptyTimeStamp); //$NON-NLS-1$
      emptyTarget.close();
      target.close();
    }
    finally
    {
      closeSession(session);
    }

    String query = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(targetBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp; //$NON-NLS-1$
    TestResponse inspection = invokeWithQuery(service(), "GET", "/api/cdo/v1/repositories/test/merges", query, null, null); //$NON-NLS-1$
    assertEquals(inspection.body(), 200, inspection.status);
    assertFalse(inspection.body(), readBooleanField(inspection.body(), "executable")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("changed-in-source-and-detached-in-target")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains(idString(customerID)));
    assertTrue(inspection.body(), inspection.body().contains(idString(secondCustomerID)));
    assertTrue(inspection.body(), inspection.body().contains("base-customer")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("source-customer")); //$NON-NLS-1$
    assertTrue(inspection.body(), inspection.body().contains("source-second-customer")); //$NON-NLS-1$

    String resolution = "{\"resolutions\":[{\"object\":\"" + idString(secondCustomerID) //$NON-NLS-1$
        + "\",\"scope\":\"object\",\"choice\":\"SOURCE_OVER_TARGET\"},{\"object\":\"" //$NON-NLS-1$
        + idString(customerID) + "\",\"scope\":\"object\",\"choice\":\"SOURCE_OVER_TARGET\"}]}"; //$NON-NLS-1$
    String baseQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(applyBranch.getPathName()) + "&targetTimestamp=" + targetTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + sourceBaseTimeStamp //$NON-NLS-1$
        + "&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp; //$NON-NLS-1$
    TestResponse resolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", baseQuery, resolution, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(resolved.body(), 200, resolved.status);
    assertTrue(resolved.body(), readBooleanField(resolved.body(), "executable")); //$NON-NLS-1$
    assertEquals(sourceBaseTimeStamp, readPointTimeStamp(resolved.body(), "sourceBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(resolved.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(resolved.body(), "resultBase")); //$NON-NLS-1$
    String document = extractChangeDocument(resolved.body());
    assertTrue(document, document.contains("\"identitySource\"")); //$NON-NLS-1$
    assertTrue(document, document.contains(idString(customerID)));
    assertTrue(document, document.contains(idString(secondCustomerID)));

    String incompatibleQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(incompatibleApplyBranch.getPathName()) + "&targetTimestamp=" //$NON-NLS-1$
        + incompatibleTimeStamp + "&baseMode=asymmetric&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" //$NON-NLS-1$
        + sourceBaseTimeStamp + "&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp; //$NON-NLS-1$
    TestResponse incompatible = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", incompatibleQuery, resolution,
        "application/json"); //$NON-NLS-1$
    assertEquals(incompatible.body(), 200, incompatible.status);
    assertFalse(incompatible.body(), readBooleanField(incompatible.body(), "executable")); //$NON-NLS-1$
    assertTrue(incompatible.body(), incompatible.body().contains("inconsistent-containment-goal")); //$NON-NLS-1$

    String emptyQuery = "sourceBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceTimestamp=" + sourceTimeStamp //$NON-NLS-1$
        + "&targetBranchPath=" + encode(emptyApplyBranch.getPathName()) + "&targetTimestamp=" + emptyTimeStamp //$NON-NLS-1$
        + "&baseMode=asymmetric&sourceBaseBranchPath=" + encode(sourceBranch.getPathName()) + "&sourceBaseTimestamp=" + sourceBaseTimeStamp //$NON-NLS-1$
        + "&targetBaseBranchPath=" + encode(targetBranch.getPathName()) + "&targetBaseTimestamp=" + targetBaseTimeStamp; //$NON-NLS-1$
    TestResponse emptyResolved = invokeMergeWithCoordinates(service(), "resolve", "/api/cdo/v1/repositories/test/merges/resolve", emptyQuery, resolution,
        "application/json"); //$NON-NLS-1$
    assertEquals(emptyResolved.body(), 200, emptyResolved.status);
    assertTrue(emptyResolved.body(), readBooleanField(emptyResolved.body(), "executable")); //$NON-NLS-1$
    assertEquals(sourceBaseTimeStamp, readPointTimeStamp(emptyResolved.body(), "sourceBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(emptyResolved.body(), "targetBase")); //$NON-NLS-1$
    assertEquals(targetBaseTimeStamp, readPointTimeStamp(emptyResolved.body(), "resultBase")); //$NON-NLS-1$
    TestResponse applied = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", baseQuery + "&apply=true", resolution, //$NON-NLS-1$ //$NON-NLS-2$
        "application/json"); //$NON-NLS-1$
    assertEquals(applied.body(), 200, applied.status);
    long appliedTimeStamp = readCommitTimeStamp(applied.body());
    TestResponse emptyApplied = invokeMergeWithCoordinates(service(), "apply", "/api/cdo/v1/repositories/test/merges/apply", emptyQuery + "&apply=true", //$NON-NLS-1$ //$NON-NLS-2$
        resolution, "application/json");
    assertEquals(emptyApplied.body(), 200, emptyApplied.status);
    assertTrue(emptyApplied.body(), emptyApplied.body().contains("\"status\":\"applied\"")); //$NON-NLS-1$
    long emptyAppliedTimeStamp = readCommitTimeStamp(emptyApplied.body());

    CDOSession verifySession = openSession();

    try
    {
      assertEquals(sourceBranch.getPathName(),
          verifySession.getCommitInfoManager().getCommitInfo(appliedTimeStamp, true).getMergeSource().getBranch().getPathName());
      assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(appliedTimeStamp, true).getMergeSource().getTimeStamp());
      assertEquals(sourceBranch.getPathName(),
          verifySession.getCommitInfoManager().getCommitInfo(emptyAppliedTimeStamp, true).getMergeSource().getBranch().getPathName());
      assertEquals(sourceTimeStamp, verifySession.getCommitInfoManager().getCommitInfo(emptyAppliedTimeStamp, true).getMergeSource().getTimeStamp());
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      Customer verifiedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      Customer verifiedLeftAnchorCustomer = (Customer)CDOUtil.getEObject(verify.getObject(leftAnchorCustomerID));
      Customer verifiedAnchorCustomer = (Customer)CDOUtil.getEObject(verify.getObject(anchorCustomerID));
      Customer verifiedRightAnchorCustomer = (Customer)CDOUtil.getEObject(verify.getObject(rightAnchorCustomerID));
      Customer verifiedSecondCustomer = (Customer)CDOUtil.getEObject(verify.getObject(secondCustomerID));
      Customer verifiedTargetCustomer = (Customer)CDOUtil.getEObject(verify.getObject(targetCustomerID));
      Company verifiedCompany = (Company)CDOUtil.getEObject(verify.getObject(companyID));
      CDOResource verifiedResource = (CDOResource)CDOUtil.getEObject(verify.getObject(resourceID));
      assertEquals("source-customer", verifiedCustomer.getName()); //$NON-NLS-1$
      assertNull(verifiedLeftAnchorCustomer.getStreet());
      assertEquals("target-base-right-anchor", verifiedRightAnchorCustomer.getStreet()); //$NON-NLS-1$
      assertEquals(customerID, CDOUtil.getCDOObject(verifiedCustomer).cdoID());
      assertEquals("source-second-customer", verifiedSecondCustomer.getName()); //$NON-NLS-1$
      assertEquals(secondCustomerID, CDOUtil.getCDOObject(verifiedSecondCustomer).cdoID());
      assertEquals(6, verifiedCompany.getCustomers().size());
      assertSame(verifiedLeftAnchorCustomer, verifiedCompany.getCustomers().get(0));
      assertSame(verifiedCustomer, verifiedCompany.getCustomers().get(1));
      assertSame(verifiedAnchorCustomer, verifiedCompany.getCustomers().get(2));
      assertSame(verifiedSecondCustomer, verifiedCompany.getCustomers().get(3));
      assertSame(verifiedRightAnchorCustomer, verifiedCompany.getCustomers().get(4));
      assertSame(verifiedTargetCustomer, verifiedCompany.getCustomers().get(5));
      assertTrue(verifiedCompany.getCustomers().contains(verifiedCustomer));
      assertTrue(verifiedResource.getContents().contains(verifiedCompany));
      verify.close();

      CDOTransaction emptyVerify = verifySession.openTransaction(emptyApplyBranch);
      Company emptyVerifiedCompany = (Company)CDOUtil.getEObject(emptyVerify.getObject(companyID));
      assertEquals(2, emptyVerifiedCompany.getCustomers().size());
      assertEquals(customerID, CDOUtil.getCDOObject(emptyVerifiedCompany.getCustomers().get(0)).cdoID());
      assertEquals(secondCustomerID, CDOUtil.getCDOObject(emptyVerifiedCompany.getCustomers().get(1)).cdoID());
      emptyVerify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testObjectComparisonAndCommitSupportsLargeObjects() throws Exception
  {
    CDOSession session = openSession();
    CDOID imageID;
    CDOID fileID;
    CDOBranch reviewBranch;
    CDOBranch applyBranch;
    CDORevision originImage;
    CDORevision originFile;
    CDORevision destinationImage;
    CDORevision destinationFile;
    byte[] destinationBlob = "comparison-blob-\u00e9-\ud83d\ude03".getBytes(StandardCharsets.UTF_8); //$NON-NLS-1$
    String destinationClob = "comparison-clob-\u03bb-\ud83d\ude03"; //$NON-NLS-1$

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-lob-comparison")); //$NON-NLS-1$
      Image image = getModel3Factory().createImage();
      image.setData(session.newBlob("origin-blob".getBytes(StandardCharsets.UTF_8))); //$NON-NLS-1$
      resource.getContents().add(image);
      File file = getModel3Factory().createFile();
      file.setName("comparison.txt"); //$NON-NLS-1$
      file.setData(session.newClob("origin-clob")); //$NON-NLS-1$
      resource.getContents().add(file);
      setup.commit();
      imageID = CDOUtil.getCDOObject(image).cdoID();
      fileID = CDOUtil.getCDOObject(file).cdoID();
      originImage = session.getRevisionManager().request().getRevision(imageID, setup.getBranch().getHead());
      originFile = session.getRevisionManager().request().getRevision(fileID, setup.getBranch().getHead());
      reviewBranch = setup.getBranch().createBranch(getBranchName("rest-lob-review"), originImage.getTimeStamp()); //$NON-NLS-1$
      setup.close();

      CDOTransaction review = session.openTransaction(reviewBranch);
      Image changedImage = (Image)CDOUtil.getEObject(review.getObject(imageID));
      File changedFile = (File)CDOUtil.getEObject(review.getObject(fileID));
      changedImage.setData(session.newBlob(destinationBlob));
      changedFile.setData(session.newClob(destinationClob));
      review.commit();
      destinationImage = session.getRevisionManager().request().getRevision(imageID, reviewBranch.getHead());
      destinationFile = session.getRevisionManager().request().getRevision(fileID, reviewBranch.getHead());
      review.close();
      applyBranch = session.getBranchManager().getMainBranch().createBranch(getBranchName("rest-lob-apply"), originImage.getTimeStamp()); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }

    String imagePath = "/api/cdo/v1/repositories/test/objects/" + idString(imageID) + "/compare"; //$NON-NLS-1$
    String comparisonQuery = "originBranchPath=MAIN&originVersion=" + originImage.getVersion() + "&destinationBranchPath=" + encode(reviewBranch.getPathName())
        + "&destinationVersion=" + destinationImage.getVersion(); //$NON-NLS-1$
    TestResponse imageComparison = invokeWithQuery(service(), "GET", imagePath, comparisonQuery, null, null);
    assertEquals(imageComparison.body(), 200, imageComparison.status);
    assertTrue(readBooleanField(imageComparison.body(), "executable")); //$NON-NLS-1$
    String imageChangeDocument = extractChangeDocument(imageComparison.body());
    assertTrue(imageChangeDocument.contains("\"kind\":\"blob\"")); //$NON-NLS-1$
    assertTrue(imageChangeDocument.contains("\"source\"")); //$NON-NLS-1$
    TestResponse imageCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), imageChangeDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(imageCommit.body(), 200, imageCommit.status);

    String filePath = "/api/cdo/v1/repositories/test/objects/" + idString(fileID) + "/compare"; //$NON-NLS-1$
    String fileQuery = "originBranchPath=MAIN&originVersion=" + originFile.getVersion() + "&destinationBranchPath=" + encode(reviewBranch.getPathName())
        + "&destinationVersion=" + destinationFile.getVersion(); //$NON-NLS-1$
    TestResponse fileComparison = invokeWithQuery(service(), "GET", filePath, fileQuery, null, null);
    assertEquals(fileComparison.body(), 200, fileComparison.status);
    assertTrue(readBooleanField(fileComparison.body(), "executable")); //$NON-NLS-1$
    String fileChangeDocument = extractChangeDocument(fileComparison.body());
    assertTrue(fileChangeDocument.contains("\"kind\":\"clob\"")); //$NON-NLS-1$
    TestResponse fileCommit = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), fileChangeDocument, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(fileCommit.body(), 200, fileCommit.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      Image verifiedImage = (Image)CDOUtil.getEObject(verify.getObject(imageID));
      File verifiedFile = (File)CDOUtil.getEObject(verify.getObject(fileID));
      assertTrue(Arrays.equals(destinationBlob, verifiedImage.getData().getBytes()));
      assertEquals(destinationClob, verifiedFile.getData().getString());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testObjectComparisonMovesReferencesAndPreservesCachedRevisions() throws Exception
  {
    assertTrue(getRepository().isSupportingAudits());
    assertTrue(getRepository().isSupportingBranches());

    CDOSession session = openSession();
    CDOID customerID;
    CDOID firstOrderID;
    CDOID secondOrderID;
    CDOBranch reviewBranch;
    CDOBranch applyBranch;
    CDORevision originRevision;
    CDORevision destinationRevision;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/rest-object-list-comparison")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      SalesOrder firstOrder = getModel1Factory().createSalesOrder();
      SalesOrder secondOrder = getModel1Factory().createSalesOrder();
      firstOrder.setId(1);
      secondOrder.setId(2);
      firstOrder.setCustomer(customer);
      secondOrder.setCustomer(customer);
      resource.getContents().add(customer);
      resource.getContents().add(firstOrder);
      resource.getContents().add(secondOrder);
      setup.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      firstOrderID = CDOUtil.getCDOObject(firstOrder).cdoID();
      secondOrderID = CDOUtil.getCDOObject(secondOrder).cdoID();
      originRevision = session.getRevisionManager().request().getRevision(customerID, setup.getBranch().getHead());
      reviewBranch = setup.getBranch().createBranch(getBranchName("rest-object-list-review"), originRevision.getTimeStamp()); //$NON-NLS-1$
      applyBranch = setup.getBranch().createBranch(getBranchName("rest-object-list-apply"), originRevision.getTimeStamp()); //$NON-NLS-1$
      setup.close();

      CDOTransaction review = session.openTransaction(reviewBranch);
      Customer changedCustomer = (Customer)CDOUtil.getEObject(review.getObject(customerID));
      changedCustomer.getSalesOrders().move(0, 1);
      review.commit();
      destinationRevision = session.getRevisionManager().request().getRevision(customerID, reviewBranch.getHead());
      review.close();
    }
    finally
    {
      closeSession(session);
    }

    String objectPath = "/api/cdo/v1/repositories/test/objects/" + idString(customerID); //$NON-NLS-1$
    TestResponse comparison = invokeWithQuery(service(), "GET", objectPath + "/compare", //$NON-NLS-1$
        "originBranchPath=MAIN&originVersion=" + originRevision.getVersion() + "&destinationBranchPath=" + encode(reviewBranch.getPathName()) //$NON-NLS-1$ //$NON-NLS-2$
            + "&destinationVersion=" + destinationRevision.getVersion(), //$NON-NLS-1$
        null, null);
    assertEquals(comparison.body(), 200, comparison.status);
    assertTrue(readBooleanField(comparison.body(), "executable")); //$NON-NLS-1$
    String changeDocument = extractChangeDocument(comparison.body());
    assertTrue(readOperationNames(changeDocument).contains("move")); //$NON-NLS-1$

    TestResponse unchangedOrigin = invokeWithQuery(service(), "GET", objectPath, "branch=MAIN&features=salesOrders", null, null); //$NON-NLS-1$
    assertEquals(unchangedOrigin.body(), 200, unchangedOrigin.status);
    assertTrue(unchangedOrigin.body().indexOf(idString(firstOrderID)) < unchangedOrigin.body().indexOf(idString(secondOrderID)));

    TestResponse applied = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$
    assertEquals(changeDocument + " Applied: " + applied.body(), 200, applied.status); //$NON-NLS-1$

    TestResponse stale = invokeWithQuery(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "branch=" + encode(applyBranch.getPathName()), changeDocument, "application/json"); //$NON-NLS-1$
    assertEquals(stale.body(), 409, stale.status);

    CDOSession verifySession = openSession();

    try
    {
      CDOTransaction verify = verifySession.openTransaction(applyBranch);
      Customer verifiedCustomer = (Customer)CDOUtil.getEObject(verify.getObject(customerID));
      assertEquals(secondOrderID, CDOUtil.getCDOObject(verifiedCustomer.getSalesOrders().get(0)).cdoID());
      assertEquals(firstOrderID, CDOUtil.getCDOObject(verifiedCustomer.getSalesOrders().get(1)).cdoID());
      SalesOrder verifiedSecondOrder = (SalesOrder)CDOUtil.getEObject(verify.getObject(secondOrderID));
      assertSame(verifiedCustomer, verifiedSecondOrder.getCustomer());
      verify.close();
    }
    finally
    {
      closeSession(verifySession);
    }
  }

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

  public void testResourcePathsResolveAsPreBatchCommitIdentifiers() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID resourceID;
    String resourcePath = getResourcePath("/rest-path"); //$NON-NLS-1$
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(resourcePath);
      transaction.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    String resourceIDString = idString(resourceID);
    TestResponse stale = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"expectedVersions\":{\"" + resourcePath + "\":0},\"operations\":[{\"op\":\"set\",\"object\":\"" + resourcePath //$NON-NLS-1$
            + "\",\"feature\":\"name\",\"value\":\"stale\"}]}",
        "application/json"); //$NON-NLS-1$
    assertEquals(stale.body(), 409, stale.status);
    assertTrue(stale.body().contains("stale-revision")); //$NON-NLS-1$

    String batch = "{\"expectedVersions\":{\"" + resourcePath + "\":1,\"" + resourceIDString + "\":1},\"operations\":[" //$NON-NLS-1$
        + "{\"op\":\"set\",\"object\":\"" + resourcePath + "\",\"feature\":\"name\",\"value\":\"renamed\"}," //$NON-NLS-1$
        + "{\"op\":\"create\",\"id\":\"tmp:product\",\"type\":{\"package\":\"" + getModel1Package().getNsURI() //$NON-NLS-1$
        + "\",\"name\":\"Product1\"},\"resource\":\"" + resourcePath + "\"}," //$NON-NLS-1$
        + "{\"op\":\"set\",\"object\":\"tmp:product\",\"feature\":\"name\",\"value\":\"/ordinary string value\"}]}"; //$NON-NLS-1$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch, "application/json"); //$NON-NLS-1$
    assertEquals(commit.body(), 200, commit.status);

    TestResponse invalidTemporary = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        "{\"operations\":[{\"op\":\"set\",\"object\":\"tmp:missing\",\"feature\":\"name\",\"value\":\"bad\"}]}" //$NON-NLS-1$
        , "application/json"); //$NON-NLS-1$
    assertEquals(invalidTemporary.body(), 400, invalidTemporary.status);
    assertTrue(invalidTemporary.body().contains("invalid-object-id")); //$NON-NLS-1$

    List<String> temporaryVersionOperations = List.of(setOperation(resourceIDString, "name", "bad")); //$NON-NLS-1$ //$NON-NLS-2$
    String temporaryVersionBatch = "{\"expectedVersions\":{\"tmp:missing\":1},\"operations\":[" + temporaryVersionOperations.get(0) + "]}";
    TestResponse temporaryVersion = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", temporaryVersionBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(400, temporaryVersion.status);
    assertTrue(temporaryVersion.body().contains("invalid-version-precondition")); //$NON-NLS-1$
    TestResponse malformedAfterUnknownPrefix = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        batch(List.of(setOperation("/missing/../rest-path", "name", "bad"))), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(400, malformedAfterUnknownPrefix.status);
    assertTrue(malformedAfterUnknownPrefix.body().contains("invalid-resource-path")); //$NON-NLS-1$
    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource updatedResource = (CDOResource)CDOUtil.getEObject(verification.getObject(resourceID));
      assertEquals("renamed", updatedResource.getName()); //$NON-NLS-1$
      assertEquals(1, updatedResource.getContents().size());
      Product1 createdProduct = (Product1)updatedResource.getContents().get(0);
      assertEquals("/ordinary string value", createdProduct.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
    String newPath = getResourcePath("/batch-created"); //$NON-NLS-1$
    List<String> newPathOperations = createResourcePathOperations(newPath, "tmp:new-resource", "/"); //$NON-NLS-1$
    newPathOperations.add(setOperation(newPath, "name", "must not resolve in this batch")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse newlyCreatedPath = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(newPathOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(404, newlyCreatedPath.status);
    assertTrue(newlyCreatedPath.body().contains("unknown-resource")); //$NON-NLS-1$

    TestResponse remainsAbsent = invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + newPath, null, null); //$NON-NLS-1$
    assertEquals(404, remainsAbsent.status);
    assertNotNull(resourceID);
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
    String movedPath = getResourcePath("/archive/moved-by-original-path"); //$NON-NLS-1$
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
    operations.add(setOperation(sourcePath, "name", "renamed")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(archiveFolderID) //$NON-NLS-1$
        + "\",\"feature\":\"nodes\",\"value\":{\"$ref\":\"" + sourcePath + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setRawOperation(idString(archiveFolderID), "nodes", "[{\"$ref\":" + jsonString(sourcePath) + "}]")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add(setOperation(sourcePath, "name", "moved-by-original-path")); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(destinationResourceID) //$NON-NLS-1$
        + "\",\"feature\":\"contents\",\"value\":{\"$ref\":\"" + idString(productID) + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    operations.add("{\"op\":\"add\",\"object\":\"" + idString(destinationResourceID) //$NON-NLS-1$
        + "\",\"feature\":\"contents\",\"value\":{\"$ref\":\"" + idString(orderID) + "\"}}"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse commit = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + sourcePath, null, null).status); //$NON-NLS-1$
    assertEquals(200, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + movedPath, null, null).status); //$NON-NLS-1$
    String newContainerPath = getResourcePath("/archive/destination"); //$NON-NLS-1$
    List<String> rejectedMove = new ArrayList<>();
    rejectedMove.add("{\"op\":\"add\",\"object\":" + jsonString(idString(archiveFolderID)) + ",\"feature\":\"nodes\",\"value\":{\"$ref\":" //$NON-NLS-1$ //$NON-NLS-2$
        + jsonString(destinationPath) + "}}");
    rejectedMove.add(setOperation(newContainerPath, "name", "must-not-commit")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse rejectedPathMove = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(rejectedMove), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(404, rejectedPathMove.status);
    assertTrue(rejectedPathMove.body().contains("unknown-resource")); //$NON-NLS-1$
    assertEquals(200, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + destinationPath, null, null).status); //$NON-NLS-1$
    assertEquals(404, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + newContainerPath, null, null).status); //$NON-NLS-1$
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
      assertEquals(sourceResourceID, CDOUtil.getCDOObject(moved).cdoID());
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

  public void testDetachedResourcePathsDoNotRebindToReplacementObjects() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID originalID;
    CDOID parentFolderID;
    String resourcePath = getResourcePath("/detached-replacement"); //$NON-NLS-1$
    String parentPath = resourcePath.substring(0, resourcePath.lastIndexOf('/'));
    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(resourcePath);
      CDOResourceFolder parentFolder = setup.getResourceFolder(parentPath);
      setup.commit();
      originalID = CDOUtil.getCDOObject(resource).cdoID();
      parentFolderID = CDOUtil.getCDOObject(parentFolder).cdoID();
    }
    finally
    {
      closeSession(setupSession);
    }

    List<String> rejectedOperations = new ArrayList<>();
    rejectedOperations.add("{\"op\":\"detach\",\"object\":" + jsonString(resourcePath) + "}"); //$NON-NLS-1$ //$NON-NLS-2$
    rejectedOperations.add(setOperation(resourcePath, "name", "must-not-commit")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse rejected = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(rejectedOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(422, rejected.status);
    assertTrue(rejected.body().contains("invalid-detach")); //$NON-NLS-1$
    assertEquals(200, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null).status); //$NON-NLS-1$

    List<String> rejectedReplacementOperations = new ArrayList<>();
    rejectedReplacementOperations.add("{\"op\":\"detach\",\"object\":" + jsonString(resourcePath) + "}"); //$NON-NLS-1$ //$NON-NLS-2$
    rejectedReplacementOperations.add(createOperation("tmp:rejected-replacement", EresourcePackage.eNS_URI, "CDOResource", idString(parentFolderID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
    rejectedReplacementOperations.add(setOperation("tmp:rejected-replacement", "name", "detached-replacement")); //$NON-NLS-1$ //$NON-NLS-2$
    rejectedReplacementOperations.add(setOperation(resourcePath, "name", "must-not-rebind")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse rejectedReplacement = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(rejectedReplacementOperations), //$NON-NLS-1$ //$NON-NLS-2$
        "application/json");
    assertEquals(422, rejectedReplacement.status);
    assertTrue(rejectedReplacement.body().contains("invalid-detach")); //$NON-NLS-1$
    assertEquals(200, invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null).status); //$NON-NLS-1$
    CDOSession rollbackVerificationSession = openSession();
    try
    {
      CDOTransaction verification = rollbackVerificationSession.openTransaction();
      CDOResource original = verification.getResource(resourcePath);
      assertEquals(originalID, CDOUtil.getCDOObject(original).cdoID());
      assertEquals("detached-replacement", original.getName()); //$NON-NLS-1$
      verification.close();
    }
    finally
    {
      closeSession(rollbackVerificationSession);
    }
    List<String> replacementOperations = new ArrayList<>();
    replacementOperations.add("{\"op\":\"detach\",\"object\":" + jsonString(resourcePath) + "}"); //$NON-NLS-1$ //$NON-NLS-2$
    replacementOperations.add(createOperation("tmp:replacement", EresourcePackage.eNS_URI, "CDOResource", idString(parentFolderID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
    replacementOperations.add(setOperation("tmp:replacement", "name", "detached-replacement")); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse replacement = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", batch(replacementOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(replacement.body(), 200, replacement.status);

    Matcher mapping = Pattern.compile("\\\"tmp:replacement\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").matcher(replacement.body()); //$NON-NLS-1$
    assertTrue("The replacement resource must receive a new persistent Object ID", mapping.find()); //$NON-NLS-1$
    CDOID replacementID = CDOIDUtil.read(mapping.group(1));
    assertFalse(originalID.equals(replacementID));

    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource verified = verification.getResource(resourcePath);
      assertEquals(replacementID, CDOUtil.getCDOObject(verified).cdoID());
      assertEquals("detached-replacement", verified.getName()); //$NON-NLS-1$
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
      product.setName("Historical value v2"); //$NON-NLS-1$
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

    CDOSession unrelatedSession = openSession();

    try
    {
      CDOTransaction unrelated = unrelatedSession.openTransaction();
      unrelated.createResource(getResourcePath("/historical-unrelated-commit")); //$NON-NLS-1$
      unrelated.commit();
      unrelated.close();
    }
    finally
    {
      closeSession(unrelatedSession);
    }

    CDOSession detachedHistorySession = openSession();

    try
    {
      CDORevision detachedRevision = detachedHistorySession.getRevisionManager().request().getRevisionByVersion(productID,
          detachedHistorySession.getBranchManager().getMainBranch().getVersion(1));
      assertNotNull("The native revision manager retains the pre-detach revision", detachedRevision); //$NON-NLS-1$
    }
    finally
    {
      closeSession(detachedHistorySession);
    }

    TestResponse objectHistory = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID) + "/history", //$NON-NLS-1$
        "branchPath=MAIN&limit=10", null, null); //$NON-NLS-1$
    assertEquals(objectHistory.body(), 200, objectHistory.status);
    List<Map<String, Object>> detachedEntries = readRevisionEntries(objectHistory.body());
    assertEquals(2, detachedEntries.size());
    assertTrue(((Boolean)detachedEntries.get(0).get("detached")).booleanValue()); //$NON-NLS-1$
    assertEquals(Integer.valueOf(2), readRevisionVersion(detachedEntries.get(0)));
    assertEquals(Integer.valueOf(1), readRevisionVersion(detachedEntries.get(1)));

    TestResponse historical = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(productID), //$NON-NLS-1$
        "timestamp=" + timestamp, null, null);
    assertEquals(historical.body(), 200, historical.status);
    assertTrue(historical.body().contains("Historical value v2")); //$NON-NLS-1$
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testDetachedHistoryUsesAncestorCommitAtDescendantBranchPoint() throws Exception
  {
    CDOSession session = openSession();
    CDOID productID;
    CDOBranch mainBranch;
    CDOBranch descendantBranch;
    CDOBranch unrelatedBranch;
    long detachTimeStamp;
    int unrelatedRevisionVersion;

    try
    {
      CDOTransaction setup = session.openTransaction();
      CDOResource resource = setup.createResource(getResourcePath("/detached-descendant-history")); //$NON-NLS-1$
      Product1 product = getModel1Factory().createProduct1();
      product.setName("ancestor-before-detach"); //$NON-NLS-1$
      resource.getContents().add(product);
      long baseTimeStamp = setup.commit().getTimeStamp();
      productID = CDOUtil.getCDOObject(product).cdoID();
      mainBranch = setup.getBranch();

      unrelatedBranch = mainBranch.createBranch(getBranchName("unrelated-history"), baseTimeStamp); //$NON-NLS-1$
      CDOTransaction unrelated = session.openTransaction(unrelatedBranch);
      Product1 unrelatedProduct = (Product1)CDOUtil.getEObject(unrelated.getObject(productID));
      unrelatedProduct.setName("unrelated-revision"); //$NON-NLS-1$
      unrelated.commit();
      unrelatedRevisionVersion = CDOUtil.getCDOObject(unrelatedProduct).cdoRevision().getVersion();
      unrelated.close();

      product.setName("last-ancestor-revision"); //$NON-NLS-1$
      setup.commit();
      resource.getContents().remove(product);
      detachTimeStamp = setup.commit().getTimeStamp();
      descendantBranch = mainBranch.createBranch(getBranchName("detached-descendant"), detachTimeStamp); //$NON-NLS-1$

      setup.createResource(getResourcePath("/ancestor-after-descendant-branch")); //$NON-NLS-1$
      long laterAncestorTimeStamp = setup.commit().getTimeStamp();
      assertTrue(laterAncestorTimeStamp > detachTimeStamp);

      CDOCommitInfo boundedLookup = session.getCommitInfoManager().getCommitInfo(mainBranch, detachTimeStamp, false);
      assertNotNull(boundedLookup);
      assertEquals("Backward commit lookup must select an ancestor commit at or before its timestamp.", //$NON-NLS-1$
          detachTimeStamp, boundedLookup.getTimeStamp());
      assertTrue(session.getCommitInfoManager().getLastCommitOfBranch(mainBranch, true) > detachTimeStamp);
      CDOBranch selectedBranch = session.getBranchManager().getBranch(descendantBranch.getID());
      CDORevision selectedRevision = session.getRevisionManager().request().lookupCacheThenLoader().getRevision(productID,
          selectedBranch.getPoint(detachTimeStamp));
      assertNull("The selected descendant point must reach findRevisionBeforeDetach's absent-revision path.", selectedRevision); //$NON-NLS-1$

      String endpoint = "/api/cdo/v1/repositories/test/objects/" + idString(productID) + "/history"; //$NON-NLS-1$
      String selectedPoint = "branchPath=" + encode(descendantBranch.getPathName()) + "&limit=10"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse history = invokeWithQuery(service(), "GET", endpoint, selectedPoint, null, null); //$NON-NLS-1$
      assertEquals(history.body(), 200, history.status);
      List<Map<String, Object>> entries = readRevisionEntries(history.body());
      assertFalse(entries.toString(), entries.isEmpty());
      assertEquals(Integer.valueOf(2), readRevisionVersion(entries.get(0)));
      assertEquals(mainBranch.getPathName(), readRevisionBranchPath(entries.get(0)));

      TestResponse malformedCursor = invokeWithQuery(service(), "GET", endpoint, selectedPoint + "&cursor=malformed", null, null); //$NON-NLS-1$
      assertEquals(malformedCursor.body(), 400, malformedCursor.status);
      assertTrue(malformedCursor.body(), malformedCursor.body().contains("invalid-history-cursor")); //$NON-NLS-1$

      TestResponse unknownCursor = invokeWithQuery(service(), "GET", endpoint, selectedPoint + "&cursor=" + mainBranch.getID() + ":999999", null, null); //$NON-NLS-2$
      assertEquals(unknownCursor.body(), 400, unknownCursor.status);
      assertTrue(unknownCursor.body(), unknownCursor.body().contains("invalid-history-cursor")); //$NON-NLS-1$

      TestResponse unrelatedCursor = invokeWithQuery(service(), "GET", endpoint,
          selectedPoint + "&cursor=" + unrelatedBranch.getID() + ":" + unrelatedRevisionVersion, null, null); //$NON-NLS-1$
      assertEquals(unrelatedCursor.body(), 400, unrelatedCursor.status);
      assertTrue(unrelatedCursor.body(), unrelatedCursor.body().contains("invalid-history-cursor")); //$NON-NLS-1$
    }
    finally
    {
      closeSession(session);
    }
  }

  @Requires({ IRepositoryConfig.CAPABILITY_AUDITING, IRepositoryConfig.CAPABILITY_BRANCHING })
  public void testPermissionsUseHistoricalAndBranchSecurityContexts() throws Exception
  {
    assertTrue(getRepository().isSupportingAudits());
    assertTrue(getRepository().isSupportingBranches());

    CDOSession setupSession = openSession();
    CDOID productID;
    CDOID resourceID;
    String resourcePath = getResourcePath("/branch-permission"); //$NON-NLS-1$
    CDOBranch subBranch;
    long timeStamp;
    long revisedTimeStamp;
    int mainBranchID;

    try
    {
      CDOTransaction setup = setupSession.openTransaction();
      CDOResource resource = setup.createResource(resourcePath);
      Product1 product = getModel1Factory().createProduct1();
      product.setName("Branch permission value"); //$NON-NLS-1$
      resource.getContents().add(product);
      timeStamp = setup.commit().getTimeStamp();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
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
        if (resourceID.equals(revision.getID()))
        {
          return session != null && "branch-writer".equals(session.getUserID()) ? CDOPermission.WRITE : CDOPermission.READ; //$NON-NLS-1$
        }

        if (!productID.equals(revision.getID()))
        {
          return CDOPermission.WRITE;
        }

        if (securityContext.getBranch().getID() == subBranchID)
        {
          return session != null && "branch-writer".equals(session.getUserID()) ? CDOPermission.WRITE : CDOPermission.READ; //$NON-NLS-1$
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

    CDORestAuthenticator authenticator = (request, addressedRepository) -> {
      List<String> authorization = request.getHeaderValues("Authorization"); //$NON-NLS-1$
      if (authorization.size() == 1 && ("Bearer branch-reader".equals(authorization.get(0)) || "Bearer branch-writer".equals(authorization.get(0)))) //$NON-NLS-1$ //$NON-NLS-2$
      {
        return authorization.get(0).substring("Bearer ".length()); //$NON-NLS-1$
      }

      throw new CDORestAuthenticationException("Valid credentials are required."); //$NON-NLS-1$
    };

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
    IRepository.WriteAccessHandler branchWriteHandler = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        if ("branch-reader".equals(transaction.getSession().getUserID())) //$NON-NLS-1$
        {
          throw new SecurityException("The READ permission does not allow this commit"); //$NON-NLS-1$
        }
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    repository.addHandler(branchWriteHandler);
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
          "metadata=permission,branch,version&branch=" + subBranch.getPathName(), null, null, headers); //$NON-NLS-1$
      assertEquals(branch.body(), 200, branch.status);
      assertTrue(branch.body().contains("\"permission\":\"READ\"")); //$NON-NLS-1$
      assertTrue(branch.body().contains("\"branch\":\"MAIN\"")); //$NON-NLS-1$
      assertTrue(branch.body().contains("Branch permission value")); //$NON-NLS-1$
      TestResponse resourceReadPermission = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(resourceID), //$NON-NLS-1$
          "metadata=permission", null, null, headers); //$NON-NLS-1$
      assertEquals(200, resourceReadPermission.status);
      assertTrue(resourceReadPermission.body().contains("\"permission\":\"READ\"")); //$NON-NLS-1$
      List<String> opaqueAuthenticationOperations = List.of(setOperation(idString(resourceID), "name", "denied")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse opaqueAuthentication = invoke(branchService, "POST", "/api/cdo/v1/repositories/test/commits", batch(opaqueAuthenticationOperations), //$NON-NLS-1$ //$NON-NLS-2$
          "application/json");
      assertEquals(401, opaqueAuthentication.status);
      List<String> pathAuthenticationOperations = List.of(setOperation(resourcePath, "name", "denied")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse pathAuthentication = invoke(branchService, "POST", "/api/cdo/v1/repositories/test/commits", batch(pathAuthenticationOperations), //$NON-NLS-1$ //$NON-NLS-2$
          "application/json");
      assertEquals(401, pathAuthentication.status);

      List<String> opaqueDeniedOperations = List.of(setOperation(idString(resourceID), "name", "denied")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse opaqueDenied = invokeWithHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", batch(opaqueDeniedOperations), //$NON-NLS-1$ //$NON-NLS-2$
          "application/json", headers);
      assertEquals(403, opaqueDenied.status);
      assertTrue(opaqueDenied.body().contains("write-access-denied")); //$NON-NLS-1$

      List<String> pathDeniedOperations = List.of(setOperation(resourcePath, "name", "denied")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse pathDenied = invokeWithHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", batch(pathDeniedOperations), //$NON-NLS-1$ //$NON-NLS-2$
          "application/json", headers);
      assertEquals(403, pathDenied.status);
      assertTrue(pathDenied.body().contains("write-access-denied")); //$NON-NLS-1$

      CDOSession deniedVerificationSession = openSession();

      try
      {
        CDOTransaction verification = deniedVerificationSession.openTransaction();
        assertEquals("branch-permission", ((CDOResource)CDOUtil.getEObject(verification.getObject(resourceID))).getName()); //$NON-NLS-1$
        verification.close();
      }
      finally
      {
        closeSession(deniedVerificationSession);
      }

      Map<String, List<String>> writerHeaders = Map.of("Authorization", List.of("Bearer branch-writer")); //$NON-NLS-1$ //$NON-NLS-2$
      String productIDString = idString(productID);
      String branchOperation = setOperation(productIDString, "name", "branch precondition update"); //$NON-NLS-1$ //$NON-NLS-2$
      String numericVersionBatch = "{\"expectedVersions\":{" + jsonString(productIDString) + ":1},\"operations\":[" + branchOperation + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse numericVersion = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + subBranch.getPathName(), numericVersionBatch, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(numericVersion.body(), 409, numericVersion.status);
      assertTrue(numericVersion.body().contains("stale-revision")); //$NON-NLS-1$

      String explicitVersionBatch = "{\"expectedVersions\":{" + jsonString(productIDString) + ":{\"branch\":\"MAIN\",\"version\":1}},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + branchOperation + "]}"; //$NON-NLS-1$
      TestResponse branchWrite = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + subBranch.getPathName(), explicitVersionBatch, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(branchWrite.body(), 200, branchWrite.status);
      assertTrue(branchWrite.body().contains("\"branch\":\"" + subBranch.getPathName() + "\"")); //$NON-NLS-1$ //$NON-NLS-2$
      String revisionMarker = "\"revisions\":[{\"id\":\"" + productIDString + "\",\"version\":"; //$NON-NLS-1$ //$NON-NLS-2$
      int revisionStart = branchWrite.body().indexOf(revisionMarker);
      assertTrue(branchWrite.body(), revisionStart >= 0);
      int revisionEnd = branchWrite.body().indexOf('}', revisionStart);
      assertTrue(branchWrite.body(), revisionEnd > revisionStart);
      assertTrue(branchWrite.body().substring(revisionStart, revisionEnd).contains("\"branch\":\"" + subBranch.getPathName() + "\"")); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse branchWriteRead = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + productIDString, //$NON-NLS-1$
          "metadata=branch,version&branch=" + subBranch.getPathName(), null, null, writerHeaders); //$NON-NLS-1$
      assertEquals(branchWriteRead.body(), 200, branchWriteRead.status);
      assertTrue(branchWriteRead.body().contains("branch precondition update")); //$NON-NLS-1$
      assertTrue(branchWriteRead.body().contains("\"branch\":\"" + subBranch.getPathName() + "\"")); //$NON-NLS-1$ //$NON-NLS-2$

      String protectedMergeQuery = "sourceBranchPath=MAIN&sourceTimestamp=" + revisedTimeStamp + "&targetBranchPath=" //$NON-NLS-1$
          + encode(subBranch.getPathName()) + "&targetTimestamp=HEAD"; //$NON-NLS-1$
      TestResponse protectedMerge = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/merges", //$NON-NLS-1$
          protectedMergeQuery, null, null, headers);
      assertEquals(protectedMerge.body(), 403, protectedMerge.status);

      String originalMainPrecondition = "{\"expectedVersions\":{" + jsonString(productIDString) //$NON-NLS-1$
          + ":{\"branch\":\"MAIN\",\"version\":1}},\"operations\":[" + branchOperation + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse inheritedPrecondition = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + subBranch.getPathName(), originalMainPrecondition, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(inheritedPrecondition.body(), 409, inheritedPrecondition.status);
      assertTrue(inheritedPrecondition.body().contains("stale-revision")); //$NON-NLS-1$
      TestResponse unchangedBranchValue = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + productIDString, //$NON-NLS-1$
          "metadata=branch,version&branch=" + subBranch.getPathName(), null, null, writerHeaders); //$NON-NLS-1$
      assertEquals(unchangedBranchValue.body(), 200, unchangedBranchValue.status);
      assertTrue(unchangedBranchValue.body().contains("branch precondition update")); //$NON-NLS-1$

      String resourcePathVersionBatch = "{\"expectedVersions\":{" + jsonString(resourcePath) //$NON-NLS-1$
          + ":{\"branch\":\"MAIN\",\"version\":1}," + jsonString(productIDString) + ":1},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + setOperation(resourcePath, "name", "mixed precondition resource") + "," //$NON-NLS-1$ //$NON-NLS-2$
          + setOperation(productIDString, "name", "mixed precondition product") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse mixedPreconditions = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + subBranch.getPathName(), resourcePathVersionBatch, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(mixedPreconditions.body(), 200, mixedPreconditions.status);

      String unknownBranchBatch = "{\"expectedVersions\":{" + jsonString(idString(resourceID)) //$NON-NLS-1$
          + ":{\"branch\":\"MAIN/does-not-exist\",\"version\":1}},\"operations\":[" //$NON-NLS-1$
          + setOperation(idString(resourceID), "name", "must-not-commit") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse unknownBranch = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          "branch=" + subBranch.getPathName(), unknownBranchBatch, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(unknownBranch.body(), 404, unknownBranch.status);
      assertTrue(unknownBranch.body().contains("unknown-branch")); //$NON-NLS-1$

      List<String> malformedPreconditions = List.of("{\"branch\":\"MAIN\"}", //$NON-NLS-1$
          "{\"version\":1}", //$NON-NLS-1$
          "{\"branch\":\"\",\"version\":1}", //$NON-NLS-1$
          "{\"branch\":1,\"version\":1}", //$NON-NLS-1$
          "{\"branch\":\"MAIN\",\"version\":1.5}", //$NON-NLS-1$
          "{\"branch\":\"MAIN\",\"version\":-1}", //$NON-NLS-1$
          "{\"branch\":\"MAIN\",\"version\":1,\"other\":true}", //$NON-NLS-1$
          "null", //$NON-NLS-1$
          "true", //$NON-NLS-1$
          "\"1\"", //$NON-NLS-1$
          "[]"); //$NON-NLS-1$

      for (String malformed : malformedPreconditions)
      {
        String malformedBatch = "{\"expectedVersions\":{" + jsonString(idString(resourceID)) + ":" + malformed //$NON-NLS-1$ //$NON-NLS-2$
            + "},\"operations\":[" + setOperation(idString(resourceID), "name", "must-not-commit") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
        TestResponse invalidPrecondition = invokeWithQueryAndHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
            "branch=" + subBranch.getPathName(), malformedBatch, "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(invalidPrecondition.body(), 400, invalidPrecondition.status);
        assertTrue(invalidPrecondition.body(), invalidPrecondition.body().contains("invalid-version-precondition")); //$NON-NLS-1$
      }

      TestResponse resourceWritePermission = invokeWithQueryAndHeaders(branchService, "GET", "/api/cdo/v1/repositories/test/objects/" + idString(resourceID), //$NON-NLS-1$
          "metadata=permission", null, null, writerHeaders); //$NON-NLS-1$
      assertEquals(200, resourceWritePermission.status);
      assertTrue(resourceWritePermission.body().contains("\"permission\":\"WRITE\"")); //$NON-NLS-1$
      TestResponse write = invokeWithHeaders(branchService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          batch(List.of(setOperation(resourcePath, "name", "authorized writer"))), "application/json", writerHeaders); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(write.body(), 200, write.status);

      CDOSession verificationSession = openSession();

      try
      {
        CDOTransaction verification = verificationSession.openTransaction();
        assertEquals("authorized writer", ((CDOResource)CDOUtil.getEObject(verification.getObject(resourceID))).getName()); //$NON-NLS-1$
        verification.close();
      }
      finally
      {
        closeSession(verificationSession);
      }
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(branchService);
      repository.removeHandler(branchWriteHandler);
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
    TestResponse missing = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", "path=" + resourcePath, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(404, missing.status);
    assertTrue("Only an unknown resource should trigger initialization", missing.body().contains("\"unknown-resource\"")); //$NON-NLS-1$

    List<String> operations = createResourcePathOperations(resourcePath, "tmp:resource", "/"); //$NON-NLS-1$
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
    assertTrue(graph.body().contains(jsonString(idString(productID))));

    TestResponse reload = invoke(service, "GET", "/api/cdo/v1/repositories/test/resources" + resourcePath, null, null); //$NON-NLS-1$
    assertEquals(200, reload.status);
    assertEquals(graphRootID(graph.body()), graphRootID(reload.body()));
  }

  public void testDuplicateAndInvalidResourceNamesAreRejectedAtomically() throws Exception
  {
    String resourcePath = getResourcePath("/namespace/duplicate"); //$NON-NLS-1$
    String[] pathSegments = resourcePath.substring(1).split("/"); //$NON-NLS-1$
    String parentTemporaryID = "tmp:folder-" + (pathSegments.length - 2); //$NON-NLS-1$
    CDORestService service = service();
    List<String> operations = createResourcePathOperations(resourcePath, "tmp:resource", "/"); //$NON-NLS-1$
    TestResponse initial = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(200, initial.status);
    CDOID parentID = mappedID(initial.body(), parentTemporaryID);
    assertNotNull(parentID);

    List<String> duplicateOperations = new ArrayList<>();
    duplicateOperations.add(createOperation("tmp:duplicate", EresourcePackage.eNS_URI, "CDOResource", idString(parentID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
    duplicateOperations.add(setOperation("tmp:duplicate", "name", pathSegments[pathSegments.length - 1])); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse duplicate = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(duplicateOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(409, duplicate.status);
    assertEquals("duplicate-resource", readStringField(duplicate.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$

    for (String invalidName : new String[] { ".", "..", "invalid/name" }) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
    {
      List<String> invalidOperations = new ArrayList<>();
      invalidOperations.add(createOperation("tmp:invalid", EresourcePackage.eNS_URI, "CDOResourceFolder", idString(parentID), "nodes")); //$NON-NLS-1$ //$NON-NLS-2$
      invalidOperations.add(setOperation("tmp:invalid", "name", invalidName)); //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse invalid = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(invalidOperations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(422, invalid.status);
      assertEquals("invalid-resource-name", readStringField(invalid.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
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

  public void testHTTPResourceQueryDecodesSegmentsIndependently() throws Exception
  {
    CDORestService service = service();
    String resourcePath = getResourcePath("/space + %2F ü"); //$NON-NLS-1$
    List<String> operations = createResourcePathOperations(resourcePath, "tmp:resource", "/"); //$NON-NLS-1$
    TestResponse commit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", batch(operations), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(commit.body(), 200, commit.status);

    Matcher resourceMapping = Pattern.compile("\\\"tmp:resource\\\"\\s*:\\s*\\\"([^\\\"]+)\\\"").matcher(commit.body()); //$NON-NLS-1$
    assertTrue(resourceMapping.find());
    CDOID resourceID = CDOIDUtil.read(resourceMapping.group(1));
    String renamed = "raw + %2F 雪"; //$NON-NLS-1$
    TestResponse rawPathCommit = invoke(service, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
        batch(List.of(setOperation(resourcePath, "name", renamed))), "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(rawPathCommit.body(), 200, rawPathCommit.status);
    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource verified = (CDOResource)CDOUtil.getEObject(verification.getObject(resourceID));
      assertEquals(resourceID, CDOUtil.getCDOObject(verified).cdoID());
      assertEquals(renamed, verified.getName());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
    String queryPath = getResourcePath("/" + renamed);
    String encodedPath = encodeResourceQueryPath(queryPath);
    TestResponse encoded = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", "path=" + encodedPath, null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(encoded.body(), 200, encoded.status);

    String encodedSeparators = queryPath.substring(1).replace("/", "%2F"); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse combinedSegment = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", //$NON-NLS-1$
        "path=" + encodedSeparators, null, null); //$NON-NLS-1$
    assertEquals(404, combinedSegment.status);

    TestResponse malformed = invokeWithQuery(service, "GET", "/api/cdo/v1/repositories/test/resources", "path=%", null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(400, malformed.status);
    assertTrue(malformed.body().contains("invalid-path-encoding")); //$NON-NLS-1$
  }

  public void testCollectionPagesPreserveAbsoluteOrderAndRemainWritable() throws Exception
  {
    String resourcePath = getResourcePath("/paged-resource"); //$NON-NLS-1$
    CDOSession setupSession = openSession();
    CDOID resourceID;
    CDOID unsettableID;
    List<CDOID> productIDs = new ArrayList<>();
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(resourcePath);
      CDOResource belowLimit = transaction.createResource(getResourcePath("/paged-below-limit")); //$NON-NLS-1$
      CDOResource atLimit = transaction.createResource(getResourcePath("/paged-at-limit")); //$NON-NLS-1$
      CDOResource unsettableResource = transaction.createResource(getResourcePath("/paged-unsettable")); //$NON-NLS-1$
      MyEnumListUnsettable unsettable = getModel6Factory().createMyEnumListUnsettable();
      unsettable.getMyEnum().addAll(List.of(MyEnum.ZERO, MyEnum.ONE, MyEnum.TWO));
      unsettableResource.getContents().add(unsettable);
      for (int i = 0; i < 5; i++)
      {
        Product1 product = getModel1Factory().createProduct1();
        product.setName("paged-" + i); //$NON-NLS-1$
        resource.getContents().add(product);
      }

      Product1 belowProduct = getModel1Factory().createProduct1();
      belowProduct.setName("below-limit"); //$NON-NLS-1$
      belowLimit.getContents().add(belowProduct);
      for (int i = 0; i < 2; i++)
      {
        Product1 product = getModel1Factory().createProduct1();
        product.setName("at-limit-" + i); //$NON-NLS-1$
        atLimit.getContents().add(product);
      }

      transaction.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      unsettableID = CDOUtil.getCDOObject(unsettable).cdoID();
      for (EObject product : resource.getContents())
      {
        productIDs.add(CDOUtil.getCDOObject(product).cdoID());
      }
    }
    finally
    {
      closeSession(setupSession);
    }

    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setDefaultCollectionLimit(2);
    configuration.setMaxCollectionLimit(2);
    CDORestService pagedService = new CDORestService(Map.of("test", getRepository()), configuration); //$NON-NLS-1$
    try
    {
      LifecycleUtil.activate(pagedService);
      String endpoint = "/api/cdo/v1/repositories/test/resources"; //$NON-NLS-1$
      String commonQuery = "path=" + encodeResourceQueryPath(resourcePath) + "&depth=1&metadata=version,branch,permission&collectionLimit=2"; //$NON-NLS-1$
      TestResponse first = invokeWithQuery(pagedService, "GET", endpoint, commonQuery + "&offset=0", null, null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(first.body(), 200, first.status);
      assertTrue(first.body().contains("\"nextOffset\":2")); //$NON-NLS-1$
      assertTrue(first.body(), first.body().contains(idString(productIDs.get(0))));
      assertTrue(first.body(), first.body().contains(idString(productIDs.get(1))));
      assertFalse(first.body(), first.body().contains(idString(productIDs.get(2))));

      TestResponse second = invokeWithQuery(pagedService, "GET", endpoint, commonQuery + "&offset=2", null, null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(second.body(), 200, second.status);
      assertTrue(second.body().contains(idString(productIDs.get(2))));
      assertTrue(second.body().contains(idString(productIDs.get(3))));
      assertFalse(second.body().contains(idString(productIDs.get(0))));
      assertTrue(second.body().contains("\"offset\":2")); //$NON-NLS-1$
      assertTrue(second.body().contains("\"nextOffset\":4")); //$NON-NLS-1$

      TestResponse last = invokeWithQuery(pagedService, "GET", endpoint, commonQuery + "&offset=4", null, null); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(last.body(), 200, last.status);
      assertTrue(last.body().contains(idString(productIDs.get(4))));
      assertFalse(last.body().contains("\"nextOffset\"")); //$NON-NLS-1$
      assertTrue(last.body().contains("\"returned\":1")); //$NON-NLS-1$

      for (String smallPath : List.of(getResourcePath("/paged-below-limit"), getResourcePath("/paged-at-limit"))) //$NON-NLS-1$ //$NON-NLS-2$
      {
        String smallQuery = "path=" + encodeResourceQueryPath(smallPath) + "&depth=1&collectionLimit=2&offset=0"; //$NON-NLS-1$
        TestResponse small = invokeWithQuery(pagedService, "GET", endpoint, smallQuery, null, null);
        assertEquals(small.body(), 200, small.status);
        assertTrue(small.body().contains("\"$truncated\":[]")); //$NON-NLS-1$
      }

      String unsettableIDString = idString(unsettableID);
      TestResponse unsettablePage = invokeWithQuery(pagedService, "GET", "/api/cdo/v1/repositories/test/objects/" + unsettableIDString, //$NON-NLS-1$
          "depth=0&collectionLimit=2&metadata=version,branch,permission", null, null); //$NON-NLS-1$
      assertEquals(unsettablePage.body(), 200, unsettablePage.status);
      assertTrue(unsettablePage.body().contains("\"nextOffset\":2")); //$NON-NLS-1$
      String fullReplacement = setRawOperation(unsettableIDString, "myEnum", "[\"THREE\",\"ZERO\",\"ONE\"]"); //$NON-NLS-1$ //$NON-NLS-2$
      String replacementBatch = "{\"expectedVersions\":{" + jsonString(unsettableIDString) + ":1},\"operations\":[" + fullReplacement + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse fullReplacementWrite = invoke(pagedService, "POST", "/api/cdo/v1/repositories/test/commits", //$NON-NLS-1$
          replacementBatch, "application/json"); //$NON-NLS-1$
      assertEquals(fullReplacementWrite.body(), 200, fullReplacementWrite.status);
      CDOSession replacementVerificationSession = openSession();
      try
      {
        CDOTransaction verification = replacementVerificationSession.openTransaction();
        MyEnumListUnsettable verifiedReplacement = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(unsettableID));
        assertTrue(verifiedReplacement.isSetMyEnum());
        assertEquals(List.of(MyEnum.THREE, MyEnum.ZERO, MyEnum.ONE), verifiedReplacement.getMyEnum());
        verification.close();
      }
      finally
      {
        closeSession(replacementVerificationSession);
      }

      String unset = "{\"op\":\"unset\",\"object\":" + jsonString(unsettableIDString) + ",\"feature\":\"myEnum\"}"; //$NON-NLS-1$ //$NON-NLS-2$
      String unsetBatch = "{\"expectedVersions\":{" + jsonString(unsettableIDString) + ":2},\"operations\":[" + unset + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse unsetWrite = invoke(pagedService, "POST", "/api/cdo/v1/repositories/test/commits", unsetBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(unsetWrite.body(), 200, unsetWrite.status);

      String resourceIDString = idString(resourceID);
      String commits = "/api/cdo/v1/repositories/test/commits"; //$NON-NLS-1$
      int resourceVersion = 1;

      String appendedCreate = "{\"op\":\"create\",\"id\":\"tmp:appended\",\"type\":{\"package\":" //$NON-NLS-1$
          + jsonString(getModel1Package().getNsURI()) + ",\"name\":\"Product1\"}}"; //$NON-NLS-1$
      String appendedAdd = "{\"op\":\"add\",\"object\":" + jsonString(resourceIDString) //$NON-NLS-1$
          + ",\"feature\":\"contents\",\"value\":{\"$ref\":\"tmp:appended\"}}"; //$NON-NLS-1$
      List<String> appendOperations = List.of(appendedCreate, setOperation("tmp:appended", "name", "appended-after-first-page"), appendedAdd); //$NON-NLS-1$ //$NON-NLS-2$
      String appendBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + String.join(",", appendOperations) + "]}"; //$NON-NLS-1$
      TestResponse append = invoke(pagedService, "POST", commits, appendBatch, "application/json"); //$NON-NLS-1$
      assertEquals(append.body(), 200, append.status);
      CDOID appendedID = mappedID(append.body(), "tmp:appended"); //$NON-NLS-1$
      assertNotNull(append.body(), appendedID);
      assertResourceContents(resourceID, List.of(productIDs.get(0), productIDs.get(1), productIDs.get(2), productIDs.get(3), productIDs.get(4), appendedID));
      resourceVersion++;

      String indexedCreate = "{\"op\":\"create\",\"id\":\"tmp:indexed\",\"type\":{\"package\":" //$NON-NLS-1$
          + jsonString(getModel1Package().getNsURI()) + ",\"name\":\"Product1\"}}"; //$NON-NLS-1$
      String indexedAdd = "{\"op\":\"add\",\"object\":" + jsonString(resourceIDString) //$NON-NLS-1$
          + ",\"feature\":\"contents\",\"index\":1,\"value\":{\"$ref\":\"tmp:indexed\"}}"; //$NON-NLS-1$
      List<String> insertOperations = List.of(indexedCreate, setOperation("tmp:indexed", "name", "indexed-insert"), indexedAdd); //$NON-NLS-1$ //$NON-NLS-2$
      String insertBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + String.join(",", insertOperations) + "]}"; //$NON-NLS-1$
      TestResponse insert = invoke(pagedService, "POST", commits, insertBatch, "application/json"); //$NON-NLS-1$
      assertEquals(insert.body(), 200, insert.status);
      CDOID insertedID = mappedID(insert.body(), "tmp:indexed"); //$NON-NLS-1$
      assertNotNull(insert.body(), insertedID);
      assertResourceContents(resourceID,
          List.of(productIDs.get(0), insertedID, productIDs.get(1), productIDs.get(2), productIDs.get(3), productIDs.get(4), appendedID));
      resourceVersion++;

      String removeIndex = "{\"op\":\"remove\",\"object\":" + jsonString(resourceIDString) + ",\"feature\":\"contents\",\"index\":3}"; //$NON-NLS-1$ //$NON-NLS-2$
      String removeIndexBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" + removeIndex + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse removedByIndex = invoke(pagedService, "POST", commits, removeIndexBatch, "application/json"); //$NON-NLS-1$
      assertEquals(removedByIndex.body(), 200, removedByIndex.status);
      assertResourceContents(resourceID, List.of(productIDs.get(0), insertedID, productIDs.get(1), productIDs.get(3), productIDs.get(4), appendedID));
      resourceVersion++;

      String removeValue = "{\"op\":\"remove\",\"object\":" + jsonString(resourceIDString) + ",\"feature\":\"contents\",\"value\":{\"$ref\":" //$NON-NLS-1$ //$NON-NLS-2$
          + jsonString(idString(productIDs.get(4))) + "}}"; //$NON-NLS-1$
      String removeValueBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + removeValue + "]}"; //$NON-NLS-1$
      TestResponse removedByValue = invoke(pagedService, "POST", commits, removeValueBatch, "application/json"); //$NON-NLS-1$
      assertEquals(removedByValue.body(), 200, removedByValue.status);
      assertResourceContents(resourceID, List.of(productIDs.get(0), insertedID, productIDs.get(1), productIDs.get(3), appendedID));
      resourceVersion++;

      String move = "{\"op\":\"move\",\"object\":" + jsonString(resourceIDString) + ",\"feature\":\"contents\",\"from\":4,\"to\":0}"; //$NON-NLS-1$ //$NON-NLS-2$
      String moveBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" + move + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse moved = invoke(pagedService, "POST", commits, moveBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(moved.body(), 200, moved.status);
      assertResourceContents(resourceID, List.of(appendedID, productIDs.get(0), insertedID, productIDs.get(1), productIDs.get(3)));
      resourceVersion++;

      String detach = "{\"op\":\"detach\",\"object\":" + jsonString(idString(productIDs.get(3))) + "}"; //$NON-NLS-1$ //$NON-NLS-2$
      String detachBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "," //$NON-NLS-1$ //$NON-NLS-2$
          + jsonString(idString(productIDs.get(3))) + ":1},\"operations\":[" + detach + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse detached = invoke(pagedService, "POST", commits, detachBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(detached.body(), 200, detached.status);
      assertResourceContents(resourceID, List.of(appendedID, productIDs.get(0), insertedID, productIDs.get(1)));
      resourceVersion++;

      String replacementContents = "[{\"$ref\":" + jsonString(idString(productIDs.get(0))) + "},{\"$ref\":" + jsonString(idString(appendedID)) //$NON-NLS-1$ //$NON-NLS-2$
          + "},{\"$ref\":" + jsonString(idString(productIDs.get(1))) + "}]"; //$NON-NLS-1$ //$NON-NLS-2$
      String replace = setRawOperation(resourceIDString, "contents", replacementContents); //$NON-NLS-1$
      String replaceBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + resourceVersion + "},\"operations\":[" + replace + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse replaced = invoke(pagedService, "POST", commits, replaceBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(replaced.body(), 200, replaced.status);
      resourceVersion++;

      String staleBatch = "{\"expectedVersions\":{" + jsonString(resourceIDString) + ":" + (resourceVersion - 1) + "},\"operations\":[" //$NON-NLS-1$ //$NON-NLS-2$
          + setOperation(resourceIDString, "name", "must-rollback") + "]}"; //$NON-NLS-1$ //$NON-NLS-2$
      TestResponse stale = invoke(pagedService, "POST", commits, staleBatch, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(stale.body(), 409, stale.status);
      assertTrue(stale.body().contains("stale-revision")); //$NON-NLS-1$

      CDOSession verificationSession = openSession();
      try
      {
        CDOTransaction verification = verificationSession.openTransaction();
        CDOResource verified = (CDOResource)CDOUtil.getEObject(verification.getObject(resourceID));
        assertEquals("paged-resource", verified.getName()); //$NON-NLS-1$
        assertEquals(3, verified.getContents().size());
        assertEquals(productIDs.get(0), CDOUtil.getCDOObject(verified.getContents().get(0)).cdoID());
        assertEquals(appendedID, CDOUtil.getCDOObject(verified.getContents().get(1)).cdoID());
        assertEquals(productIDs.get(1), CDOUtil.getCDOObject(verified.getContents().get(2)).cdoID());
        assertEquals("paged-0", ((Product1)verified.getContents().get(0)).getName()); //$NON-NLS-1$
        assertEquals("appended-after-first-page", ((Product1)verified.getContents().get(1)).getName()); //$NON-NLS-1$
        assertEquals("paged-1", ((Product1)verified.getContents().get(2)).getName()); //$NON-NLS-1$
        MyEnumListUnsettable verifiedUnsettable = (MyEnumListUnsettable)CDOUtil.getEObject(verification.getObject(unsettableID));
        assertFalse(verifiedUnsettable.isSetMyEnum());
        verification.close();
      }
      finally
      {
        closeSession(verificationSession);
      }
    }
    finally
    {
      Exception failure = LifecycleUtil.deactivate(pagedService);
      if (failure != null)
      {
        throw failure;
      }
    }
  }

  @Requires(IRepositoryConfig.CAPABILITY_AUDITING)
  public void testCollectionPagesRemainAtTheirCapturedHistoricalSnapshot() throws Exception
  {
    String resourcePath = getResourcePath("/historical-pages"); //$NON-NLS-1$
    List<CDOID> originalIDs = new ArrayList<>();
    CDOID resourceID;
    CDOSession setupSession = openSession();
    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(resourcePath);
      for (int i = 0; i < 5; i++)
      {
        Product1 product = getModel1Factory().createProduct1();
        product.setName("historical-" + i); //$NON-NLS-1$
        resource.getContents().add(product);
      }

      transaction.commit();
      resourceID = CDOUtil.getCDOObject(resource).cdoID();
      for (EObject product : resource.getContents())
      {
        originalIDs.add(CDOUtil.getCDOObject(product).cdoID());
      }

      String endpoint = "/api/cdo/v1/repositories/test/resources"; //$NON-NLS-1$
      String query = "path=" + encodeResourceQueryPath(resourcePath) + "&depth=1&collectionLimit=2&metadata=version,branch,permission"; //$NON-NLS-1$
      TestResponse first = invokeWithQuery(service(), "GET", endpoint, query + "&offset=0", null, null); //$NON-NLS-1$
      assertEquals(first.body(), 200, first.status);
      Matcher timestampMatcher = Pattern.compile("\\\"timestamp\\\":([0-9]+)").matcher(first.body()); //$NON-NLS-1$
      assertTrue(first.body(), timestampMatcher.find());
      long snapshot = Long.parseLong(timestampMatcher.group(1));
      assertTrue(first.body(), first.body().contains(idString(originalIDs.get(0))));
      assertTrue(first.body(), first.body().contains(idString(originalIDs.get(1))));

      CDOTransaction concurrent = setupSession.openTransaction();
      Product1 appended = getModel1Factory().createProduct1();
      appended.setName("concurrent-head-item"); //$NON-NLS-1$
      ((CDOResource)CDOUtil.getEObject(concurrent.getObject(resourceID))).getContents().add(appended);
      concurrent.commit();
      CDOID appendedID = CDOUtil.getCDOObject(appended).cdoID();

      List<String> historicalPages = new ArrayList<>();
      historicalPages.add(first.body());
      for (int offset : List.of(2, 4))
      {
        String pageQuery = query + "&offset=" + offset + "&branch=MAIN&timestamp=" + snapshot; //$NON-NLS-1$
        TestResponse page = invokeWithQuery(service(), "GET", endpoint, pageQuery, null, null);
        assertEquals(page.body(), 200, page.status);
        assertTrue(page.body(), page.body().contains("\"timestamp\":" + snapshot)); //$NON-NLS-1$
        historicalPages.add(page.body());
      }

      for (int i = 0; i < originalIDs.size(); i++)
      {
        CDOID originalID = originalIDs.get(i);
        assertTrue("Historical page set omitted original item " + i, historicalPages.stream().anyMatch(body -> body.contains(idString(originalID)))); //$NON-NLS-1$
      }
      assertFalse(historicalPages.stream().anyMatch(body -> body.contains(idString(appendedID))));

      String currentQuery = query + "&offset=4"; //$NON-NLS-1$
      TestResponse currentHead = invokeWithQuery(service(), "GET", endpoint, currentQuery, null, null);
      assertEquals(currentHead.body(), 200, currentHead.status);
      assertTrue(currentHead.body(), currentHead.body().contains(idString(originalIDs.get(4))));
      assertTrue(currentHead.body(), currentHead.body().contains(idString(appendedID)));
    }
    finally
    {
      closeSession(setupSession);
    }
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
      TestResponse rejected = firstStatus == 409 ? firstResponse : secondResponse;
      String rejectionCode = readStringField(rejected.body(), "code"); //$NON-NLS-1$
      assertTrue("Expected a structured namespace rejection, got " + rejectionCode, //$NON-NLS-1$
          "duplicate-resource".equals(rejectionCode) || "conflict".equals(rejectionCode)); //$NON-NLS-1$ //$NON-NLS-2$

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

      TestResponse firstResponse = first.get(10, TimeUnit.SECONDS);
      TestResponse secondResponse = second.get(10, TimeUnit.SECONDS);
      int firstStatus = firstResponse.status;
      int secondStatus = secondResponse.status;
      assertTrue("Expected one successful update and one conflict, got " + firstStatus + " and " + secondStatus, //$NON-NLS-1$
          firstStatus == 200 && secondStatus == 409 || firstStatus == 409 && secondStatus == 200);
      TestResponse rejected = firstStatus == 409 ? firstResponse : secondResponse;
      String rejectionCode = readStringField(rejected.body(), "code"); //$NON-NLS-1$
      assertTrue("Expected a stale precondition or native concurrency conflict, got " + rejectionCode, //$NON-NLS-1$
          "conflict".equals(rejectionCode) || "stale-revision".equals(rejectionCode)); //$NON-NLS-1$ //$NON-NLS-2$

      CDOSession verificationSession = openSession();

      try
      {
        CDOTransaction verification = verificationSession.openTransaction();
        Product1 product = (Product1)CDOUtil.getEObject(verification.getObject(productID));
        String successfulName = firstStatus == 200 ? "REST A" : "REST B"; //$NON-NLS-1$ //$NON-NLS-2$
        assertEquals(successfulName, product.getName());
        assertEquals(2, CDOUtil.getCDOObject(product).cdoRevision().getVersion());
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

  public void testCommitFailureClassificationIsSafeAndAtomic() throws Exception
  {
    CDOSession setupSession = openSession();
    CDOID customerID;
    CDOBranch branch;

    try
    {
      CDOTransaction transaction = setupSession.openTransaction();
      CDOResource resource = transaction.createResource(getResourcePath("/commit-failure-classification")); //$NON-NLS-1$
      Customer customer = getModel1Factory().createCustomer();
      customer.setName("persisted-value"); //$NON-NLS-1$
      resource.getContents().add(customer);
      transaction.commit();
      customerID = CDOUtil.getCDOObject(customer).cdoID();
      branch = transaction.getBranch();
    }
    finally
    {
      closeSession(setupSession);
    }

    String update = batch(List.of(setOperation(idString(customerID), "name", "must-not-persist"))); //$NON-NLS-1$ //$NON-NLS-2$
    InternalRepository repository = getRepository();

    IRepository.WriteAccessHandler validationFailure = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        throw new IRepository.WriteAccessHandler.TransactionValidationException("private validation detail"); //$NON-NLS-1$
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    repository.addHandler(validationFailure);

    try
    {
      TestResponse rejected = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", update, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(rejected.body(), 400, rejected.status);
      assertEquals("invalid-commit", readStringField(rejected.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
      assertFalse(rejected.body(), rejected.body().contains("private validation detail")); //$NON-NLS-1$
    }
    finally
    {
      repository.removeHandler(validationFailure);
    }

    assertFailedCommitLeftStateUnchanged(customerID, branch, "persisted-value"); //$NON-NLS-1$

    IRepository.WriteAccessHandler unexpectedFailure = new IRepository.WriteAccessHandler()
    {
      @Override
      public void handleTransactionBeforeCommitting(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
          throws RuntimeException
      {
        throw new IllegalStateException("private persistence detail"); //$NON-NLS-1$
      }

      @Override
      public void handleTransactionAfterCommitted(ITransaction transaction, IStoreAccessor.CommitContext commitContext, OMMonitor monitor)
      {
      }
    };

    repository.addHandler(unexpectedFailure);

    try
    {
      TestResponse failed = invoke(service(), "POST", "/api/cdo/v1/repositories/test/commits", update, "application/json"); //$NON-NLS-1$ //$NON-NLS-2$
      assertEquals(failed.body(), 500, failed.status);
      assertEquals("commit-failed", readStringField(failed.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$
      assertFalse(failed.body(), failed.body().contains("private persistence detail")); //$NON-NLS-1$
    }
    finally
    {
      repository.removeHandler(unexpectedFailure);
    }

    assertFailedCommitLeftStateUnchanged(customerID, branch, "persisted-value"); //$NON-NLS-1$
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
    assertEquals("duplicate-resource", readStringField(rejected.body(), "code")); //$NON-NLS-1$ //$NON-NLS-2$

    TestResponse graph = invoke(service(), "GET", "/api/cdo/v1/repositories/test/resources" + getResourcePath("/data"), null, null); //$NON-NLS-1$ //$NON-NLS-2$
    assertEquals(graph.body(), 200, graph.status);
    assertTrue(graph.body().indexOf(idString(firstID)) < graph.body().indexOf(idString(secondID)));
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

  private String graphRootID(String graph)
  {
    Matcher matcher = Pattern.compile("\"\\$root\"\\s*:\\s*\\{\\s*\"\\$ref\"\\s*:\\s*\"([^\"]+)\"").matcher(graph); //$NON-NLS-1$
    assertTrue("The graph response must expose its root Object ID", matcher.find()); //$NON-NLS-1$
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

  private void assertResourceContents(CDOID resourceID, List<CDOID> expectedIDs) throws Exception
  {
    CDOSession verificationSession = openSession();
    try
    {
      CDOTransaction verification = verificationSession.openTransaction();
      CDOResource resource = (CDOResource)CDOUtil.getEObject(verification.getObject(resourceID));
      assertEquals(expectedIDs.size(), resource.getContents().size());
      for (int i = 0; i < expectedIDs.size(); i++)
      {
        EObject child = resource.getContents().get(i);
        assertEquals(expectedIDs.get(i), CDOUtil.getCDOObject(child).cdoID());
      }

      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  private DefaultCDOMerger.PerFeature.ManyValued createMixedResolutionMerger(boolean sourceWinsName)
  {
    return new DefaultCDOMerger.PerFeature.ManyValued()
    {
      @Override
      protected CDOFeatureDelta resolveChangedInSourceAndTargetConflict(CDOID id, EStructuralFeature feature, CDOFeatureDelta targetFeatureDelta,
          CDOFeatureDelta sourceFeatureDelta)
      {
        if ("name".equals(feature.getName())) //$NON-NLS-1$
        {
          return sourceWinsName ? sourceFeatureDelta : targetFeatureDelta;
        }

        if ("city".equals(feature.getName())) //$NON-NLS-1$
        {
          return sourceWinsName ? targetFeatureDelta : sourceFeatureDelta;
        }

        return super.resolveChangedInSourceAndTargetConflict(id, feature, targetFeatureDelta, sourceFeatureDelta);
      }
    };
  }

  private void assertMergeConflictResult(CDOSession session, CDOBranch actualBranch, CDOBranch nativeBranch, CDOID customerID, CDOID resourceID,
      CDOID sourceOrderID, CDOID targetOrderID, String expectedName, String expectedCity) throws Exception
  {
    CDOTransaction actual = session.openTransaction(actualBranch);
    Customer actualCustomer = (Customer)CDOUtil.getEObject(actual.getObject(customerID));
    List<CDOID> actualOrderIDs = new ArrayList<>();

    for (SalesOrder order : actualCustomer.getSalesOrders())
    {
      actualOrderIDs.add(CDOUtil.getCDOObject(order).cdoID());
    }

    assertEquals(expectedName, actualCustomer.getName());
    assertEquals(expectedCity, actualCustomer.getCity());
    assertEquals("source-street", actualCustomer.getStreet()); //$NON-NLS-1$
    assertEquals(2, actualOrderIDs.size());
    assertTrue(actualOrderIDs.contains(sourceOrderID));
    assertTrue(actualOrderIDs.contains(targetOrderID));
    actual.close();

    CDOTransaction equivalent = session.openTransaction(nativeBranch);
    Customer nativeCustomer = (Customer)CDOUtil.getEObject(equivalent.getObject(customerID));
    List<CDOID> nativeOrderIDs = new ArrayList<>();

    for (SalesOrder order : nativeCustomer.getSalesOrders())
    {
      nativeOrderIDs.add(CDOUtil.getCDOObject(order).cdoID());
    }

    assertEquals(nativeOrderIDs, actualOrderIDs);
    assertEquals(nativeCustomer.getName(), expectedName);
    assertEquals(nativeCustomer.getCity(), expectedCity);
    assertEquals(nativeCustomer.getStreet(), "source-street"); //$NON-NLS-1$
    CDOResource actualResource = (CDOResource)CDOUtil.getEObject(equivalent.getObject(resourceID));
    assertTrue(actualResource.getContents().stream().anyMatch(object -> targetOrderID.equals(CDOUtil.getCDOObject(object).cdoID())));
    assertTrue(actualResource.getContents().stream().anyMatch(object -> sourceOrderID.equals(CDOUtil.getCDOObject(object).cdoID())));
    equivalent.close();
  }

  private CDORestService createLobLimitService(long maxUploadBytes, long maxStagedBytes)
  {
    CDORestConfiguration configuration = new CDORestConfiguration();
    configuration.setMaxLobUploadBytes(maxUploadBytes);
    configuration.setMaxStagedLobBytes(maxStagedBytes);
    CDORestService limitedService = new CDORestService(Map.of("test", getRepository()), configuration); //$NON-NLS-1$
    LifecycleUtil.activate(limitedService);
    return limitedService;
  }

  private void assertFailedCommitLeftStateUnchanged(CDOID customerID, CDOBranch branch, String expectedName) throws Exception
  {
    CDOSession verificationSession = openSession();

    try
    {
      CDOBranch verificationBranch = verificationSession.getBranchManager().getBranch(branch.getID());
      CDOTransaction verification = verificationSession.openTransaction(verificationBranch);
      Customer customer = (Customer)CDOUtil.getEObject(verification.getObject(customerID));
      assertEquals(expectedName, customer.getName());
      assertEquals(1, CDOUtil.getCDOObject(customer).cdoRevision().getVersion());
      verification.close();
    }
    finally
    {
      closeSession(verificationSession);
    }
  }

  private static String resolution(CDOID id, String packageURI, String feature, String choice)
  {
    String classifier = "customers".equals(feature) ? "Company" //$NON-NLS-1$ //$NON-NLS-2$
        : "name".equals(feature) || "city".equals(feature) || "street".equals(feature) ? "Address" : "Customer"; //$NON-NLS-1$ //$NON-NLS-2$
    return "{\"object\":\"" + idString(id) + "\",\"scope\":\"feature\",\"feature\":{\"declaredBy\":{\"package\":\"" + packageURI //$NON-NLS-1$ //$NON-NLS-2$
        + "\",\"name\":\"" + classifier + "\"},\"name\":\"" + feature + "\"},\"choice\":\"" + choice + "\"}"; //$NON-NLS-1$ //$NON-NLS-2$
  }

  private static TestResponse invokeBlockingCommit(CDORestService service, InputStream input) throws IOException
  {
    CDORestRequest request = new CDORestRequest("POST", "/api/cdo/v1/repositories/test/commits", null, "application/json", input); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static List<String> readQueryResultIDs(String json) throws IOException
  {
    List<String> ids = new ArrayList<>();

    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      while (parser.nextToken() != null)
      {
        if (parser.currentToken() == JsonToken.FIELD_NAME && "results".equals(parser.currentName())) //$NON-NLS-1$
        {
          parser.nextToken();

          while (parser.nextToken() != JsonToken.END_ARRAY)
          {
            if (parser.currentToken() != JsonToken.START_OBJECT)
            {
              parser.skipChildren();
              continue;
            }

            while (parser.nextToken() != JsonToken.END_OBJECT)
            {
              if (parser.currentToken() == JsonToken.FIELD_NAME && "$ref".equals(parser.currentName())) //$NON-NLS-1$
              {
                parser.nextToken();
                ids.add(parser.getValueAsString());
              }
              else if (parser.currentToken() == JsonToken.FIELD_NAME)
              {
                parser.nextToken();
                parser.skipChildren();
              }
            }
          }

          return ids;
        }
      }
    }

    throw new IOException("Query response omitted results"); //$NON-NLS-1$
  }

  private static List<String> readXRefSourceIDs(String json) throws IOException
  {
    List<String> ids = new ArrayList<>();

    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      while (parser.nextToken() != null)
      {
        if (parser.currentToken() == JsonToken.FIELD_NAME && "results".equals(parser.currentName())) //$NON-NLS-1$
        {
          parser.nextToken();

          while (parser.nextToken() != JsonToken.END_ARRAY)
          {
            if (parser.currentToken() != JsonToken.START_OBJECT)
            {
              parser.skipChildren();
              continue;
            }

            while (parser.nextToken() != JsonToken.END_OBJECT)
            {
              if (parser.currentToken() == JsonToken.FIELD_NAME && "source".equals(parser.currentName())) //$NON-NLS-1$
              {
                parser.nextToken();

                while (parser.nextToken() != JsonToken.END_OBJECT)
                {
                  if (parser.currentToken() == JsonToken.FIELD_NAME && "$ref".equals(parser.currentName())) //$NON-NLS-1$
                  {
                    parser.nextToken();
                    ids.add(parser.getValueAsString());
                  }
                  else if (parser.currentToken() == JsonToken.FIELD_NAME)
                  {
                    parser.nextToken();
                    parser.skipChildren();
                  }
                }
              }
              else if (parser.currentToken() == JsonToken.FIELD_NAME)
              {
                parser.nextToken();
                parser.skipChildren();
              }
            }
          }

          return ids;
        }
      }
    }

    throw new IOException("Query response omitted results"); //$NON-NLS-1$
  }

  private static int countPackages(EPackage ePackage)
  {
    int count = 1;

    for (EPackage subpackage : ePackage.getESubpackages())
    {
      count += countPackages(subpackage);
    }

    return count;
  }

  private static String extractChangeDocument(String comparison) throws IOException
  {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    JsonFactory jsonFactory = new JsonFactory();

    try (JsonParser parser = jsonFactory.createParser(new ByteArrayInputStream(comparison.getBytes(StandardCharsets.UTF_8)));
        JsonGenerator generator = jsonFactory.createGenerator(output))
    {
      while (parser.nextToken() != null)
      {
        if (parser.currentToken() == JsonToken.FIELD_NAME && "changeDocument".equals(parser.currentName())) //$NON-NLS-1$
        {
          parser.nextToken();
          generator.copyCurrentStructure(parser);
          generator.flush();
          return output.toString(StandardCharsets.UTF_8);
        }
      }
    }

    throw new IOException("Comparison result omitted changeDocument"); //$NON-NLS-1$
  }

  private static List<Map<String, Object>> readRevisionEntries(String json) throws IOException
  {
    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      Object value = readJSONValue(parser, parser.nextToken());
      if (!(value instanceof Map<?, ?>) || parser.nextToken() != null)
      {
        throw new IOException("History response was not one JSON object"); //$NON-NLS-1$
      }

      Object revisions = ((Map<?, ?>)value).get("revisions"); //$NON-NLS-1$
      if (!(revisions instanceof List<?>))
      {
        throw new IOException("History response omitted revisions"); //$NON-NLS-1$
      }

      @SuppressWarnings("unchecked")
      List<Map<String, Object>> cast = (List<Map<String, Object>>)revisions;
      return cast;
    }
  }

  private static Object readJSONValue(JsonParser parser, JsonToken token) throws IOException
  {
    if (token == JsonToken.START_OBJECT)
    {
      Map<String, Object> values = new LinkedHashMap<>();
      while (parser.nextToken() != JsonToken.END_OBJECT)
      {
        if (parser.currentToken() != JsonToken.FIELD_NAME)
        {
          throw new IOException("Invalid JSON object"); //$NON-NLS-1$
        }

        String name = parser.currentName();
        if (values.containsKey(name))
        {
          throw new IOException("Duplicate JSON field"); //$NON-NLS-1$
        }

        values.put(name, readJSONValue(parser, parser.nextToken()));
      }

      return values;
    }

    if (token == JsonToken.START_ARRAY)
    {
      List<Object> values = new ArrayList<>();
      while (parser.nextToken() != JsonToken.END_ARRAY)
      {
        values.add(readJSONValue(parser, parser.currentToken()));
      }

      return values;
    }

    if (token == JsonToken.VALUE_STRING)
    {
      return parser.getText();
    }

    if (token == JsonToken.VALUE_NUMBER_INT)
    {
      return parser.getNumberValue();
    }

    if (token == JsonToken.VALUE_NUMBER_FLOAT)
    {
      return Double.valueOf(parser.getDoubleValue());
    }

    if (token == JsonToken.VALUE_TRUE || token == JsonToken.VALUE_FALSE)
    {
      return Boolean.valueOf(parser.getBooleanValue());
    }

    if (token == JsonToken.VALUE_NULL)
    {
      return null;
    }

    throw new IOException("Unsupported JSON token"); //$NON-NLS-1$
  }

  private static Map<String, Object> readJSONDocument(String json) throws IOException
  {
    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      Object value = readJSONValue(parser, parser.nextToken());
      if (!(value instanceof Map<?, ?>) || parser.nextToken() != null)
      {
        throw new IOException("Response was not one JSON object"); //$NON-NLS-1$
      }

      @SuppressWarnings("unchecked")
      Map<String, Object> cast = (Map<String, Object>)value;
      return cast;
    }
  }

  private static String readRevisionBranchPath(Map<String, Object> entry)
  {
    Map<?, ?> identity = (Map<?, ?>)entry.get("identity"); //$NON-NLS-1$
    Map<?, ?> branchPoint = (Map<?, ?>)identity.get("branchPoint"); //$NON-NLS-1$
    Map<?, ?> branch = (Map<?, ?>)branchPoint.get("branch"); //$NON-NLS-1$
    return (String)branch.get("path"); //$NON-NLS-1$
  }

  private static String readSelectedBranchPath(Map<String, Object> entry)
  {
    Map<?, ?> branch = (Map<?, ?>)entry.get("selectedBranch"); //$NON-NLS-1$
    return (String)branch.get("path"); //$NON-NLS-1$
  }

  private static Integer readRevisionVersion(Map<String, Object> entry)
  {
    Map<?, ?> identity = (Map<?, ?>)entry.get("identity"); //$NON-NLS-1$
    return (Integer)identity.get("version"); //$NON-NLS-1$
  }

  private static boolean readBooleanField(String json, String name) throws IOException
  {
    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
    {
      while (parser.nextToken() != null)
      {
        if (parser.currentToken() == JsonToken.FIELD_NAME && name.equals(parser.currentName()))
        {
          parser.nextToken();
          return parser.getValueAsBoolean();
        }
      }
    }

    throw new IOException("Response omitted " + name); //$NON-NLS-1$
  }

  private static long readLongField(String json, String name) throws IOException
  {
    Object value = readJSONDocument(json).get(name);
    if (value instanceof Number)
    {
      return ((Number)value).longValue();
    }

    throw new IOException("Response omitted numeric field " + name); //$NON-NLS-1$
  }

  private static boolean hasExpectedVersion(String changeDocument, CDOID id, String branch, int version)
  {
    String pattern = "\\\"" + Pattern.quote(idString(id)) + "\\\"\\s*:\\s*\\{\\s*\\\"branch\\\"\\s*:\\s*\\\"" //$NON-NLS-1$
        + Pattern.quote(branch) + "\\\"\\s*,\\s*\\\"version\\\"\\s*:\\s*" + version + "(?=\\s*[,}])"; //$NON-NLS-1$
    return Pattern.compile(pattern).matcher(changeDocument).find();
  }

  private static long readPointTimeStamp(String json, String name) throws IOException
  {
    Object value = readJSONDocument(json).get(name);
    if (value instanceof Map<?, ?>)
    {
      Object timestamp = ((Map<?, ?>)value).get("timestamp"); //$NON-NLS-1$
      if (timestamp instanceof Number)
      {
        return ((Number)timestamp).longValue();
      }
    }

    throw new IOException("Response omitted " + name + " timestamp"); //$NON-NLS-1$
  }

  private static long readCommitTimeStamp(String json) throws IOException
  {
    Object commitValue = readJSONDocument(json).get("commit"); //$NON-NLS-1$
    if (commitValue instanceof Map<?, ?>)
    {
      Object branchPointValue = ((Map<?, ?>)commitValue).get("branchPoint"); //$NON-NLS-1$
      if (branchPointValue instanceof Map<?, ?>)
      {
        Object timestamp = ((Map<?, ?>)branchPointValue).get("timestamp"); //$NON-NLS-1$
        if (timestamp instanceof Number)
        {
          return ((Number)timestamp).longValue();
        }
      }
    }

    throw new IOException("Response omitted commit branch-point timestamp"); //$NON-NLS-1$
  }

  private static String readStringField(String json, String name) throws IOException
  {
    Object value = readJSONDocument(json).get(name);
    if (value instanceof String)
    {
      return (String)value;
    }

    throw new IOException("Response omitted " + name); //$NON-NLS-1$
  }

  private static String readLOBID(String json) throws IOException
  {
    Object lobValue = readJSONDocument(json).get("$lob"); //$NON-NLS-1$
    if (lobValue instanceof Map<?, ?>)
    {
      Object id = ((Map<?, ?>)lobValue).get("id"); //$NON-NLS-1$
      if (id instanceof String)
      {
        return (String)id;
      }
    }

    throw new IOException("Response omitted $lob.id"); //$NON-NLS-1$
  }

  private static void assertMergeSource(String json, String branchPath, long timestamp) throws IOException
  {
    Map<String, Object> history = readJSONDocument(json);
    List<?> commits = (List<?>)history.get("commits"); //$NON-NLS-1$
    Map<?, ?> commit = (Map<?, ?>)commits.get(0);
    Map<?, ?> mergeSource = (Map<?, ?>)commit.get("mergeSource"); //$NON-NLS-1$
    Map<?, ?> sourceBranch = (Map<?, ?>)mergeSource.get("branch"); //$NON-NLS-1$
    assertEquals(branchPath, sourceBranch.get("path")); //$NON-NLS-1$
    assertEquals(Long.valueOf(timestamp), Long.valueOf(((Number)mergeSource.get("timestamp")).longValue())); //$NON-NLS-1$
  }

  private static void assertMergeApplied(String json) throws IOException
  {
    Map<String, Object> result = readJSONDocument(json);
    assertEquals("applied", result.get("status")); //$NON-NLS-1$
    Map<?, ?> commit = (Map<?, ?>)result.get("commit"); //$NON-NLS-1$
    assertTrue(commit.get("branchPoint") instanceof Map<?, ?>); //$NON-NLS-1$
    assertTrue(commit.get("idMappings") instanceof Map<?, ?>); //$NON-NLS-1$
    assertTrue(commit.get("revisions") instanceof List<?>); //$NON-NLS-1$
  }

  private static void assertComparisonSide(Map<String, Object> comparison, String sideName, String objectID, String branchPath, int version)
  {
    Map<?, ?> side = (Map<?, ?>)comparison.get(sideName);
    Map<?, ?> identity = (Map<?, ?>)side.get("identity"); //$NON-NLS-1$
    assertEquals(objectID, identity.get("objectId")); //$NON-NLS-1$
    assertEquals(Integer.valueOf(version), identity.get("version")); //$NON-NLS-1$
    Map<?, ?> branchPoint = (Map<?, ?>)identity.get("branchPoint"); //$NON-NLS-1$
    assertTrue(branchPoint.get("timestamp") instanceof Number); //$NON-NLS-1$
    Map<?, ?> actualBranch = (Map<?, ?>)branchPoint.get("branch"); //$NON-NLS-1$
    assertEquals(branchPath, actualBranch.get("path")); //$NON-NLS-1$
    Map<?, ?> selectedBranch = (Map<?, ?>)side.get("selectedBranch"); //$NON-NLS-1$
    assertEquals(branchPath, selectedBranch.get("path")); //$NON-NLS-1$
  }

  private static List<String> readStringArrayField(String json, String name) throws IOException
  {
    Object value = readJSONDocument(json).get(name);
    if (value instanceof List<?>)
    {
      List<String> values = new ArrayList<>();
      for (Object element : (List<?>)value)
      {
        if (!(element instanceof String))
        {
          throw new IOException("Response field " + name + " contains a non-string value"); //$NON-NLS-1$
        }

        values.add((String)element);
      }

      return values;
    }

    throw new IOException("Response omitted " + name); //$NON-NLS-1$
  }

  private static List<String> readOperationNames(String changeDocument) throws IOException
  {
    List<String> operations = new ArrayList<>();

    try (JsonParser parser = new JsonFactory().createParser(new ByteArrayInputStream(changeDocument.getBytes(StandardCharsets.UTF_8))))
    {
      while (parser.nextToken() != null)
      {
        if (parser.currentToken() == JsonToken.FIELD_NAME && "operations".equals(parser.currentName())) //$NON-NLS-1$
        {
          parser.nextToken();

          while (parser.nextToken() == JsonToken.START_OBJECT)
          {
            while (parser.nextToken() != JsonToken.END_OBJECT)
            {
              if (parser.currentToken() == JsonToken.FIELD_NAME && "op".equals(parser.currentName())) //$NON-NLS-1$
              {
                parser.nextToken();
                operations.add(parser.getValueAsString());
              }
              else if (parser.currentToken() == JsonToken.FIELD_NAME)
              {
                parser.nextToken();
                parser.skipChildren();
              }
            }
          }

          return operations;
        }
      }
    }

    throw new IOException("Change document omitted operations"); //$NON-NLS-1$
  }

  private static List<Long> getCommitTimestamps(String response) throws IOException
  {
    ArrayList<Long> timestamps = new ArrayList<>();
    Object value = readJSONDocument(response).get("commits"); //$NON-NLS-1$
    if (!(value instanceof List<?>))
    {
      throw new IOException("Commit history omitted commits"); //$NON-NLS-1$
    }

    for (Object commitValue : (List<?>)value)
    {
      if (!(commitValue instanceof Map<?, ?>))
      {
        throw new IOException("Commit history contains an invalid entry"); //$NON-NLS-1$
      }

      Object branchPointValue = ((Map<?, ?>)commitValue).get("branchPoint"); //$NON-NLS-1$
      if (!(branchPointValue instanceof Map<?, ?>))
      {
        throw new IOException("Commit history entry omitted branchPoint"); //$NON-NLS-1$
      }

      Object timestamp = ((Map<?, ?>)branchPointValue).get("timestamp"); //$NON-NLS-1$
      if (!(timestamp instanceof Number))
      {
        throw new IOException("Commit history branchPoint omitted timestamp"); //$NON-NLS-1$
      }

      timestamps.add(Long.valueOf(((Number)timestamp).longValue()));
    }

    return timestamps;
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

  private static String encodeResourceQueryPath(String path)
  {
    String[] segments = path.split("/", -1); //$NON-NLS-1$
    StringBuilder encoded = new StringBuilder();
    for (int i = 0; i < segments.length; i++)
    {
      if (i > 0)
      {
        encoded.append('/');
      }

      encoded.append(URLEncoder.encode(segments[i], StandardCharsets.UTF_8).replace("+", "%20")); //$NON-NLS-1$ //$NON-NLS-2$
    }

    return encoded.toString();
  }

  private static String encode(String value)
  {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); //$NON-NLS-1$ //$NON-NLS-2$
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

  private static TestResponse invokeBytes(CDORestService service, String method, String path, byte[] body, String contentType) throws IOException
  {
    CDORestRequest request = new CDORestRequest(method, path, null, contentType, new ByteArrayInputStream(body));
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

  private static TestResponse invokeMergeWithCoordinates(CDORestService service, String action, String path, String query, String body, String contentType)
      throws IOException
  {
    if (!("apply".equals(action) || "resolve".equals(action)) || !path.endsWith("/merges/" + action)) //$NON-NLS-1$ //$NON-NLS-2$
    {
      throw new IllegalArgumentException("Merge-coordinate helpers require an explicit resolve or apply route."); //$NON-NLS-1$
    }

    Map<String, String> parameters = new HashMap<>();
    if (query != null && !query.isEmpty())
    {
      for (String parameter : query.split("&")) //$NON-NLS-1$
      {
        int separator = parameter.indexOf('=');
        if (separator > 0)
        {
          parameters.put(URLDecoder.decode(parameter.substring(0, separator), StandardCharsets.UTF_8),
              URLDecoder.decode(parameter.substring(separator + 1), StandardCharsets.UTF_8));
        }
      }
    }

    StringBuilder requestBody = new StringBuilder("{"); //$NON-NLS-1$
    appendMergeCoordinate(requestBody, "source", parameters, "source"); //$NON-NLS-1$
    requestBody.append(',');
    appendMergeCoordinate(requestBody, "target", parameters, "target"); //$NON-NLS-1$
    String baseMode = parameters.get("baseMode"); //$NON-NLS-1$
    if (baseMode != null)
    {
      requestBody.append(",\"baseMode\":").append(jsonString(baseMode)); //$NON-NLS-1$
    }

    appendOptionalMergeCoordinate(requestBody, "base", parameters, "base"); //$NON-NLS-1$
    appendOptionalMergeCoordinate(requestBody, "targetBase", parameters, "targetBase"); //$NON-NLS-1$
    appendOptionalMergeCoordinate(requestBody, "sourceBase", parameters, "sourceBase"); //$NON-NLS-1$
    String resolutionBody = body == null ? "\"resolutions\":[]" : body.substring(body.indexOf("\"resolutions\""), body.lastIndexOf('}')); //$NON-NLS-1$
    requestBody.append(',').append(resolutionBody).append('}');
    byte[] bytes = requestBody.toString().getBytes(StandardCharsets.UTF_8);
    CDORestRequest request = new CDORestRequest("POST", path, null, "application/json", new ByteArrayInputStream(bytes)); //$NON-NLS-1$ //$NON-NLS-2$
    TestResponse response = new TestResponse();
    service.service(request, response);
    return response;
  }

  private static void appendOptionalMergeCoordinate(StringBuilder json, String name, Map<String, String> parameters, String prefix)
  {
    if (parameters.containsKey(prefix + "BranchId") || parameters.containsKey(prefix + "BranchPath") || parameters.containsKey(prefix + "Branch")) //$NON-NLS-1$ //$NON-NLS-2$
    {
      json.append(',');
      appendMergeCoordinate(json, name, parameters, prefix);
    }
  }

  private static void appendMergeCoordinate(StringBuilder json, String name, Map<String, String> parameters, String prefix)
  {
    String id = parameters.get(prefix + "BranchId"); //$NON-NLS-1$
    String branchPath = parameters.get(prefix + "BranchPath"); //$NON-NLS-1$
    if (branchPath == null)
    {
      branchPath = parameters.get(prefix + "Branch"); //$NON-NLS-1$
    }

    json.append(jsonString(name)).append(":{\"branch\":{"); //$NON-NLS-1$
    if (id != null)
    {
      json.append("\"id\":").append(id); //$NON-NLS-1$
    }
    else
    {
      json.append("\"path\":").append(jsonString(branchPath)); //$NON-NLS-1$
    }

    String timestamp = parameters.get(prefix + "Timestamp"); //$NON-NLS-1$
    json.append("},\"timestamp\":").append(timestamp == null ? "0" : timestamp).append('}'); //$NON-NLS-1$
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

    private byte[] bytes()
    {
      return output.toByteArray();
    }
  }

  /**
   * Pauses the first body read until the test has allowed the LOB stage to expire.
   *
   * @author Eike Stepper
   */
  private static final class BlockingInputStream extends InputStream
  {
    private final byte[] bytes;

    private final CountDownLatch bothReading;

    private final CountDownLatch release;

    private boolean blocked;

    private int position;

    BlockingInputStream(byte[] bytes, CountDownLatch bothReading, CountDownLatch release)
    {
      this.bytes = bytes;
      this.bothReading = bothReading;
      this.release = release;
    }

    @Override
    public int read() throws IOException
    {
      awaitRelease();
      return position == bytes.length ? -1 : bytes[position++] & 0xFF;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException
    {
      awaitRelease();
      if (position == bytes.length)
      {
        return -1;
      }

      int count = Math.min(length, bytes.length - position);
      System.arraycopy(bytes, position, target, offset, count);
      position += count;
      return count;
    }

    private void awaitRelease() throws IOException
    {
      if (!blocked)
      {
        blocked = true;
        bothReading.countDown();
        try
        {
          if (!release.await(10, TimeUnit.SECONDS))
          {
            throw new IOException("The concurrent LOB test was not released"); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          throw new IOException("The concurrent LOB test was interrupted", ex); //$NON-NLS-1$
        }
      }
    }
  }
}
