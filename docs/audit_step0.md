# Step 0 repository audit

Audit date: 2026-11-28. Repository: `/home/hafiz-m-ibrahim/AndroidStudioProjects/Repair_Audit`. Source references describe the files after the source-set rename. Links are relative to this report. An absent directory or configuration has no source line to cite.

## 1. Build results

All three requested commands were attempted, sequentially and in the requested order, from the repository root. Each exited before Gradle started. Each produced one output line, so the excerpts below contain the entire output rather than approximately 30 lines.

| Order | Exact command | Exit status | Result |
| --- | --- | --- | --- |
| 1 | `./gradlew assembleDebug` | 126 | Shell execution failed; debug APK not built. |
| 2 | `./gradlew testDebugUnitTest` | 126 | Shell execution failed; unit tests not executed. |
| 3 | `./gradlew assembleDebugAndroidTest` | 126 | Shell execution failed; instrumentation test APK not compiled. |

Command: `./gradlew assembleDebug`. Exit status: **126**. Stdout: empty. Stderr (all output):

```text
/bin/bash: line 1: ./gradlew: Permission denied
```

Command: `./gradlew testDebugUnitTest`. Exit status: **126**. Stdout: empty. Stderr (all output):

```text
/bin/bash: line 1: ./gradlew: Permission denied
```

Command: `./gradlew assembleDebugAndroidTest`. Exit status: **126**. Stdout: empty. Stderr (all output):

```text
/bin/bash: line 1: ./gradlew: Permission denied
```

`git ls-files --stage -- gradlew` exited 0 and reported mode `100644` for `gradlew`. No wrapper permission change or alternate build invocation was made. The failures are not path-reference failures caused by the rename. No compilation or test result is available.

The IDE listed an Android SDK at `/home/hafiz-m-ibrahim/Android/Sdk`, including `platforms/android-37.0/` and `build-tools/36.0.0/`. `printenv ANDROID_HOME ANDROID_SDK_ROOT JAVA_HOME` exited 1 and printed `/home/hafiz-m-ibrahim/Android/Sdk`; the combined output did not identify which requested variable was set. SDK/toolchain usability and network availability were not established because Gradle did not start. Nothing was installed.

`connectedAndroidTest` was not run. No device interaction or standalone verification script was run. Real-device behaviour is **not verified on a device**.

Source-set rename commands (both exited 0):

```sh
git mv app/src/Debug app/src/debug_tmp
git mv app/src/debug_tmp app/src/debug
```

`git status --short` immediately after the rename showed seven renames plus the pre-existing `.idea/gradle.xml` modification. There were no other new changes at that point:

```text
 M .idea/gradle.xml
R  app/src/Debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt -> app/src/debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt
R  app/src/Debug/java/com/alpha/repairaudit/di/FakeDependencyGraph.kt -> app/src/debug/java/com/alpha/repairaudit/di/FakeDependencyGraph.kt
R  app/src/Debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt -> app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt
R  app/src/Debug/java/com/alpha/repairaudit/fake/FakeStore.kt -> app/src/debug/java/com/alpha/repairaudit/fake/FakeStore.kt
R  app/src/Debug/java/com/alpha/repairaudit/fixtures/LargeInventoryFactory.kt -> app/src/debug/java/com/alpha/repairaudit/fixtures/LargeInventoryFactory.kt
R  app/src/Debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt -> app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt
R  app/src/Debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt -> app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt
```

`git diff --cached --summary` subsequently reported all seven renames at **100%** similarity. No contents inside the renamed directory were edited.

## 2. Contract implementation map.

The production column lists implementations declared in `app/src/main`; startup wiring is reported separately in section 3. All fake implementations below are declared in [app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt:1](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L1).

