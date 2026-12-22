# CDO Lock Change Sequencing and Recovery Design

## 1. Purpose

Lock changes are ordered by server-assigned, session-specific lock modification counts. Responses to local operations, remote notifications, commit-related changes, and lock-state queries can arrive through different execution paths and in a different order.

The client must preserve this ordering without holding view access while waiting for preceding changes. A missing sequence entry must not leave callers waiting indefinitely by default. Recovery must restore authoritative lock state without losing mandatory non-lock updates, replaying historical lock notifications, or repeating a potentially successful server operation.

## 2. State ownership and sequencing

Each client session owns a `LockChangeSequencer` and a shared `CDOLockStateCache`. The server is authoritative for persistent lock ownership; the session cache represents the client's current knowledge of that state. Persistent lock ownership is not independently maintained in each view. Locks of objects that are still new belong to their transaction until normal commit processing transfers them to persistent state.

The sequencer maintains:

- The last applied lock modification count.
- Pending ordinary actions indexed by their positive lock modification count.
- Baseline actions associated with lock-state query or prefetch results.
- The current execution owner, original action completions, and recovery state.

If the current count is N, the next ordinary action to execute is N + 1. Baseline actions applicable at N are processed before advancing beyond N; stale query results must not overwrite newer state. An ordinary action advances the count only after successful execution. A sequencer completion records the outcome of an individual action, whereas a count wait establishes a progress condition.

Actions execute outside the sequencer monitor. Selection, execution ownership, count advancement, ordinary completion publication, and recovery admission are coordinated under that monitor. A caller may drive the drain itself; asynchronous notification paths use the existing session executor.

View and session options that are independently read use volatile publication rather than unnecessary view or session access. Setters retain synchronization where needed for compound updates and event semantics. In particular, reading the lock-notification option must not contend with a view operation that is waiting for protocol progress. No-op new-object ownership changes must not generate redundant lock deltas or notifications.

## 3. Missing-progress detection

A gap exists when a required next sequence entry is missing and a caller needs to progress beyond the current count. This includes a requested entry that has already arrived but is blocked behind a missing predecessor.

All waiters observing the same gap share its monotonic start time and captured timeout. Unrelated enqueues, wake-ups, or additional waiters do not restart the interval. Actual sequence advancement or intervening baseline execution ends the interval; a subsequent gap starts a new one.

An admitted executing action is distinct from a missing entry. The sequencer does not time out an arbitrary executing action, revoke its ownership, or forcibly interrupt it.

On expiry, the sequencer atomically records a failure, suspends ordinary sequencing, and releases affected callers with a `CDOException`. Its diagnostics include the current, expected, and requested counts and the captured timeout. Recovery is requested through the session's failure handler. Exceptions from sequenced actions can also initiate recovery.

### Configuration

The per-session option is `CDOSession.Options.getLockChangeProgressTimeout()` / `setLockChangeProgressTimeout(long)`.

| Value | Meaning |
| --- | --- |
| 60,000 | Default timeout, in milliseconds |
| 0 | Expire immediately when a required gap is detected |
| Positive | Allowed duration of an unchanged gap, in milliseconds |
| -1 | Disable missing-progress timeout detection |
| Below -1 | Invalid |

The initial value can be configured with the system property `org.eclipse.emf.cdo.LockChangeProgressTimeout`. Changing the session option affects the next gap, not an already established interval.

This is neither the timeout for acquiring a server lock nor an overall operation or recovery deadline. Detection is caller-driven: there is no watchdog or extra executor.

## 4. Authoritative snapshot recovery

Recovery reuses the lock-state snapshot mechanism and the session executor:

1. Reserve a single recovery scheduling slot in the sequencer. Concurrent failures must not schedule duplicate recovery for the same episode.
2. Obtain the session's authoritative server lock-state snapshot, including its baseline count B.
3. Before replacing the cache, wait for active ordinary and baseline mutation work and any running reconciliation work to become quiescent. Never replace the cache underneath a still-executing mutation.
4. Replace the persistent lock-state cache and install B as the current count while sequencing remains suspended.
5. Collect and execute the reconciliation actions for snapshot-covered work (counts at or below B). Retain entries above B for normal ordered execution rather than discarding them.
6. Reconcile late-arriving covered work before resuming. Callback execution takes place outside the sequencer monitor; the final admission check and resume transition are coordinated with enqueues.
7. Atomically clear the failure, release the recovery scheduling reservation, and resume ordinary sequencing. Drain remaining work from B + 1.

Releasing the recovery reservation as part of the resume transition is essential: a new failure immediately after resume must be able to schedule another recovery.

Snapshot request entry, receipt of a response, and publication of B do not individually establish completed recovery. Mandatory covered reconciliation must also have finished successfully.

If recovery cannot be scheduled, the snapshot cannot be obtained or installed, or mandatory reconciliation fails, the session is closed rather than continuing with uncertain local state.

## 5. Supersession and reconciliation

A snapshot replaces persistent lock ownership, not the entire client session or the history of application events. Every producer must therefore distinguish its normal action from any mandatory work that remains necessary after snapshot coverage.

