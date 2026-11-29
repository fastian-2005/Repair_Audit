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
