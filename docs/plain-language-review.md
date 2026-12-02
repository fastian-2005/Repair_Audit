# Plain-language presentation review

## Saved work inspected
The starting point was commit 2e36f95 (`Fixed errors in ui`). That saved change touched 42 files, including the main screens, shared copy helpers, tutorial and presentation tests. It was retained. The working tree initially also contained an unrelated `.idea/deploymentTargetSelector.xml` change; it was left alone.

## Work completed
- Continued the existing presentation changes across setup, access guidance, repair checks, recovery, activity, file changes, reports, settings and expanded information.
- Replaced internal enum labels with plain descriptions. App activity distinguishes opening/leaving/closing an app and screen/lock changes.
- Show app names or a neutral app label, folder/file names instead of addresses, and familiar dates instead of raw times or record references. Unknown folder names are explicitly marked as unavailable; they never fall back to stored target references. This case was found in screenshot review and added to the presentation regression checks.
- Keep possible changes and missing access distinct. Missing files that could not be checked are not described as deleted. Cable information does not establish that files were copied.
- Replaced raw operational failures with safe guidance, including unexpected PIN/storage failures.
- Simplified the additional debug checks activity and its copied report. Raw command results, capability codes, connection flags and process measurements are no longer displayed.
- Replaced human-readable report/PDF output with plain summaries. Report checks still explain whether a saved copy matches, differs, was not checked or could not be checked.
- Preserved the separate saved data export and its identifiers, hashes and verification fields, as explicitly approved by the owner. It is labelled as a data copy, not offered as a technical view.
- Kept all collection, comparison, session, database, permission and security logic unchanged. No dependency or Gradle changes. Complete-baseline activation rules remain unchanged.

## Audit coverage
| Area | Review |
| --- | --- |
| Welcome and tutorial | Existing saved work inspected; welcome rendered in the emulator; existing presentation tests retained. |
| Dashboard, checklist and setup | Titles, access summaries, active-check summaries and actions inspected. |
| Folder/media selection | Names/locations, access states, errors, category labels and extra check results inspected. |
| PIN setup/unlock/reset | Validation and blocked-state messages inspected; unexpected error details hidden at presentation boundary. |
| Repair checks and recovery | Friendly status/reason labels, starting-check progress, confirmation dialogs and missed checks inspected. |
| Activity and cable information | App/package changes retained; internal labels/codes hidden; observation limits preserved. |
| File changes and expanded details | Type-specific explanations and names retained without raw hashes or references. |
| Reports and sharing | Screen previews, readable exports, saved-copy checks and debug clipboard output inspected. |
| Advanced/expanded information | Expanded sections contain consumer summaries; no raw-data view added. |
| Notifications/resources | Whole-source searches found no custom Toast/notification builder text. The string resource contains the app name; other XML entries are configuration, not displayed prose. |

## Verification
Final source validation:

```
./gradlew --max-workers=2 assembleDebug testDebugUnitTest assembleDebugAndroidTest lintDebug
```

Exit status: **0**. Debug APK and test APK built. **710 unit tests passed, 0 failed, 0 skipped**. Lint completed with **0 errors and 62 warnings**. The worker limit is a command-line setting only; no Gradle file changed.

The installed debug and test APKs were tested with:

```
/home/hafiz-m-ibrahim/Android/Sdk/platform-tools/adb -s emulator-5580 shell am instrument -w -r com.alpha.repairaudit.test/androidx.test.runner.AndroidJUnitRunner
```

Exit status: **0**, runner result **OK (37 tests)**, **37 passed, 0 failed, 0 skipped**. This includes 28 existing non-presentation tests, 6 existing presentation tests and 3 new presentation tests. The new tests inspect text and spoken descriptions after expanding report/detail sections, and explicitly reject internal folder references.

Rendered screenshots reviewed: welcome, additional phone checks, populated report, activity list and expanded change details. Final change details show **Folder name not available** when no folder name is known. Final screenshots are available as [report](/tmp/repair-audit-report-readable.png), [change details](/tmp/repair-audit-change-final.png) and [activity](/tmp/repair-audit-activity-readable.png). These are generated validation artifacts, not repository source files.

Verification history:
- Initial unit checks found an identifier-scrubbing defect and assertions tied to the former displayed wording. These were corrected; no test was deleted.
- An emulator run at a reduced 540x1200 display with its original density failed one welcome visibility assertion (36/37 passed). Setting the matching density to 210 produced a complete pass without changing that test.
- Screenshot review caught a missing-folder fallback that still displayed a target reference. The display and regression tests were strengthened, followed by the final build/unit/lint run and full emulator rerun above.
- One instrumentation startup returned `Process crashed` before running tests. The same APK completed all 37 tests on retry. No crash-buffer explanation was returned; the startup failure's cause was not established.
- `git diff --check` passed. The temporary read-only emulator was stopped. No commit or push was made.

Existing tests retain their data/verification assertions. Five existing unit test files only adjust presentation expectations, including checking that stored failure details and structured verification data remain intact.


