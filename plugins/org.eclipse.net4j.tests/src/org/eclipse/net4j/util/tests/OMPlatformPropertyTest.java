/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.net4j.util.tests;

import org.eclipse.net4j.util.om.OMPlatform;
import org.eclipse.net4j.util.om.log.OMLogFilter;
import org.eclipse.net4j.util.om.log.OMLogHandler;
import org.eclipse.net4j.util.om.log.OMLogger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tests typed property parsing and diagnostics.
 *
 * @author Eike Stepper
 */
public class OMPlatformPropertyTest extends AbstractOMTest
{
  private static final String KEY = "net4j.tests.issue247"; //$NON-NLS-1$

  public void testParsingFallbacksAndWarnings()
  {
    String old = System.getProperty(KEY);
    int[] warnings = { 0 };

    OMLogHandler handler = (logger, level, message, throwable) -> {
      assertEquals(OMLogger.Level.WARN, level);
      assertEquals("org.eclipse.net4j.util", logger.getBundle().getBundleID()); //$NON-NLS-1$
      if (message.contains(KEY))
      {
        assertFalse(message.contains("private-value")); //$NON-NLS-1$
        warnings[0]++;
      }
    };

    OMPlatform.INSTANCE.addLogHandler(handler);

    try
    {
      assertEquals("fallback", OMPlatform.INSTANCE.getProperty(null, "fallback")); //$NON-NLS-1$
      System.setProperty(KEY, ""); //$NON-NLS-1$
      assertEquals("", OMPlatform.INSTANCE.getProperty(KEY)); //$NON-NLS-1$
      assertEquals(17, OMPlatform.INSTANCE.getProperty(KEY, 17));
      System.setProperty(KEY, " 1"); //$NON-NLS-1$
      assertEquals(17, OMPlatform.INSTANCE.getProperty(KEY, 17));
      System.setProperty(KEY, "2147483648"); //$NON-NLS-1$
      assertEquals(17, OMPlatform.INSTANCE.getProperty(KEY, 17));
      System.setProperty(KEY, "private-value"); //$NON-NLS-1$
      assertTrue(OMPlatform.INSTANCE.isProperty(KEY, true));
      assertEquals(4, warnings[0]);
      assertEquals(Integer.MAX_VALUE, setAndGet("2147483647")); //$NON-NLS-1$
      assertEquals(Integer.MIN_VALUE, setAndGet("-2147483648")); //$NON-NLS-1$
      System.setProperty(KEY, "-2147483649"); //$NON-NLS-1$
      assertEquals(19, OMPlatform.INSTANCE.getProperty(KEY, 19));
      assertEquals(Long.MAX_VALUE, setAndGetLong("9223372036854775807")); //$NON-NLS-1$
      assertEquals(Long.MIN_VALUE, setAndGetLong("-9223372036854775808")); //$NON-NLS-1$
      System.setProperty(KEY, "9223372036854775808"); //$NON-NLS-1$
      assertEquals(29L, OMPlatform.INSTANCE.getProperty(KEY, 29L));
      System.setProperty(KEY, "12x"); //$NON-NLS-1$
      assertEquals(31L, OMPlatform.INSTANCE.getProperty(KEY, 31L));
      System.setProperty(KEY, "-9223372036854775809"); //$NON-NLS-1$
      assertEquals(23L, OMPlatform.INSTANCE.getProperty(KEY, 23L));
      System.setProperty(KEY, "second"); //$NON-NLS-1$
      assertEquals(TestValue.SECOND, OMPlatform.INSTANCE.getProperty(KEY, TestValue.FIRST));
      System.setProperty(KEY, " SECOND "); //$NON-NLS-1$
      assertEquals(TestValue.FIRST, OMPlatform.INSTANCE.getProperty(KEY, TestValue.FIRST));
      System.setProperty(KEY, "unknown"); //$NON-NLS-1$
      assertEquals(TestValue.FIRST, OMPlatform.INSTANCE.getProperty(KEY, TestValue.FIRST));
      assertEquals(null, OMPlatform.INSTANCE.getProperty(KEY, TestValue.class));
      assertEquals(11, warnings[0]);
      System.clearProperty(KEY);
      assertEquals(0, OMPlatform.INSTANCE.getProperty(KEY, 0));
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY));
      assertEquals(11, warnings[0]);
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testRepeatedWarningsAndFilterSuppression()
  {
    String old = System.getProperty(KEY);
    int[] warnings = { 0 };
    OMLogHandler handler = (logger, level, message, throwable) -> warnings[0]++;
    OMPlatform.INSTANCE.addLogHandler(handler);

    try
    {
      System.setProperty(KEY, "bad"); //$NON-NLS-1$
      OMPlatform.INSTANCE.getProperty(KEY, 1);
      OMPlatform.INSTANCE.getProperty(KEY, 1);
      assertEquals(2, warnings[0]);
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testLogFilterCanSuppressWarning()
  {
    int[] warnings = { 0 };
    OMLogHandler handler = (logger, level, message, throwable) -> warnings[0]++;
    OMLogFilter filter = (logger, level, message, throwable) -> level == OMLogger.Level.WARN && message.contains(KEY);
    OMPlatform.INSTANCE.addLogFilter(filter);
    OMPlatform.INSTANCE.addLogHandler(handler);
    String old = System.getProperty(KEY);

    try
    {
      System.setProperty(KEY, "filtered"); //$NON-NLS-1$
      assertEquals(9, OMPlatform.INSTANCE.getProperty(KEY, 9));
      assertEquals(0, warnings[0]);
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(handler);
      OMPlatform.INSTANCE.removeLogFilter(filter);
      restore(KEY, old);
    }
  }

  public void testHandlerFailureDoesNotChangeFallback()
  {
    String old = System.getProperty(KEY);
    PrintStream oldErr = System.err;
    ByteArrayOutputStream output = new ByteArrayOutputStream();

    OMLogHandler handler = (logger, level, message, throwable) -> {
      throw new RuntimeException("test handler failure"); //$NON-NLS-1$
    };

    OMPlatform.INSTANCE.addLogHandler(handler);
    System.setErr(new PrintStream(output));

    try
    {
      System.setProperty(KEY, "broken"); //$NON-NLS-1$
      assertEquals(11, OMPlatform.INSTANCE.getProperty(KEY, 11));
      assertFalse(output.toString().contains(KEY));
    }
    finally
    {
      System.setErr(oldErr);
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testValidValuesAndMissingPropertiesHaveNoDiagnostics()
  {
    String old = System.getProperty(KEY);
    int[] warnings = { 0 };

    OMLogHandler handler = (logger, level, message, throwable) -> {
      if (message.contains(KEY))
      {
        warnings[0]++;
      }
    };

    OMPlatform.INSTANCE.addLogHandler(handler);

    try
    {
      System.setProperty(KEY, "TrUe"); //$NON-NLS-1$
      assertTrue(OMPlatform.INSTANCE.isProperty(KEY, false));
      System.setProperty(KEY, "FaLsE"); //$NON-NLS-1$
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY, true));
      System.setProperty(KEY, "+7"); //$NON-NLS-1$
      assertEquals(7, OMPlatform.INSTANCE.getProperty(KEY, 0));
      System.setProperty(KEY, "+9223372036854775807"); //$NON-NLS-1$
      assertEquals(Long.MAX_VALUE, OMPlatform.INSTANCE.getProperty(KEY, 0L));
      System.clearProperty(KEY);
      assertEquals("fallback", OMPlatform.INSTANCE.getProperty(KEY, "fallback")); //$NON-NLS-1$
      assertEquals("fallback", OMPlatform.INSTANCE.getProperty(null, "fallback")); //$NON-NLS-1$
      assertEquals(null, OMPlatform.INSTANCE.getProperty(null, (String)null));
      assertEquals(7, OMPlatform.INSTANCE.getProperty(KEY, 7));
      assertEquals(9L, OMPlatform.INSTANCE.getProperty(KEY, 9L));
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY));
      assertEquals(TestValue.FIRST, OMPlatform.INSTANCE.getProperty(KEY, TestValue.FIRST));
      assertEquals(null, OMPlatform.INSTANCE.getProperty(KEY, TestValue.class));
      assertEquals(0, warnings[0]);
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testMalformedBooleanDefaultsAndEnumArguments()
  {
    String old = System.getProperty(KEY);
    int[] warnings = { 0 };

    OMLogHandler handler = (logger, level, message, throwable) -> {
      if (message.contains(KEY))
      {
        warnings[0]++;
      }
    };

    OMPlatform.INSTANCE.addLogHandler(handler);

    try
    {
      System.setProperty(KEY, ""); //$NON-NLS-1$
      assertTrue(OMPlatform.INSTANCE.isProperty(KEY, true));
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY, false));
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY));
      System.setProperty(KEY, " false "); //$NON-NLS-1$
      assertTrue(OMPlatform.INSTANCE.isProperty(KEY, true));
      assertFalse(OMPlatform.INSTANCE.isProperty(KEY, false));
      assertEquals(5, warnings[0]);
      System.clearProperty(KEY);

