/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.emf.internal.cdo.session;

import org.eclipse.emf.cdo.common.util.CDOException;

import org.eclipse.net4j.util.WrappedException;

import org.eclipse.emf.spi.cdo.InternalCDOLockChangeCompletion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Serializes server-authoritative lock changes by their session lock modification count.
 *
 * @author Eike Stepper
 */
public final class LockChangeSequencer
{
  private final TreeMap<Long, Entry> pending = new TreeMap<>();

  private final TreeMap<Long, List<BaselineAction>> pendingBaselineActions = new TreeMap<>();

  private final List<RecoveryAction> pendingSnapshotCoveredActions = new ArrayList<>();

  private final List<RecoveryAction> admittedRecoveryActions = new ArrayList<>();

  private long recoveryBaseline = -1L;

  private long currentLockModCount;

  private Entry executing;

  private Thread executingThread;

  // A selected action is no longer pending, but has not yet been admitted for execution.
  private BaselineAction selectedBaselineAction;

  // Closure waits for an admitted action to finish before it returns.
  private BaselineAction executingBaselineAction;

  private Thread executingBaselineThread;

  private boolean draining;

  private Throwable failure;

  private boolean recoveryScheduled;

  private boolean suspended;

  private boolean closed;

  private long staleCutoff;

  private Consumer<Throwable> failureHandler;

  private volatile LongSupplier progressTimeoutSupplier = () -> -1L;

  private volatile LongSupplier nanoTimeSupplier = System::nanoTime;

  private long gapExpectedCount = -1L;

  private long gapStartNanos;

  private long gapTimeoutNanos;

  private long gapTimeoutMillis;

  /**
   * Creates a sequencer with progress timeout detection disabled.
   *
   * @author Eike Stepper
   */
  public LockChangeSequencer()
  {
  }

  /**
   * Creates a sequencer whose caller-driven progress timeout is obtained from the supplied function.
   *
   * @param progressTimeoutSupplier supplies a timeout in milliseconds, or {@code -1} to disable detection
   * @author Eike Stepper
   */
  public LockChangeSequencer(LongSupplier progressTimeoutSupplier)
  {
    this.progressTimeoutSupplier = progressTimeoutSupplier;
  }

  public synchronized long getCurrentLockModCount()
  {
    return currentLockModCount;
  }

  public synchronized boolean isSuspended()
  {
    return suspended;
  }

  /**
   * Sets the supplier used for caller-driven progress timeout detection.
   *
   * @param progressTimeoutSupplier supplies a timeout in milliseconds, or {@code -1} to disable detection
   */
  public void setProgressTimeoutSupplier(LongSupplier progressTimeoutSupplier)
  {
    this.progressTimeoutSupplier = progressTimeoutSupplier;
  }

  /**
   * Sets the monotonic time supplier used for progress deadlines.
   *
   * @param nanoTimeSupplier supplies monotonic nanoseconds
   */
  public void setNanoTimeSupplier(LongSupplier nanoTimeSupplier)
  {
    this.nanoTimeSupplier = nanoTimeSupplier;
  }

  public synchronized boolean registerBaselineAction(long baseline, Runnable action)
  {
    return registerBaselineAction(baseline, action, null);
  }

  public synchronized boolean registerBaselineAction(long baseline, Runnable action, CompletableFuture<Boolean> completion)
  {
    if (closed //
        || failure != null //
        || baseline < 0 //
        || baseline < currentLockModCount //
        || executing != null && executing.lockModCount > baseline)
    {
      return false;
    }

    pendingBaselineActions.computeIfAbsent(baseline, key -> new ArrayList<>()).add(new BaselineAction(action, completion));
    notifyAll();
    return true;
  }

