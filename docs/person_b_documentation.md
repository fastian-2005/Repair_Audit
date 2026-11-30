# Repair Session Audit — Person B Module Documentation (B10.8)

**Application:** Repair Session Audit (`com.alpha.repairaudit`)  
**Scope:** Person B Modules — UI & Navigation, Authentication & App Lock, Permissions & Capabilities, SAF/MediaStore File Monitoring & Classification, Audit Reporting & Local Export, and Production Repository Integration  
**Build Baseline:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`, Java 11, Kotlin `2.2.10`, AGP `9.5.3`  
**Security Baseline:** `android:allowBackup="false"`, strictly offline local storage (Room + DataStore + Android Keystore AES-GCM + PBKDF2), zero external uploads

---

## 1. Architecture

Person B's modules sit on top of Member A's `core/` contracts, `data/local/` Room/DataStore repositories (`ProductionDataLayer`), and `evidence/` models without modifying Member A's implementation.

```mermaid
flowchart TB
    UI["Jetpack Compose UI & NavGraph<br/>(ui/*, MainActivity.kt)"]
    VM["MVVM ViewModels & StateFlows<br/>(Dashboard, Timeline, FileChanges,<br/>Health, EvidenceDetail, Reports, Auth)"]
    SEC["Security & App Lock<br/>(PinAuthManager, Pbkdf2PinHasher,<br/>KeystoreSecretProtector, AuthLifecycleManager)"]
    FILES["File Monitoring & Classification<br/>(SafFolderManager, MediaStoreAccessManager,<br/>LocalFileScanExecutor, FileInventoryEngine,<br/>PeriodicScanCoordinator, FinalScanCoordinator,<br/>FileChangeDetectionEngine, FileArtifactClassifier)"]
    REP["Reporting & Completion<br/>(SessionCompletionCoordinator,<br/>AuditReportAssembler, AuditReportSerializer,<br/>LocalReportExporter)"]
    CORE["Member A Core & Data Layer<br/>(DefaultMonitoringController, RoomSessionRepository,<br/>RoomFileInventoryRepository, RoomAppActivityRepository,<br/>RoomEvidenceRepository, RoomReportDataProvider,<br/>DataStoreOperatingModeRepository)"]

    UI --> VM
    UI --> SEC
    VM --> SEC
    VM --> FILES
    VM --> REP
    VM --> CORE
    FILES --> CORE
    REP --> CORE