| Producer | Snapshot-covered behavior |
| --- | --- |
| Local lock or unlock | Do not reapply the historical delta or replay its listener event. An intentional no-op callback expresses snapshot coverage. |
| Remote lock notification or lock-owner remapping | Do not replay old cache mutations or historical notifications. The snapshot contains the current persistent owners. |
| Commit-related lock changes | Do not replay historical lock deltas or events. Normal transaction processing and mandatory invalidation remain separate. |
| Commit invalidation | Perform the remaining revision, permission, timestamp, resource-path, and view invalidation work. Suppress the superseded lock-state mutation and notification. |
| Lock-state query or prefetch baseline | Do not apply a superseded result over the snapshot. A superseded baseline completion can report that it was not applied; query callers use the authoritative cache instead. A failed query retains its failure. |

An ordinary covered entry without a reconciliation action cannot simply be declared successful. A no-op reconciliation action is an explicit statement that snapshot coverage suffices for that producer. An original completion that has already failed remains failed even if its associated state is subsequently reconciled or its retained entry is executed normally above B.

Historical application notifications are not a replay log. After recovery, current server state takes precedence over delivering every old lock event. Outside snapshot supersession, lock events are delivered as part of normal sequenced processing.

For lock ownership, a missing cached state and a present state with no READ, WRITE, or OPTION owners are semantically equivalent. Cache population is not itself a lock-ownership invariant.

## 6. Operation outcomes and transaction lifecycle

A local sequencing failure is not proof of server-side failure. A lock, unlock, or durable commit may already have succeeded when its caller receives an exception. Recovery reconciles local state; it neither rolls back the server operation nor automatically repeats the request. Applications must not blindly retry a failed mutation.

Transaction callback and commit processing may need to defer lock-change waiting until the appropriate lifecycle boundary. `CDOTransactionImpl` retains both the highest pending count and every original deferred `InternalCDOLockChangeCompletion`. Registration and batch detachment are atomic; batch processing is serialized independently. The pending-state lock is released before waiting.

Advancement to the highest count does not prove that earlier deferred actions succeeded. All retained completions must be checked, even if a snapshot has advanced the count beyond them.

Normal local commit processing, including persistent ID and lock-state transfer, completes before the outer deferred wait. If that wait fails, the affected transaction is closed through its normal view lifecycle, rather than rolled back or left available for a duplicate commit. A successfully recovered session can be reused with a new transaction.

Terminal cleanup preserves the original sequencing failure as the primary exception. Secondary recovery or closure failures are suppressed where applicable without creating duplicate suppression or circular exception relationships.

## 7. Concurrency invariants

The design is governed by the following invariants:

- **Ordering:** An ordinary mutation runs in count order; a baseline mutation must not overwrite state from a later count.
- **Access:** Sequencing waits must not retain view or transaction access required by the work they await. Trivial option reads must not acquire it unnecessarily.
- **Ownership:** At most one ordinary or baseline mutation owns sequencing at a time. Suspension is not cancellation; executing work remains identifiable until it finishes.
- **Completion:** Individual completion outcomes are terminal and cannot be inferred solely from the current count. Count publication must not hide an unresolved or exceptional completion.
- **Snapshot authority:** Snapshot installation requires mutation quiescence. Covered work must not restore stale lock state, and above-baseline entries remain eligible for ordinary execution.
- **Recovery admission:** All required covered reconciliation must be accounted for before resume; closure and reconciliation failure must prevent a successful recovery transition.
- **Terminality:** Closure must resolve pending and admitted reconciliation completions, including work collected but not yet started. A reconciliation finishing after closure has won the state transition must not publish success instead of the terminal failure.
- **Single flight:** Recovery reservation and release are sequencer-owned. Recovery release and resume are atomic with respect to a new failure.
- **Deferred work:** Preserve count/completion associations atomically and serialize detached batches without holding their registration lock during waits.

## 8. Executor responsibility and limits

The session executor and Net4j transport require enough capacity for notification, response, and recovery progress. Sizing and configuring that executor remain the application developer's responsibility. The progress timeout cannot repair arbitrary executor starvation or an indefinitely blocked executing callback.

Applications can configure the Net4j executor factory through their managed container or supply the default factory description through the system property `org.eclipse.net4j.util.concurrent.ExecutorServiceFactory.description`. For example, `net4j:10:64:60` selects a core size of 10, maximum size of 64, and a 60-second keep-alive. This is an illustration of the configuration format, not a recommended pool size.

The design provides bounded detection of missing progress for active callers when detection is enabled, followed by an attempt at safe recovery. It does not promise bounded completion of arbitrary operations, guaranteed recovery under executor starvation, or exact historical notification replay.

## 9. Implementation structure

- `LockChangeSequencer`: ordering, baseline coordination, completions, gap detection, recovery admission and terminality.
- `CDOSessionImpl` and `CDOSession.Options`: configuration, lifecycle, snapshot scheduling and installation, producer integration.
- `CDOViewImpl` and `CDOLockStateCache`: client lock operations, authoritative persistent state and query handling.
- `CDOTransactionImpl` and `InternalCDOLockChangeCompletion`: deferred results and transaction lifecycle.
- `CDOExceptionUtil`: preservation of primary failures during cleanup.
