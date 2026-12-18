/*
 * Copyright (c) 2016, 2017, 2019, 2022, 2025, 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.tests.bugzilla;

import org.eclipse.emf.cdo.CDOObject;
import org.eclipse.emf.cdo.CDOState;
import org.eclipse.emf.cdo.common.branch.CDOBranch;
import org.eclipse.emf.cdo.common.branch.CDOBranchVersion;
import org.eclipse.emf.cdo.common.commit.CDOChangeSetData;
import org.eclipse.emf.cdo.common.commit.CDOCommitInfo;
import org.eclipse.emf.cdo.common.id.CDOID;
import org.eclipse.emf.cdo.common.id.CDOIDUtil;
import org.eclipse.emf.cdo.common.revision.CDOIDAndVersion;
import org.eclipse.emf.cdo.common.revision.CDORevisionProvider;
import org.eclipse.emf.cdo.common.revision.CDORevisionUtil;
import org.eclipse.emf.cdo.common.revision.delta.CDORevisionDelta;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.spi.common.revision.InternalCDORevision;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.tests.config.IRepositoryConfig;
import org.eclipse.emf.cdo.tests.config.IRepositoryConfig.CountedTime;
import org.eclipse.emf.cdo.tests.config.impl.ConfigTest.Requires;
import org.eclipse.emf.cdo.tests.model1.Company;
import org.eclipse.emf.cdo.tests.model1.Customer;
import org.eclipse.emf.cdo.tests.model1.Supplier;
import org.eclipse.emf.cdo.transaction.CDODefaultTransactionHandler1;
import org.eclipse.emf.cdo.transaction.CDOMerger;
import org.eclipse.emf.cdo.transaction.CDOSavepoint;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.util.CommitException;

import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.spi.cdo.DefaultCDOMerger;
import org.eclipse.emf.spi.cdo.InternalCDOObject;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction;
import org.eclipse.emf.spi.cdo.InternalCDOTransaction.ApplyChangeSetResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Bug 505654 - Support automatic re-merging / multiple merges from the same branch
 *
 * @author Eike Stepper
 */
@Requires(IRepositoryConfig.CAPABILITY_BRANCHING)
@CountedTime
public class Bugzilla_505654_Test extends AbstractCDOTest
{
  private CDOTransaction lastCommit;

  private CDOTransaction leftTransaction;

  private CDOTransaction rightTransaction;

  private Company leftCompany;

  private Company rightCompany;

  private void assertIDs(List<CDOID> actual, CDOID... expected)
  {
    assertEquals(Arrays.asList(expected), actual);
  }

  private List<CDOID> ids(Iterable<? extends EObject> objects)
  {
    List<CDOID> result = new ArrayList<>();

    for (EObject object : objects)
    {
      result.add(CDOUtil.getCDOObject(object).cdoID());
    }

    return result;
  }

  private static void dump(String indent, EObject object, List<CDOID> ids)
  {
    for (EObject child : object.eContents())
    {
      System.out.println(indent + child);
      ids.add(CDOUtil.getCDOObject(child).cdoID());
      dump(indent + " ", child);
    }
  }

  private static List<CDOID> dump(String indent, EObject object)
  {
    List<CDOID> ids = new ArrayList<>();
    dump(indent, object, ids);
    return ids;
  }

  private List<CDOID> leftCommit() throws CommitException
  {
    if (lastCommit == leftTransaction)
    {
      System.out.println();
    }
    else
    {
      lastCommit = leftTransaction;
    }

    CDOCommitInfo commit = commitAndSync(leftTransaction, rightTransaction);
    System.out.println("COMMIT " + commit.getTimeStamp());
    return dump("", leftCompany);
  }

  private List<CDOID> rightCommit() throws CommitException
  {
    if (lastCommit == rightTransaction)
    {
      System.out.println();
    }
    else
    {
      lastCommit = rightTransaction;
    }

    CDOCommitInfo commit = commitAndSync(rightTransaction, leftTransaction);
    System.out.println("                              COMMIT " + commit.getTimeStamp());
    return dump("                              ", rightCompany);
  }

