/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.cdo.tests.plain;

import org.eclipse.emf.cdo.common.util.CDOException;
import org.eclipse.emf.cdo.tests.config.impl.PlainTest;

import org.eclipse.emf.internal.cdo.session.LockChangeSequencer;
import org.eclipse.emf.internal.cdo.session.LockChangeSequencer.BaselineActionResult;
import org.eclipse.emf.internal.cdo.session.LockChangeSequencer.Completion;
import org.eclipse.emf.internal.cdo.util.CDOExceptionUtil;

import org.eclipse.emf.spi.cdo.CDOSessionProtocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Tests ordered application of server-authoritative lock changes on a session.
 *
 * @author Eike Stepper
 */
public class LockChangeSequencerTest extends PlainTest
{
  public void testRealZeroAndUnspecifiedQueryBaselinesAreDistinct()
  {
    assertEquals(-1L, CDOSessionProtocol.UNSPECIFIED_LOCK_MOD_COUNT);
    assertEquals(0L, new CDOSessionProtocol.LockStateQueryResult(0L, Collections.emptyList()).getLockModCount());
    assertEquals(-1L, new CDOSessionProtocol.LockStateQueryResult(CDOSessionProtocol.UNSPECIFIED_LOCK_MOD_COUNT, Collections.emptyList()).getLockModCount());
  }

  public void testBaselineZeroActionRunsBeforeMutationOne() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    assertTrue(registerBaselineAction(sequencer, 0L, () -> applied.add("query-0"))); //$NON-NLS-1$
    enqueue(sequencer, 1L, () -> applied.add("mutation-1")); //$NON-NLS-1$