```

### Package Structure (Person B)

| Package | Responsibility |
|---|---|
| `app/.../ui/welcome/`, `onboarding/` | Welcome screen, 4-step capability/limitation onboarding, persistent setup state (`DataStoreSetupStateStore`) |
| `app/.../ui/navigation/` | `RepairAuditRoute`, `NavigationViewModel`, `RepairAuditNavGraph` with strict auth-gate enforcement |
| `app/.../security/pin/` | `Pbkdf2PinHasher` (>= 10,000 iterations), `KeystoreSecretProtector` (AES-GCM), `DataStorePinCredentialStore`, `PinAuthManager`, `PinRetryPolicy`, `AuthLifecycleManager` |
| `app/.../ui/auth/` | PIN creation, PIN verification (with exponential backoff/lockout countdown), credential reset |
| `app/.../ui/permissions/`, `capabilities/`, `checklist/` | `UsageAccessManager`, `PermissionStatusChecker` (implements `CapabilityChecker`), `PermissionReadinessViewModel`, `PreRepairChecklistViewModel`, Capability explanation screens |
| `app/.../ui/standby/` | `StandbyViewModel`, `StandbySettingsScreen`, `StandbyStatusScreen` |
| `app/.../monitoring/files/` & `mediastore/` | `SafFolderManager`, `DefaultSafFolderEnumerator`, `MediaStoreAccessManager`, `FileAccessAndHasher` (streaming SHA-256), `LocalFileScanExecutor` (`FileScanExecutor`), `FileInventoryEngine`, `IncrementalScanner`, `ScanProgressTracker`, `PeriodicScanCoordinator`, `FinalScanCoordinator`, `FileChangeDetectionEngine`, `FileArtifactClassifier` |
| `app/.../ui/dashboard/`, `timeline/`, `health/`, `evidence/`, `sessions/` | Dashboard, Activity Timeline (with Standby isolation), Monitoring Health, Evidence Classification Badges & Evidence Detail, Repair Sessions, Full Session Setup, Baseline Progress, File Changes |
| `app/.../reporting/` & `ui/reports/` | `SessionCompletionCoordinator`, `AuditReportAssembler`, `AuditReportSerializer` (JSON & PDF), `LocalReportExporter`, `ReportsViewModel`, `ReportsScreen` |
| `app/.../MainActivity.kt` | Manual DI composition root connecting `ProductionDataLayer` with Person B coordinators, ViewModels, and lifecycle observers |

### Evidence Integrity & Classification Rules

All UI views, timelines, file comparisons, and exported reports strictly separate three evidence classes using shared `EvidenceClassificationComponents`:
- **`OBSERVED`**: Directly recorded from Android APIs, UsageStats events, USB/Power signals, or readable file inspection at scan time.
- **`INFERRED`**: Derived by comparing baseline vs. periodic/final inventories (`ADDED`, `REMOVED`, `MODIFIED`, `LIKELY_MOVED_OR_RENAMED`, `DUPLICATE`). Never presented as confirmed user actions or exact modification timestamps.
- **`UNAVAILABLE`**: Access revoked, target unmounted, I/O error, cloud item offline, or monitoring gap (`PROCESS_RESTART`, `REBOOT_DETECTED`, `SYSTEM_DELAYED_WORK`). Revoked folders/permissions are explicitly marked unavailable rather than falsely reporting file removals.

---

## 2. Implemented Functionality

### Owner Setup, Navigation & Access Control
- **Onboarding & Setup Gate:** Guides owners through what the app can and cannot monitor, requires acknowledgment of OS limitations before enabling setup, and persists onboarding completion in `DataStoreSetupStateStore`.
- **Owner PIN & App Lock:**
  - PBKDF2-HMAC-SHA256 PIN hashing (`>= 10,000` iterations, unique random salt per PIN) wrapped with Android Keystore AES-256-GCM encryption (`KeystoreSecretProtector`).
  - Retry throttling & lockout countdown (`PinRetryPolicy`) persisted cleanly across rotations/restarts.
  - Lifecycle locking (`AuthLifecycleManager`) locks on cold start/restart, screen-off, and configurable background grace timeouts (`IMMEDIATE`, `30s`, `1m`, `5m`), while suppressing false auto-locks during system pickers (SAF / Usage Access).
  - **UI-Background Isolation:** Lock state (`isSessionUnlocked`) exists purely in memory and never pauses or resets `LIGHTWEIGHT_STANDBY` or `FULL_REPAIR_SESSION` Room/DataStore/WorkManager monitoring.

### Permissions, Capabilities & File Monitoring
- **Per-Target Capability Inspection (`PermissionStatusChecker`):** Evaluates `USAGE_ACCESS`, `SAF_FOLDER_ACCESS` (per target URI), `MEDIASTORE_ACCESS` (`IMAGES`, `VIDEO`, `AUDIO` including Android 14+ `READ_MEDIA_VISUAL_USER_SELECTED`), notifications, battery optimization, background execution, USB state, and package lookup.
- **SAF Folder Selection (`SafFolderManager`):** Persistable read URI permission management, URI normalization, duplicate detection, re-grant recovery preserving `ScanTarget.id`, and mutex-protected target list updates.
- **Scanning Pipeline:**
  - **`BASELINE` Scan:** Full recursive enumeration and streaming SHA-256 hashing with live `ScanProgressTracker` updates (`BaselineScanProgressScreen`). An incomplete baseline leaves the session `PREPARING`; owner acknowledgment authorizes a retry only. Monitoring starts only after a complete selected-scope baseline is saved.
  - **`PERIODIC` Scan (`PeriodicScanCoordinator`):** Incremental mode reusing SHA-256 digests when size, mtime, and prior `SUCCESS` status match, plus Room idempotent finding persistence.
  - **`FINAL` Scan (`FinalScanCoordinator`):** Forced full re-hashing (`forceFullScan = true`) across all readable items so same-size/same-timestamp content tampering is never bypassed.
  - **Change Classification (`FileChangeDetectionEngine` & `FileArtifactClassifier`):** Detects additions, removals, content/metadata modifications, likely moves/renames (content-hash matching), duplicate groups, APK/executable artifacts, screenshots/screen recordings, and `UNAVAILABLE` / access-lost findings.

### Audit Dashboard, Inspection & Reporting
- **Dashboard (`DashboardScreen`):** Surfaces active operating mode, session state, capability readiness, collector health alerts, and recent activity.
- **Activity Timeline (`ActivityTimelineScreen`):** Displays app foreground/background/install/uninstall events, screen/keyguard events (`UsageEvents`), USB connection signals, and monitoring gaps, keeping pre-session `LIGHTWEIGHT_STANDBY` history isolated from repair-session evidence.
- **Monitoring Health (`MonitoringHealthScreen`):** Highlights unavailable collectors, baseline-to-live permission degradation, collection delays, recovery reconciliation actions, and unobservable intervals.
- **Evidence Detail (`EvidenceDetailScreen`):** Deep-linkable view showing evidence classification, timestamps, supporting scan runs, and raw file/event metadata.
- **Session Completion & Reporting (`SessionCompletionCoordinator`, `AuditReportAssembler`, `LocalReportExporter`, `ReportsScreen`):**
  - Bridges `MonitoringController.endFullRepairSession` (`AWAITING_FINAL_SCAN`), `FinalScanCoordinator.prepareBaselineComparison`, `ReportDataProvider.saveReportSummary`, and `DefaultMonitoringController.finalizeAfterReport` (restoring prior standby preference automatically).
  - Assembles Overview, App Activity, File Integrity, Monitoring Coverage, Limitations, and Evidence Classification counts.
  - Exports strictly locally (app storage or user-chosen SAF document) in **JSON** and **PDF** (`PdfDocument`) formats with SHA-256 checksum verification (`VerificationStatus.VERIFIED`).

### Baseline activation policy

The Master Reference is authoritative: a partial baseline never activates monitoring. During initial
baseline capture and any owner-authorized retry, the session remains `PREPARING` and Lightweight
Standby remains in its existing mode/schedule. Confirmation records acknowledgment for the partial
run and permits retry/reconciliation; it does not accept partial coverage. `FULL_REPAIR_SESSION`,
session `ACTIVE`, and periodic session scans begin only after a complete selected-scope baseline is
available. Interrupted-session recovery preserves the existing baseline and reports the unknown gap;
it does not reconstruct missed activity.

---

## 3. Build & Run Instructions

### Prerequisites
- Android Studio (supporting AGP `9.5.3` and Gradle Kotlin DSL) or JDK 11+
- Android SDK Platform 37 (`compileSdk = 37`, `minSdk = 26`, `targetSdk = 37`)

### Build Debug APK (Command Line)
```bash
# Windows (PowerShell / cmd)
.\gradlew.bat :app:assembleDebug --offline

