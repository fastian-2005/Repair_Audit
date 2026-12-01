# Package monitoring

The package monitor captures a visible-package baseline during session preparation, before monitoring activates, and a final snapshot when the owner ends the session. Both snapshots are immutable and session-scoped. Legacy sessions without a baseline have unavailable inventory comparison coverage. Events are stored atomically with evidence references through RoomPackageChangeRepository.

Room version 2 adds package_change_events and package_inventory_snapshots. PACKAGE_MIGRATION_1_2 creates only these tables and indexes; no existing table or version 1 schema is rewritten.

PACKAGE_REMOVED with EXTRA_REPLACING is ignored; replacing PACKAGE_ADDED and PACKAGE_REPLACED represent updates. Persisted package state suppresses duplicate update notifications. A real removal followed by a non-replacing addition remains two events. PACKAGE_CHANGED records observable application/component enabled settings. Component inventory includes declared activities, receivers, services and providers, including disabled components.

The manifest receiver is supplemented by a process-lifetime receiver because Android 8+ restricts manifest implicit broadcasts. Both use the same monitor/repository and deduplication. Delivery while force-stopped or the process is unavailable is not guaranteed. A final comparison replays observed events over the baseline to avoid adding duplicate inferred findings. Inferred changes have eventAtEpochMillis=null and unknown event time; collection times are Long epoch milliseconds. Broadcast timestamps describe receipt time, not exact installer operation time.

QUERY_ALL_PACKAGES is declared for the core broad repair audit inventory. On Android 11+ without broad visibility, snapshots report LIMITED; SecurityException reports UNAVAILABLE. Broad visibility is limited to the current Android user/profile and queryable installed packages; it does not prove device-wide completeness. Private/work profiles, OEM behavior, concurrent installs and package-manager races remain limitations. An absence under limited visibility is not treated as an uninstall.

Google Play treats installed-app inventory as personal/sensitive data. Broad visibility is restricted to qualifying core functionality, requires a Play Console permission declaration and review, and cannot be used when scoped queries suffice. Eligibility of this repair audit app is not guaranteed. Before Play distribution, justify eligibility or remove this permission and retain explicitly limited coverage. No inventory is uploaded by this implementation.

Sources:
- https://developer.android.com/training/package-visibility
- https://developer.android.com/training/package-visibility/declaring
- https://support.google.com/googleplay/android-developer/answer/10158779

No arbitrary app-internal data modification or guaranteed APK tampering detection is provided. An observable update is a package update, and an enabled-state change is a component configuration change. Inventories cannot reconstruct a transient install/uninstall leaving no final difference, prove who performed a change, or recover an exact event time. A changed first-install timestamp is reported as an inferred installation/reinstallation.

Device checks still required: install/remove/update with replacement flags, disable/enable application and components, restart/force-stop during changes, end-session recovery, Android 8+ delivery restrictions, API 30+ visibility with/without broad permission, and work/private profiles. Real-device behavior is not verified on a device.

## Exact implementation file manifest

All paths are relative to the repository root. The pre-existing .idea/gradle.xml modification is preserved and is not part of this implementation. Version 1 schema and Gradle settings/dependencies are unchanged. MainActivity.kt wiring was applied after the user's explicit file-specific approval.