  public BaselineActionResult registerBaselineActionAndRunIfImmediatelyAdmissible(long baseline, Runnable action)
  {
    BaselineAction baselineAction = null;

    synchronized (this)
    {
      if (!registerBaselineAction(baseline, action))
      {
        return BaselineActionResult.REJECTED;
      }

      if (baseline == currentLockModCount //
          && !draining //
          && !suspended //
          && !closed //
          && failure == null //
          && executing == null //
          && selectedBaselineAction == null //
          && executingBaselineAction == null)
      {
        List<BaselineAction> actions = pendingBaselineActions.get(baseline);
        if (actions != null && !actions.isEmpty() && actions.get(0).action == action)
        {
          baselineAction = actions.remove(0);

          if (actions.isEmpty())
          {
            pendingBaselineActions.remove(baseline);
          }

          resetGap();

          draining = true;
          executingBaselineAction = baselineAction;
          executingBaselineThread = Thread.currentThread();
          executingThread = Thread.currentThread();
        }
      }
    }

    if (baselineAction == null)
    {
      return BaselineActionResult.QUEUED;
    }

    executeImmediateBaselineAction(baselineAction);
    return BaselineActionResult.APPLIED;
  }

  public synchronized void setFailureHandler(Consumer<Throwable> failureHandler)
  {
    this.failureHandler = failureHandler;
  }

  /**
   * Reserves the single-flight recovery slot for the current recovery episode.
   *
   * @return {@code true} if recovery scheduling was reserved
   */
  public synchronized boolean tryScheduleRecovery()
  {
    if (closed || recoveryScheduled)
    {
      return false;
    }

    recoveryScheduled = true;
    return true;
  }

  public synchronized void suspend(long staleCutoff)
  {
    if (closed)
    {
      return;
    }

    suspended = true;
    resetGap();
    this.staleCutoff = Math.max(this.staleCutoff, staleCutoff);
  }

  /**
   * Installs a lock-state snapshot after active mutation work has quiesced and collects the reconciliation actions
   * covered by its baseline. The sequencer remains suspended until {@link #completeSnapshotRecovery(List)} completes.
   *
   * @param baseline the snapshot's lock modification count
   * @param cacheReplacement the cache replacement to perform while sequencing is suspended
   * @return the snapshot-covered reconciliation actions that must complete before sequencing resumes
   */
  public synchronized List<Runnable> installSnapshotAndCollect(long baseline, Runnable cacheReplacement)
  {
    while (draining || executing != null || hasRunningRecoveryAction())
    {
      try
      {
        wait();
      }
      catch (InterruptedException ex)
      {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Interrupted while waiting for lock changes to stop", ex); //$NON-NLS-1$
      }
    }

    if (closed)
    {
      throw new IllegalStateException("Lock change sequencer is closed"); //$NON-NLS-1$
    }

    cacheReplacement.run();
    List<RecoveryAction> snapshotCoveredActions = new ArrayList<>(pendingSnapshotCoveredActions);

    for (RecoveryAction action : snapshotCoveredActions)
    {
      if (!admittedRecoveryActions.contains(action))
      {
        admittedRecoveryActions.add(action);
      }
    }

    List<BaselineAction> supersededBaselineActions = new ArrayList<>();
    pendingSnapshotCoveredActions.clear();

    for (List<BaselineAction> actions : pendingBaselineActions.headMap(baseline, true).values())
    {
      supersededBaselineActions.addAll(actions);
    }

    pendingBaselineActions.headMap(baseline, true).clear();
    List<Long> stale = new ArrayList<>(pending.headMap(baseline, true).keySet());

    for (Long count : stale)
    {
      Entry entry = pending.remove(count);
      if (entry.snapshotCoveredAction != null)
      {
        snapshotCoveredActions.add(new RecoveryAction(entry.snapshotCoveredAction, entry.completion));
        admittedRecoveryActions.add(snapshotCoveredActions.get(snapshotCoveredActions.size() - 1));
      }
      else
      {
        entry.completion.complete(new CDOException("Lock change " + count + " was superseded by snapshot recovery")); //$NON-NLS-1$
      }
    }

    currentLockModCount = baseline;
    recoveryBaseline = baseline;
    resetGap();
    staleCutoff = Math.max(staleCutoff, baseline);
    suspended = true;

    for (BaselineAction action : supersededBaselineActions)
    {
      action.complete(false);
    }

    notifyAll();
    List<Runnable> actions = new ArrayList<>(snapshotCoveredActions.size());

    for (RecoveryAction action : snapshotCoveredActions)
    {
      actions.add(action::run);
    }

    return actions;
  }

