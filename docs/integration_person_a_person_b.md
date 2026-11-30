# Person A / Person B integration

## Branches and safety

- Target: `master` (`origin/HEAD` points to `origin/master`).
- Original local target: `e2cca01d06b8a7a228912c656e08248c54bec2c5`.
- Latest target used: `origin/master` at `bc66b10cd03ae96c29633fa18785b2ce112971d8`.
- Person A: `0d1fe620eaf4c3bc71742d8370f6a2dd82d568cd`.
- Person B: `e9f89232e940f4660eb366e2b33ecdbb4631be1e`.
- Integration branch: `integration/person-a-person-b-20261130`.
- Backups: `backup/master-before-integration-20261130` and `backup/master-latest-before-integration-20261130`.
- Integration worktree: `/tmp/repair-audit-integration-20261130`.
- Neither developer branch was rewritten. The original Person B worktree was not checked out or edited by the integration commands; user/IDE changes there were preserved.

The local target was five commits behind origin/master with no local-only commits. Person A's application implementation was already present in origin/master; the subsequent Person A commit changed only two IDE metadata files. Person A was merged to preserve ancestry; those machine-specific metadata changes were excluded from the final target diff. Person B's three subsequent implementation commits were then merged.

## Textual conflicts resolved

| File | Resolution |
| --- | --- |
| `app/src/main/java/com/alpha/repairaudit/core/model/Enums.kt` | Retained A's screen/keyguard types and compatibility KDoc and B's TargetAccessCoverage enum. |
| `app/src/main/java/com/alpha/repairaudit/core/model/FileScanItem.kt` | Retained relativePath, isTrashed and location, with nullable trailing defaults. |
| `app/src/main/java/com/alpha/repairaudit/data/local/mapper/EntityMappers.kt` | Round-trips all three fields; absent legacy JSON keys remain null; access coverage and session metadata mappings remain intact. |
| `app/src/main/java/com/alpha/repairaudit/core/analysis/FileComparisonEngine.kt` | Retained conservative provider identity handling and per-target coverage guards. Production session comparisons use B's provider-aware engine with the frozen target configuration. |
| `app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt` | Combined A's baseline capture, session runner and scheduling with B's deferred activation and baseline retry. Enforced the final complete-baseline-only policy. |
| `app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt` | Retained checkpoints, standby runs/settings, completion/integrity support, and mirrored the strict baseline policy. |
| `app/src/main/AndroidManifest.xml` | Combined permissions; retained backup disabled; selected one idempotent boot/package-replacement recovery receiver, not exported. |
| `app/schemas/com.alpha.repairaudit.data.local.AppDatabase/1.json` | Regenerated from the combined Room entities rather than choosing either generated schema. |
| `docs/decisions.md` | Retained decision history, superseded partial-baseline activation, and documented shared wiring and completion. |

The paths above identify the exact files reviewed during conflict resolution.

## Functional integration

- A's checkpointed UsageStats collection, scope-specific deterministic IDs, foreground duration calculation, measured standby runs, strict standby retention, session runner, baseline capture, capability probes, debug diagnostics, evidence journal and Keystore integrity chain remain available.
- B's SAF/MediaStore enumeration, streaming hashes, incremental periodic scanning, provider-aware comparison, artifact/duplicate classification, PIN authentication, lifecycle locking/reset, permission flows, Compose navigation/screens, report assembly and local PDF/JSON export remain available.
- AppContainer and MonitoringServices share the same Room database, repositories and operating-mode/settings DataStore. The actual LocalFileScanExecutor is installed automatically; workers do not use the unavailable-scanner placeholder.
- UI status and background execution refer to the same unique WorkManager jobs. Legacy job names are cancelled during reconciliation. Collection and periodic scanning stop for non-active sessions and require a complete baseline.
- B's recovery facade retains process/boot deduplication. Package replacement is processed as application recovery rather than an invented reboot.
- The UI completion coordinator uses A's immutable report-summary/completion and sealing flow. Seal failures and unavailable signatures are surfaced separately without undoing successful report/session completion.
- Screen/keyguard events reach the timeline, and device shutdown/startup event types 26/27 are retained as system events. Values were checked against the installed API 37.0 android.jar using javap.
- Public USB power samples are retained through the shared runners; they have no event timestamp and unchanged samples are deduplicated. The hidden USB_STATE diagnostics remain debug-only and in memory.
- Restricted target access is retained in scan coverage and named in report limitations. Incomplete coverage never produces stored REMOVED findings.