# macOS / Linux
./gradlew :app:assembleDebug --offline
```
The compiled debug APK is generated under `app/build/outputs/apk/debug/app-debug.apk`.

### Install & Launch on Device/Emulator
```bash
.\gradlew.bat :app:installDebug --offline
adb shell am start -n com.alpha.repairaudit/.MainActivity
```
Or open the project in Android Studio, select the `app` run configuration, and press **Run (`Shift+F10`)**.

---

## 4. Testing Procedures

### Automated JVM & Robolectric Test Suites

Run the entire unit + integration suite:
```bash
.\gradlew.bat :app:testDebugUnitTest --offline
```

Run specific B10 integration suites individually:
```bash
# B10.1 – Production Room/DataStore repository & coordinator integration
.\gradlew.bat :app:testDebugUnitTest --tests "com.alpha.repairaudit.integration.ProductionRepositoryIntegrationTest" --offline

# B10.2 & B10.3 – Complete owner workflow & end-to-end file classification lifecycle
.\gradlew.bat :app:testDebugUnitTest --tests "com.alpha.repairaudit.integration.EndToEndOwnerWorkflowTest" --offline

# B10.4 – Protected route enforcement & background monitoring isolation from UI lock
.\gradlew.bat :app:testDebugUnitTest --tests "com.alpha.repairaudit.integration.AuthAndBackgroundIsolationTest" --offline