  private CDOMerger createMerger()
  {
    return new DefaultCDOMerger.PerFeature.ManyValued();
  }

  private List<CDOID> leftMerge() throws CommitException
  {
    System.out.println("             <----------------");
    CDOMerger merger = createMerger();
    leftTransaction.merge(rightTransaction.getBranch(), merger);
    lastCommit = null;
    return leftCommit();
  }

  private List<CDOID> rightMerge() throws CommitException
  {
    System.out.println("             ---------------->");
    CDOMerger merger = createMerger();
    rightTransaction.merge(leftTransaction.getBranch(), merger);
    lastCommit = null;
    return rightCommit();
  }

  private CDOID leftAdd(EClass eClass) throws CommitException
  {
    return add(eClass, true);
  }

  private CDOID rightAdd(EClass eClass) throws CommitException
  {
    return add(eClass, false);
  }

  private CDOID add(EClass eClass, boolean left) throws CommitException
  {
    EObject object = EcoreUtil.create(eClass);
    for (EReference containment : getModel1Package().getCompany().getEAllContainments())
    {
      if (containment.getEReferenceType() == eClass)
      {
        Company company = left ? leftCompany : rightCompany;

        @SuppressWarnings("unchecked")
        EList<EObject> list = (EList<EObject>)company.eGet(containment);
        list.add(object);
        break;
      }
    }

    if (left)
    {
      leftCommit();
    }
    else
    {
      rightCommit();
    }

    return CDOUtil.getCDOObject(object).cdoID();
  }

  @Override
  protected void doSetUp() throws Exception
  {
    super.doSetUp();
    CDOSession session = openSession();

    leftTransaction = session.openTransaction();
    CDOResource leftResource = leftTransaction.createResource(getResourcePath("/model1"));
    leftCompany = getModel1Factory().createCompany();
    leftResource.getContents().add(leftCompany);
    CDOCommitInfo commit = leftTransaction.commit();

    System.out.println("COMMIT " + commit.getTimeStamp());
    System.out.println(leftCompany);

    CDOBranch rightBranch = CDOUtil.createBranch(commit, getBranchName("branch1"));
    rightTransaction = session.openTransaction(rightBranch);
    CDOResource rightResource = rightTransaction.getResource(getResourcePath("/model1"));
    rightCompany = (Company)rightResource.getContents().get(0);
  }

