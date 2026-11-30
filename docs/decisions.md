## D-001 File scan persistence
FileScanExecutor (Member B) persists its own result through FileInventoryRepository.saveScanResult. Member A's scheduler/controller only calls execute() and reads the returned FileScanResult. Decided by Member A; Member B to confirm in review.

## D-002 Standby interval
The Lightweight Standby collection interval is a user/developer setting stored in DataStore, defaulting to 30 minutes, never below the WorkManager minimum of 15 minutes. The final default will be chosen after measuring 15, 30 and 60 minutes on real phones.

## D-003 Full-session retention
The app never auto-deletes Full-session records in V1. Only Lightweight Standby records are removed by the 3-day cleanup. Any manual delete/export feature is a later decision.

## D-004 Room schema edited in place
Database stays at version 1 until the first build whose data must be kept. Schema export is enabled (app/schemas). Devices running older builds must uninstall the app.
## D-005 New contracts
CollectorCheckpointRepository, StandbyRunRepository, StandbySettingsRepository (default 30 min, minimum 15). Checkpoints are cursors, not evidence, and are not removed by the 3-day cleanup; standby runs are standby records and are.
## D-006 AppActivityType additions
SCREEN_INTERACTIVE, SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, KEYGUARD_HIDDEN added. Pending Member B review.
## D-007 FileScanItem additions
relativePath (String?) and isTrashed (Boolean?) added as optional trailing fields. Pending Member B confirmation that the scanner fills them.

## D-008 UsageStats collector rules
Standby has no backfill: the first standby run only sets the checkpoint to now. A session starts at the session start time and never reads earlier events. Each run re-queries 2 minutes before the checkpoint; duplicates are removed by deterministic ids that include the scope. A run without Usage Access advances nothing and records INTERRUPTED health. Screen/keyguard events (platform types 15-18) are collected regardless of the watchlist.
## D-009 Manifest permission
PACKAGE_USAGE_STATS declared (Usage Access is still granted manually by the owner in Settings). No <queries> added; app labels are unresolved (null) unless already known from the watchlist.

## D-010 Standby worker
One unique periodic WorkManager job ("standby-collection", policy UPDATE, interval from StandbySettings, minimum 15 min). Each run is recorded as a StandbyRun; scheduledAt is an approximation (previous start + interval). A run later than one full interval records a SYSTEM_DELAYED_WORK ESTIMATED gap. Failures are recorded as FAILED runs and the job returns success so the next period retries. CPU/memory are process-wide samples, not a true peak.
## D-011 Scheduler mirrors mode
The controller starts/updates the standby job only in LIGHTWEIGHT_STANDBY and cancels it in every other mode; it is re-synchronised after every mode change and in recover().
## D-012 Recovery gaps
A reboot in standby records one ESTIMATED REBOOT_DETECTED gap from the last standby run to now; a plain process restart records no gap.
## D-013 Boot receiver
RECEIVE_BOOT_COMPLETED declared; BootReceiver (not exported) calls recover(BOOT). WorkManager itself reschedules periodic work after reboot.
## D-014 MonitoringServices
A lazily built service holder reuses the application's single Room database. Member B's FileScanExecutor is installed through MonitoringServices.fileScanExecutor at integration (Step 9); until then scans fail with an explicit error. Capability checks still use the default UNAVAILABLE probe until Step 4.

## D-015 Backup disabled
android:allowBackup is false so the evidence database and Keystore-bound data are not uploaded to cloud backup (V1 has no cloud). Member B to be told: this is a one-attribute manifest edit.
## D-016 Real capability probe
Capability checks now use PlatformCapabilityProbe (supersedes the "default UNAVAILABLE probe" note in D-014). FOREGROUND_SERVICE_START stays UNAVAILABLE (no foreground service in V1, decision Q3 open). Both USB capabilities stay UNAVAILABLE until real-device diagnostics show repeatable behaviour. SAF/MediaStore checks resolve targets through FileInventoryRepository.getScanTargets(), so Member B must save the selected targets before starting a session. Media permissions are not declared in the manifest yet; the probe reports NOT_DECLARED until Member B adds them.
## D-017 MediaStore.Files
MEDIASTORE_FILES is unsupported in V1 and reported as UNSUPPORTED; the enum value is kept.
## D-018 Session baseline capture
SessionBaselineCapturer saves the device observation and initial permission snapshot idempotently. The controller does not call it yet (Step 5). Package labels remain unresolved: no <queries> (decision N4 still open).
## D-019 USB diagnostics
USB_STATE is a hidden broadcast, registered dynamically only, delivery device-dependent. Observations carry no event time and sticky initial values are marked. The debug-only RA Diagnostics screen keeps USB observations in memory only and never claims a file transfer.

## D-020 Full-session scheduling
Full-session work uses two unique periodic WorkManager jobs ("session-collection" every 15 minutes, "session-periodic-scan" every max(configured, 15) minutes). No foreground service in V1. The scheduler mirrors the mode and the ACTIVE session status; INTERRUPTED, AWAITING_FINAL_SCAN and every non-FULL mode cancel the session jobs. WorkManager timing is best-effort and not verified on a device.

## D-021 Collection catch-up
Because UsageStats events are retained by the system for a limited time (not verified on devices), the end-of-session flow runs one catch-up collection before the final scan. Missed worker runs do not by themselves create a gap record.

## D-022 Final scan retry
endFullRepairSession no longer holds the controller lock during the final scan. A failed or killed final scan leaves the session AWAITING_FINAL_SCAN with an INTERRUPTED FILE_SCAN health record; the owner retries by calling endFullRepairSession again. recover() never starts a scan. The scanner must be idempotent by scan run id.