## Remaining boundaries
- Saved data copies retain internal verification data by owner decision. This exception does not apply to readable reports, clipboard summaries or on-screen expanded sections.
- The existing PDF renderer cannot display every writing system. It now gives a plain notice instead of printing character codes. Original names remain in the app, readable report text and saved data.
- Phone-owned Settings/file-picker screens keep the phone's own wording; the app gives simple guidance before opening them.
- Android-specific background, USB, battery and access behavior is not verified on a device. Emulator presentation checks do not establish physical-device behavior.
- No claim is made that source searches or automated checks replace a reading study with a child.

## Files changed in this continuation
- [app/src/androidTest/java/com/alpha/repairaudit/ui/ConsumerBoundaryScreenTest.kt](../app/src/androidTest/java/com/alpha/repairaudit/ui/ConsumerBoundaryScreenTest.kt)
- [app/src/debug/AndroidManifest.xml](../app/src/debug/AndroidManifest.xml)
- [app/src/debug/java/com/alpha/repairaudit/diagnostics/DiagnosticsActivity.kt](../app/src/debug/java/com/alpha/repairaudit/diagnostics/DiagnosticsActivity.kt)
- [app/src/main/java/com/alpha/repairaudit/monitoring/files/ui/MediaStorePickerScreen.kt](../app/src/main/java/com/alpha/repairaudit/monitoring/files/ui/MediaStorePickerScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/monitoring/files/ui/SafFolderPickerScreen.kt](../app/src/main/java/com/alpha/repairaudit/monitoring/files/ui/SafFolderPickerScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/reporting/AuditReportSerializer.kt](../app/src/main/java/com/alpha/repairaudit/reporting/AuditReportSerializer.kt)
- [app/src/main/java/com/alpha/repairaudit/reporting/ReadableReportCopy.kt](../app/src/main/java/com/alpha/repairaudit/reporting/ReadableReportCopy.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/auth/PinVerificationScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/auth/PinVerificationScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/capabilities/CapabilityExplanationScreens.kt](../app/src/main/java/com/alpha/repairaudit/ui/capabilities/CapabilityExplanationScreens.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/checklist/PreRepairChecklistScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/checklist/PreRepairChecklistScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/components/ConsumerCopy.kt](../app/src/main/java/com/alpha/repairaudit/ui/components/ConsumerCopy.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/components/UsbSummary.kt](../app/src/main/java/com/alpha/repairaudit/ui/components/UsbSummary.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/dashboard/DashboardScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/dashboard/DashboardScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/evidence/EvidenceClassificationComponents.kt](../app/src/main/java/com/alpha/repairaudit/ui/evidence/EvidenceClassificationComponents.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/evidence/EvidenceDetailScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/evidence/EvidenceDetailScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/health/MonitoringHealthScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/health/MonitoringHealthScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/navigation/RouteDestinations.kt](../app/src/main/java/com/alpha/repairaudit/ui/navigation/RouteDestinations.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/onboarding/OnboardingScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/onboarding/OnboardingScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/permissions/PermissionReadinessScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/permissions/PermissionReadinessScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/reports/ReportsScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/reports/ReportsScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/BaselineScanProgressScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/BaselineScanProgressScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/FileChangesScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/FileChangesScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/FullSessionSetupScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/FullSessionSetupScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/RepairSessionsScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/RepairSessionsScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionDetailScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionDetailScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionStatusComponents.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionStatusComponents.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionStatusModels.kt](../app/src/main/java/com/alpha/repairaudit/ui/sessions/SessionStatusModels.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/standby/StandbyModels.kt](../app/src/main/java/com/alpha/repairaudit/ui/standby/StandbyModels.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/standby/StandbySettingsScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/standby/StandbySettingsScreen.kt)
- [app/src/main/java/com/alpha/repairaudit/ui/timeline/ActivityTimelineScreen.kt](../app/src/main/java/com/alpha/repairaudit/ui/timeline/ActivityTimelineScreen.kt)
- [app/src/test/java/com/alpha/repairaudit/monitoring/packages/PackageMonitoringTest.kt](../app/src/test/java/com/alpha/repairaudit/monitoring/packages/PackageMonitoringTest.kt)
- [app/src/test/java/com/alpha/repairaudit/monitoring/usb/UsbModeMonitoringTest.kt](../app/src/test/java/com/alpha/repairaudit/monitoring/usb/UsbModeMonitoringTest.kt)
- [app/src/test/java/com/alpha/repairaudit/reporting/AuditReportAssemblerAndExporterTest.kt](../app/src/test/java/com/alpha/repairaudit/reporting/AuditReportAssemblerAndExporterTest.kt)
- [app/src/test/java/com/alpha/repairaudit/ui/components/ConsumerBoundaryTest.kt](../app/src/test/java/com/alpha/repairaudit/ui/components/ConsumerBoundaryTest.kt)
- [app/src/test/java/com/alpha/repairaudit/ui/evidence/EvidenceDetailViewModelTest.kt](../app/src/test/java/com/alpha/repairaudit/ui/evidence/EvidenceDetailViewModelTest.kt)
- [app/src/test/java/com/alpha/repairaudit/ui/sessions/SessionDetailViewModelTest.kt](../app/src/test/java/com/alpha/repairaudit/ui/sessions/SessionDetailViewModelTest.kt)
- [docs/plain-language-review.md](../docs/plain-language-review.md)

## Pre-existing change
- `.idea/deploymentTargetSelector.xml` (not edited by this task).
