# Experimental USB connection and mode monitoring

USB_STATE is a hidden/System API action in AOSP, not a supported ordinary-APK contract. This implementation attempts dynamic registration of the literal action using the existing UsbStateReceiver. It uses no reflection, root, Device Owner, privileged permission or system modification. The application registers only while a monitoring scope is active and unregisters on scope changes or cancellation. This does not keep a killed process alive or guarantee OEM broadcast delivery.

UsbPowerCollector remains the shared persistence path. Public battery USB power samples and experimental USB_STATE observations are deduplicated independently so periodic power checks do not repeatedly overwrite experimental state. Configured, MTP, PTP and ADB flags remain nullable. Missing or wrongly typed extras are unknown, never false. Registration denial or no initial sticky value produces an explicit unavailable experimental observation; an absent sticky value does not imply disconnected, MTP enabled, or any other default. Successful registration does not prove delivery support.

Observations retain Long epoch-millisecond collection times and null event times because broadcasts/sticky snapshots do not establish the physical transition time. State transitions are saved through the USB repository and evidence repository using stable evidence IDs tied to the saved source row. Session observations are restricted to active/interrupted sessions; standby observations retain LIGHTWEIGHT_STANDBY, belongsToRepairSession=false and sessionId=null. Existing standby cleanup remains unchanged.

The new nullable adbEnabled field is appended to the existing model and JSON payload. Old payloads decode adbEnabled as null. Existing configured/MTP/PTP fields and APIs remain compatible. Room stays at version 2 from the package-monitoring step: no table, migration, manifest, dependency or permission change is needed.

Timeline, PDF and JSON describe experimental detected modes, not proof that files were copied. USB power can come from a charger. Configured does not prove data transfer; an ADB flag does not establish host authorization, a debugging session, commands or file copies. MTP/PTP can be selected while no files move. Unsupported/missing broadcasts cannot be replaced by battery-state inference.

Sources:
- AOSP USB_STATE declaration and extras: https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/hardware/usb/UsbManager.java
- Context receiver lifecycle: https://developer.android.com/develop/background-work/background-tasks/broadcasts

## Physical-device test matrix

Repeat the following on Samsung (One UI), Huawei (EMUI/HarmonyOS Android-compatible build), and Redmi (MIUI/HyperOS). Record exact model, Android/API version, OEM version, build number, app version, battery restrictions and whether developer options are enabled. Menu labels vary by build; do not infer support from the brand alone.

1. Start standby monitoring with the phone disconnected. Record any initial experimental unavailable/sticky observation and its null event time.
2. Connect a known data-capable cable to a computer. Compare Android's USB notification/settings to connected/configured observations. Repeat with a charge-only cable and wall charger; power alone must not establish configured or any mode.
3. Select charging/no-data, File Transfer (MTP), then Photo Transfer (PTP), where available. Check for a new observation only when reported flags change. Repeated identical broadcasts and periodic public power sampling must not duplicate experimental states.
4. With owner consent, toggle USB debugging in developer settings; record ADB flags only if actually delivered. Host authorization prompts and debug command execution are separate and are not inferred.
5. Disconnect/reconnect, lock/unlock the device, background the app and exercise the OEM battery manager. Start a repair session while already connected; verify scope separation and unknown sticky transition time.
6. Force-stop/restart the app and change USB modes while it is stopped. Record missed intervals; do not expect reconstruction of USB mode history. Re-enable monitoring and inspect fresh sticky/unavailable state.
7. End the session and inspect timeline, JSON and PDF for configured/ADB/MTP/PTP values, capability status, timestamps and the no-file-copy warning. Verify existing package events and V1 functionality remain present.
8. If no broadcast arrives or registration is denied, record USB_STATE delivery as unavailable/unverified on that exact build. Public power observations must still have null mode fields. Do not mark MTP/PTP/ADB disabled merely because extras are absent.

Real USB delivery and mode behavior are not verified on a device.

## Files changed by this USB step

Paths below are relative to app/src/main/java/com/alpha/repairaudit unless otherwise stated:
- core/model/UsbConnectionObservation.kt
- data/local/mapper/EntityMappers.kt
- monitoring/usb/UsbPowerCollector.kt
- monitoring/usb/UsbStateParser.kt
- monitoring/usb/UsbStateReceiver.kt
- monitoring/background/MonitoringServices.kt
- RepairAuditApplication.kt
- ui/timeline/ActivityTimelineViewModel.kt
- ui/timeline/ActivityTimelineScreen.kt
- reporting/AuditReportModels.kt
- reporting/AuditReportAssembler.kt
- reporting/AuditReportSerializer.kt
- app/src/test/java/com/alpha/repairaudit/monitoring/usb/UsbModeMonitoringTest.kt (repository-root-relative)
- docs/usb-mode-monitoring.md (repository-root-relative)

Prior package-monitoring edits and the user's .idea/gradle.xml edit are preserved.

## Validation results

Command: gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --offline --no-configuration-cache --continue -Pkotlin.incremental=false

- Final run: BUILD SUCCESSFUL.
- Full JVM/Robolectric suite: 691 tests passed, zero failures/skips, including five new USB mode tests and the existing USB parser/public-power tests.
- lintDebug passed; report is app/build/reports/lint-results-debug.html.
- assembleDebug passed; existing deprecation/toolchain warnings remain.
- git diff --check passed.
- The first run had one new test failure caused by a whitespace-sensitive JSON assertion; the test now parses JSON values and the full suite was rerun successfully.
- Connected instrumentation and physical USB testing were not run in this USB step. No device is connected, as established during the preceding package step. Robolectric tests do not verify real hidden-broadcast delivery, cable behavior or OEM support.
- No implementation scope deviations. No outstanding implementation questions. Device coverage remains pending.
- No commit, push, branch switch, dependency, permission, manifest or schema change was made in this step.
