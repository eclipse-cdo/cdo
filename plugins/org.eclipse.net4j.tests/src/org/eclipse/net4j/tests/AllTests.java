/*
 * Copyright (c) 2006-2012, 2015, 2018, 2020-2022, 2024-2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.net4j.tests;

import org.eclipse.net4j.tests.bugzilla.Bugzilla_241463_Test;
import org.eclipse.net4j.tests.bugzilla.Bugzilla_259086_Test;
import org.eclipse.net4j.tests.bugzilla.Bugzilla_262875_Test;
import org.eclipse.net4j.tests.config.Net4jTestSuite;
import org.eclipse.net4j.tests.config.TestConfig.JVM;
import org.eclipse.net4j.tests.config.TestConfig.SSL;
import org.eclipse.net4j.tests.config.TestConfig.TCP;
import org.eclipse.net4j.tests.config.TestConfig.WS;
import org.eclipse.net4j.tests.config.TestConfig.WSS;
import org.eclipse.net4j.util.tests.ExecutorWorkSerializerTest;
import org.eclipse.net4j.util.tests.ExpectedIOTest;
import org.eclipse.net4j.util.tests.ExtendedIOTest;
import org.eclipse.net4j.util.tests.LifecycleTest;
import org.eclipse.net4j.util.tests.MultiMapTest;
import org.eclipse.net4j.util.tests.OMPlatformBootstrapTest;
import org.eclipse.net4j.util.tests.OMPlatformPropertyTest;
import org.eclipse.net4j.util.tests.RWOLockManagerTest;
import org.eclipse.net4j.util.tests.ReflectUtilTest;
import org.eclipse.net4j.util.tests.RollingLogTest;
import org.eclipse.net4j.util.tests.RoundRobinBlockingQueueTest;
import org.eclipse.net4j.util.tests.ScopedRegistryTest;
import org.eclipse.net4j.util.tests.SecurityTest;
import org.eclipse.net4j.util.tests.SortedFileMapTest;
import org.eclipse.net4j.util.tests.StringCompressorTest;
import org.eclipse.net4j.util.tests.SynchronizingCorrelatorTest;
import org.eclipse.net4j.util.tests.UUIDGeneratorTest;

import junit.framework.Test;
import junit.framework.TestSuite;

/**
 * @author Eike Stepper
 */
public class AllTests
{
  public static Test suite()
  {
    @SuppressWarnings("unchecked")
    TestSuite suite = new Net4jTestSuite(AllTests.class.getName(), JVM.class, TCP.class, SSL.class, WS.class, WSS.class);
    populateSuite(suite);
    return suite;
  }

  static void populateSuite(TestSuite suite)
  {
    // Normal tests
    suite.addTestSuite(UUIDGeneratorTest.class);
    suite.addTestSuite(LifecycleTest.class);
    suite.addTestSuite(OMPlatformBootstrapTest.class);
    suite.addTestSuite(OMPlatformPropertyTest.class);
    suite.addTestSuite(MultiMapTest.class);
    suite.addTestSuite(SortedFileMapTest.class);
    suite.addTestSuite(ScopedRegistryTest.class);
    suite.addTestSuite(SynchronizingCorrelatorTest.class);
    suite.addTestSuite(BufferPoolTest.class);
    suite.addTestSuite(BufferFramingTest.class);
    suite.addTestSuite(SchedulingConnectorTest.class);
    suite.addTestSuite(TCPConnectorConcurrencyTest.class);
    suite.addTestSuite(ControlChannelTest.class);
    suite.addTestSuite(MessageConnectorTest.class);
    suite.addTestSuite(WSFrameworkTest.class);
    suite.addTestSuite(JettyServerAdapterTest.class);
    suite.addTestSuite(WSConfigLifecycleTest.class);
    suite.addTestSuite(WSSSSLContextIsolationTest.class);
    suite.addTestSuite(JDKMessageConnectionTest.class);
    suite.addTestSuite(JDKProviderConfigurationTest.class);
    suite.addTestSuite(BufferStreamTest.class);
    suite.addTestSuite(ExtendedIOTest.class);
    suite.addTestSuite(StringCompressorTest.class);
    suite.addTestSuite(SecurityTest.class);
    suite.addTestSuite(ExecutorWorkSerializerTest.class);
    suite.addTestSuite(RoundRobinBlockingQueueTest.class);
    suite.addTestSuite(RWOLockManagerTest.class);
    suite.addTestSuite(ExpectedIOTest.class);
    suite.addTestSuite(RollingLogTest.class);
    suite.addTestSuite(ReflectUtilTest.class);
    suite.addTestSuite(Bugzilla_262875_Test.class);

    // Config tests
    suite.addTestSuite(NegotiationTest.class);
    suite.addTestSuite(SSLNegotiationTest.class);
    suite.addTestSuite(SSLTransportRegressionTest.class);
    suite.addTestSuite(AcceptorTest.class);
    suite.addTestSuite(ChannelTest.class);
    suite.addTestSuite(TransportTest.class);
    suite.addTestSuite(SignalTest.class);
    suite.addTestSuite(SignalMonitorTest.class);
    suite.addTestSuite(IdleTimeoutTest.class);
    suite.addTestSuite(ExceptionTest.class);
    suite.addTestSuite(Bugzilla_241463_Test.class);
    suite.addTestSuite(Bugzilla_259086_Test.class);
  }
}