## Final baseline policy

D-027's former owner-confirmed partial activation is superseded. A partial, failed or unavailable baseline leaves the session PREPARING and leaves the prior operating mode/schedules in effect. Confirmation authorizes retry/reconciliation only. READY/ACTIVE require isCompleteSelectedScope.

The legacy acceptance endpoint always rejects activation. The legacy nullable acceptance timestamp remains readable for historical records, but repositories reject introducing a new acceptance value; existing values remain immutable. Resume and worker paths also require a complete baseline. Tests for historical reports remain separate from tests for new activation.

## Validation

Linux wrapper commands were used in place of the Windows .bat equivalents.

| Command | Exit | Result |
| --- | --- | --- |
| `./gradlew test` | 0 | 679 tests, 0 failures, 0 errors, 0 skipped, across 90 classes. |
| `./gradlew lint` | 0 | Debug lint: 0 errors, 67 warnings. |
| `./gradlew lintRelease assembleDebug assembleDebugAndroidTest assembleRelease :app:verifyRoomSchemaExport` | 0 | Release lint, debug APK, instrumentation APK, optimized release APK and schema check passed. Release lint: 0 errors, 67 warnings. |
| `./gradlew :app:help --task testReleaseUnitTest` | 1 | This configuration does not provide a testReleaseUnitTest task; test executed the available debug unit suite. |
| `ANDROID_SERIAL=emulator-5580 ./gradlew connectedDebugAndroidTest -Pandroid.injected.device.serial=emulator-5580` | 0 | 28 tests passed, 0 failures/errors/skipped, on API 37 / Android 17. |
| `git diff --cached --check` | 0 | Reviewed staged patch has no whitespace errors. |

Intermediate failures were corrected and rerun: the timeline's exhaustive enum mapping, obsolete partial-activation/scheduling expectations, missing coverage findings for empty unavailable targets, and test wiring. Lint initially encountered internal Kotlin analysis errors while the relevant sources were being edited; the stable-source rerun passed. The first instrumentation run passed 26 of 28 tests. Two fixtures were corrected to seed historical metadata directly instead of attempting prohibited new acceptance writes; the rerun passed all 28. No test was removed to make the suite pass.

New regression coverage includes shared UI/background wiring and scanner identity, canonical job names, public USB samples, complete-baseline worker guards, restricted report coverage, and UI completion preserving summary/seal results.

Room remains version 1. The regenerated schema contains 26 tables, including collector_checkpoints, standby_runs, evidence_chain, signed_heads and baseline_receipts. It retains the legacy session acceptance column and relativePath inventory column. No migration or destructive fallback was added.

The final gate, `./gradlew test lint lintRelease assembleDebug assembleDebugAndroidTest assembleRelease :app:verifyRoomSchemaExport`, also completed successfully (48 seconds). The tested code was unchanged during finalization on 1 December 2026.

The first emulator configuration terminated with SIGSEGV before tests. A read-only, headless fallback with SwiftShader and Vulkan disabled booted and ran the full suite, using [Android's emulator troubleshooting guidance](https://developer.android.com/studio/run/emulator-troubleshooting). No SDK installation, AVD wipe or persistent AVD configuration edit was performed.

## Review and remaining limitations

- Generated compiler error logs were excluded and .kotlin is ignored. Build outputs, local.properties and keystores are not staged. Intentional schema export and B's documentation screenshots are retained.
- No tracked file was deleted relative to the latest target. The obsolete duplicate UsageStats collector was consolidated into the shared collection pipeline rather than retained as a competing production implementation.
- The final diff introduces no IDE configuration changes. A scan for common private-key and access-token patterns found no matches; this is not an exhaustive secrets audit.
- Release output is unsigned; no release signing configuration was introduced.
- Room v1 was edited in place under D-004. Older installed development builds must be uninstalled.
- Physical-device Usage Access, Doze/OEM scheduling, USB and provider behavior remain unverified.