      try
      {
        OMPlatform.INSTANCE.getProperty(KEY, (TestValue)null);
        fail("A null enum default must retain the existing exception behavior"); //$NON-NLS-1$
      }
      catch (NullPointerException expected)
      {
      }

      assertEquals(null, OMPlatform.INSTANCE.getProperty(KEY, (Class<TestValue>)null));
      System.setProperty(KEY, "FIRST"); //$NON-NLS-1$

      try
      {
        OMPlatform.INSTANCE.getProperty(KEY, (Class<TestValue>)null);
        fail("A null enum type must retain the existing exception behavior"); //$NON-NLS-1$
      }
      catch (NullPointerException expected)
      {
      }

      try
      {
        OMPlatform.INSTANCE.getProperty(KEY, (TestValue)null);
        fail("A null enum default must retain the existing exception behavior"); //$NON-NLS-1$
      }
      catch (NullPointerException expected)
      {
      }

      assertEquals(5, warnings[0]);
    }
    finally
    {
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testRecursiveWarningUsesErrAndRecovers()
  {
    String old = System.getProperty(KEY);
    PrintStream oldErr = System.err;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    int[] warnings = { 0 };

    OMLogHandler handler = (logger, level, message, throwable) -> {
      warnings[0]++;
      if (warnings[0] == 1)
      {
        System.setProperty(KEY, "nested"); //$NON-NLS-1$
        OMPlatform.INSTANCE.getProperty(KEY, 1);
      }
    };

    OMPlatform.INSTANCE.addLogHandler(handler);
    System.setErr(new PrintStream(output));

    try
    {
      System.setProperty(KEY, "outer"); //$NON-NLS-1$
      OMPlatform.INSTANCE.getProperty(KEY, 1);
      assertEquals(1, warnings[0]);
      assertTrue(output.toString().contains(KEY));
      System.setProperty(KEY, "again"); //$NON-NLS-1$
      OMPlatform.INSTANCE.getProperty(KEY, 1);
      assertEquals(2, warnings[0]);
    }
    finally
    {
      System.setErr(oldErr);
      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testConcurrentWarningsAreIndependent()
  {
    String old = System.getProperty(KEY);
    AtomicInteger calls = new AtomicInteger();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    CountDownLatch firstEntered = new CountDownLatch(1);
    CountDownLatch secondEntered = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);

    OMLogHandler handler = (logger, level, message, throwable) -> {
      int call = calls.incrementAndGet();
      if (call == 1)
      {
        firstEntered.countDown();
        try
        {
          if (!releaseFirst.await(5, TimeUnit.SECONDS))
          {
            failure.compareAndSet(null, new AssertionError("First warning handler timed out")); //$NON-NLS-1$
          }
        }
        catch (InterruptedException ex)
        {
          Thread.currentThread().interrupt();
          failure.compareAndSet(null, ex);
        }
      }
      else if (call == 2)
      {
        secondEntered.countDown();
      }
    };

    OMPlatform.INSTANCE.addLogHandler(handler);
    Thread first = new Thread(() -> evaluateMalformed(failure), "issue247-first"); //$NON-NLS-1$
    Thread second = new Thread(() -> evaluateMalformed(failure), "issue247-second"); //$NON-NLS-1$

    try
    {
      first.start();
      assertTrue(firstEntered.await(5, TimeUnit.SECONDS));
      second.start();
      assertTrue(secondEntered.await(5, TimeUnit.SECONDS));
      releaseFirst.countDown();
      first.join(5000);
      second.join(5000);
      assertFalse(first.isAlive());
      assertFalse(second.isAlive());
      assertNull(failure.get());
      assertEquals(2, calls.get());
    }
    catch (InterruptedException ex)
    {
      Thread.currentThread().interrupt();
      fail(ex.getMessage());
    }
    finally
    {
      releaseFirst.countDown();
      first.interrupt();
      second.interrupt();

      try
      {
        first.join(5000);
        second.join(5000);
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
      }

      OMPlatform.INSTANCE.removeLogHandler(handler);
      restore(KEY, old);
    }
  }

  public void testBootstrapInIsolatedJvm() throws Exception
  {
    String java = System.getProperty("java.home") + "/bin/java"; //$NON-NLS-1$
    Process process = new ProcessBuilder(java, "-Ddebug=malformed", "-cp", System.getProperty("java.class.path"), //$NON-NLS-1$ //$NON-NLS-2$
        getClass().getName(), "bootstrap").redirectErrorStream(true).start(); //$NON-NLS-1$
    AtomicReference<String> output = new AtomicReference<>();

    Thread reader = new Thread(() -> readProcessOutput(process.getInputStream(), output), "issue247-bootstrap-reader"); //$NON-NLS-1$
    reader.start();

    boolean finished = false;

    try
    {
      finished = process.waitFor(30, TimeUnit.SECONDS);
    }
    finally
    {
      if (!finished)
      {
        process.destroyForcibly();
        process.waitFor(5, TimeUnit.SECONDS);
      }

      reader.join(5000);
    }

    assertTrue(finished);
    assertEquals(0, process.exitValue());
    assertTrue(output.get().contains("BOOTSTRAP_OK false")); //$NON-NLS-1$
    assertTrue(output.get().contains("WARNING: Net4j property 'debug'")); //$NON-NLS-1$
  }

  public static void main(String[] args) throws Exception
  {
    if (args.length == 1 && "bootstrap".equals(args[0])) //$NON-NLS-1$
    {
      OMPlatform platform = OMPlatform.INSTANCE;
      System.out.println("BOOTSTRAP_OK " + platform.isDebugging()); //$NON-NLS-1$
    }
  }

  private static void evaluateMalformed(AtomicReference<Throwable> failure)
  {
    try
    {
      System.setProperty(KEY, "concurrent"); //$NON-NLS-1$
      OMPlatform.INSTANCE.getProperty(KEY, 1);
    }
    catch (Throwable ex)
    {
      failure.compareAndSet(null, ex);
    }
  }

  private static void readProcessOutput(InputStream input, AtomicReference<String> output)
  {
    try
    {
      output.set(new String(input.readAllBytes()));
    }
    catch (IOException ex)
    {
      output.set(ex.toString());
    }
  }

  private static int setAndGet(String value)
  {
    System.setProperty(KEY, value);
    return OMPlatform.INSTANCE.getProperty(KEY, 0);
  }

  private static long setAndGetLong(String value)
  {
    System.setProperty(KEY, value);
    return OMPlatform.INSTANCE.getProperty(KEY, 0L);
  }

  private static void restore(String key, String value)
  {
    if (value == null)
    {
      System.clearProperty(key);
    }
    else
    {
      System.setProperty(key, value);
    }
  }

  /**
   * Test enum values.
   *
   * @author Eike Stepper
   */
  private enum TestValue
  {
    FIRST, SECOND
  }
}
