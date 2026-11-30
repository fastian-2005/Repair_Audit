# Merge checklist

## Conflict-prone integration points

- `AndroidManifest.xml`: merge permissions, receivers, and application attributes deliberately; do not overwrite either branch wholesale.
- `RepairAuditApplication` / `AppContainer`: keep the single application database and ensure the production `MonitoringServices` uses the same container.
- `MainActivity`: integrate UI navigation without duplicating session state transitions; call `RepairSessionFlow`.
- Room entities, DAOs, `AppDatabase`, and `app/schemas/.../1.json`: reconcile schema changes, regenerate schema output with the project toolchain, and never hand-merge generated JSON. The app currently uses an in-place schema; uninstall older installs as required.
- Shared `core/model` and `core/repository` contracts: compare fields, enum values, nullability, and method signatures with Member B before merging. Prior step contract files include:
  - Steps 1–4/8: `CollectionModels.kt`, `Enums.kt`, `FileScanItem.kt`, `CollectorCheckpointRepository.kt`, `StandbyRunRepository.kt`, `StandbySettingsRepository.kt`.
  - Steps 5/7: `RepairSession.kt`, `IntegrityModels.kt`, `MonitoringController.kt`, `SessionCompletion.kt`, `IntegrityChainRepository.kt`.
  - Step 9: `RepairSessionFlow.kt`.
- Scanner integration: Member B installs the implementation through `MonitoringServices.fileScanExecutor`; Member A has not added a scanner.

## Before merging

- Review D-006, D-007, D-027, D-031, and `RepairSessionFlow` with Member B; preserve documented nullability and lifecycle semantics.
- Keep `EvidenceRepository.saveEvidence` session-journal writes inside `IntegrityService`; verify records created after a seal are not mistakenly expected in its immutable chain.
- Install the scanner before session use and confirm it persists each terminal result idempotently by scan-run ID.
- Uninstall old app installs after any schema change.

## Verification after merge

Run from the repository root:

```sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew assembleDebugAndroidTest
./gradlew assembleRelease
```

Then run device checks in `device_test_checklist.md`. Gradle success does not verify WorkManager timing, Keystore persistence, Usage Access, reboot recovery, SAF providers, or OEM battery behavior on hardware.