```text
app/schemas/com.alpha.repairaudit.data.local.AppDatabase/2.json
app/src/androidTest/java/com/alpha/repairaudit/database/PackagePersistenceTest.kt
app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt
app/src/main/AndroidManifest.xml
app/src/main/java/com/alpha/repairaudit/MainActivity.kt
app/src/main/java/com/alpha/repairaudit/RepairAuditApplication.kt
app/src/main/java/com/alpha/repairaudit/core/analysis/ReportSummaryBuilder.kt
app/src/main/java/com/alpha/repairaudit/core/model/Enums.kt
app/src/main/java/com/alpha/repairaudit/core/model/EvidenceRecord.kt
app/src/main/java/com/alpha/repairaudit/core/model/PackageModels.kt
app/src/main/java/com/alpha/repairaudit/core/model/ReportModels.kt
app/src/main/java/com/alpha/repairaudit/core/repository/PackageChangeRepository.kt
app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt
app/src/main/java/com/alpha/repairaudit/data/local/PackageMigration.kt
app/src/main/java/com/alpha/repairaudit/data/local/dao/PackageDao.kt
app/src/main/java/com/alpha/repairaudit/data/local/entity/PackageEntities.kt
app/src/main/java/com/alpha/repairaudit/data/local/mapper/PackageMappers.kt
app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt
app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt
app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomPackageChangeRepository.kt
app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomReportDataProvider.kt
app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt
app/src/main/java/com/alpha/repairaudit/monitoring/background/IntegrityService.kt
app/src/main/java/com/alpha/repairaudit/monitoring/background/MonitoringServices.kt
app/src/main/java/com/alpha/repairaudit/monitoring/background/SessionCompletionService.kt
app/src/main/java/com/alpha/repairaudit/monitoring/packages/AndroidPackageInventorySource.kt
app/src/main/java/com/alpha/repairaudit/monitoring/packages/PackageChangeEngine.kt
app/src/main/java/com/alpha/repairaudit/monitoring/packages/PackageChangeReceiver.kt
app/src/main/java/com/alpha/repairaudit/monitoring/packages/PackageMonitor.kt
app/src/main/java/com/alpha/repairaudit/reporting/AuditReportAssembler.kt
app/src/main/java/com/alpha/repairaudit/reporting/AuditReportModels.kt
app/src/main/java/com/alpha/repairaudit/reporting/AuditReportSerializer.kt
app/src/main/java/com/alpha/repairaudit/ui/timeline/ActivityTimelineScreen.kt
app/src/main/java/com/alpha/repairaudit/ui/timeline/ActivityTimelineViewModel.kt
app/src/test/java/com/alpha/repairaudit/monitoring/packages/PackageMigrationTest.kt
app/src/test/java/com/alpha/repairaudit/monitoring/packages/PackageMonitoringTest.kt
docs/package-monitoring.md
```

## Validation

- Full JVM/Robolectric suite: 686 tests, 0 failures, 0 skipped. New package tests use Robolectric API 34.
- Historical schema migration test: passed. It creates the actual exported v1 tables/indexes, preserves an existing watched-app row, opens through the v1-to-v2 migration (Room validates the entire resulting schema), persists idempotent package events/evidence, and reopens the database.
- Debug APK: assembleDebug passed.
- Instrumentation APK: assembleDebugAndroidTest passed.
- verifyRoomSchemaExport passed (the existing task verifies historical v1 export; KSP additionally generated v2).
- lintDebug completed successfully and generated app/build/reports/lint-results-debug.html. The final combined lint/instrumentation command exits 1 solely because connected instrumentation has no device.
- connectedDebugAndroidTest was attempted, but executed no device tests: DeviceException: No connected devices! The new PackagePersistenceTest is compiled in the instrumentation APK and still needs execution on an emulator/device.
- Earlier validation attempts were superseded: initial Kotlin compilation required the new enum cases in debug fakes; a PowerShell argument quoting error was corrected; unconditional package limitations broke existing summary assertions and were made conditional; the migration test helper was corrected for absent index arrays; new Robolectric tests were aligned with the existing API 34 configuration. The final full suite passed.
- Initial offline lint/instrumentation attempts lacked cached tooling; an online retry obtained the required tooling, and the final offline lint run completed. One combined online run reached its 180-second command timeout before reporting.
- Final validation command: gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:verifyRoomSchemaExport -Pkotlin.incremental=false --offline --no-configuration-cache --continue
- Final lint/device attempt: gradlew.bat :app:lintDebug :app:connectedDebugAndroidTest --offline --no-configuration-cache --continue
- Implementation scope deviations: none. Validation limitation: instrumentation did not execute because no device was connected.
- Open questions: no implementation questions; Google Play eligibility for broad package visibility requires publisher review before release.
- No commit or push was performed. Feature branch HEAD and Version_2 remain at 4ed35ec.
- git diff --check passed; Git emitted only existing line-ending normalization notices.
