/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Martin Fluegge - initial API and implementation
 */
package org.eclipse.emf.cdo.tests.general;

import org.eclipse.emf.cdo.common.CDOCommonSession.Options.PassiveUpdateMode;
import org.eclipse.emf.cdo.eresource.CDOResource;
import org.eclipse.emf.cdo.session.CDOSession;
import org.eclipse.emf.cdo.tests.AbstractCDOTest;
import org.eclipse.emf.cdo.transaction.CDOTransaction;
import org.eclipse.emf.cdo.util.CDOUtil;
import org.eclipse.emf.cdo.view.CDOAdapterPolicy;

import org.eclipse.emf.internal.cdo.object.DynamicCDOObjectImpl;

import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.impl.AdapterImpl;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EFactory;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.impl.DynamicEObjectImpl;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * @author Martin Fluegge
 */
public class DynamicPackageTest extends AbstractCDOTest
{
  public void testDynamicReferenceSetAndReplace() throws Exception
  {
    EPackage ePackage = createReferencePackage();
    EClass holderClass = (EClass)ePackage.getEClassifier("Holder");
    EClass targetClass = (EClass)ePackage.getEClassifier("Target");
    EReference reference = (EReference)holderClass.getEStructuralFeature("reference");
    EObject firstTarget = ePackage.getEFactoryInstance().create(targetClass);
    EObject secondTarget = ePackage.getEFactoryInstance().create(targetClass);
    EObject holder = ePackage.getEFactoryInstance().create(holderClass);

    CDOSession writerSession = openSession();
    CDOTransaction writer = writerSession.openTransaction();
    CDOResource resource = writer.createResource(getResourcePath("/dynamicReferences"));
    resource.getContents().add(firstTarget);
    resource.getContents().add(secondTarget);
    resource.getContents().add(holder);
    writer.commit();

    CDOSession observerSession = openSession();
    observerSession.options().setPassiveUpdateEnabled(true);
    observerSession.options().setPassiveUpdateMode(PassiveUpdateMode.CHANGES);
    CDOTransaction observer = observerSession.openTransaction();
    observer.options().addChangeSubscriptionPolicy(CDOAdapterPolicy.ALL);
    EObject observedHolder = observer.getResource(getResourcePath("/dynamicReferences")).getContents().get(2);
    EReference observedReference = (EReference)observedHolder.eClass().getEStructuralFeature("reference");
    EObject observedFirstTarget = observer.getResource(getResourcePath("/dynamicReferences")).getContents().get(0);
    EObject observedSecondTarget = observer.getResource(getResourcePath("/dynamicReferences")).getContents().get(1);
    NotificationAdapter adapter = new NotificationAdapter();
    observedHolder.eAdapters().add(adapter);

    holder.eSet(reference, firstTarget);
    writer.commit();
    Notification notification = adapter.awaitNotification();
    assertNotification(notification, observedHolder, observedReference, Notification.SET, null, observedFirstTarget, Notification.NO_INDEX);

    adapter.reset();
    holder.eSet(reference, secondTarget);
    writer.commit();
    notification = adapter.awaitNotification();
    assertNotification(notification, observedHolder, observedReference, Notification.SET, observedFirstTarget, observedSecondTarget, Notification.NO_INDEX);
  }

  public void testDynamicMaps() throws Exception
  {
    EPackage dynamicMapEPackge = createPackage();
    EFactory dynamicMapEFactoryInstance = dynamicMapEPackge.getEFactoryInstance();
    EObject mapContainer = dynamicMapEFactoryInstance.create((EClass)dynamicMapEPackge.getEClassifier("MapContainer"));

    CDOSession session = openSession();
    CDOTransaction transaction = session.openTransaction();
    CDOResource resource = transaction.createResource(getResourcePath("/test1"));
    resource.getContents().add(mapContainer);
    transaction.commit();

    if (!isConfig(LEGACY))
    {
      assertEquals(true, mapContainer instanceof DynamicCDOObjectImpl);
    }
    else
    {
      assertEquals(true, mapContainer instanceof DynamicEObjectImpl);
    }
  }

  private void assertNotification(Notification notification, EObject notifier, EReference feature, int eventType, Object oldValue, Object newValue,
      int position)
  {
    assertEquals(eventType, notification.getEventType());
    assertSame(notifier, notification.getNotifier());

    EStructuralFeature actualFeature = (EStructuralFeature)notification.getFeature();
    assertSame(notifier.eClass(), actualFeature.getEContainingClass());
    assertSame(feature, notification.getFeature());
    assertSame(oldValue, notification.getOldValue());
    assertSame(newValue, notification.getNewValue());
    assertEquals(position, notification.getPosition());
  }

  private EPackage createReferencePackage()
  {
    EClass targetClass = EcoreFactory.eINSTANCE.createEClass();
    targetClass.setName("Target");

    EClass holderClass = EcoreFactory.eINSTANCE.createEClass();
    holderClass.setName("Holder");

    EReference reference = EcoreFactory.eINSTANCE.createEReference();
    reference.setName("reference");
    reference.setEType(targetClass);
    holderClass.getEStructuralFeatures().add(reference);

    EPackage ePackage = createUniquePackage();
    ePackage.getEClassifiers().add(targetClass);
    ePackage.getEClassifiers().add(holderClass);

    if (!isConfig(LEGACY))
    {
      CDOUtil.prepareDynamicEPackage(ePackage);
    }

    return ePackage;
  }

  private EPackage createPackage()
  {
    EStructuralFeature name = EcoreFactory.eINSTANCE.createEAttribute();
    name.setName("name");
    name.setEType(EcorePackage.eINSTANCE.getEString());

    EClass mapContainerEClass = EcoreFactory.eINSTANCE.createEClass();
    mapContainerEClass.setName("MapContainer");
    mapContainerEClass.getEStructuralFeatures().add(name);

    EPackage dynamicMapEPackage = createUniquePackage();
    dynamicMapEPackage.getEClassifiers().add(mapContainerEClass);

    if (!isConfig(LEGACY))
    {
      CDOUtil.prepareDynamicEPackage(dynamicMapEPackage);
    }

    return dynamicMapEPackage;
  }

  /**
   * @author Eike Stepper
   */
  private final class NotificationAdapter extends AdapterImpl
  {
    private CountDownLatch latch = new CountDownLatch(1);

    private Notification notification;

    public NotificationAdapter()
    {
    }

    @Override
    public void notifyChanged(Notification notification)
    {
      this.notification = notification;
      latch.countDown();
    }

    public Notification awaitNotification() throws InterruptedException
    {
      assertTrue("Timed out waiting for a dynamic-reference notification", latch.await(DEFAULT_TIMEOUT, TimeUnit.MILLISECONDS));
      return notification;
    }

    public void reset()
    {
      notification = null;
      latch = new CountDownLatch(1);
    }
  }
}
