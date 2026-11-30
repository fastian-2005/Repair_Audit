# Member B handoff

## UI entry point and call order

Use `MonitoringServices.get(context).sessionFlow` (`RepairSessionFlow`) as the UI-facing orchestration entry point. The required lifecycle is:

1. `start(request)`.
2. If the returned session is `PREPARING`, either call `acceptPartialBaseline(sessionId, ownerConfirmed)` to accept the partial baseline, or `continuePartialBaseline(sessionId, ownerConfirmed)` to retry it. Both require explicit owner confirmation.
3. Call `end(sessionId)`. If the final scan fails, the session remains `AWAITING_FINAL_SCAN`; call `end(sessionId)` again to retry.
4. Call `complete(sessionId)` after `end` succeeds.
5. Optionally call `verify(sessionId)` and present its typed result.

`FlowResult.command` is the authoritative command result. `MonitoringCommandResult.Rejected` is an expected refusal; unexpected failures throw. `baselineReceiptIssued` is `null` when the command was rejected or did not make the session ACTIVE, `true` when the receipt was issued, and `false` when receipt issuance failed. A false receipt result does not undo a successful start; show `receiptMessage` as a non-blocking integrity warning. `sealSession` retries a missing receipt.

`CompleteFlowResult.Completed` means report/session completion succeeded; its `seal` can still be `SealResult.Rejected` and must be shown as an integrity-seal failure, not as a failed session. `Rejected` means completion was refused. `NeedsRecovery` means completion had committed but recovery could not restore the operating mode; surface the message and do not claim normal completion. Signing can be `UNAVAILABLE` while the chain remains saved. `ChainVerification.Valid` distinguishes `VALID`, `NOT_SIGNED`, and `UNAVAILABLE` signatures; `Invalid` includes typed failures. Verification of signatures requires the device that owns the Keystore key (D-035).

## Interfaces and observations

- `MonitoringController`: lower-level mode/session commands plus `observeModeState()`, `observeMonitoringHealth(scope)`, and `observeMonitoringGaps(scope)`. The UI should prefer `RepairSessionFlow` for the flow above.
- `SessionRepository`: `observeSession`, `observeSessions`, and `observeCurrentSession`.
- `FileInventoryRepository`: `observeScanTargets`, `observeScans(sessionId)`, and `observeFindings(sessionId)`.
- `AppActivityRepository`: `observeEvents(scope, range)` and `observeWatchedApps`.
- `UsbObservationRepository`: `observeObservations(scope, range)`.
- `EvidenceRepository`: `observeEvidence`, `observeMonitoringHealth`, and `observeMonitoringGaps`.
- `ReportDataProvider`: `observeReportData(sessionId)`.

The observation APIs return Kotlin `Flow`s. Scope session data with `RecordScope.Session(sessionId)`; standby records are not part of a repair-session journal.

## File scanner integration

Install Member B's implementation on the shared service before starting sessions:

```kotlin
MonitoringServices.get(context).fileScanExecutor = memberBFileScanExecutor
```

`MonitoringServices.fileScanExecutor` currently defaults to `UnavailableFileScanExecutor`; no Member B implementation was present in the inspected source tree. The executor must be idempotent by `scanRunId`, persist terminal results through `FileInventoryRepository.saveScanResult`, and never claim who performed an action or when it happened. The app/controller owns session scope and only consumes the persisted scan result.

## Debug fakes and pending contracts

Use `FakeDependencyGraph.create { nowEpochMillis }` from the debug source set. Its `sessionFlow` is a `FakeRepairSessionFlow` backed by shared fake repositories, `FakeMonitoringController`, fake completion, integrity fakes, and a fake signer. Debug fakes must not be referenced from `app/src/main`.

Pending Member B review: D-006 (`AppActivityType` additions), D-007 (`FileScanItem` fields), D-027 (partial-baseline contract), D-031 (`SessionCompletion` boundary), and `RepairSessionFlow`.