  /**
   * Completes reconciliation for an installed snapshot and atomically resumes ordinary sequencing after all covered
   * work has completed. Late covered work is collected and executed before resume. Reconciliation actions run without
   * holding the sequencer monitor.
   *
   * @param collectedActions the actions returned by {@link #installSnapshotAndCollect(long, Runnable)}
   */
  public void completeSnapshotRecovery(List<Runnable> collectedActions)
  {
    List<Runnable> actions = new ArrayList<>(collectedActions);

    for (;;)
    {
      for (Runnable action : actions)
      {
        action.run();
      }

      synchronized (this)
      {
        if (closed)
        {
          throw propagate(failure == null ? new IllegalStateException("Lock change sequencer is closed") : failure); //$NON-NLS-1$
        }

        List<RecoveryAction> lateActions = new ArrayList<>(pendingSnapshotCoveredActions);
        pendingSnapshotCoveredActions.clear();

        for (RecoveryAction action : lateActions)
        {
          if (!admittedRecoveryActions.contains(action))
          {
            admittedRecoveryActions.add(action);
          }
        }

        if (recoveryBaseline >= 0L)
        {
          List<Long> stale = new ArrayList<>(pending.headMap(recoveryBaseline, true).keySet());

          for (Long count : stale)
          {
            Entry entry = pending.remove(count);
            if (entry.snapshotCoveredAction != null)
            {
              RecoveryAction recoveryAction = new RecoveryAction(entry.snapshotCoveredAction, entry.completion);
              lateActions.add(recoveryAction);
              admittedRecoveryActions.add(recoveryAction);
            }
          }
        }

        if (lateActions.isEmpty())
        {
          while (hasRunningRecoveryAction())
          {
            try
            {
              wait();
            }
            catch (InterruptedException ex)
            {
              Thread.currentThread().interrupt();
              throw new IllegalStateException("Interrupted while waiting for lock-state reconciliation", ex); //$NON-NLS-1$
            }

            if (closed)
            {
              throw propagate(failure == null ? new IllegalStateException("Lock change sequencer is closed") : failure); //$NON-NLS-1$
            }
          }

          failure = null;
          recoveryScheduled = false;
          suspended = false;
          recoveryBaseline = -1L;

          resetGap();
          notifyAll();
          return;
        }

        actions = new ArrayList<>(lateActions.size());

        for (RecoveryAction action : lateActions)
        {
          actions.add(action::run);
        }
      }
    }
  }

  /**
   * Resumes sequencing when no snapshot reconciliation actions remain to be processed.
   */
  public void resume()
  {
    completeSnapshotRecovery(Collections.emptyList());
  }

  public synchronized boolean isExecuting(long lockModCount)
  {
    return executing != null && executing.lockModCount == lockModCount && executingThread == Thread.currentThread();
  }

  public void enqueueAndDrain(long lockModCount, Runnable action)
  {
    enqueue(lockModCount, action);
    drain();
  }

  public void enqueueDrainAndWait(long lockModCount, Runnable action)
  {
    Completion completion = enqueue(lockModCount, action);
    drain();
    awaitCompletion(lockModCount, completion);
  }

  public synchronized boolean needsDrain()
  {
    if (draining || suspended || closed || failure != null)
    {
      return false;
    }

    List<BaselineAction> actions = pendingBaselineActions.get(currentLockModCount);
    return actions != null && !actions.isEmpty() || pending.containsKey(currentLockModCount + 1L);
  }

  public Completion enqueue(long lockModCount, Runnable action)
  {
    return enqueue(lockModCount, action, null);
  }