| Interface / declaration | Production implementing class / source | Production backing | Fake implementing class / source |
| --- | --- | --- | --- |
| [SessionRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/SessionRepository.kt#L11) | RoomSessionRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L14) | Room-backed (`AppDatabase`, sessions and related DAOs). | [FakeSessionRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L72) |
| [AppActivityRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/AppActivityRepository.kt#L6) | RoomAppActivityRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:137](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L137) | Room-backed; `AppActivityDao` for events and `WatchedAppDao` for watched apps. | [FakeAppActivityRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L20) |
| [FileInventoryRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/FileInventoryRepository.kt#L6) | RoomFileInventoryRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomFileInventoryRepository.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomFileInventoryRepository.kt#L14) | Room-backed. | [FakeFileInventoryRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L180) |
| [EvidenceRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/EvidenceRepository.kt#L7) | RoomEvidenceRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt#L14) | Room-backed. | [FakeEvidenceRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L318) |
| [CapabilityChecker](../app/src/main/java/com/alpha/repairaudit/core/repository/CapabilityChecker.kt#L6) | DefaultCapabilityChecker — [app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt:11](../app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt#L11) | Probe adapter; its default probe is an UNAVAILABLE stub. No Room or DataStore backing. | [FakeCapabilityChecker](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L407) |
| [OperatingModeRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/OperatingModeRepository.kt#L7) | DataStoreOperatingModeRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/DataStoreOperatingModeRepository.kt:17](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DataStoreOperatingModeRepository.kt#L17) | DataStore-backed (`DataStore<Preferences>`). | [FakeOperatingModeRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L58) |
| [MonitoringController](../app/src/main/java/com/alpha/repairaudit/core/repository/MonitoringController.kt#L10) | DefaultMonitoringController — [app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt#L14) | Orchestration over injected repositories; Room-backed session/inventory/evidence and DataStore-backed modes in ProductionDataLayer. No own storage; not a constant-return stub. | [FakeMonitoringController](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L508) |
| [UsbObservationRepository](../app/src/main/java/com/alpha/repairaudit/core/repository/UsbObservationRepository.kt#L7) | RoomUsbObservationRepository — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomUsbObservationRepository.kt:12](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomUsbObservationRepository.kt#L12) | Room-backed. | [FakeUsbObservationRepository](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L291) |
| [ReportDataProvider](../app/src/main/java/com/alpha/repairaudit/core/repository/ReportDataProvider.kt#L7) | RoomReportDataProvider — [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomReportDataProvider.kt:12](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomReportDataProvider.kt#L12) | Room-backed. | [FakeReportDataProvider](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L453) |
| [FileScanExecutor](../app/src/main/java/com/alpha/repairaudit/core/repository/FileScanExecutor.kt#L12) | not found in production source. ProductionDataLayer requires a caller-supplied FileScanExecutor at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:12](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L12). | not found; no production implementing class to classify. | [FakeFileScanExecutor](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L424) |

**Production AppActivityRepository exists.** Its class is `RoomAppActivityRepository`, declared in [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:137](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L137), rather than in a file named `RoomAppActivityRepository.kt` (not found). Event persistence calls `db.appActivity().get/insert` at [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:138](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L138); querying, observation and retention use that accessor at [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:149](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L149) and [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:165](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L165). `AppDatabase.appActivity(): AppActivityDao` is declared at [app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt:29](../app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt#L29). `AppActivityDao` is defined in [app/src/main/java/com/alpha/repairaudit/data/local/dao/Daos.kt:54](../app/src/main/java/com/alpha/repairaudit/data/local/dao/Daos.kt#L54) and queries `app_activity_events`. Watched-app methods call `db.watchedApps()` at [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:158](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L158); that accessor returns `WatchedAppDao` at [app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt:27](../app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt#L27), whose declaration is at [app/src/main/java/com/alpha/repairaudit/data/local/dao/Daos.kt:42](../app/src/main/java/com/alpha/repairaudit/data/local/dao/Daos.kt#L42).

## 3. Dependency wiring.

| File | What it constructs or accepts |
| --- | --- |
| [app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt:7](../app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt#L7) | Builds `AppDatabase` using `Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "repair_audit_db").build()` (lines 9–13), then exposes `database.sessions()` as `sessionDao` (line 15). It constructs no repository, DataStore, checker, scanner or controller. |
| [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:9](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L9) | Requires an AppDatabase, DataStore<Preferences>, FileScanExecutor, CapabilityProbe, clock and ID factory (lines 10–15). Constructs RoomSessionRepository, RoomAppActivityRepository, RoomFileInventoryRepository, RoomEvidenceRepository, RoomUsbObservationRepository and RoomReportDataProvider (lines 17–22); DataStoreOperatingModeRepository (line 23); DefaultCapabilityChecker(clock, capabilityProbe) (line 24); retains the supplied scanner (line 25); constructs DefaultMonitoringController (lines 26–27). |
| [app/src/main/java/com/alpha/repairaudit/RepairAuditApplication.kt:6](../app/src/main/java/com/alpha/repairaudit/RepairAuditApplication.kt#L6) | `onCreate()` constructs `AppContainer(this)` and stores it in `container` (lines 9–11). |
| [app/src/debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt:31](../app/src/debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt#L31) | Accepts an already constructed RepositoryDependencies plus useFakes and a clock (lines 32–35). `useFakes=false` returns those production dependencies and null fakeStore (line 37). `useFakes=true` calls FakeDependencyGraph.create(now), maps its ten implementations into RepositoryDependencies and returns its shared store (lines 38–44). RepositoryDependencies and DebugRepositorySelection are also declared in this debug-only file (lines 7–24). |
| [app/src/debug/java/com/alpha/repairaudit/di/FakeDependencyGraph.kt:21](../app/src/debug/java/com/alpha/repairaudit/di/FakeDependencyGraph.kt#L21) | Creates one shared FakeStore; FakeSessionRepository, FakeAppActivityRepository, FakeFileInventoryRepository, FakeEvidenceRepository, FakeUsbObservationRepository and FakeOperatingModeRepository using that store; FakeCapabilityChecker(now); FakeFileScanExecutor(inventory, now); FakeReportDataProvider with the store and repositories; FakeMonitoringController with the store, repositories, scanner, capabilities and clock (lines 22–33). |

After the rename, the selector, fake graph, fakes and fixtures reside under `app/src/debug`; they are absent from the release source set. The application and AppContainer reside under `app/src/main` and contain the same database/session-DAO construction for debug and release. There is no production/debug switch in those classes.

A call constructing `ProductionDataLayer` outside its declaration was **not found**. A call to `DebugRepositorySelector.select` was **not found**. Therefore no automatic selection of its fake or production repository graph was found at startup. The selector comment describes a debug setting, but a setting or caller implementing it was not found. See [app/src/debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt:26](../app/src/debug/java/com/alpha/repairaudit/di/DebugRepositorySelector.kt#L26), [app/src/main/java/com/alpha/repairaudit/RepairAuditApplication.kt:9](../app/src/main/java/com/alpha/repairaudit/RepairAuditApplication.kt#L9) and [app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt:7](../app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt#L7).

`MainActivity.onCreate()` separately constructs another AppContainer and directly obtains its sessionDao at [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:27](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L27). It does not retrieve the application's container there.

## 4. Stubs and unfinished code.

Marker search covered the existing project sources, resources, build configuration and verification files. The report's own quotations are excluded.

| Pattern | Occurrences |
| --- | --- |
| `TODO` | [app/src/main/res/xml/data_extraction_rules.xml:8](../app/src/main/res/xml/data_extraction_rules.xml#L8) — `<!-- TODO: Use <include> and <exclude> to control what is backed up.` |
| `FIXME` | not found. |
| `NotImplementedError` | not found. |
| `error("` | [app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt:432](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L432) — `error("Terminal scan has no inventory")` in FakeFileScanExecutor.execute when terminal metadata exists without a returned inventory. |
| `throw UnsupportedOperationException` | not found. |

Unconditional literal/empty-return function bodies in production source: **not found**. Conditional early returns of null/false/0 or empty collections inside implemented functions are present; they are not the complete body of those functions (for example [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomFileInventoryRepository.kt:76](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomFileInventoryRepository.kt#L76), [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt:38](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomSessionRepository.kt#L38) and [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomReferenceCleanup.kt:9](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomReferenceCleanup.kt#L9)).

| Constant/fixed return site | Returned value |
| --- | --- |
| [RepairAuditFixtures.nullModeSource()](../app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt#L205) | `UsbModeSource.UNAVAILABLE` (entire function body). |
| [RoomPersistenceTest.target()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L48) | A fixed ScanTarget: id `target`, SAF_FOLDER, display name `Docs`, URI `content://test/tree` (entire expression body). |
| [RepairAuditFixtures.usbObservations()](../app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt#L183) | A fixed list of four synthetic USB records, using the fixture reference time (lines 183–203). |

Fixed-input, parameterless fixture factories also exist; these compute or assemble synthetic values rather than returning an empty production implementation:

| Function(s) | Source |
| --- | --- |
| `fileChangesScenario()`; `partialScanScenario()`; `capabilityResults()` | [app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt:118](../app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt#L118); [app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt:157](../app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt#L157); [app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt:245](../app/src/debug/java/com/alpha/repairaudit/fixtures/RepairAuditFixtures.kt#L245). |
| `cleanSession()`; `fileChangesSession()`; `partialScanSession()` | [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:24](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L24); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:46](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L46); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:52](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L52). |
| `interruptedSession()`; `usbObservations()`; `allScanTargetTypes()`; `capabilities()` | [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:70](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L70); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:83](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L83); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:84](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L84); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:85](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L85). |
| `sessionLifecycle()`; `largeInventory5k()`; `largeInventory50k()` | [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:87](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L87); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:90](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L90); [app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt:91](../app/src/debug/java/com/alpha/repairaudit/fixtures/Scenarios.kt#L91). |

The default CapabilityProbe always uses status UNAVAILABLE, with request-derived capability/target and supplied timestamp, at [app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt:13](../app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt#L13). `FakeFileScanExecutor.execute()` generates COMPLETE target outcomes with zero enumerated/hashed items, constructs an empty item list and persists the result at [app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt:443](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L443); it also performs repository state transitions and is not a literal-only function body. A production scanner or real Android capability probe implementation was **not found**.

The EvidenceRepository contract explicitly states that cryptographic sealing is implemented later at [app/src/main/java/com/alpha/repairaudit/core/repository/EvidenceRepository.kt:6](../app/src/main/java/com/alpha/repairaudit/core/repository/EvidenceRepository.kt#L6). No change was made to it.

## 5. CapabilityCheckerImpl.

`CapabilityCheckerImpl.kt` declares `CapabilityProbe` and `DefaultCapabilityChecker`; a class named `CapabilityCheckerImpl` was **not found**. The default probe is defined at [app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt:13](../app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt#L13). CapabilityId's ten values are declared at [app/src/main/java/com/alpha/repairaudit/core/model/Enums.kt:18](../app/src/main/java/com/alpha/repairaudit/core/model/Enums.kt#L18).

| CapabilityId | Default probe result | Real Android API called by this implementation |
| --- | --- | --- |
| `USAGE_ACCESS` | `CapabilityStatus.UNAVAILABLE` | No. |
| `POST_NOTIFICATIONS` | `CapabilityStatus.UNAVAILABLE` | No. |
| `FOREGROUND_SERVICE_START` | `CapabilityStatus.UNAVAILABLE` | No. |
| `BATTERY_OPTIMIZATION_EXEMPTION` | `CapabilityStatus.UNAVAILABLE` | No. |
| `SAF_FOLDER_ACCESS` | `CapabilityStatus.UNAVAILABLE` | No. |
| `MEDIASTORE_ACCESS` | `CapabilityStatus.UNAVAILABLE` | No. |
| `USB_CONNECTION_OBSERVATION` | `CapabilityStatus.UNAVAILABLE` | No. |
| `EXPERIMENTAL_USB_MODE` | `CapabilityStatus.UNAVAILABLE` | No. |
| `PACKAGE_LABEL_LOOKUP` | `CapabilityStatus.UNAVAILABLE` | No. |
| `BACKGROUND_EXECUTION` | `CapabilityStatus.UNAVAILABLE` | No. |

For every default-probe result, the capability and targetId come from the request, checkedAtEpochMillis comes from the supplied clock, details are `No Android capability probe has been configured.`, and source uses CapabilityResult's default CAPABILITY_CHECK. See [app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt:13](../app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt#L13) and [app/src/main/java/com/alpha/repairaudit/core/model/CapabilityModels.kt:7](../app/src/main/java/com/alpha/repairaudit/core/model/CapabilityModels.kt#L7).

`check()` calls the injected probe and validates the returned capability and targetId; `checkAll()` maps check over requests; captureSnapshot creates an ID/timestamp and invokes checkAll. See [app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt:18](../app/src/main/java/com/alpha/repairaudit/data/local/repository/CapabilityCheckerImpl.kt#L18). No Android permission, AppOps, UsageStats, battery, USB, SAF or MediaStore API call exists in this file.

`ProductionDataLayer` requires a CapabilityProbe and supplies it explicitly at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:13](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L13) and [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:24](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L24). An actual supplied production probe or runtime capability result was **not found**. The UNAVAILABLE table describes the default probe; an injected implementation can return its own results. AppContainer does not construct a checker.

## 6. Room configuration.

| Item | Observed configuration |
| --- | --- |
| Database version | `version = 1` at [app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt:18](../app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt#L18). |
| Schema export | `exportSchema = true` at [app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt:19](../app/src/main/java/com/alpha/repairaudit/data/local/AppDatabase.kt#L19). |
| `room.schemaLocation` | not found. |
| `room { schemaDirectory }` / `schemaDirectory(...)` | not found. |
| Any KSP option/argument block | not found in [app/build.gradle.kts:1](../app/build.gradle.kts#L1), [build.gradle.kts:1](../build.gradle.kts#L1), [settings.gradle.kts:1](../settings.gradle.kts#L1) or [gradle.properties:1](../gradle.properties#L1); no other KSP argument was found in the project. |
| KSP processor configuration | KSP plugin alias at [app/build.gradle.kts:4](../app/build.gradle.kts#L4); `ksp(libs.androidx.room.compiler)` at [app/build.gradle.kts:58](../app/build.gradle.kts#L58). |
| `app/schemas` directory and contents | not found. The app directory listing contained `src/`, `.gitignore` and `build.gradle.kts`; there are no schema files to list there. |
| Migration class/object/registration | not found. |
| `fallbackToDestructiveMigration` | not found. |
| Production Room builder | [app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt:9](../app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt#L9) — databaseBuilder followed by build, without migration or destructive fallback calls. |
| Instrumentation Room builder | [app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt:40](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L40) — inMemoryDatabaseBuilder(...).allowMainThreadQueries().build(). |

## 7. Manifest and backup.

Manifest inspected: [app/src/main/AndroidManifest.xml:1](../app/src/main/AndroidManifest.xml#L1). Another source manifest was **not found**.

| Element / attribute | Value or declarations |
| --- | --- |
| `<uses-permission>` | none. |
| `<service>` | none. |
| `<receiver>` | none. |
| `<queries>` | none. |
| `android:allowBackup` | `true` at [app/src/main/AndroidManifest.xml:7](../app/src/main/AndroidManifest.xml#L7). |
| `android:dataExtractionRules` | `@xml/data_extraction_rules` at [app/src/main/AndroidManifest.xml:8](../app/src/main/AndroidManifest.xml#L8). |
| `android:fullBackupContent` | `@xml/backup_rules` at [app/src/main/AndroidManifest.xml:9](../app/src/main/AndroidManifest.xml#L9). |

Full contents of [app/src/main/res/xml/backup_rules.xml:1](../app/src/main/res/xml/backup_rules.xml#L1) (13 lines):

```xml
<?xml version="1.0" encoding="utf-8"?><!--
   Sample backup rules file; uncomment and customize as necessary.
   See https://developer.android.com/guide/topics/data/autobackup
   for details.
   Note: This file is ignored for devices older than API 31
   See https://developer.android.com/about/versions/12/backup-restore
-->
<full-backup-content>
    <!--
   <include domain="sharedpref" path="."/>
   <exclude domain="sharedpref" path="device.xml"/>
-->
</full-backup-content>
```

Full contents of [app/src/main/res/xml/data_extraction_rules.xml:1](../app/src/main/res/xml/data_extraction_rules.xml#L1) (19 lines):

```xml
<?xml version="1.0" encoding="utf-8"?><!--
   Sample data extraction rules file; uncomment and customize as necessary.
   See https://developer.android.com/about/versions/12/backup-restore#xml-changes
   for details.
-->
<data-extraction-rules>
    <cloud-backup>
        <!-- TODO: Use <include> and <exclude> to control what is backed up.
        <include .../>
        <exclude .../>
        -->
    </cloud-backup>
    <!--
    <device-transfer>
        <include .../>
        <exclude .../>
    </device-transfer>
    -->
</data-extraction-rules>
```

## 8. Dependencies.

Complete dependency block from [app/build.gradle.kts:40](../app/build.gradle.kts#L40):

```kotlin
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
}
```

Alias artifact declarations are in [gradle/libs.versions.toml:17](../gradle/libs.versions.toml#L17). The list above is the declared dependency list; no resolved dependency graph was produced because Gradle did not start.

| Requested dependency | Present explicitly in app build or version catalog |
| --- | --- |
| kotlinx-coroutines (`core` / `android`) | not found. |
| kotlinx-coroutines-test | not found. |
| work-testing | not found. |
| room-testing | not found. |
| kotlinx-serialization | not found (library and plugin). |

Room runtime/ktx/compiler aliases reference version 2.8.5; WorkManager runtime-ktx references 2.9.0; DataStore preferences references 1.1.1. See [gradle/libs.versions.toml:12](../gradle/libs.versions.toml#L12), [gradle/libs.versions.toml:32](../gradle/libs.versions.toml#L32) and [gradle/libs.versions.toml:36](../gradle/libs.versions.toml#L36). Coroutine APIs are imported in source, for example [app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt:5](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt#L5); that does not establish an explicit kotlinx-coroutines declaration or a verified resolved version.

## 9. Tests.

**ExampleUnitTest** — [app/src/test/java/com/alpha/repairaudit/ExampleUnitTest.kt:12](../app/src/test/java/com/alpha/repairaudit/ExampleUnitTest.kt#L12). No Room or fake repository; integer addition assertion.

- [addition_isCorrect()](../app/src/test/java/com/alpha/repairaudit/ExampleUnitTest.kt#L14)

**FakeRepositoryTest** — [app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt:11](../app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt#L11). Exercises in-memory fakes and fixture/domain models only; no production Room repository or database.

- [scanCompletedWhenEnumerationCompleteDespiteHashFailures()](../app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt#L30)
- [strictStandbyCutoffDoesNotDeleteSessionEvents()](../app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt#L47)
- [fakeSessionPreventsSecondNonterminalSession()](../app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt#L58)
- [partialBaselineContinuationIsExposedThroughMonitoringControllerInterface()](../app/src/test/java/com/alpha/repairaudit/repository/FakeRepositoryTest.kt#L67)

**ExampleInstrumentedTest** — [app/src/androidTest/java/com/alpha/repairaudit/ExampleInstrumentedTest.kt:17](../app/src/androidTest/java/com/alpha/repairaudit/ExampleInstrumentedTest.kt#L17). Uses InstrumentationRegistry and checks the package name; neither Room nor fakes.

- [useAppContext()](../app/src/androidTest/java/com/alpha/repairaudit/ExampleInstrumentedTest.kt#L19)

**RoomPersistenceTest** — [app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt:31](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L31). Exercises production AppDatabase/Room code, RoomSessionRepository, RoomFileInventoryRepository, RoomAppActivityRepository, RoomEvidenceRepository and RoomReportDataProvider. Setup constructs an in-memory Room database and production repositories at lines 38–44; RoomReportDataProvider is constructed at line 234.

- [foreignKeyRejectsOrphanFileItem()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L67)
- [compareAndSetSessionTransitionPreservesFrozenMembershipRows()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L76)
- [scanRunTargetMustBelongToFrozenSessionTargetSet()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L91)
- [oneHundredEnumeratedNinetyEightHashedIsCompletedAndKeepsAllItems()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L101)
- [scanResultTransactionRollsBackWhenUniqueItemIdConflicts()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L114)
- [strictStandbyRetentionLeavesExactCutoffAndFullSessionRows()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L132)
- [permissionSnapshotReferencedBySessionSurvivesStandbyRetention()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L150)
- [standbySourceCleanupAlsoDeletesLinkedEvidence()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L163)
- [findingItemReferenceMustPointToAnExistingInventoryItem()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L181)
- [largeInventoryIsInsertedInBatchesAndReadThroughKeysetPages()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L204)
- [reportFlowReemitsWhenFileFindingIsInserted()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L226)
- [findingValidationBatchesMoreThan999IdsAndKeepsRequestedOrder()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L257)
- [standbyDeletionBatchesMoreThan999ExpiredEventIds()](../app/src/androidTest/java/com/alpha/repairaudit/database/RoomPersistenceTest.kt#L279)

Inventory: two local unit-test classes (five methods) and two instrumentation-test classes (fourteen methods). All nineteen test methods above are unexecuted in this step: the Gradle unit-test command failed before execution, and the Android-test assembly command failed before compilation. `connectedAndroidTest` was not run. Standalone checks outside these source sets were not run.

## 10. Controller dependencies.

Constructor declaration: [app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt#L14) (parameters at lines 15–22). Construction site: [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:26](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L26).

| Parameter | Declared type | Argument from ProductionDataLayer | Concrete production implementation / provider |
| --- | --- | --- | --- |
| `modes` | `OperatingModeRepository` | `operatingMode` | DataStoreOperatingModeRepository at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:23](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L23). |
| `sessions` | `SessionRepository` | `sessions` | RoomSessionRepository at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:17](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L17). |
| `inventory` | `FileInventoryRepository` | `fileInventory` | RoomFileInventoryRepository at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:19](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L19). |
| `scanner` | `FileScanExecutor` | `scanExecutor` | Retained caller-supplied fileScanExecutor at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:12](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L12) and [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:25](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L25). Production implementing class/provider: not found. |
| `capabilities` | `CapabilityChecker` | `capabilities` | DefaultCapabilityChecker(clock, capabilityProbe) at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:24](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L24). Concrete Android probe/provider: not found. |
| `evidence` | `EvidenceRepository` | `evidence` | RoomEvidenceRepository at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:20](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L20). |
| `clock` | `() -> Long` | `clock` | Caller-supplied function parameter at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:14](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L14). Production caller/provider: not found. |
| `newId` | `() -> String` | `idFactory` | Caller-supplied function parameter at [app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt:15](../app/src/main/java/com/alpha/repairaudit/data/local/ProductionDataLayer.kt#L15). Production caller/provider: not found. |

`AppContainer` does not construct DefaultMonitoringController or ProductionDataLayer, and supplies none of these eight arguments. Its complete construction is at [app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt:7](../app/src/main/java/com/alpha/repairaudit/di/AppContainer.kt#L7). The table records the available ProductionDataLayer wiring, not a controller observed running in the app.

## 11. Package layout.

Directory paths below are relative to `app/src/main/java/com/alpha/repairaudit/`; the IDE directory listing and file searches found:

| Directory | Exists / contents |
| --- | --- |
| `monitoring/usage` | not found. |
| `monitoring/background` | not found. |
| `monitoring/mode` | not found. |
| `monitoring/usb` | not found. |
| `security/integrity` | not found. |
| `core/analysis` | exists; contains only `FileComparisonEngine.kt` (132 lines), with FileComparisonEngine declared at [app/src/main/java/com/alpha/repairaudit/core/analysis/FileComparisonEngine.kt:10](../app/src/main/java/com/alpha/repairaudit/core/analysis/FileComparisonEngine.kt#L10). |

Absent directories have no file or line reference. A monitoring or security directory under the main package was not found.

## 12. Anything else surprising

- The launcher activity displays `Room Database Test` and directly inserts/loads a test SessionEntity. It writes `configurationJson = "{}"` in that test row. Sources: [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:42](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L42) and [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:52](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L52); the configuration field is at [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:60](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L60).

- `MainActivity` catches Exception and formats its message into the UI at [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:76](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L76) and [app/src/main/java/com/alpha/repairaudit/MainActivity.kt:93](../app/src/main/java/com/alpha/repairaudit/MainActivity.kt#L93).

- DefaultMonitoringController's standby methods modify the standby preference/mode and return state at [app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt:26](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt#L26) and [app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt:39](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DefaultMonitoringController.kt#L39). WorkManager, Worker and periodic-work construction calls were not found in app source; WorkManager is a declared dependency at [app/build.gradle.kts:61](../app/build.gradle.kts#L61).

- DataStoreOperatingModeRepository declares only the keys `operating_mode`, `operating_session_id`, `operating_mode_updated_at` and `standby_enabled` at [app/src/main/java/com/alpha/repairaudit/data/local/repository/DataStoreOperatingModeRepository.kt:45](../app/src/main/java/com/alpha/repairaudit/data/local/repository/DataStoreOperatingModeRepository.kt#L45). A standby collection interval key in that repository was not found. D-002 records the specified standby-interval decision in [docs/decisions.md:4](../docs/decisions.md#L4).

- RoomEvidenceRepository maps PRIVILEGED_MTP_TRANSFER ownership to null and existence to false at [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt:114](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt#L114) and [app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt:127](../app/src/main/java/com/alpha/repairaudit/data/local/repository/RoomEvidenceRepository.kt#L127). The fake has corresponding branches at [app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt:386](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L386) and [app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt:399](../app/src/debug/java/com/alpha/repairaudit/fake/FakeRepositories.kt#L399).

- `verification/run-standalone-checks.sh` names `com/alpha/repaireaudit/...` (extra `e`) for its main-source paths at [verification/run-standalone-checks.sh:21](../verification/run-standalone-checks.sh#L21) and [verification/run-standalone-checks.sh:27](../verification/run-standalone-checks.sh#L27). The actual main source directory is `com/alpha/repairaudit/`, and SqliteIdBatching declares `com.alpha.repairaudit.data.local.repository` at [app/src/main/java/com/alpha/repairaudit/data/local/repository/SqliteIdBatching.kt:1](../app/src/main/java/com/alpha/repairaudit/data/local/repository/SqliteIdBatching.kt#L1). [verification/SqliteBatchingChecks.kt:1](../verification/SqliteBatchingChecks.kt#L1) declares `com.alpha.repaireaudit.data.local.repository`; the shell script's last entry point uses that spelling at [verification/run-standalone-checks.sh:36](../verification/run-standalone-checks.sh#L36). No standalone check was executed or edited.

- `docs/architecture.md`, `docs/capability_matrix.md` and `docs/feasibility_report.md` existed as empty files (0 lines). They were not edited. `docs/decisions.md` also existed empty before the requested entries were appended.

- The initial `git status --short`, before any task edit, already reported `.idea/gradle.xml` modified. This file was not edited by this work.

- Created [AGENTS.md:1](../AGENTS.md#L1) with the supplied content and created this audit report; appended only the supplied D-001/D-002 text to [docs/decisions.md:1](../docs/decisions.md#L1); renamed the seven debug files without content edits. No production source, contract, database schema, dependency, manifest or Member B implementation was edited. No commit was made.

- Stopped on the wrapper execution-permission failure; no permission fix or alternate command was attempted. The requested post-rename status could not literally contain only renames because the pre-existing `.idea/gradle.xml` modification remained; the only new changes at that checkpoint were the seven renames. No other implementation deviation was made.

- Open review item: D-001 explicitly leaves Member B confirmation pending in [docs/decisions.md:1](../docs/decisions.md#L1). D-002 leaves the final interval default dependent on measurements at 15, 30 and 60 minutes in [docs/decisions.md:4](../docs/decisions.md#L4); those phone measurements were not performed. Build/test health beyond the shell failure remains unverified. Real-device behaviour is **not verified on a device**.