  public void testMultipleRemerges() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, customer1);

    CDOID customer2 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier2 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, customer1, customer2);

    CDOID customer3 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier3 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, supplier3, customer1, customer2, customer3);
  }

  public void testMultipleRemerges_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);

    CDOID customer2 = leftAdd(getModel1Package().getCustomer());
    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    // Stable ordering retains the established first merge before the two genuinely concurrent fresh additions.
    assertIDs(leftMerge(), customer1b, customer1, customer2b, customer2);

    CDOID customer3 = leftAdd(getModel1Package().getCustomer());
    CDOID customer3b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b, customer2, customer3b, customer3);
  }

  public void testCrossMerge() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, customer1);
    assertIDs(rightMerge(), supplier1, customer1);
  }

  public void testCrossMerge_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);
    assertIDs(rightMerge(), customer1b, customer1);
  }

  public void testCrossMergeAndRemerge() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(rightMerge(), supplier1, customer1);

    CDOID supplier2 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, customer1);
  }

  public void testCrossMergeAndRemerge_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customer1, customer1b);

    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1, customer1b, customer2b);
  }

  public void testMergeAndCrossMergeAndRemerge() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, customer1);
    assertIDs(rightMerge(), supplier1, customer1);

    CDOID supplier2 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, customer1);
  }

  public void testMergeAndCrossMergeAndRemerge_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);
    assertIDs(rightMerge(), customer1b, customer1);

    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b);
  }

  public void testCrossMergeAndMultipleRemerges() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, customer1);
    assertIDs(rightMerge(), supplier1, customer1);

    CDOID supplier2 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, customer1);

    CDOID supplier3 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, supplier3, customer1);
  }

  public void testCrossMergeAndMultipleRemerges_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);
    assertIDs(rightMerge(), customer1b, customer1);

    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b);

    CDOID customer3b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b, customer3b);
  }

  public void testCrossMergeAndAdditionsAndRemerges() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier1 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, customer1);
    assertIDs(rightMerge(), supplier1, customer1);

    CDOID customer2 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier2 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, customer1, customer2);

    CDOID customer3 = leftAdd(getModel1Package().getCustomer());
    CDOID supplier3 = rightAdd(getModel1Package().getSupplier());
    assertIDs(leftMerge(), supplier1, supplier2, supplier3, customer1, customer2, customer3);
  }

  public void testCrossMergeAndAdditionsAndRemerges_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);
    assertIDs(rightMerge(), customer1b, customer1);

    CDOID customer2 = leftAdd(getModel1Package().getCustomer());
    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b, customer2);

    CDOID customer3 = leftAdd(getModel1Package().getCustomer());
    CDOID customer3b = rightAdd(getModel1Package().getCustomer());
    // customer2 is already established in the result base. The other side cannot order its fresh customer3b
    // relative to that unobserved landmark, so STABLE preserves customer2 before the new concurrent additions.
    assertIDs(leftMerge(), customer1b, customer1, customer2b, customer2, customer3b, customer3);
  }

  /**
   * Verifies that a source-only list history is decoded against its own older base instead of being applied numerically
   * to the newer result base.
   */
  public void testOneSidedRemerge_SameList() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1);

    CDOID customer2b = rightAdd(getModel1Package().getCustomer());
    assertIDs(leftMerge(), customer1b, customer1, customer2b);
  }

  /**
   * Mirrors {@link #testOneSidedRemerge_SameList()} with the other branch as merge target.
   */
  public void testOneSidedRemerge_SameList_Reverse() throws Exception
  {
    CDOID customer1 = leftAdd(getModel1Package().getCustomer());
    CDOID customer1b = rightAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customer1, customer1b);

    CDOID customer2 = leftAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customer1, customer1b, customer2);
  }

  /**
   * A present goal relative to the result base can target an object that is currently absent because the target side
   * detached it. Preferring the source change must resurrect the goal under its original persistent CDOID.
   */
  public void testChangedGoalRecreatesDetachedTarget() throws Exception
  {
    CDOID customerID = leftAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customerID);

    Customer leftCustomer = (Customer)CDOUtil.getEObject(leftTransaction.getObject(customerID));
    Customer rightCustomer = (Customer)CDOUtil.getEObject(rightTransaction.getObject(customerID));

    leftCompany.getCustomers().remove(leftCustomer);
    assertIDs(leftCommit());

    rightCustomer.setName("source-name");
    rightCommit();

    CDOMerger merger = new DefaultCDOMerger.PerFeature.ManyValued(DefaultCDOMerger.ResolutionPreference.SOURCE_OVER_TARGET);
    leftTransaction.merge(rightTransaction.getBranch(), merger);
    lastCommit = null;

    // CDO's established resurrection lifecycle deliberately registers a NEW revision under the old persistent ID;
    // its detached synthetic version tells the store that this is a resurrection rather than a new object identity.
    assertTrue("A restored persistent goal must use CDO's NEW-revision resurrection lifecycle", leftTransaction.getNewObjects().containsKey(customerID));
    assertIDs(leftCommit(), customerID);
    Customer mergedCustomer = (Customer)CDOUtil.getEObject(leftTransaction.getObject(customerID));
    assertEquals("source-name", mergedCustomer.getName());
  }

  /**
   * Native merge must preserve independent parent attributes and all affected containment features when several
   * descendants are moved to the same parent.
   */
  public void testNativeMergePreservesParentChangesWhenReattachingSeveralChildren() throws Exception
  {
    CDOResource resource = leftTransaction.getResource(getResourcePath("/model1"));
    Company destination = getModel1Factory().createCompany();
    Customer firstCustomer = getModel1Factory().createCustomer();
    Customer secondCustomer = getModel1Factory().createCustomer();
    Supplier supplier = getModel1Factory().createSupplier();
    leftCompany.getCustomers().add(firstCustomer);
    leftCompany.getCustomers().add(secondCustomer);
    leftCompany.getSuppliers().add(supplier);
    resource.getContents().add(destination);
    CDOCommitInfo baseCommit = leftTransaction.commit();

    rightTransaction.close();
    CDOBranch sourceBranch = CDOUtil.createBranch(baseCommit, getBranchName("native-remerge-parent"));
    rightTransaction = leftTransaction.getSession().openTransaction(sourceBranch);
    CDOResource rightResource = rightTransaction.getResource(getResourcePath("/model1"));
    rightCompany = (Company)rightResource.getContents().get(0);

    CDOID destinationID = CDOUtil.getCDOObject(destination).cdoID();
    CDOID firstCustomerID = CDOUtil.getCDOObject(firstCustomer).cdoID();
    CDOID secondCustomerID = CDOUtil.getCDOObject(secondCustomer).cdoID();
    CDOID supplierID = CDOUtil.getCDOObject(supplier).cdoID();

    Company sourceDestination = (Company)CDOUtil.getEObject(rightTransaction.getObject(destinationID));
    Customer sourceFirstCustomer = (Customer)CDOUtil.getEObject(rightTransaction.getObject(firstCustomerID));
    Customer sourceSecondCustomer = (Customer)CDOUtil.getEObject(rightTransaction.getObject(secondCustomerID));
    Supplier sourceSupplier = (Supplier)CDOUtil.getEObject(rightTransaction.getObject(supplierID));
    sourceDestination.setCity("source-city");
    sourceDestination.getCustomers().add(sourceSecondCustomer);
    sourceDestination.getCustomers().add(sourceFirstCustomer);
    sourceDestination.getSuppliers().add(sourceSupplier);
    rightTransaction.commit();

    Company targetDestination = (Company)CDOUtil.getEObject(leftTransaction.getObject(destinationID));
    targetDestination.setStreet("target-street");
    leftTransaction.commit();

    leftTransaction.merge(sourceBranch, createMerger());
    assertEquals("source-city", targetDestination.getCity());
    assertEquals("target-street", targetDestination.getStreet());
    assertEquals(Arrays.asList(secondCustomerID, firstCustomerID), ids(targetDestination.getCustomers()));
    assertEquals(Collections.singletonList(supplierID), ids(targetDestination.getSuppliers()));

    CDORevisionDelta destinationDelta = leftTransaction.getRevisionDeltas().get(destinationID);
    assertNotNull(destinationDelta);
    assertNotNull(destinationDelta.getFeatureDelta(getModel1Package().getAddress_City()));
    assertNotNull(destinationDelta.getFeatureDelta(getModel1Package().getCompany_Customers()));
    assertNotNull(destinationDelta.getFeatureDelta(getModel1Package().getCompany_Suppliers()));

    leftCommit();
    CDOTransaction verification = leftTransaction.getSession().openTransaction(leftTransaction.getBranch());

    try
    {
      CDOResource persistedResource = verification.getResource(getResourcePath("/model1"));
      Company persistedDestination = (Company)CDOUtil.getEObject(verification.getObject(destinationID));
      assertEquals("source-city", persistedDestination.getCity());
      assertEquals("target-street", persistedDestination.getStreet());
      assertEquals(Arrays.asList(secondCustomerID, firstCustomerID), ids(persistedDestination.getCustomers()));
      assertEquals(Collections.singletonList(supplierID), ids(persistedDestination.getSuppliers()));
      assertNotNull(persistedResource);
    }
    finally
    {
      verification.close();
    }
  }

  /**
   * NEW is a goal classification relative to the supplied result base, not necessarily relative to the current target.
   * If the target already contains the CDOID, applyChangeSet() must reconcile the complete goal as CHANGED.
   */
  public void testApplyNewGoalToExistingTarget() throws Exception
  {
    CDOID customerID = leftAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customerID);

    Customer leftCustomer = (Customer)CDOUtil.getEObject(leftTransaction.getObject(customerID));
    Customer rightCustomer = (Customer)CDOUtil.getEObject(rightTransaction.getObject(customerID));

    leftCustomer.setName("target-name");
    leftCommit();

    rightCustomer.setName("goal-name");
    rightCommit();

    InternalCDOObject leftInternal = (InternalCDOObject)CDOUtil.getCDOObject(leftCustomer);
    InternalCDOObject rightInternal = (InternalCDOObject)CDOUtil.getCDOObject(rightCustomer);

    InternalCDORevision targetRevision = leftInternal.cdoRevision();
    InternalCDORevision goalRevision = rightInternal.cdoRevision().copy();

    CDOChangeSetData goal = CDORevisionUtil.createChangeSetData( //
        Collections.<CDOIDAndVersion> singletonList(goalRevision), //
        Collections.emptyList(), //
        Collections.emptyList());

    CDORevisionProvider resultBaseProvider = id -> null;
    CDORevisionProvider targetProvider = id -> customerID.equals(id) ? targetRevision : null;

    ApplyChangeSetResult applyResult = ((InternalCDOTransaction)leftTransaction).applyChangeSet(goal, resultBaseProvider, targetProvider, null, false);

    assertEquals("goal-name", leftCustomer.getName());
    assertEquals(0, applyResult.getChangeSetData().getNewObjects().size());
    assertEquals(1, applyResult.getChangeSetData().getChangedObjects().size());
  }

  /**
   * A lifecycle callback failure during materialization restores the transaction and preserves its savepoint chain.
   */
  public void testFailedChangeSetApplicationRestoresTransactionState() throws Exception
  {
    CDOID customerID = leftAdd(getModel1Package().getCustomer());
    assertIDs(rightMerge(), customerID);
    Customer customer = (Customer)CDOUtil.getEObject(leftTransaction.getObject(customerID));
    InternalCDOObject internalCustomer = (InternalCDOObject)CDOUtil.getCDOObject(customer);
    InternalCDORevision targetRevision = internalCustomer.cdoRevision();
    CDOSavepoint savepoint = leftTransaction.getLastSavepoint();
    CDOChangeSetData detach = CDORevisionUtil.createChangeSetData(Collections.emptyList(), Collections.emptyList(),
        Collections.singletonList(CDOIDUtil.createIDAndVersion(customerID, CDOBranchVersion.UNSPECIFIED_VERSION)));

    leftTransaction.addTransactionHandler(new CDODefaultTransactionHandler1()
    {
      @Override
      public void detachingObject(CDOTransaction transaction, CDOObject object)
      {
        throw new IllegalStateException("expected detach failure"); //$NON-NLS-1$
      }
    });

    try
    {
      ((InternalCDOTransaction)leftTransaction).applyChangeSet(detach, id -> null, id -> customerID.equals(id) ? targetRevision : null, null, false);
      fail("The lifecycle callback failure must escape change-set application."); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("expected detach failure", ex.getMessage()); //$NON-NLS-1$
    }

    assertFalse(leftTransaction.isDirty());
    assertSame(savepoint, leftTransaction.getLastSavepoint());
    assertTrue(leftCompany.getCustomers().contains(customer));
    assertEquals(CDOState.CLEAN, internalCustomer.cdoState());
  }
}