  public Completion enqueue(long lockModCount, Runnable action, Runnable snapshotCoveredAction)
  {
    if (lockModCount <= 0L)
    {
      throw new IllegalArgumentException("A sequenced lock change must have a positive lock modification count"); //$NON-NLS-1$
    }

    Completion completion = new Completion();
    Runnable fallbackAction = null;
    IllegalStateException conflict = null;

    synchronized (this)
    {
      if (closed)
      {
        completion.complete(failure == null ? new IllegalStateException("Lock change sequencer is closed") : failure); //$NON-NLS-1$
        return completion;
      }

      if (failure != null)
      {
        completion.complete(failure);

        Entry entry = pending.get(lockModCount);
        if (entry == null && lockModCount > currentLockModCount)
        {
          pending.put(lockModCount, new Entry(lockModCount, action, snapshotCoveredAction, completion));
        }
        else if (snapshotCoveredAction != null)
        {
          pendingSnapshotCoveredActions.add(new RecoveryAction(snapshotCoveredAction, completion));
        }
      }
      else if (lockModCount <= Math.max(currentLockModCount, staleCutoff))
      {
        if (suspended && snapshotCoveredAction != null)
        {
          RecoveryAction recoveryAction = new RecoveryAction(snapshotCoveredAction, completion);
          pendingSnapshotCoveredActions.add(recoveryAction);
          admittedRecoveryActions.add(recoveryAction);
        }
        else
        {
          fallbackAction = snapshotCoveredAction;
          completion.complete(null);
        }
      }
      else if (executing != null && executing.lockModCount == lockModCount)
      {
        fallbackAction = snapshotCoveredAction;
        completion = executing.completion;
      }
      else
      {
        Entry entry = pending.get(lockModCount);
        if (entry != null)
        {
          if (entry.action != action)
          {
            fallbackAction = snapshotCoveredAction;
            conflict = new IllegalStateException("Different lock changes claim lock modification count " + lockModCount); //$NON-NLS-1$
          }

          completion = entry.completion;
        }
        else
        {
          entry = new Entry(lockModCount, action, snapshotCoveredAction, completion);
          pending.put(lockModCount, entry);
          notifyAll();
        }
      }
    }

    if (fallbackAction != null)
    {
      fallbackAction.run();
    }

    if (conflict != null)
    {
      throw conflict;
    }

    return completion;
  }

  public void drain()
  {
    synchronized (this)
    {
      if (draining || suspended || closed)
      {
        return;
      }

      draining = true;
    }

    for (;;)
    {
      Entry entry;
      BaselineAction baselineAction;

      synchronized (this)
      {
        if (suspended || closed || failure != null)
        {
          draining = false;
          notifyAll();
          return;
        }

        List<BaselineAction> actions = pendingBaselineActions.get(currentLockModCount);
        if (actions != null && !actions.isEmpty())
        {
          resetGap();
          baselineAction = actions.remove(0);
          selectedBaselineAction = baselineAction;

          if (actions.isEmpty())
          {
            pendingBaselineActions.remove(currentLockModCount);
          }

          entry = null;
        }
        else
        {
          baselineAction = null;
          entry = pending.remove(currentLockModCount + 1L);
        }

        if (baselineAction != null)
        {
          // The monitor owns the boundary before the next mutation is selected.
          executingThread = Thread.currentThread();
        }
        else if (entry == null)
        {
          draining = false;
          notifyAll();
          return;
        }

        if (entry != null)
        {
          executing = entry;
          executingThread = Thread.currentThread();
        }
      }

      if (baselineAction != null)
      {
        boolean startBaselineAction;

        synchronized (this)
        {
          startBaselineAction = !closed && selectedBaselineAction == baselineAction;
          if (selectedBaselineAction == baselineAction)
          {
            selectedBaselineAction = null;
          }

          if (startBaselineAction)
          {
            executingBaselineAction = baselineAction;
            executingBaselineThread = Thread.currentThread();
          }
          else
          {
            executingThread = null;
            notifyAll();
          }
        }

        if (!startBaselineAction)
        {
          continue;
        }

        try
        {
          baselineAction.action.run();
          baselineAction.complete(true);
        }
        catch (Throwable ex)
        {
          baselineAction.completeExceptionally(ex);
          failAndRequestResync(ex);
          throw propagate(ex);
        }
        finally
        {
          synchronized (this)
          {
            executingBaselineAction = null;
            executingBaselineThread = null;
            executingThread = null;
            notifyAll();
          }
        }

        continue;
      }

      try
      {
        entry.action.run();
      }
      catch (Throwable ex)
      {
        entry.completion.complete(ex);
        failAndRequestResync(ex, entry);
        throw propagate(ex);
      }

      synchronized (this)
      {
        if (closed || failure != null)
        {
          executing = null;
          executingThread = null;
          draining = false;
          notifyAll();
          return;
        }

        currentLockModCount = entry.lockModCount;
        resetGap();
        executing = null;
        executingThread = null;
        entry.completion.complete(null);

        if (suspended)
        {
          draining = false;
        }

        notifyAll();

        if (suspended)
        {
          return;
        }
      }
    }
  }