# B10.5, B10.6 & B10.7 – Permission loss handling, reboot/restart recovery & report verification
.\gradlew.bat :app:testDebugUnitTest --tests "com.alpha.repairaudit.integration.PermissionLossRebootReportVerificationTest" --offline
```

### Integration Test Coverage Summary

| Test Class | Subtasks | Verified Scenarios |
|---|---|---|
| `ProductionRepositoryIntegrationTest` | B10.1 | Real `AppDatabase` + `DataStoreOperatingModeRepository` + `DefaultMonitoringController` + `SessionCompletionCoordinator`, per-target `PermissionStatusChecker`, `AWAITING_FINAL_SCAN` recovery & completion |
| `EndToEndOwnerWorkflowTest` | B10.2, B10.3 | Automated Robolectric/JVM coverage for the owner workflow, baseline/periodic/final file lifecycle, UI evidence screens, and local report generation. JSON/PDF and physical export behavior are not claimed complete until the relevant suites pass. |
| `AuthAndBackgroundIsolationTest` | B10.4 | Automated auth-gate and background-isolation coverage. The added Activity recreation test exercises `RepairAuditApplication.container` and `MainActivity` recreation with actual production wiring under Robolectric. |
| `PermissionLossRebootReportVerificationTest` | B10.5, B10.6, B10.7 | Automated simulated permission-loss, `RecoveryTrigger.BOOT`/`PROCESS_RESTART`, persistence, report, and classification coverage. These calls simulate recovery; they are not physical-device reboot tests. |

### Manual Device Verification Checklist (Physical Hardware)
1. **Onboarding & PIN:** Complete onboarding, create PIN, verify wrong-PIN exponential backoff and screen-off immediate lock.
2. **Permission Loss:** Start session with SAF + MediaStore targets, revoke SAF or `READ_MEDIA_IMAGES` in Android Settings mid-session, trigger periodic scan, verify UI displays unavailable warnings rather than deleted-file claims.
3. **Device Reboot:** Reboot device mid-session, unlock app, inspect Monitoring Health for `REBOOT_DETECTED` gap and confirm persisted SAF targets remain listed.
4. **Report Export:** Finish session, generate report, export JSON & PDF locally, verify `SHA-256` checksum match.

---

## 5. Screenshots (Compose UI Previews)

Rendered directly from Person B's Compose `@Preview` composables:

| Screen | Preview Capture |
|---|---|
| **Dashboard (`DashboardScreen`)** | ![Dashboard Preview](screenshots/dashboard_preview.png) |
| **PIN Lockout (`PinVerificationScreen`)** | ![PIN Verification Lockout Preview](screenshots/pin_verification_preview.png) |
| **Activity Timeline (`ActivityTimelineScreen`)** | ![Activity Timeline Preview](screenshots/activity_timeline_preview.png) |
| **File Changes & Evidence Legend (`FileChangesScreen`)** | ![File Changes Preview](screenshots/file_changes_preview.png) |
| **Monitoring Health & Gaps (`MonitoringHealthScreen`)** | ![Monitoring Health Preview](screenshots/monitoring_health_preview.png) |
| **Audit Reports & Export (`ReportsScreen`)** | ![Audit Reports Preview](screenshots/reports_preview.png) |

---

## 6. Known Limitations

1. **Android Scoped Storage & Third-Party Private App Data:** Non-root apps cannot inspect `/data/data/*` of other packages, system partitions, or unselected SAF directories. `MediaStore.Files` is intentionally omitted in V1 in favor of explicit SAF tree grants.
2. **USB / MTP Transfer Blind Spot:** Android does not expose a public API showing which specific files were transferred over USB/MTP. Only connection/power/capability state signals are observable; file integrity relies on comparing `BASELINE` vs. `FINAL` scans.
3. **Inferred Change Attribution & Timestamps:** File change findings (`ADDED`, `REMOVED`, `MODIFIED`, `LIKELY_MOVED_OR_RENAMED`) are `INFERRED` by comparing inventory snapshots; they cannot prove which actor performed the change or exact wall-clock modification time (file `mtime` can be spoofed or preserved by tools, which is mitigated during `FINAL` forced full hashing).
4. **Doze / App Standby / OEM Background Kills:** Android OEM task killers and Doze mode can delay `WorkManager` periodic scans (`SYSTEM_DELAYED_WORK`). Force-stop prevents background work until relaunch or reboot; missed intervals are reported honestly as `UNKNOWN` duration `MonitoringGap` entries and never fabricated.
5. **Trashed Item Flag (`isTrashed`) Scope:** Available conditionally on Android 11+ (API 30+) in `MediaStoreItem`; `FileScanItem` in Member A's `core/model` does not carry a dedicated `isTrashed` column (surfaced in metadata `details` text instead).
6. **Physical Hardware Test Boundary:** Automated JVM and Robolectric tests use in-memory Room databases, `PreferenceDataStoreFactory`, and test secret-protection implementations where Android Hardware Keystore is unavailable. Simulated reboot/process-restart calls are explicitly not physical reboots. Real OEM battery behavior, Keystore behavior, SAF grants, USB/MTP behavior, and reboot persistence require physical-device validation per Section 4.