## D-023 Comparison trigger
SessionRunner compares every terminal PERIODIC/FINAL scan with the baseline and saves findings (deterministic ids). Findings are OBSERVED/INFERRED per FileComparisonEngine; REMOVED is never produced from incomplete scans.

## D-024 Deferred to Step 5b
Partial-baseline acceptance (needs a contract change and Member B agreement), owner resume from INTERRUPTED, report summary generation and session completion.

## D-025
Null periodicScanIntervalMinutes means no periodic scans; only the collection job runs.

## D-026
Final scan retry: a COMPLETED or PARTIAL final run is reused; a FAILED or CANCELLED final run is replaced by a new final-retry run. Only COMPLETED or PARTIAL scans are compared.

## D-027 Complete-baseline activation (final owner decision)
Incomplete baselines never activate monitoring, including after owner confirmation. A session stays PREPARING and the previous operating mode and schedules remain in effect until a complete baseline covers every frozen selected target. Owner confirmation authorizes retry or reconciliation only. This supersedes the former partial-baseline activation decision. The legacy acceptance field remains readable for historical evidence; no new acceptance value may be stored. The legacy acceptance command rejects activation.
## D-028 Resume
resumeInterruptedSession is owner-initiated; recover() never resumes. Gaps stay as recorded; nothing is reconstructed.
## D-029 Comparison guard
ADDED/REMOVED/MODIFIED/MOVED findings are kept only for targets COMPLETE in both runs; DUPLICATE only for targets COMPLETE in the comparison run; UNAVAILABLE findings are always kept; REMOVED is never saved when either run is incomplete. Historical reports with legacy partial-baseline acceptance remain PARTIAL and name uncovered targets. New monitoring never starts on a partial baseline (D-027).

## D-030 Report summary
ReportSummaryBuilder is pure and deterministic. Coverage is complete only when baseline and final scan are both complete and the owner did not accept a partial baseline. fileChangeCount counts final-scan findings (excluding UNAVAILABLE); periodic findings stay in the timeline. evidenceCounts count source records (app activity, USB, final-scan findings), not journal records; the evidence journal is Step 7. Limitations are fixed wording and never attribute actions to a person.
## D-031 Session completion
SessionCompletion (new contract, pending Member B review) builds/saves the summary (reused if it exists) and completes the session via finalizeAfterReport. It loads no file items. A failure after the summary is saved but before session completion is committed is recovered by calling it again. Failures after the session is committed as COMPLETED require controller.recover().
## D-032 Partial-run removals
While either scan is incomplete, file removals are not reported at all; the report states this. Pending: whether the UI should show an explicit "removals not assessed" notice.

## D-033 Evidence journal
Evidence journal records are derived only from stored session source records. IDs are deterministic, records are ordered by event time, collection time, and ID, and standby records are excluded from repair-session journals. UsageStats records only foreground app activity; USB observations do not claim file transfer; file findings remain INFERRED.

## D-034 Integrity chain
Integrity entries are stored in a separate per-session chain table. Serialization is versioned as v1 and uses length-prefixed canonical UTF-8 bytes with fixed field ordering and sorted map keys. Chain entries are append-only and standby cleanup never deletes them. A session is sealed once; evidence created after its first seal is not chained.

## D-035 Local signing limits
Evidence chain heads are signed with ECDSA P-256 through Android Keystore. Local hashing and signing cannot prevent deletion of the entire store by someone controlling the device. Keystore keys do not survive uninstall or restore. Signature verification requires the device that holds the Keystore key.

## D-036 RepairSessionFlow
`RepairSessionFlow` is the UI-facing orchestration contract only; it adds no business rules. Baseline receipt failures do not fail a successful start and are retried by `sealSession`. A failure after completion commits but before mode restoration is handled by `recover(MANUAL)`; `NeedsRecovery` is returned only if the session mode remains unrestored.

## D-037 Integration boundaries
Member B installs the `FileScanExecutor` through `MonitoringServices.fileScanExecutor`. Member A does not edit `monitoring/files` or implement the scanner. The executor remains responsible for idempotent persistence through `FileInventoryRepository.saveScanResult`.

## D-038 Open items
UI wording for partial coverage and “removals not assessed” remains open from D-032. Whether the UI presents `verify()` to the owner is undecided. Export and signing of PDF/JSON reports are not implemented.

## D-039 Branch integration
Person A's checkpointed collection, measured standby runs, retention, session runner and integrity pipeline share Person B's application container, Room database, persisted operating mode, SAF/MediaStore scanner, authentication and UI. The scheduling facade observes and updates the same unique jobs; legacy job names are cancelled during reconciliation. Boot recovery is handled once through the idempotent recovery manager, including application updates.

## D-040 Unified reports
The UI completion coordinator uses the immutable ReportSummaryBuilder/SessionCompletion pipeline and seals the evidence chain. Person B's report assembler, timeline, JSON/PDF export and local verification continue to use the same stored records. Partial final scans remain partial; removals are suppressed for incomplete or restricted coverage.

## D-041 Retained platform events and USB power samples
The canonical collector retains device shutdown/startup UsageStats events (platform types 26/27, verified against the installed API 37 SDK) as OTHER system events, alongside screen/keyguard events. Public USB power samples are retained through the shared runners with null event time; unchanged samples do not create duplicate observations. Hidden USB_STATE diagnostics remain debug-only and in memory.

## D-042 Completion integrity status
UI completion uses the shared summary and sealing flow. A rejected seal or unavailable signature is surfaced separately while the successfully completed session and report stay saved. An operating-mode recovery failure is surfaced as an explicit refusal requiring recovery, without claiming ordinary completion.