  public void await(long lockModCount)
  {
    awaitProgress(lockModCount, null, null);
  }

  /**
   * Waits for the progress and outcome of a concrete sequenced action.
   *
   * @param lockModCount the action's lock modification count
   * @param completion the original action completion
   */
  public void awaitCompletion(long lockModCount, Completion completion)
  {
    awaitProgress(lockModCount, completion, null);
  }

  /**
   * Waits for the progress required by a concrete baseline action while retaining its completion as authoritative.
   *
   * @param baseline the action's baseline count
   * @param completion the baseline action completion
   */
  public void awaitBaselineProgress(long baseline, CompletableFuture<Boolean> completion)
  {
    awaitProgress(baseline, null, completion);
  }

  public void close(Throwable cause)
  {
    List<Completion> completions = new ArrayList<>();
    List<BaselineAction> baselineActions = new ArrayList<>();
    Throwable closeFailure;

    synchronized (this)
    {
      closed = true;
      suspended = true;
      resetGap();

      if (failure == null)
      {
        failure = cause == null ? new IllegalStateException("Lock change sequencer is closed") : cause; //$NON-NLS-1$
      }

      closeFailure = failure;

      for (Map.Entry<Long, Entry> entry : pending.entrySet())
      {
        completions.add(entry.getValue().completion);
      }

      pending.clear();

      for (List<BaselineAction> actions : pendingBaselineActions.values())
      {
        baselineActions.addAll(actions);
      }

      pendingBaselineActions.clear();

      // Selection and admission are separate so closure can cancel an action in that interval.
      if (selectedBaselineAction != null)
      {
        baselineActions.add(selectedBaselineAction);
        selectedBaselineAction = null;
      }

      if (executingBaselineAction != null)
      {
        // Release its waiter now; the close call below still waits for cache mutation to finish.
        baselineActions.add(executingBaselineAction);
      }

      for (RecoveryAction action : admittedRecoveryActions)
      {
        completions.add(action.completion);
      }

      for (RecoveryAction action : pendingSnapshotCoveredActions)
      {
        completions.add(action.completion);
      }

      admittedRecoveryActions.clear();
      pendingSnapshotCoveredActions.clear();

      if (executing != null)
      {
        completions.add(executing.completion);
      }

      notifyAll();
    }

    for (Completion completion : completions)
    {
      completion.complete(closeFailure);
    }

    for (BaselineAction action : baselineActions)
    {
      action.completeExceptionally(closeFailure);
    }

    boolean interrupted = false;

    synchronized (this)
    {
      while (executingBaselineAction != null && executingBaselineThread != Thread.currentThread())
      {
        try
        {
          wait();
        }
        catch (InterruptedException ex)
        {
          interrupted = true;
        }
      }
    }

    if (interrupted)
    {
      Thread.currentThread().interrupt();
    }
  }

  private void executeImmediateBaselineAction(BaselineAction baselineAction)
  {
    try
    {
      baselineAction.action.run();
      baselineAction.complete(true);
    }
    catch (Throwable ex)
    {
      baselineAction.completeExceptionally(ex);
      failAndRequestResync(ex);
      throw propagate(ex);
    }
    finally
    {
      synchronized (this)
      {
        executingBaselineAction = null;
        executingBaselineThread = null;
        executingThread = null;
        draining = false;
        notifyAll();
      }
    }
  }