    assertEquals(List.of("query-0", "mutation-1"), applied); //$NON-NLS-1$
  }

  public void testImmediatelyAdmissibleBaselineActionRunsBeforeReturn() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    Runnable action = () -> applied.add("query-0"); //$NON-NLS-1$

    assertEquals(BaselineActionResult.APPLIED, sequencer.registerBaselineActionAndRunIfImmediatelyAdmissible(0L, action));
    assertEquals(List.of("query-0"), applied); //$NON-NLS-1$
    assertEquals(0L, currentCount(sequencer));
  }

  public void testImmediateBaselineExecutionStartsAFreshGapInterval() throws Exception
  {
    AtomicLong now = new AtomicLong();
    AtomicLong timeoutReads = new AtomicLong();
    CountDownLatch firstGapEstablished = new CountDownLatch(1);
    CountDownLatch secondGapEstablished = new CountDownLatch(1);
    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      if (timeoutReads.incrementAndGet() == 1L)
      {
        firstGapEstablished.countDown();
      }
      else
      {
        secondGapEstablished.countDown();
      }

      return 1L;
    });

    sequencer.setNanoTimeSupplier(now::get);
    Throwable[] failure = { null };
    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
    }, "immediate-baseline-gap-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(firstGapEstablished.await(5, TimeUnit.SECONDS));
    assertEquals(BaselineActionResult.APPLIED, registerBaselineActionAndRunImmediately(sequencer, 0L, () -> {
    }));

    now.set(TimeUnit.MILLISECONDS.toNanos(1L));
    sequencer.enqueue(3L, () -> {
    });

    assertTrue(secondGapEstablished.await(5, TimeUnit.SECONDS));
    now.set(TimeUnit.MILLISECONDS.toNanos(2L));
    sequencer.enqueue(4L, () -> {
    });

    waiter.join(5000L);
    assertFalse(waiter.isAlive());
    assertTrue(failure[0] instanceof CDOException);
    assertEquals(2L, timeoutReads.get());
  }

  public void testImmediateBaselineDoesNotBypassAnActiveDrainer() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch actionStarted = new CountDownLatch(1);
    CountDownLatch releaseAction = new CountDownLatch(1);

    Runnable activeAction = () -> {
      actionStarted.countDown();
      try
      {
        if (!releaseAction.await(10, TimeUnit.SECONDS))
        {
          throw new IllegalStateException("The test did not release the active baseline action"); //$NON-NLS-1$
        }
        applied.add("active"); //$NON-NLS-1$
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    };

    Runnable queuedAction = () -> applied.add("queued"); //$NON-NLS-1$
    assertTrue(registerBaselineAction(sequencer, 0L, activeAction));

    Thread drainer = new Thread(() -> {
      try
      {
        drain(sequencer);
      }
      catch (Exception ex)
      {
        throw new RuntimeException(ex);
      }
    }, "lock-change-baseline-drainer"); //$NON-NLS-1$

    drainer.start();

    try
    {
      assertTrue("The baseline action did not start", actionStarted.await(10, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertEquals("QUEUED", registerBaselineActionAndRunImmediately(sequencer, 0L, queuedAction).toString()); //$NON-NLS-1$
    }
    finally
    {
      releaseAction.countDown();
      drainer.join(10000);
    }

    assertFalse("The baseline drainer did not finish", drainer.isAlive()); //$NON-NLS-1$
    assertEquals(List.of("active", "queued"), applied); //$NON-NLS-1$
  }

  public void testFutureBaselineActionRunsBetweenItsMutationAndTheNext() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    Runnable action = () -> applied.add("query-2"); //$NON-NLS-1$

    assertEquals("QUEUED", registerBaselineActionAndRunImmediately(sequencer, 2L, action).toString()); //$NON-NLS-1$
    enqueue(sequencer, 1L, () -> applied.add("mutation-1")); //$NON-NLS-1$
    assertEquals(List.of("mutation-1"), applied); //$NON-NLS-1$
    enqueue(sequencer, 2L, () -> applied.add("mutation-2")); //$NON-NLS-1$

    assertEquals(List.of("mutation-1", "mutation-2", "query-2"), applied); //$NON-NLS-1$
  }

  public void testSameBaselineActionsAreFifoBeforeNextMutation() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    registerBaselineAction(sequencer, 0L, () -> applied.add("first")); //$NON-NLS-1$
    Runnable secondAction = () -> applied.add("second"); //$NON-NLS-1$
    assertEquals("QUEUED", registerBaselineActionAndRunImmediately(sequencer, 0L, secondAction).toString()); //$NON-NLS-1$
    enqueue(sequencer, 1L, () -> applied.add("mutation")); //$NON-NLS-1$

    assertEquals(List.of("first", "second", "mutation"), applied); //$NON-NLS-1$
  }

  public void testSnapshotSupersedesCoveredBaselineActionsAndRetainsLaterOnes() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    registerBaselineAction(sequencer, 5L, () -> applied.add("covered-query")); //$NON-NLS-1$
    registerBaselineAction(sequencer, 8L, () -> applied.add("later-query")); //$NON-NLS-1$

    installSnapshot(sequencer, 7L, () -> applied.add("snapshot")); //$NON-NLS-1$
    resume(sequencer);
    drain(sequencer);

    assertEquals(List.of("snapshot"), applied); //$NON-NLS-1$
    enqueue(sequencer, 8L, () -> applied.add("mutation-8")); //$NON-NLS-1$
    assertEquals(List.of("snapshot", "mutation-8", "later-query"), applied); //$NON-NLS-1$
  }

  public void testBaselineCompletionReportsSuccessfulExecution() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    List<String> applied = new ArrayList<>();

    assertTrue(registerBaselineAction(sequencer, 0L, () -> applied.add("query"), completion)); //$NON-NLS-1$
    drain(sequencer);

    assertEquals(Boolean.TRUE, completion.get(5, TimeUnit.SECONDS));
    assertEquals(List.of("query"), applied); //$NON-NLS-1$
  }

  public void testSnapshotCompletesSupersededBaselineWithoutRunningIt() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    List<String> applied = new ArrayList<>();

    assertTrue(registerBaselineAction(sequencer, 5L, () -> applied.add("stale-query"), completion)); //$NON-NLS-1$
    installSnapshot(sequencer, 5L, () -> applied.add("snapshot")); //$NON-NLS-1$

    assertEquals(Boolean.FALSE, completion.get(5, TimeUnit.SECONDS));
    assertEquals(List.of("snapshot"), applied); //$NON-NLS-1$
  }

  public void testSnapshotSupersededProducerCompletesWithoutHistoricalReplay() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);

    Completion completion = sequencer.enqueue(1L, () -> applied.add("historical-lock-event"), () -> {
      // The producer deliberately supplies no historical application notification after snapshot coverage.
    });

    List<Runnable> coveredActions = sequencer.installSnapshotAndCollect(1L, () -> applied.add("snapshot"));

    for (Runnable action : coveredActions)
    {
      action.run();
    }

    completion.awaitUninterruptibly();
    assertEquals(List.of("snapshot"), applied); //$NON-NLS-1$
  }

  public void testSessionClosureCompletesPendingBaselineExceptionally() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);

    assertTrue(registerBaselineAction(sequencer, 0L, () -> applied.add("must-not-run"), completion)); //$NON-NLS-1$
    sequencer.close(null);

    try
    {
      completion.get(5, TimeUnit.SECONDS);
      fail("Session closure must release the query waiter with failure"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertTrue(ex.getCause() instanceof IllegalStateException);
    }

    assertTrue(applied.isEmpty());
  }

  public void testCleanupSuppressionAvoidsSelfDuplicatesAndCycles()
  {
    Throwable primary = new IllegalStateException("primary"); //$NON-NLS-1$
    Throwable cleanup = new IllegalStateException("cleanup"); //$NON-NLS-1$

    CDOExceptionUtil.addSuppressedIfDistinct(primary, cleanup);
    CDOExceptionUtil.addSuppressedIfDistinct(primary, cleanup);
    CDOExceptionUtil.addSuppressedIfDistinct(primary, primary);

    assertEquals(1, primary.getSuppressed().length);
    assertSame(cleanup, primary.getSuppressed()[0]);

    Throwable cyclic = new IllegalStateException("cyclic"); //$NON-NLS-1$
    cyclic.addSuppressed(primary);
    CDOExceptionUtil.addSuppressedIfDistinct(primary, cyclic);

    assertEquals(1, primary.getSuppressed().length);
  }

  public void testSessionClosureWaitsForSelectedBaselineActionToFinish() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    CountDownLatch actionStarted = new CountDownLatch(1);
    CountDownLatch releaseAction = new CountDownLatch(1);
    CountDownLatch actionFinished = new CountDownLatch(1);
    CountDownLatch closeStarted = new CountDownLatch(1);
    CountDownLatch closeReturned = new CountDownLatch(1);
    List<String> applied = Collections.synchronizedList(new ArrayList<>());

    assertTrue(registerBaselineAction(sequencer, 0L, () -> {
      actionStarted.countDown();
      try
      {
        if (!releaseAction.await(10, TimeUnit.SECONDS))
        {
          throw new IllegalStateException("The test did not release the executing baseline action"); //$NON-NLS-1$
        }
        applied.add("query"); //$NON-NLS-1$
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
      finally
      {
        actionFinished.countDown();
      }
    }, completion));

    Thread drainer = new Thread(() -> {
      try
      {
        drain(sequencer);
      }
      catch (Exception ex)
      {
        throw new RuntimeException(ex);
      }
    }, "lock-change-drainer"); //$NON-NLS-1$

    Thread closer = new Thread(() -> {
      closeStarted.countDown();

      try
      {
        sequencer.close(null);
      }
      catch (Exception ex)
      {
        throw new RuntimeException(ex);
      }
      finally
      {
        closeReturned.countDown();
      }
    }, "lock-change-closer"); //$NON-NLS-1$

    drainer.setDaemon(true);
    closer.setDaemon(true);

    drainer.start();
    try
    {
      assertTrue("Baseline action did not start", actionStarted.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      closer.start();
      assertTrue("Session closure did not start", closeStarted.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      completion.get(5, TimeUnit.SECONDS);
      fail("Session closure must release the query waiter with failure"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertTrue(ex.getCause() instanceof IllegalStateException);
      assertEquals("Closure must wait for an action already executing", 1L, closeReturned.getCount()); //$NON-NLS-1$
    }
    finally
    {
      releaseAction.countDown();
      assertTrue("The selected action did not finish", actionFinished.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      drainer.join(TimeUnit.SECONDS.toMillis(5));
      if (closer.isAlive())
      {
        assertTrue("Session closure did not return after the action finished", closeReturned.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
        closer.join(TimeUnit.SECONDS.toMillis(5));
      }

      assertFalse("The lock-change drainer did not stop", drainer.isAlive()); //$NON-NLS-1$
      assertFalse("The lock-change closer did not stop", closer.isAlive()); //$NON-NLS-1$
    }

    assertEquals(Collections.singletonList("query"), applied); //$NON-NLS-1$
  }

  public void testRecoveryFailureCompletesPendingBaselineExceptionally() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    assertTrue(registerBaselineAction(sequencer, 2L, () -> fail("A discarded baseline must not run"), completion)); //$NON-NLS-1$

    try
    {
      enqueue(sequencer, 1L, () -> {
        throw new IllegalStateException("injected failure"); //$NON-NLS-1$
      });

      fail("The failed carrier must propagate"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected failure", ex.getMessage()); //$NON-NLS-1$
    }

    try
    {
      completion.get(5, TimeUnit.SECONDS);
      fail("Recovery failure must release the baseline waiter"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertEquals("injected failure", ex.getCause().getMessage()); //$NON-NLS-1$
    }
  }

  public void testSuspensionPreventsBaselineActionsFromDraining() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);
    assertTrue(registerBaselineAction(sequencer, 0L, () -> applied.add("query"))); //$NON-NLS-1$
    drain(sequencer);
    assertTrue(applied.isEmpty());

    resume(sequencer);
    drain(sequencer);
    assertEquals(List.of("query"), applied); //$NON-NLS-1$
  }

  public void testBaselineActionFailureRequestsRecovery() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    boolean[] recoveryRequested = { false };
    sequencer.setFailureHandler(cause -> recoveryRequested[0] = true);

    registerBaselineAction(sequencer, 0L, () -> {
      throw new IllegalStateException("query cache failed"); //$NON-NLS-1$
    });

    try
    {
      drain(sequencer);
      fail("An escaping baseline action failure must propagate"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("query cache failed", ex.getMessage()); //$NON-NLS-1$
    }

    assertTrue(recoveryRequested[0]);
    assertTrue(isSuspended(sequencer));
  }

  public void testBaselineBelowCurrentCountIsStale() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    enqueue(sequencer, 1L, () -> {
    });
    assertFalse(registerBaselineAction(sequencer, 0L, () -> fail("A past boundary is stale"))); //$NON-NLS-1$
  }

  public void testCloseDiscardsPendingBaselineActions() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    registerBaselineAction(sequencer, 0L, () -> applied.add("must-not-run")); //$NON-NLS-1$

    sequencer.close(null);
    drain(sequencer);

    assertTrue(applied.isEmpty());
  }

  public void testBoundaryAlreadyCrossedByExecutingMutationIsStale() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    Thread mutation = new Thread(() -> {
      try
      {
        enqueue(sequencer, 1L, () -> {
          started.countDown();
          try
          {
            if (!release.await(10, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("The test did not release the executing mutation"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
          }
        });
      }
      catch (Exception ex)
      {
        throw new RuntimeException(ex);
      }
    });

    mutation.setDaemon(true);
    mutation.start();
    try
    {
      assertTrue("The mutation did not start", started.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertFalse(registerBaselineAction(sequencer, 0L, () -> fail("A crossed boundary must not accept an action"))); //$NON-NLS-1$
    }
    finally
    {
      release.countDown();
      mutation.join(TimeUnit.SECONDS.toMillis(5));
    }

    assertFalse("The mutation worker did not stop", mutation.isAlive()); //$NON-NLS-1$
  }

  public void testFutureCountIsBufferedUntilItsPredecessorArrives() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<Integer> applied = new ArrayList<>();

    enqueue(sequencer, 2L, () -> applied.add(2));
    assertTrue(applied.isEmpty());

    enqueue(sequencer, 1L, () -> applied.add(1));

    assertEquals(List.of(1, 2), applied);
    assertEquals(2L, currentCount(sequencer));
  }

  public void testStaleCountIsDiscarded() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<Integer> applied = new ArrayList<>();

    enqueue(sequencer, 1L, () -> applied.add(1));
    enqueue(sequencer, 1L, () -> applied.add(10));

    assertEquals(List.of(1), applied);
    assertEquals(1L, currentCount(sequencer));
  }

  public void testConflictingPendingCountIsRejected() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    enqueue(sequencer, 2L, () -> {
    });

    try
    {
      enqueue(sequencer, 2L, () -> {
      });
      fail("A second action must not replace the pending action for count 2");
    }
    catch (IllegalStateException expected)
    {
      // Expected.
    }
  }

  public void testOwnerRemapAndUnlockAreAppliedInCountOrder() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    String[] owner = { "OLD_DURABLE" };

    enqueue(sequencer, 2L, () -> owner[0] = null);
    enqueue(sequencer, 1L, () -> owner[0] = "NEW_NORMAL");

    assertNull(owner[0]);
    assertEquals(2L, currentCount(sequencer));
  }

  public void testFailedActionFailsItsCompletionAndClosesTheSequencer() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    IllegalStateException failure = new IllegalStateException("expected failure"); //$NON-NLS-1$

    try
    {
      enqueue(sequencer, 1L, () -> {
        throw failure;
      });

      fail("The failing action must be reported to its caller");
    }
    catch (IllegalStateException ex)
    {
      assertEquals("expected failure", ex.getMessage()); //$NON-NLS-1$
    }

    try
    {
      sequencer.await(1L);
      fail("A failed sequence position must not report successful completion");
    }
    catch (RuntimeException ex)
    {
      assertSame(failure, ex);
    }
  }

  public void testFailureHandlerExceptionDoesNotReplaceActionFailure()
  {
    LockChangeSequencer sequencer = newSequencer();
    IllegalStateException actionFailure = new IllegalStateException("action failure"); //$NON-NLS-1$
    IllegalArgumentException handlerFailure = new IllegalArgumentException("handler failure"); //$NON-NLS-1$
    sequencer.setFailureHandler(cause -> {
      throw handlerFailure;
    });

    try
    {
      enqueue(sequencer, 1L, () -> {
        throw actionFailure;
      });
      fail("The original action failure must propagate"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertSame(actionFailure, ex);
      assertEquals(1, ex.getSuppressed().length);
      assertSame(handlerFailure, ex.getSuppressed()[0]);
    }
  }

  public void testFailedActionDoesNotRunLaterCountsAndFailsTheirWaiters() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<Integer> applied = new ArrayList<>();
    Completion completion = enqueueCompletion(sequencer, 2L, () -> applied.add(2));

    try
    {
      enqueue(sequencer, 1L, () -> {
        applied.add(1);
        throw new IllegalStateException("expected failure"); //$NON-NLS-1$
      });
      fail("The failing sequence action must be reported"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("expected failure", ex.getMessage()); //$NON-NLS-1$
    }

    assertEquals(List.of(1), applied);
    assertEquals(0L, currentCount(sequencer));

    try
    {
      awaitCompletion(completion);
      fail("A later pending completion must be failed when its predecessor fails"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertTrue(ex.getCause() instanceof IllegalStateException);
    }
  }

  public void testCloseFailsPendingWaitersWithoutExecutingBufferedActions() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    boolean[] applied = { false };
    Completion completion = enqueueCompletion(sequencer, 2L, () -> applied[0] = true);

    sequencer.close(new IllegalStateException("closed for test")); //$NON-NLS-1$

    try
    {
      awaitCompletion(completion);
      fail("Closing the sequencer must release pending waiters with failure"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertTrue(ex.getCause() instanceof IllegalStateException);
      assertEquals("closed for test", ex.getCause().getMessage()); //$NON-NLS-1$
    }

    assertFalse(applied[0]);
    assertEquals(0L, currentCount(sequencer));
  }

  public void testSynchronousCompletionWaitsForMissingPredecessorOutsideAccess() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    ReentrantLock access = new ReentrantLock();
    List<Integer> applied = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch completed = new CountDownLatch(1);
    Throwable[] failure = { null };

    enqueue(sequencer, 2L, () -> {
      access.lock();
      try
      {
        applied.add(2);
      }
      finally
      {
        access.unlock();
      }
    });

    Thread waiter = new Thread(() -> {
      access.lock();
      access.unlock();
      started.countDown();

      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        completed.countDown();
      }
    });
    waiter.setDaemon(true);
    waiter.start();
    try
    {
      assertTrue("The waiter did not start", started.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertEquals(1L, completed.getCount());

      enqueue(sequencer, 1L, () -> {
        access.lock();
        try
        {
          applied.add(1);
        }
        finally
        {
          access.unlock();
        }
      });
      assertTrue("The waiter did not finish", completed.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
    }
    finally
    {
      if (completed.getCount() != 0L)
      {
        sequencer.close(new IllegalStateException("Test cleanup released a blocked waiter")); //$NON-NLS-1$
      }

      waiter.interrupt();
      waiter.join(TimeUnit.SECONDS.toMillis(5));
    }

    assertFalse("The waiter worker did not stop", waiter.isAlive()); //$NON-NLS-1$

    assertNull(failure[0]);
    assertEquals(List.of(1, 2), applied);
  }

  public void testMissingSequenceEntryLeavesWaiterBlockedUntilClosure() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch completed = new CountDownLatch(1);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      started.countDown();

      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        completed.countDown();
      }
    }, "missing-lock-change-waiter"); //$NON-NLS-1$

    waiter.setDaemon(true);
    waiter.start();

    try
    {
      assertTrue("The waiter did not start", started.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertFalse("A missing sequence entry must not complete spontaneously", completed.await(200, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
    }
    finally
    {
      sequencer.close(new IllegalStateException("Test cleanup released a blocked waiter")); //$NON-NLS-1$
      waiter.join(TimeUnit.SECONDS.toMillis(5));
    }

    assertFalse("The waiter worker did not stop", waiter.isAlive()); //$NON-NLS-1$
    assertNotNull(failure[0]);
  }

  public void testMissingSequenceEntryTimesOutAndRequestsRecovery() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    CountDownLatch recoveryRequested = new CountDownLatch(1);
    sequencer.setFailureHandler(cause -> recoveryRequested.countDown());

    try
    {
      sequencer.await(1L);
      fail("A missing sequence entry must fail after the configured progress timeout"); //$NON-NLS-1$
    }
    catch (CDOException ex)
    {
      assertTrue(ex.getMessage().contains("expected=1")); //$NON-NLS-1$
      assertTrue(ex.getMessage().contains("requested=1")); //$NON-NLS-1$
    }

    assertTrue(recoveryRequested.await(1, TimeUnit.SECONDS));
    assertTrue(sequencer.isSuspended());
  }

  public void testExistingRequestedEntryTimesOutBehindMissingPredecessor() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    sequencer.enqueue(2L, () -> fail("The blocked action must not execute")); //$NON-NLS-1$

    try
    {
      sequencer.await(2L);
      fail("A requested entry behind a missing predecessor must fail with the gap"); //$NON-NLS-1$
    }
    catch (CDOException ex)
    {
      assertTrue(ex.getMessage().contains("expected=1")); //$NON-NLS-1$
      assertTrue(ex.getMessage().contains("requested=2")); //$NON-NLS-1$
    }

    assertTrue(sequencer.isSuspended());
  }

  public void testGapAppearingAfterDrainProgressTimesOut() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    sequencer.enqueue(1L, () -> {
    });
    sequencer.enqueue(3L, () -> fail("The entry after the gap must not execute")); //$NON-NLS-1$

    try
    {
      sequencer.await(3L);
      fail("A gap revealed after processing an available entry must time out"); //$NON-NLS-1$
    }
    catch (CDOException ex)
    {
      assertTrue(ex.getMessage().contains("current=1")); //$NON-NLS-1$
      assertTrue(ex.getMessage().contains("expected=2")); //$NON-NLS-1$
    }
  }

  public void testExecutingPredecessorIsNotClassifiedAsMissing() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch recoveryRequested = new CountDownLatch(1);
    sequencer.setFailureHandler(cause -> recoveryRequested.countDown());

    Thread drainer = new Thread(() -> sequencer.enqueueAndDrain(1L, () -> {
      started.countDown();

      try
      {
        release.await(5, TimeUnit.SECONDS);
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new RuntimeException(ex);
      }
    }), "executing-lock-change"); //$NON-NLS-1$

    drainer.start();

    try
    {
      assertTrue(started.await(5, TimeUnit.SECONDS));
      sequencer.enqueue(2L, () -> {
      });

      Thread waiter = new Thread(() -> {
        waiterStarted.countDown();
        sequencer.await(2L);
      }, "executing-predecessor-waiter"); //$NON-NLS-1$
      waiter.start();

      assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
      assertTrue(waiter.isAlive());
      assertEquals(1L, recoveryRequested.getCount());
      assertFalse("An executing predecessor must not trigger recovery", recoveryRequested.await(200, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      release.countDown();
      waiter.join(5000L);
      assertFalse(waiter.isAlive());
    }
    finally
    {
      release.countDown();
      drainer.join(5000L);
    }
  }

  public void testBaselineWaiterDoesNotReturnWhileOrdinaryEntryAtBaselineExecutes() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    CountDownLatch ordinaryStarted = new CountDownLatch(1);
    CountDownLatch releaseOrdinary = new CountDownLatch(1);
    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch waiterFinished = new CountDownLatch(1);
    CompletableFuture<Boolean> baselineCompletion = new CompletableFuture<>();
    Throwable[] drainerFailure = { null };
    Throwable[] waiterFailure = { null };

    Thread drainer = new Thread(() -> {
      try
      {
        sequencer.enqueueAndDrain(1L, () -> {
          ordinaryStarted.countDown();
          try
          {
            if (!releaseOrdinary.await(5, TimeUnit.SECONDS))
            {
              throw new IllegalStateException("The test did not release the ordinary action"); //$NON-NLS-1$
            }
          }
          catch (InterruptedException ex)
          {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
          }
        });
      }
      catch (Throwable ex)
      {
        drainerFailure[0] = ex;
      }
    }, "executing-ordinary-entry"); //$NON-NLS-1$

    drainer.start();

    assertTrue("The ordinary entry did not start", ordinaryStarted.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
    assertTrue(registerBaselineAction(sequencer, 1L, () -> {
    }, baselineCompletion));

    Thread waiter = new Thread(() -> {
      waiterStarted.countDown();

      try
      {
        sequencer.awaitBaselineProgress(1L, baselineCompletion);
      }
      catch (Throwable ex)
      {
        waiterFailure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "baseline-entry-waiter"); //$NON-NLS-1$

    waiter.start();

    try
    {
      assertTrue("The baseline waiter did not start", waiterStarted.await(5, TimeUnit.SECONDS)); //$NON-NLS-1$
      assertFalse("The baseline waiter returned before the ordinary entry completed", waiterFinished.await(200, TimeUnit.MILLISECONDS)); //$NON-NLS-1$
      assertFalse(baselineCompletion.isDone());
    }
    finally
    {
      releaseOrdinary.countDown();
      drainer.join(5000L);
      waiter.join(5000L);
    }

    assertFalse("The ordinary drainer did not finish", drainer.isAlive()); //$NON-NLS-1$
    assertFalse("The baseline waiter did not finish", waiter.isAlive()); //$NON-NLS-1$
    assertNull(drainerFailure[0]);
    assertNull(waiterFailure[0]);
    assertEquals(Boolean.TRUE, baselineCompletion.get(5, TimeUnit.SECONDS));
  }

  public void testExceptionalBaselineCompletionPreservesIdentity() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    IllegalStateException failure = new IllegalStateException("baseline action failure"); //$NON-NLS-1$

    assertTrue(registerBaselineAction(sequencer, 0L, () -> {
      throw failure;
    }, completion));

    try
    {
      sequencer.drain();
      fail("The baseline action failure must propagate"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertSame(failure, ex);
    }

    try
    {
      sequencer.awaitBaselineProgress(0L, completion);
      fail("The baseline waiter must propagate the original failure"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertSame(failure, ex);
    }

    LockChangeSequencer errorSequencer = newSequencer();
    CompletableFuture<Boolean> errorCompletion = new CompletableFuture<>();
    AssertionError error = new AssertionError("baseline action error"); //$NON-NLS-1$
    assertTrue(registerBaselineAction(errorSequencer, 0L, () -> {
      throw error;
    }, errorCompletion));

    try
    {
      errorSequencer.drain();
      fail("The baseline action error must propagate"); //$NON-NLS-1$
    }
    catch (AssertionError ex)
    {
      assertSame(error, ex);
    }

    try
    {
      errorSequencer.awaitBaselineProgress(0L, errorCompletion);
      fail("The baseline waiter must propagate the original error"); //$NON-NLS-1$
    }
    catch (AssertionError ex)
    {
      assertSame(error, ex);
    }
  }

  public void testReachedCountWithUnresolvedBaselineCompletionWaitsForResolution() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    enqueue(sequencer, 1L, () -> {
    });

    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    suspend(sequencer, 1L);
    assertTrue(registerBaselineAction(sequencer, 1L, () -> {
    }, completion));

    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch waiterFinished = new CountDownLatch(1);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      waiterStarted.countDown();

      try
      {
        sequencer.awaitBaselineProgress(1L, completion);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "reached-count-baseline-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
    assertFalse(waiterFinished.await(200, TimeUnit.MILLISECONDS));
    assertFalse(completion.isDone());

    resume(sequencer);
    drain(sequencer);
    waiter.join(5000L);

    assertFalse(waiter.isAlive());
    assertNull(failure[0]);
    assertEquals(Boolean.TRUE, completion.get(5, TimeUnit.SECONDS));
  }

  public void testClosureReleasesBaselineCallerWaitingForCompletion() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    suspend(sequencer, 0L);
    assertTrue(registerBaselineAction(sequencer, 0L, () -> {
    }, completion));

    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch waiterFinished = new CountDownLatch(1);
    IllegalStateException closure = new IllegalStateException("baseline waiter closed"); //$NON-NLS-1$
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      waiterStarted.countDown();

      try
      {
        sequencer.awaitBaselineProgress(0L, completion);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "closed-baseline-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
    assertFalse(waiterFinished.await(200, TimeUnit.MILLISECONDS));
    sequencer.close(closure);
    waiter.join(5000L);

    assertFalse(waiter.isAlive());
    assertSame(closure, failure[0]);
  }

  public void testNegativeAndWrappingNanoTimeValuesUseSignedTimeoutArithmetic() throws Exception
  {
    assertNanoTimeTimeout(-2_000_000L, 0L);
    assertNanoTimeTimeout(Long.MAX_VALUE - 500_000L, Long.MIN_VALUE + 500_000L);
  }

  public void testInterruptedGapWaitPreservesInterruptStatus() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch waiterFinished = new CountDownLatch(1);
    Throwable[] failure = { null };
    boolean[] interrupted = { false };

    Thread waiter = new Thread(() -> {
      waiterStarted.countDown();

      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
        interrupted[0] = Thread.currentThread().isInterrupted();
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "interrupted-gap-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
    waiter.interrupt();
    assertTrue(waiterFinished.await(5, TimeUnit.SECONDS));
    sequencer.close(new IllegalStateException("Test cleanup released the interrupted waiter")); //$NON-NLS-1$
    waiter.join(5000L);

    assertNotNull(failure[0]);
    assertTrue(interrupted[0]);
  }

  public void testOriginalExceptionalCompletionRemainsAuthoritativeAfterCountAdvance()
  {
    LockChangeSequencer sequencer = newSequencer();
    Completion completion = sequencer.enqueue(1L, () -> {
    });

    IllegalStateException failure = new IllegalStateException("original completion failure"); //$NON-NLS-1$
    completion.complete(failure);
    sequencer.drain();

    try
    {
      sequencer.awaitCompletion(1L, completion);
      fail("The original exceptional completion must remain authoritative"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertSame(failure, ex);
    }
  }

  public void testLostCompletionHandleWouldBecomeCountOnlySuccess() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    Completion completion = sequencer.enqueue(1L, () -> {
    });

    IllegalStateException failure = new IllegalStateException("lost completion"); //$NON-NLS-1$
    completion.complete(failure);

    // Reconstruct the defective count-only integration: the caller drops the original completion and waits only for
    // the modification count. The count can advance even though the authoritative action completion is exceptional.
    sequencer.drain();
    sequencer.await(1L);

    try
    {
      sequencer.awaitCompletion(1L, completion);
      fail("The retained completion must not be replaced by count-only success"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertSame(failure, ex);
    }
  }

  public void testConcurrentWaitersShareOneGapAndIgnoreIrrelevantEnqueue() throws Exception
  {
    AtomicLong now = new AtomicLong();
    CountDownLatch gapEstablished = new CountDownLatch(1);
    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      gapEstablished.countDown();
      return 50L;
    });

    sequencer.setNanoTimeSupplier(now::get);
    CountDownLatch finished = new CountDownLatch(2);
    int[] recoveryRequests = { 0 };
    Throwable[] failures = new Throwable[2];
    sequencer.setFailureHandler(cause -> ++recoveryRequests[0]);

    Runnable waiterAction = () -> {
      int index = (int)finished.getCount() - 1;

      try
      {
        sequencer.await(1L);
        fail("The missing entry must fail both waiters"); //$NON-NLS-1$
      }
      catch (CDOException expected)
      {
        // Expected.
      }
      catch (Throwable ex)
      {
        failures[index] = ex;
      }
      finally
      {
        finished.countDown();
      }
    };

    Thread first = new Thread(waiterAction, "first-gap-waiter"); //$NON-NLS-1$
    Thread second = new Thread(waiterAction, "second-gap-waiter"); //$NON-NLS-1$
    first.start();
    assertTrue(gapEstablished.await(5, TimeUnit.SECONDS));
    now.set(TimeUnit.MILLISECONDS.toNanos(25L));
    sequencer.enqueue(3L, () -> fail("An irrelevant future entry must not execute")); //$NON-NLS-1$
    second.start();
    now.set(TimeUnit.MILLISECONDS.toNanos(50L));
    sequencer.enqueue(4L, () -> fail("An irrelevant future entry must not execute")); //$NON-NLS-1$

    assertTrue(finished.await(5, TimeUnit.SECONDS));
    assertNull(failures[0]);
    assertNull(failures[1]);
    assertEquals(1, recoveryRequests[0]);
  }

  public void testMissingPredecessorArrivalWinsTheTimeoutRace() throws Exception
  {
    AtomicLong now = new AtomicLong();
    CountDownLatch gapEstablished = new CountDownLatch(1);
    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      gapEstablished.countDown();
      return 50L;
    });

    sequencer.setNanoTimeSupplier(now::get);
    AtomicInteger recoveryRequests = new AtomicInteger();
    sequencer.setFailureHandler(cause -> recoveryRequests.incrementAndGet());
    CountDownLatch waiterFinished = new CountDownLatch(1);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "missing-predecessor-race-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(gapEstablished.await(5, TimeUnit.SECONDS));
    now.set(TimeUnit.MILLISECONDS.toNanos(50L));

    Thread predecessor = new Thread(() -> sequencer.enqueue(1L, () -> {
    }), "missing-predecessor-arrival"); //$NON-NLS-1$

    predecessor.start();
    predecessor.join(5000L);
    assertFalse(predecessor.isAlive());
    assertTrue(waiterFinished.await(5, TimeUnit.SECONDS));
    waiter.join(5000L);

    assertNull(failure[0]);
    assertEquals(0, recoveryRequests.get());
    assertEquals(1L, currentCount(sequencer));
  }

  public void testNewWaiterFailsWhileRecoveryHandlerIsPending() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(0L);
    CountDownLatch handlerEntered = new CountDownLatch(1);
    CountDownLatch releaseHandler = new CountDownLatch(1);

    sequencer.setFailureHandler(cause -> {
      handlerEntered.countDown();

      try
      {
        if (!releaseHandler.await(5, TimeUnit.SECONDS))
        {
          throw new IllegalStateException("Recovery handler was not released"); //$NON-NLS-1$
        }
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    });

    CountDownLatch firstFinished = new CountDownLatch(1);

    Thread first = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        // The timeout is expected after the handler is released.
      }
      finally
      {
        firstFinished.countDown();
      }
    }, "pending-recovery-first-waiter"); //$NON-NLS-1$

    first.start();
    assertTrue(handlerEntered.await(5, TimeUnit.SECONDS));

    CountDownLatch secondFinished = new CountDownLatch(1);
    Throwable[] secondFailure = { null };

    Thread second = new Thread(() -> {
      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        secondFailure[0] = ex;
      }
      finally
      {
        secondFinished.countDown();
      }
    }, "pending-recovery-second-waiter"); //$NON-NLS-1$

    second.start();

    assertTrue(secondFinished.await(5, TimeUnit.SECONDS));
    assertNotNull(secondFailure[0]);
    assertFalse(firstFinished.await(100, TimeUnit.MILLISECONDS));
    releaseHandler.countDown();
    assertTrue(firstFinished.await(5, TimeUnit.SECONDS));
    first.join(5000L);
    second.join(5000L);
  }

  public void testSessionCloseDuringPendingRecoveryReleasesNewWaiter() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(0L);
    CountDownLatch handlerEntered = new CountDownLatch(1);
    CountDownLatch releaseHandler = new CountDownLatch(1);

    sequencer.setFailureHandler(cause -> {
      handlerEntered.countDown();

      try
      {
        releaseHandler.await(5, TimeUnit.SECONDS);
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
      }
    });

    Thread recovery = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        // Expected timeout after the recovery handler returns.
      }
    }, "close-during-recovery"); //$NON-NLS-1$

    recovery.start();
    assertTrue(handlerEntered.await(5, TimeUnit.SECONDS));

    IllegalStateException closeFailure = new IllegalStateException("session closed during recovery"); //$NON-NLS-1$
    sequencer.close(closeFailure);

    CountDownLatch waiterFinished = new CountDownLatch(1);
    Throwable[] waiterFailure = { null };

    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        waiterFailure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "closed-recovery-waiter"); //$NON-NLS-1$

    waiter.start();

    assertTrue(waiterFinished.await(5, TimeUnit.SECONDS));
    assertNotNull(waiterFailure[0]);
    releaseHandler.countDown();
    recovery.join(5000L);
    waiter.join(5000L);
  }

  public void testWaitingBaselineReclassifiesAfterSuspensionWakeup() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CompletableFuture<Boolean> completion = new CompletableFuture<>();
    List<String> applied = new ArrayList<>();
    sequencer.suspend(0L);
    assertTrue(sequencer.registerBaselineAction(0L, () -> applied.add("baseline"), completion)); //$NON-NLS-1$

    CountDownLatch waiterStarted = new CountDownLatch(1);
    CountDownLatch waiterFinished = new CountDownLatch(1);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      waiterStarted.countDown();

      try
      {
        sequencer.awaitBaselineProgress(0L, completion);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
      finally
      {
        waiterFinished.countDown();
      }
    }, "suspension-reclassification-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(waiterStarted.await(5, TimeUnit.SECONDS));
    assertFalse(waiterFinished.await(100, TimeUnit.MILLISECONDS));
    sequencer.resume();

    assertTrue(waiterFinished.await(5, TimeUnit.SECONDS));
    waiter.join(5000L);
    assertNull(failure[0]);
    assertEquals(List.of("baseline"), applied); //$NON-NLS-1$
    assertEquals(Boolean.TRUE, completion.get(5, TimeUnit.SECONDS));
  }

  public void testRecoveryHandlerExceptionIsTerminalAndSuppressedOnce() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(0L);
    IllegalArgumentException recoveryFailure = new IllegalArgumentException("recovery initiation failed"); //$NON-NLS-1$
    CountDownLatch finished = new CountDownLatch(2);
    Throwable[] failures = new Throwable[2];
    int[] recoveryRequests = { 0 };

    sequencer.setFailureHandler(cause -> {
      ++recoveryRequests[0];
      throw recoveryFailure;
    });

    for (int i = 0; i < failures.length; i++)
    {
      final int index = i;

      new Thread(() -> {
        try
        {
          sequencer.await(1L);
          failures[index] = new AssertionError("The gap must fail"); //$NON-NLS-1$
        }
        catch (CDOException ex)
        {
          failures[index] = ex;
        }
        catch (Throwable ex)
        {
          failures[index] = ex;
        }
        finally
        {
          finished.countDown();
        }
      }, "terminal-recovery-waiter-" + i).start(); //$NON-NLS-1$
    }

    assertTrue(finished.await(5, TimeUnit.SECONDS));
    assertTrue(failures[0] instanceof CDOException);
    assertTrue(failures[1] instanceof CDOException);
    assertEquals(1, recoveryRequests[0]);
    assertEquals(1, failures[0].getSuppressed().length);
    assertSame(recoveryFailure, failures[0].getSuppressed()[0]);

    sequencer.enqueue(2L, () -> fail("A terminal sequencer must not execute new entries")); //$NON-NLS-1$

    try
    {
      sequencer.await(2L);
      fail("A terminal sequencer must reject subsequent waits"); //$NON-NLS-1$
    }
    catch (CDOException ex)
    {
      assertSame(failures[0], ex);
    }
  }

  public void testEstablishedFiniteGapRetainsCapturedTimeoutWhenConfigurationChangesToFinite() throws Exception
  {
    AtomicLong now = new AtomicLong();
    AtomicLong timeout = new AtomicLong(1L);
    CountDownLatch gapEstablished = new CountDownLatch(1);

    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      gapEstablished.countDown();
      return timeout.get();
    });

    sequencer.setNanoTimeSupplier(now::get);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
    }, "finite-gap-configuration-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(gapEstablished.await(5, TimeUnit.SECONDS));
    timeout.set(100L);
    now.set(TimeUnit.MILLISECONDS.toNanos(2L));

    sequencer.enqueue(3L, () -> {
    });

    waiter.join(5000L);

    assertFalse(waiter.isAlive());
    assertTrue(failure[0] instanceof CDOException);
    assertTrue(failure[0].getMessage().contains("timeout=1")); //$NON-NLS-1$
  }

  public void testEstablishedFiniteGapRetainsCapturedTimeoutWhenConfigurationChangesToNoTimeout() throws Exception
  {
    AtomicLong now = new AtomicLong();
    AtomicLong timeout = new AtomicLong(1L);
    CountDownLatch gapEstablished = new CountDownLatch(1);

    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      gapEstablished.countDown();
      return timeout.get();
    });

    sequencer.setNanoTimeSupplier(now::get);
    Throwable[] failure = { null };

    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
    }, "finite-to-no-timeout-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(gapEstablished.await(5, TimeUnit.SECONDS));
    timeout.set(-1L);
    now.set(TimeUnit.MILLISECONDS.toNanos(2L));

    sequencer.enqueue(3L, () -> {
    });

    waiter.join(5000L);

    assertFalse(waiter.isAlive());
    assertTrue(failure[0] instanceof CDOException);
    assertTrue(failure[0].getMessage().contains("timeout=1")); //$NON-NLS-1$
  }

  public void testEstablishedNoTimeoutGapUsesLaterFiniteConfigurationForNewGap() throws Exception
  {
    AtomicLong now = new AtomicLong();
    AtomicLong calls = new AtomicLong();
    CountDownLatch firstGapEstablished = new CountDownLatch(1);
    CountDownLatch secondGapEstablished = new CountDownLatch(1);

    LockChangeSequencer sequencer = new LockChangeSequencer(() -> {
      long call = calls.incrementAndGet();
      if (call == 1L)
      {
        firstGapEstablished.countDown();
        return -1L;
      }

      secondGapEstablished.countDown();
      return 1L;
    });

    sequencer.setNanoTimeSupplier(now::get);
    Throwable[] firstFailure = { null };

    Thread first = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        firstFailure[0] = ex;
      }
    }, "no-timeout-gap-waiter"); //$NON-NLS-1$

    first.start();
    assertTrue(firstGapEstablished.await(5, TimeUnit.SECONDS));

    sequencer.enqueue(3L, () -> {
    });

    sequencer.enqueueAndDrain(1L, () -> {
    });

    first.join(5000L);
    assertFalse(first.isAlive());
    assertNull(firstFailure[0]);
    Throwable[] secondFailure = { null };

    Thread second = new Thread(() -> {
      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        secondFailure[0] = ex;
      }
    }, "new-finite-gap-waiter"); //$NON-NLS-1$

    second.start();
    assertTrue(secondGapEstablished.await(5, TimeUnit.SECONDS));
    now.set(TimeUnit.MILLISECONDS.toNanos(2L));

    sequencer.enqueue(4L, () -> {
    });

    second.join(5000L);
    assertFalse(second.isAlive());
    assertTrue(secondFailure[0] instanceof CDOException);
    assertTrue(secondFailure[0].getMessage().contains("timeout=1")); //$NON-NLS-1$
  }

  public void testCommitCountWaitsForTimestampEligibilityAndThenNextCount() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    enqueue(sequencer, 2L, () -> applied.add("N+1")); //$NON-NLS-1$
    boolean timestampPredecessorReady = false;
    if (timestampPredecessorReady)
    {
      enqueue(sequencer, 1L, () -> applied.add("commit N")); //$NON-NLS-1$
    }

    assertTrue(applied.isEmpty());

    timestampPredecessorReady = true;
    if (timestampPredecessorReady)
    {
      enqueue(sequencer, 1L, () -> applied.add("commit N")); //$NON-NLS-1$
    }

    assertEquals(List.of("commit N", "N+1"), applied); //$NON-NLS-1$
  }

  public void testCommitWithReadyTimestampStillWaitsForEarlierLockCount() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    enqueue(sequencer, 2L, () -> applied.add("commit N+1")); //$NON-NLS-1$
    assertTrue(applied.isEmpty());

    enqueue(sequencer, 1L, () -> applied.add("lock N")); //$NON-NLS-1$

    assertEquals(List.of("lock N", "commit N+1"), applied); //$NON-NLS-1$
  }

  public void testCountZeroCannotAdvanceThePositiveSequence() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();

    try
    {
      enqueue(sequencer, 0L, () -> fail("Count zero must use a legacy path")); //$NON-NLS-1$
      fail("Count zero must not be accepted as a sequence position");
    }
    catch (IllegalArgumentException ex)
    {
      assertTrue(ex.getMessage().contains("positive lock modification count")); //$NON-NLS-1$
    }

    assertEquals(0L, currentCount(sequencer));
  }

  public void testFailedActionResynchronizesAndResumesLaterCounts() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    boolean[] recoveryRequested = { false };

    sequencer.setFailureHandler(cause -> recoveryRequested[0] = true);

    Completion coveredCompletion = sequencer.enqueue(2L, () -> applied.add("stale-lock-change"), //$NON-NLS-1$
        () -> applied.add("covered-commit-invalidation")); //$NON-NLS-1$
    try
    {
      enqueue(sequencer, 1L, () -> {
        throw new IllegalStateException("injected lock cache failure"); //$NON-NLS-1$
      });
      fail("The original failed action must still fail its caller"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected lock cache failure", ex.getMessage()); //$NON-NLS-1$
    }

    assertTrue(recoveryRequested[0]);
    assertEquals(0L, currentCount(sequencer));
    assertTrue(applied.isEmpty());

    List<Runnable> coveredActions = sequencer.installSnapshotAndCollect(2L, () -> applied.add("snapshot-installed")); //$NON-NLS-1$
    for (Runnable action : coveredActions)
    {
      action.run();
    }

    sequencer.resume();
    sequencer.drain();
    enqueue(sequencer, 3L, () -> applied.add("after-snapshot")); //$NON-NLS-1$

    assertEquals(List.of("snapshot-installed", "covered-commit-invalidation", "after-snapshot"), applied); //$NON-NLS-1$
    assertEquals(3L, currentCount(sequencer));
    assertNotNull(coveredCompletion);
  }

  public void testSnapshotHealsPermanentGapAndDiscardsCoveredCarrier() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);
    enqueue(sequencer, 2L, () -> applied.add("stale-B+2")); //$NON-NLS-1$

    assertTrue(applied.isEmpty());
    installSnapshot(sequencer, 2L, () -> applied.add("snapshot")); //$NON-NLS-1$
    resume(sequencer);
    drain(sequencer);

    assertEquals(List.of("snapshot"), applied); //$NON-NLS-1$
    assertEquals(2L, currentCount(sequencer));
    assertFalse(isSuspended(sequencer));

    enqueue(sequencer, 3L, () -> applied.add("baseline+1")); //$NON-NLS-1$
    assertEquals(List.of("snapshot", "baseline+1"), applied); //$NON-NLS-1$
    assertEquals(3L, currentCount(sequencer));
  }

  public void testSnapshotRetainsBufferedCarrierAboveBaseline() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);
    enqueue(sequencer, 2L, () -> applied.add("B+2")); //$NON-NLS-1$

    installSnapshot(sequencer, 1L, () -> applied.add("snapshot")); //$NON-NLS-1$
    resume(sequencer);
    drain(sequencer);

    assertEquals(List.of("snapshot", "B+2"), applied); //$NON-NLS-1$
    assertEquals(2L, currentCount(sequencer));
    assertFalse(isSuspended(sequencer));
  }

  public void testEntryArrivingDuringFailureAboveSnapshotBaselineIsRetained() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    sequencer.setFailureHandler(cause -> {
    });

    try
    {
      enqueue(sequencer, 1L, () -> {
        throw new IllegalStateException("injected failure"); //$NON-NLS-1$
      });

      fail("The first entry must fail"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected failure", ex.getMessage()); //$NON-NLS-1$
    }

    Completion later = sequencer.enqueue(2L, () -> applied.add("ordinary-2"), () -> applied.add("covered-2")); //$NON-NLS-1$
    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> applied.add("snapshot-1")); //$NON-NLS-1$
    sequencer.completeSnapshotRecovery(covered);
    sequencer.drain();

    assertEquals(List.of("snapshot-1", "ordinary-2"), applied); //$NON-NLS-1$
    assertEquals(2L, currentCount(sequencer));
    assertTrue(later.isDone());
  }

  public void testEntryAboveSnapshotBaselineSurvivesExecutingActionFailure() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    sequencer.setFailureHandler(cause -> {
    });

    Completion later = sequencer.enqueue(2L, () -> applied.add("ordinary-2"), () -> applied.add("covered-2")); //$NON-NLS-1$

    try
    {
      enqueue(sequencer, 1L, () -> {
        throw new IllegalStateException("injected failure"); //$NON-NLS-1$
      });

      fail("The first entry must fail"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected failure", ex.getMessage()); //$NON-NLS-1$
    }

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> applied.add("snapshot-1")); //$NON-NLS-1$
    sequencer.completeSnapshotRecovery(covered);
    sequencer.drain();

    assertEquals(List.of("snapshot-1", "ordinary-2"), applied); //$NON-NLS-1$
    assertEquals(2L, currentCount(sequencer));
    assertTrue(later.isDone());
  }

  public void testCoveredEntryArrivingAfterSnapshotCollectionRunsBeforeResume()
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    Completion failed = sequencer.enqueue(1L, () -> {
      throw new IllegalStateException("injected failure"); //$NON-NLS-1$
    }, () -> applied.add("failed-covered")); //$NON-NLS-1$

    try
    {
      sequencer.drain();
      fail("The entry must trigger recovery"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected failure", ex.getMessage()); //$NON-NLS-1$
    }

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> applied.add("snapshot")); //$NON-NLS-1$
    Completion late = sequencer.enqueue(1L, () -> applied.add("ordinary"), () -> applied.add("late-covered")); //$NON-NLS-1$

    sequencer.completeSnapshotRecovery(covered);

    assertEquals(List.of("snapshot", "failed-covered", "late-covered"), applied); //$NON-NLS-1$
    assertCompletionFails(failed);
    assertTrue(late.isDone());
    assertFalse(isSuspended(sequencer));
  }

  public void testExecutingActionCompletesAcrossSuspensionAndSnapshot() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch actionStarted = new CountDownLatch(1);
    CountDownLatch releaseAction = new CountDownLatch(1);

    Completion completion = sequencer.enqueue(1L, () -> {
      actionStarted.countDown();

      try
      {
        assertTrue(releaseAction.await(5, TimeUnit.SECONDS));
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    });

    Thread drainer = new Thread(sequencer::drain, "suspend-during-action-drainer"); //$NON-NLS-1$
    drainer.start();

    try
    {
      assertTrue(actionStarted.await(5, TimeUnit.SECONDS));
      sequencer.suspend(0L);
    }
    finally
    {
      releaseAction.countDown();
      drainer.join(5000L);
    }

    assertFalse(drainer.isAlive());
    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> {
    });

    sequencer.completeSnapshotRecovery(covered);
    assertTrue(completion.isDone());
    completion.awaitUninterruptibly();
    assertEquals(1L, currentCount(sequencer));
  }

  public void testClosureAfterSnapshotCollectionFailsUnadmittedReconciliation()
  {
    LockChangeSequencer sequencer = newSequencer();
    AtomicInteger reconciliations = new AtomicInteger();
    Completion completion = sequencer.enqueue(1L, () -> fail("Covered action must not run"), reconciliations::incrementAndGet); //$NON-NLS-1$

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> {
    });

    IllegalStateException closeFailure = new IllegalStateException("closed before reconciliation"); //$NON-NLS-1$
    sequencer.close(closeFailure);

    for (Runnable action : covered)
    {
      action.run();
    }

    assertEquals(0, reconciliations.get());
    assertCompletionFailsWith(completion, closeFailure);
  }

  public void testClosureDuringAdmittedReconciliationKeepsTerminalFailure() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch actionStarted = new CountDownLatch(1);
    CountDownLatch releaseAction = new CountDownLatch(1);

    Completion completion = sequencer.enqueue(1L, () -> {
    }, () -> {
      actionStarted.countDown();

      try
      {
        assertTrue(releaseAction.await(5, TimeUnit.SECONDS));
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    });

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> {
    });

    Thread recovery = new Thread(() -> covered.forEach(Runnable::run), "admitted-reconciliation"); //$NON-NLS-1$
    recovery.start();

    try
    {
      assertTrue(actionStarted.await(5, TimeUnit.SECONDS));
      IllegalStateException closeFailure = new IllegalStateException("closed during reconciliation"); //$NON-NLS-1$
      sequencer.close(closeFailure);
      assertCompletionFailsWith(completion, closeFailure);
    }
    finally
    {
      releaseAction.countDown();
      recovery.join(5000L);
    }

    assertFalse(recovery.isAlive());
    assertCompletionFails(completion);
  }

  public void testRecoveryCompletionAfterClosurePublicationKeepsCloseFailure() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch actionStarted = new CountDownLatch(1);
    CountDownLatch releaseAction = new CountDownLatch(1);

    Completion completion = sequencer.enqueue(1L, () -> {
    }, () -> {
      actionStarted.countDown();

      try
      {
        assertTrue(releaseAction.await(5, TimeUnit.SECONDS));
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(ex);
      }
    });

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> {
    });

    IllegalStateException closeFailure = new IllegalStateException("closure published before reconciliation completion"); //$NON-NLS-1$
    Thread closer = new Thread(() -> sequencer.close(closeFailure), "close-publication-race-closer"); //$NON-NLS-1$
    AtomicReference<Throwable> coordinationFailure = new AtomicReference<>();

    Thread coordinator = new Thread(() -> {
      try
      {
        assertTrue(actionStarted.await(5, TimeUnit.SECONDS));
        closer.start();
        assertTrue(awaitThreadBlocked(closer, 5L, TimeUnit.SECONDS));
      }
      catch (Throwable ex)
      {
        coordinationFailure.set(ex);
      }
      finally
      {
        releaseAction.countDown();
      }
    }, "close-publication-race-coordinator"); //$NON-NLS-1$

    synchronized (completion)
    {
      coordinator.start();
      covered.forEach(Runnable::run);
    }

    coordinator.join(TimeUnit.SECONDS.toMillis(5));
    closer.join(TimeUnit.SECONDS.toMillis(5));
    assertFalse(coordinator.isAlive());
    assertFalse(closer.isAlive());
    assertNull(coordinationFailure.get());
    assertCompletionFailsWith(completion, closeFailure);
  }

  public void testSecondRecoveryCanBeScheduledByActionReleasedAtResume() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    CountDownLatch secondRecoveryScheduled = new CountDownLatch(1);
    AtomicInteger recoveryRequests = new AtomicInteger();

    sequencer.setFailureHandler(cause -> {
      if (sequencer.tryScheduleRecovery())
      {
        recoveryRequests.incrementAndGet();
        secondRecoveryScheduled.countDown();
      }
    });

    assertTrue(sequencer.tryScheduleRecovery());
    sequencer.suspend(0L);
    sequencer.enqueue(2L, () -> {
      throw new IllegalStateException("failure immediately after recovery resume"); //$NON-NLS-1$
    });

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> {
    });

    AtomicReference<Throwable> waiterFailure = new AtomicReference<>();

    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(2L);
      }
      catch (Throwable ex)
      {
        waiterFailure.set(ex);
      }
    }, "post-recovery-failure-waiter"); //$NON-NLS-1$

    sequencer.completeSnapshotRecovery(covered);
    waiter.start();

    assertTrue(secondRecoveryScheduled.await(5, TimeUnit.SECONDS));
    waiter.join(TimeUnit.SECONDS.toMillis(5));
    assertFalse(waiter.isAlive());
    assertTrue(waiterFailure.get() instanceof IllegalStateException);
    assertEquals(1, recoveryRequests.get());
    assertTrue(isSuspended(sequencer));
    assertFalse(sequencer.tryScheduleRecovery());
  }

  public void testMissingProgressAfterRecoveryCanScheduleRecovery() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer(25L);
    AtomicInteger secondRecoveryRequests = new AtomicInteger();

    sequencer.setFailureHandler(cause -> {
      if (sequencer.tryScheduleRecovery())
      {
        secondRecoveryRequests.incrementAndGet();
      }
    });

    assertTrue(sequencer.tryScheduleRecovery());
    sequencer.suspend(0L);

    List<Runnable> covered = sequencer.installSnapshotAndCollect(0L, () -> {
    });

    sequencer.completeSnapshotRecovery(covered);

    try
    {
      sequencer.await(1L);
      fail("A missing sequence entry must trigger recovery after resume"); //$NON-NLS-1$
    }
    catch (CDOException ex)
    {
      assertTrue(ex.getMessage().contains("expected=1")); //$NON-NLS-1$
      assertTrue(ex.getMessage().contains("requested=1")); //$NON-NLS-1$
    }

    assertEquals(1, secondRecoveryRequests.get());
    assertTrue(isSuspended(sequencer));
    assertFalse(sequencer.tryScheduleRecovery());
  }

  public void testReconciliationFailureDoesNotResumeLaterEntries()
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    Completion later = sequencer.enqueue(2L, () -> applied.add("must-not-run")); //$NON-NLS-1$
    Completion coveredCompletion = sequencer.enqueue(1L, () -> applied.add("stale"), () -> {
      throw new IllegalStateException("reconciliation failed"); //$NON-NLS-1$
    });

    List<Runnable> covered = sequencer.installSnapshotAndCollect(1L, () -> applied.add("snapshot")); //$NON-NLS-1$

    try
    {
      sequencer.completeSnapshotRecovery(covered);
      fail("Reconciliation failure must prevent resume"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("reconciliation failed", ex.getMessage()); //$NON-NLS-1$
    }

    sequencer.close(new IllegalStateException("terminal recovery failure")); //$NON-NLS-1$
    sequencer.drain();
    assertEquals(List.of("snapshot"), applied); //$NON-NLS-1$
    assertCompletionFails(coveredCompletion);
    assertCompletionFails(later);
  }

  public void testMultipleLateCoveredEntriesRunExactlyOnceBeforeResume()
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();

    Completion failed = sequencer.enqueue(1L, () -> {
      throw new IllegalStateException("injected failure"); //$NON-NLS-1$
    }, () -> applied.add("failed-covered")); //$NON-NLS-1$

    try
    {
      sequencer.drain();
      fail("The entry must trigger recovery"); //$NON-NLS-1$
    }
    catch (IllegalStateException ex)
    {
      assertEquals("injected failure", ex.getMessage()); //$NON-NLS-1$
    }

    List<Runnable> covered = sequencer.installSnapshotAndCollect(2L, () -> applied.add("snapshot")); //$NON-NLS-1$
    Completion first = sequencer.enqueue(1L, () -> applied.add("ordinary-1"), () -> applied.add("covered-1")); //$NON-NLS-1$
    Completion second = sequencer.enqueue(2L, () -> applied.add("ordinary-2"), () -> applied.add("covered-2")); //$NON-NLS-1$

    sequencer.completeSnapshotRecovery(covered);

    assertEquals(List.of("snapshot", "failed-covered", "covered-1", "covered-2"), applied); //$NON-NLS-1$
    assertCompletionFails(failed);
    assertTrue(first.isDone());
    assertTrue(second.isDone());
    assertFalse(isSuspended(sequencer));
  }

  public void testFailedRecoveryClosesSuspendedSequencerAndFailsBufferedWaiter() throws Exception
  {
    LockChangeSequencer sequencer = newSequencer();
    List<String> applied = new ArrayList<>();
    suspend(sequencer, 0L);

    Completion completion = enqueueCompletion(sequencer, 2L, () -> applied.add("must-not-run")); //$NON-NLS-1$
    IllegalStateException failure = new IllegalStateException("snapshot request failed"); //$NON-NLS-1$

    sequencer.close(failure);

    try
    {
      awaitCompletion(completion);
      fail("A failed recovery must release pending waiters with failure"); //$NON-NLS-1$
    }
    catch (ExecutionException ex)
    {
      assertSame(failure, ex.getCause());
    }

    assertEquals(Collections.emptyList(), applied);
    assertEquals(0L, currentCount(sequencer));
    assertTrue(isSuspended(sequencer));
  }

  private LockChangeSequencer newSequencer()
  {
    return new LockChangeSequencer();
  }

  private LockChangeSequencer newSequencer(long timeoutMillis)
  {
    return new LockChangeSequencer(() -> timeoutMillis);
  }

  private void enqueue(LockChangeSequencer sequencer, long count, Runnable action)
  {
    sequencer.enqueueAndDrain(count, action);
  }

  private Completion enqueueCompletion(LockChangeSequencer sequencer, long count, Runnable action)
  {
    return sequencer.enqueue(count, action);
  }

  private boolean registerBaselineAction(LockChangeSequencer sequencer, long baseline, Runnable action)
  {
    return sequencer.registerBaselineAction(baseline, action);
  }

  private BaselineActionResult registerBaselineActionAndRunImmediately(LockChangeSequencer sequencer, long baseline, Runnable action)
  {
    return sequencer.registerBaselineActionAndRunIfImmediatelyAdmissible(baseline, action);
  }

  private boolean registerBaselineAction(LockChangeSequencer sequencer, long baseline, Runnable action, CompletableFuture<Boolean> completion)
  {
    return sequencer.registerBaselineAction(baseline, action, completion);
  }

  private long currentCount(LockChangeSequencer sequencer)
  {
    return sequencer.getCurrentLockModCount();
  }

  private void suspend(LockChangeSequencer sequencer, long staleCutoff)
  {
    sequencer.suspend(staleCutoff);
  }

  private void installSnapshot(LockChangeSequencer sequencer, long baseline, Runnable replacement)
  {
    List<Runnable> covered = sequencer.installSnapshotAndCollect(baseline, replacement);
    sequencer.completeSnapshotRecovery(covered);
  }

  private void resume(LockChangeSequencer sequencer)
  {
    sequencer.resume();
  }

  private void drain(LockChangeSequencer sequencer)
  {
    sequencer.drain();
  }

  private boolean isSuspended(LockChangeSequencer sequencer)
  {
    return sequencer.isSuspended();
  }

  private void assertCompletionFailsWith(Completion completion, Throwable expectedFailure)
  {
    assertTrue("The completion must reach a terminal outcome", completion.isDone()); //$NON-NLS-1$

    try
    {
      completion.awaitUninterruptibly();
      fail("The completion must fail"); //$NON-NLS-1$
    }
    catch (RuntimeException ex)
    {
      assertSame(expectedFailure, ex);
    }
  }

  private void assertCompletionFails(Completion completion)
  {
    assertTrue("The completion must reach a terminal outcome", completion.isDone()); //$NON-NLS-1$

    try
    {
      completion.awaitUninterruptibly();
      fail("The completion must fail"); //$NON-NLS-1$
    }
    catch (RuntimeException ex)
    {
      assertNotNull(ex);
    }
  }

  private boolean awaitThreadBlocked(Thread thread, long timeout, TimeUnit unit)
  {
    long deadline = System.nanoTime() + unit.toNanos(timeout);

    while (thread.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline)
    {
      Thread.yield();
    }

    return thread.getState() == Thread.State.BLOCKED;
  }

  private void awaitCompletion(Completion completion) throws Exception
  {
    FutureTask<Void> task = new FutureTask<>(() -> {
      completion.await();
      return null;
    });

    Thread waiter = new Thread(task, "lock-change-completion-waiter"); //$NON-NLS-1$
    waiter.setDaemon(true);
    waiter.start();

    try
    {
      task.get(5, TimeUnit.SECONDS);
    }
    finally
    {
      if (!task.isDone())
      {
        task.cancel(true);
      }

      waiter.join(TimeUnit.SECONDS.toMillis(1));
      assertFalse("The completion waiter did not stop", waiter.isAlive()); //$NON-NLS-1$
    }
  }

  private void assertNanoTimeTimeout(long start, long end) throws Exception
  {
    AtomicLong now = new AtomicLong(start);
    AtomicLong calls = new AtomicLong();
    CountDownLatch gapStarted = new CountDownLatch(1);
    LockChangeSequencer sequencer = newSequencer(1L);
    sequencer.setNanoTimeSupplier(() -> {
      if (calls.incrementAndGet() == 1L)
      {
        gapStarted.countDown();
      }

      return now.get();
    });
    Throwable[] failure = { null };
    Thread waiter = new Thread(() -> {
      try
      {
        sequencer.await(1L);
      }
      catch (Throwable ex)
      {
        failure[0] = ex;
      }
    }, "signed-nano-time-waiter"); //$NON-NLS-1$

    waiter.start();
    assertTrue(gapStarted.await(5, TimeUnit.SECONDS));
    now.set(end);
    sequencer.enqueue(3L, () -> {
    });
    waiter.join(5000L);

    assertFalse(waiter.isAlive());
    assertTrue(failure[0] instanceof CDOException);
  }
}