  private void awaitProgress(long target, Completion targetCompletion, CompletableFuture<Boolean> baselineCompletion)
  {
    for (;;)
    {
      Consumer<Throwable> handler = null;
      CDOException timeoutFailure = null;
      boolean gapWaited = false;
      boolean executeDrain = false;
      boolean waitForCompletion = false;
      Completion executingCompletion = null;

      synchronized (this)
      {
        if (targetCompletion != null && targetCompletion.isDone() || baselineCompletion != null && baselineCompletion.isDone())
        {
          if (targetCompletion != null)
          {
            targetCompletion.awaitUninterruptibly();
          }
          else
          {
            awaitBaselineCompletion(baselineCompletion);
          }

          return;
        }

        if (failure != null)
        {
          throw propagate(failure);
        }

        if (closed)
        {
          throw propagate(failure == null ? new IllegalStateException("Lock change sequencer is closed") : failure); //$NON-NLS-1$
        }

        if (suspended && baselineCompletion == null)
        {
          throw new CDOException("Lock-change recovery is already in progress: current=" + currentLockModCount + ", requested=" + target); //$NON-NLS-2$
        }

        if (suspended)
        {
          waitForSignal();
          continue;
        }
        else if (targetCompletion == null && baselineCompletion == null && target <= currentLockModCount)
        {
          return;
        }

        if (executing != null && executing.lockModCount == target)
        {
          if (baselineCompletion == null)
          {
            executingCompletion = executing.completion;
            waitForCompletion = true;
          }
          else
          {
            waitForSignal();
          }
        }
        else if (executing != null || executingBaselineAction != null || selectedBaselineAction != null)
        {
          waitForSignal();
        }
        else if (pendingBaselineActions.containsKey(currentLockModCount) && !pendingBaselineActions.get(currentLockModCount).isEmpty()
            || pending.containsKey(currentLockModCount + 1L))
        {
          executeDrain = true;
        }
        else if (targetCompletion != null && pending.containsKey(target) //
            || targetCompletion == null && baselineCompletion == null && target > currentLockModCount //
            || baselineCompletion != null && target > currentLockModCount)
        {
          timeoutFailure = awaitGap(target);
          handler = timeoutFailure == null ? null : failureHandler;
          gapWaited = timeoutFailure == null;
        }
        else if (baselineCompletion != null && target <= currentLockModCount)
        {
          waitForSignal();
          continue;
        }
        else
        {
          waitForSignal();
        }
      }

      if (timeoutFailure != null)
      {
        if (handler == null)
        {
          close(timeoutFailure);
        }
        else
        {
          try
          {
            invokeFailureHandler(handler, timeoutFailure);
          }
          catch (RuntimeException ex)
          {
            if (ex != timeoutFailure)
            {
              timeoutFailure.addSuppressed(ex);
            }

            close(timeoutFailure);
            throw timeoutFailure;
          }
          catch (Error ex)
          {
            timeoutFailure.addSuppressed(ex);
            close(timeoutFailure);
            throw timeoutFailure;
          }
        }

        throw timeoutFailure;
      }

      if (gapWaited)
      {
        continue;
      }

      if (waitForCompletion)
      {
        if (targetCompletion != null)
        {
          targetCompletion.awaitUninterruptibly();
        }
        else if (baselineCompletion == null)
        {
          executingCompletion.awaitUninterruptibly();
        }

        return;
      }

      if (executeDrain)
      {
        drain();
      }
    }
  }

  private CDOException awaitGap(long requested)
  {
    long expected = currentLockModCount + 1L;
    if (expected != gapExpectedCount)
    {
      long timeout = progressTimeoutSupplier.getAsLong();
      gapExpectedCount = expected;
      gapStartNanos = nanoTimeSupplier.getAsLong();
      gapTimeoutMillis = timeout;
      gapTimeoutNanos = timeout == -1L ? -1L : TimeUnit.MILLISECONDS.toNanos(timeout);
    }

    if (gapTimeoutNanos == -1L)
    {
      waitForSignal();
      return null;
    }

    long elapsed = nanoTimeSupplier.getAsLong() - gapStartNanos;
    long remaining = gapTimeoutNanos - elapsed;
    if (remaining > 0L)
    {
      waitNanos(remaining);
      return null;
    }

    CDOException timeoutFailure = new CDOException("Lock-change sequencing made no progress: current=" + currentLockModCount + ", expected=" + expected
        + ", requested=" + requested + ", timeout=" + gapTimeoutMillis + " ms; a server-side operation may already have succeeded"); //$NON-NLS-3$
    failGap(timeoutFailure);
    return timeoutFailure;
  }

  private void waitNanos(long nanos)
  {
    long millis = TimeUnit.NANOSECONDS.toMillis(nanos);
    int nanosPart = (int)(nanos - TimeUnit.MILLISECONDS.toNanos(millis));

    try
    {
      wait(millis, nanosPart);
    }
    catch (InterruptedException ex)
    {
      Thread.currentThread().interrupt();
      throw propagate(ex);
    }
  }

  private void waitForSignal()
  {
    try
    {
      wait();
    }
    catch (InterruptedException ex)
    {
      Thread.currentThread().interrupt();
      throw propagate(ex);
    }
  }

  private void failGap(Throwable cause)
  {
    if (failure != null || closed)
    {
      return;
    }

    failure = cause;
    suspended = true;
    resetGap();

    for (Entry entry : pending.values())
    {
      entry.completion.complete(cause);
    }

    notifyAll();
  }

  private void resetGap()
  {
    gapExpectedCount = -1L;
    gapStartNanos = 0L;
    gapTimeoutNanos = 0L;
    gapTimeoutMillis = -1L;
  }

  private void failAndRequestResync(Throwable cause)
  {
    failAndRequestResync(cause, null);
  }

  private void failAndRequestResync(Throwable cause, Entry failedEntry)
  {
    Consumer<Throwable> handler;
    List<Completion> completions = new ArrayList<>();
    List<BaselineAction> baselineActions = new ArrayList<>();

    synchronized (this)
    {
      executing = null;
      executingThread = null;
      draining = false;
      failure = cause;
      suspended = true;

      if (failedEntry != null)
      {
        pending.putIfAbsent(failedEntry.lockModCount, failedEntry);
      }

      for (Entry entry : pending.values())
      {
        completions.add(entry.completion);
      }

      for (List<BaselineAction> actions : pendingBaselineActions.values())
      {
        baselineActions.addAll(actions);
      }

      pendingBaselineActions.clear();
      handler = failureHandler;

      notifyAll();
    }

    for (Completion completion : completions)
    {
      completion.complete(cause);
    }

    for (BaselineAction action : baselineActions)
    {
      action.completeExceptionally(cause);
    }

    if (handler != null)
    {
      try
      {
        handler.accept(cause);
      }
      catch (Throwable handlerFailure)
      {
        if (handlerFailure != cause)
        {
          cause.addSuppressed(handlerFailure);
        }
      }
    }
  }

  private synchronized boolean hasRunningRecoveryAction()
  {
    for (RecoveryAction action : admittedRecoveryActions)
    {
      if (action.running)
      {
        return true;
      }
    }

    return false;
  }

  private static void awaitBaselineCompletion(CompletableFuture<Boolean> completion)
  {
    try
    {
      completion.get();
    }
    catch (InterruptedException ex)
    {
      Thread.currentThread().interrupt();
      throw propagate(ex);
    }
    catch (Exception ex)
    {
      Throwable cause = ex.getCause() == null ? ex : ex.getCause();
      throw propagate(cause);
    }
  }

  private static void invokeFailureHandler(Consumer<Throwable> handler, Throwable cause)
  {
    if (handler != null)
    {
      try
      {
        handler.accept(cause);
      }
      catch (Throwable handlerFailure)
      {
        throw propagate(handlerFailure);
      }
    }
  }

  private static RuntimeException propagate(Throwable cause)
  {
    if (cause instanceof Error)
    {
      throw (Error)cause;
    }

    if (cause instanceof RuntimeException)
    {
      return (RuntimeException)cause;
    }

    if (cause instanceof Exception)
    {
      return WrappedException.wrap((Exception)cause);
    }

    return new RuntimeException(cause);
  }

  /**
   * Tracks a snapshot-covered reconciliation action and its original completion through recovery and closure.
   *
   * @author Eike Stepper
   */
  private final class RecoveryAction
  {
    private final Runnable action;

    public final Completion completion;

    public boolean running;

    public RecoveryAction(Runnable action, Completion completion)
    {
      this.action = action;
      this.completion = completion;
    }

    private void run()
    {
      synchronized (LockChangeSequencer.this)
      {
        if (closed || !admittedRecoveryActions.contains(this))
        {
          return;
        }

        running = true;
      }

      Throwable actionFailure = null;

      try
      {
        action.run();
      }
      catch (Throwable ex)
      {
        actionFailure = ex;
      }

      synchronized (LockChangeSequencer.this)
      {
        running = false;
        admittedRecoveryActions.remove(this);

        if (closed)
        {
          completion.complete(failure);
        }
        else if (actionFailure == null)
        {
          completion.complete(null);
        }
        else
        {
          completion.complete(actionFailure);
          if (failure == null)
          {
            failure = actionFailure;
          }

          suspended = true;
        }

        LockChangeSequencer.this.notifyAll();
      }

      if (actionFailure != null)
      {
        throw propagate(actionFailure);
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  public static final class Completion implements InternalCDOLockChangeCompletion
  {
    private boolean done;

    private Throwable failure;

    public Completion()
    {
    }

    public synchronized void await() throws InterruptedException
    {
      while (!done)
      {
        wait();
      }

      rethrowFailure();
    }

    @Override
    public void awaitUninterruptibly()
    {
      boolean interrupted = false;

      synchronized (this)
      {
        while (!done)
        {
          try
          {
            wait();
          }
          catch (InterruptedException ex)
          {
            interrupted = true;
          }
        }

        if (interrupted)
        {
          Thread.currentThread().interrupt();
        }

        rethrowFailure();
      }

      if (interrupted)
      {
        Thread.currentThread().interrupt();
      }
    }

    public synchronized void complete(Throwable failure)
    {
      if (!done)
      {
        this.failure = failure;
        done = true;
        notifyAll();
      }
    }

    /**
     * Returns whether this completion has been resolved.
     *
     * @return {@code true} if the completion has been resolved
     */
    public synchronized boolean isDone()
    {
      return done;
    }

    private void rethrowFailure()
    {
      if (failure != null)
      {
        throw propagate(failure);
      }
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class Entry
  {
    public final long lockModCount;

    public final Runnable action;

    public final Runnable snapshotCoveredAction;

    public final Completion completion;

    public Entry(long lockModCount, Runnable action, Runnable snapshotCoveredAction, Completion completion)
    {
      this.lockModCount = lockModCount;
      this.action = action;
      this.snapshotCoveredAction = snapshotCoveredAction;
      this.completion = completion;
    }
  }

  /**
   * @author Eike Stepper
   */
  private static final class BaselineAction
  {
    public final Runnable action;

    private final CompletableFuture<Boolean> completion;

    public BaselineAction(Runnable action, CompletableFuture<Boolean> completion)
    {
      this.action = action;
      this.completion = completion;
    }

    public void complete(boolean applied)
    {
      if (completion != null)
      {
        completion.complete(applied);
      }
    }

    public void completeExceptionally(Throwable cause)
    {
      if (completion != null)
      {
        completion.completeExceptionally(cause);
      }
    }
  }

  /**
   * Describes how a query baseline action was admitted.
   *
   * @author Eike Stepper
   */
  public static enum BaselineActionResult
  {
    REJECTED, QUEUED, APPLIED
  }
}
