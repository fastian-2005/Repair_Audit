# Storage, SAF, MediaStore, and Hashing Feasibility Report (Subtask B1.9)

**Project:** Repair Session Audit (`com.alpha.repairaudit`)  
**Scope:** Person B — File Monitoring, SAF Folder Selection, MediaStore Access, Streaming SHA-256 Hashing, and Storage Edge-Case Resilience  
**Build Baseline:** `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37` (`app/build.gradle.kts`)  
**Security Baseline:** `android:allowBackup="false"` (`app/src/main/AndroidManifest.xml`)

> **Verification Honesty Notice:** No physical-device or emulator runs were executed for this report. All claims below distinguish explicitly between **Verified by Source Inspection**, **Verified by JVM Unit Tests**, **Verified by Robolectric Tests**, and **Not Tested / Physical-Device Pending**.

---

## 1. Supported Android Versions

The application targets modern Android while maintaining backward compatibility down to Android 8.0:

- **Minimum SDK (`minSdk = 26`, Android 8.0 Oreo):** Baseline for `java.nio` / `ContentResolver` streaming I/O, SAF `ACTION_OPEN_DOCUMENT_TREE`, and `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`).
- **Android 10 (API 29) & Scoped Storage:** `MediaStore.MediaColumns.RELATIVE_PATH` and `IS_PENDING` become queryable; direct filesystem paths are restricted in favor of `ContentResolver` URIs.
- **Android 11 (API 30):** `MediaStore.MediaColumns.IS_TRASHED` and `MediaStore.QUERY_ARG_MATCH_TRASHED` (`MATCH_INCLUDE`) become available for surfacing trashed media items.
- **Android 13 (API 33):** Granular media permissions replace `READ_EXTERNAL_STORAGE`: `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, and `READ_MEDIA_AUDIO`.
- **Android 14+ (API 34–37):** Introduces `READ_MEDIA_VISUAL_USER_SELECTED` for partial visual media access, alongside the System Photo Picker (`PickMultipleVisualMedia`).
- **Target / Compile SDK (`compileSdk = 37`, `targetSdk = 37`):** Configured in `app/build.gradle.kts` and `AndroidManifest.xml`.

---

## 2. SAF Folder Selection and Persisted Permissions

Implemented in `SafFolderManager.kt`, `SafFolderEnumerator.kt`, `FolderPickerViewModel.kt`, and `SafFolderPickerScreen.kt`:

- **Tree Selection & Persistence:** Uses `ActivityResultContracts.OpenDocumentTree()` and calls `ContentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)` on selection.
- **Duplicate & Re-Grant Identity Semantics:** `SafFolderManager.isSameFolderUri` and `areEquivalentFolderUris` normalize authority (case-insensitive) and tree document ID via `DocumentsContract.getTreeDocumentId(uri)` (decoding percent-encoded characters such as `%3A` → `:`). Re-selecting a previously revoked or unavailable folder preserves the original `ScanTarget.id` and returns `SafFolderResult.ReGranted`; re-selecting an already active folder returns `SafFolderResult.Duplicate`.
- **Permission Release Safety:** `SafFolderManager.removeFolder` releases the persistable URI permission only when no remaining `SAF_FOLDER` target in `FileInventoryRepository` depends on the same tree URI.
- **Root vs. Descendant Accessibility Distinction:**
  - `FolderAccessStatus.Accessible` (`hasPersistedPermission = true`, `isRootAccessible = true`) verifies only that persisted read permission is held and the **tree root** responds to a `DocumentsContract` query.
  - It does **not** guarantee every descendant file or subfolder is readable; individual descendants are verified during recursive enumeration (`DefaultSafFolderEnumerator`) and content hashing (`FileAccessAndHasher`).
  - `FolderAccessStatus.TargetUnavailable` (`hasPersistedPermission = true`, `isRootAccessible = false`) captures deleted/moved folders or unmounted volumes where the permission grant still exists.
  - `FolderAccessStatus.PermissionRevoked` distinguishes missing persisted permission (`hasPersistedPermission = false`) from provider security denial despite a present grant (`hasPersistedPermission = true`).
- **Recursive Enumeration Resilience:** `DefaultSafFolderEnumerator` uses breadth-first traversal with cycle detection (`visitedDocIds`), bounded depth (`maxDepth = 50`) and item limits (`maxItems = 100_000`), off-main-thread execution (`Dispatchers.IO`), and strict error reporting:
  - A `null` cursor from `ContentResolver.query` is recorded as a fatal `EnumerationError` (`isComplete = false`), never treated as an empty folder.
  - Provider cursor extras (`DocumentsContract.EXTRA_ERROR` and `EXTRA_LOADING`) are inspected and surfaced as incomplete/partial results.

---

## 3. MediaStore Permissions (Full, Partial, Denied)

Implemented in `MediaStoreAccessManager.kt` and `MediaStoreModels.kt`:

- **Version-Aware Permission Evaluation (`checkCategoryAccess`):**
  - **API 26–32:** Checks `READ_EXTERNAL_STORAGE` → `FULL` or `DENIED`.
  - **API 33:** Checks `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, or `READ_MEDIA_AUDIO` per category → `FULL` or `DENIED`.
  - **API 34+:** For `IMAGES` and `VIDEO`, checks `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` (`FULL`), falls back to `READ_MEDIA_VISUAL_USER_SELECTED` (`PARTIAL`), or `DENIED`. `AUDIO` remains `READ_MEDIA_AUDIO` (`FULL` or `DENIED`).
- **Supported V1 Categories:** `IMAGES`, `VIDEO`, and `AUDIO` (`MediaCategory`).
- **Exclusion of `MediaStore.Files` in V1:** Under Scoped Storage (API 29+), `MediaStore.Files` cannot reliably represent non-media documents (e.g., arbitrary files in Downloads/Documents) without broad storage access. Users must use the **SAF Folder Picker** for non-media folders.
- **Query Arguments & Trashed Media:**
  - `queryCategoryFromContentResolver` queries `limit + 1` rows sorted by `DATE_MODIFIED DESC` to detect result truncation (`isTruncated = true`).
  - On API 30+ (`Build.VERSION_CODES.R`), queries pass `MediaStore.QUERY_ARG_MATCH_TRASHED = MediaStore.MATCH_INCLUDE` and project `MediaStore.MediaColumns.IS_TRASHED`.
  - `isTrashed` is stored on `MediaStoreItem` as a nullable `Boolean?`: `true`/`false` when the column is present and non-null, and `null` when unavailable (API < 30, missing column, or Photo Picker URIs). Values are never fabricated.
- **Shared Contract Mismatches Requiring Person A Coordination:**
  1. `FileScanItem` (`core/model/FileScanItem.kt`) does **not** currently declare `val isTrashed: Boolean? = null`. In `MediaStoreItem.toFileScanItem(...)`, `isTrashed` cannot be preserved into `FileScanItem` without Person A approving and adding `val isTrashed: Boolean? = null` to `FileScanItem`.
  2. `ScanTargetType.MEDIASTORE_FILES` remains in `core/model/Enums.kt`; `MediaCategory.fromScanTargetType(ScanTargetType.MEDIASTORE_FILES)` returns `null` in V1. Person A should deprecate or document `MEDIASTORE_FILES` as unsupported in V1.

---

## 4. System Photo Picker Limitations

Implemented in `MediaStorePickerViewModel.kt` and `MediaStorePickerScreen.kt`:

- **Scoped Selection Only:** Selections via `ActivityResultContracts.PickMultipleVisualMedia` represent user-picked items only (`PermissionAccessLevel.PARTIAL`, `isPhotoPickerSelection = true`). They are kept separate from broad MediaStore collection queries.
- **Access Lifetime (`UriAccessLifetime`):**
  - `processPickedUris` attempts `ContentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)`.
  - If persistable grant succeeds, the item is marked `UriAccessLifetime.PERSISTABLE`.
  - Otherwise, the grant is marked `UriAccessLifetime.TEMPORARY` (process/session-scoped and liable to expire after process death or device reboot).
  - If opening/reading fails with `SecurityException` or access is lost on `ON_RESUME` (`refreshPickedUrisAccess`), the item transitions cleanly to `UriAccessLifetime.EXPIRED` and `FileAccessStatus.PERMISSION_DENIED`.
- **No Fabricated Metadata:** `queryPickedUriMetadata` queries `ContentResolver.getType`, `OpenableColumns.DISPLAY_NAME`, `OpenableColumns.SIZE`, and optional `MediaStore.MediaColumns.DATE_MODIFIED` / `_ID`. Unavailable fields remain `null` rather than guessing names, sizes, or timestamps; `category` is derived only from `mimeType` (`MediaCategory.fromMimeType`).

---

## 5. Cloud-Backed and Unavailable Files

Implemented across `FileAccessAndHasher.kt`, `SafFolderManager.kt`, `DefaultSafFolderEnumerator.kt`, and `MediaStoreAccessManager.kt`:

- **Offline / Cloud-Backed Items:** `FileAccessAndHasher.hashFile` catches `FileNotFoundException` and maps cloud-offline provider messages to `FileHashStatus.CLOUD_ITEM_OFFLINE` and `FileAccessStatus.CLOUD_ITEM_OFFLINE` (otherwise `PROVIDER_UNAVAILABLE`).
- **Null Streams & Null Cursors:** A `null` `InputStream` from `ContentResolver.openInputStream` maps to `FileHashStatus.PROVIDER_UNAVAILABLE` / `FileAccessStatus.PROVIDER_UNAVAILABLE` (`sha256 = null`). Null directory/MediaStore cursors produce explicit errors and `isComplete = false`.
- **Provider Exceptions:** `SecurityException` maps to `PERMISSION_DENIED`; generic I/O exceptions map to `READ_ERROR`; coroutine `CancellationException` is always rethrown to preserve structured concurrency.

---

## 6. Metadata and Hashing Limitations

Implemented in `FileAccessAndHasher.kt`:

- **Streaming SHA-256:** `hashFile` reads via a fixed **64 KB** (`64 * 1024` bytes) buffer on `Dispatchers.IO`, never loading entire files into heap memory, and validates output with `Sha256Hex.isValid`.
- **Mid-Read Modification Detection:** If `expectedSizeBytes > 0` and `totalBytesRead != expectedSizeBytes`, `hashFile` returns `FileHashStatus.FILE_CHANGED_DURING_HASHING` with `sha256 = null` instead of persisting an inconsistent digest.
- **Provider Metadata Gaps:** Many SAF `DocumentsProvider` implementations do not expose `createdAtEpochMillis`, exact `sizeBytes`, or `isTrashed`. These remain `null` rather than fabricated.
- **Directory & Unreadable Entries:** Directories return `FileHashStatus.NOT_ATTEMPTED`; failed reads always return `sha256 = null` per `FileScanItem` invariants.

---

## 7. Samsung, Huawei, and Redmi OEM Considerations (Not Tested)

> **Status:** **NOT TESTED.** None of the behaviors below have been executed or validated on Samsung, Huawei, or Redmi physical devices. They are documented strictly as known Android OEM ecosystem considerations for future physical-device QA:

- **Background & Process Termination:** One UI (Samsung), EMUI/HarmonyOS (Huawei), and MIUI/HyperOS (Redmi/Xiaomi) frequently apply vendor battery/background restrictions beyond stock AOSP WorkManager scheduling, which may terminate processes holding temporary Photo Picker grants or delay background workers.
- **Vendor Gallery & DocumentsUI Variations:** Some OEM ROMs customize the default DocumentsUI or Photo Picker UI, or alter URI authority/metadata availability (e.g., missing `DATE_MODIFIED` or `SIZE` on third-party/OEM gallery providers, or differing `takePersistableUriPermission` support for Photo Picker URIs).
- **Permission Auto-Reset & Hibernation:** OEM permission managers may revoke unused SAF/MediaStore permissions aggressively between sessions.

---

## 8. Known Limitations of Ordinary Android Apps

As a standard unprivileged Android application (without root, ADB shell privileges, or system/OEM firmware signatures), this app **cannot**:

1. **Guarantee Protection Against an Unlocked Technician:** If the device owner hands over an unlocked device (or reveals the PIN/passcode), a technician has full interactive access to apps, settings, and storage; the app can only observe evidence within its permitted boundaries.
2. **Identify Exact Files Transferred via USB/MTP:** Standard Android apps have no API access to the system `MtpService` transfer queue or exact filenames/hashes copied over USB/MTP.
3. **Monitor Files Outside Selected & Accessible Scope:** The app cannot read or hash `/data/data/*` (other apps' private directories), system partitions, hidden unshared directories, or folders/media collections where the user did not grant SAF or MediaStore permission.
4. **Prevent File Tampering:** The app performs read-only auditing of accessible URIs; it cannot block writes or deletions by other apps or system users.
5. **Reconstruct Deleted File Contents:** If a file is removed or its permission revoked prior to a scan, content hashing cannot be performed; only prior baseline metadata/hashes (if captured earlier) remain available.

---

## 9. Testing Already Performed

| Verification Method | Scope Covered | Status / Notes |
|---|---|---|
| **Source Inspection** | All Person B files (`SafFolderManager`, `SafFolderEnumerator`, `FileAccessAndHasher`, `MediaStoreAccessManager`, `MediaStoreModels`, `MediaStorePickerViewModel`, `MediaStorePickerScreen`, `SafFolderPickerScreen`, `FolderPickerViewModel`, `EdgeCaseHandler`) and Person A contracts (`FileScanItem`, `Enums`) | **Completed** |
| **JVM Unit Tests** | SAF permission revocation/target-unavailable/error evaluation, enumeration null cursors & extras, streaming SHA-256 & 64KB buffer, `MediaStoreAccessManager` API 26–34+ permissions, `IS_TRASHED` cursor parsing & `MATCH_INCLUDE`, `MediaStoreItem.toFileScanItem`, Photo Picker `UriAccessLifetime` & `ON_RESUME` re-check, `FolderPickerViewModel`, `MediaStorePickerViewModel` | **Executed via `:app:testDebugUnitTest`** |
| **Robolectric Tests** | `SafFolderManagerRobolectricTest` exercising real `android.net.Uri` and `android.provider.DocumentsContract` (`getTreeDocumentId`, `buildChildDocumentsUriUsingTree`, `buildDocumentUriUsingTree`, `isTreeUri`, encoded `%3A` vs decoded `:` duplicate detection) | **Executed via `:app:testDebugUnitTest`** |
| **Simulated Self-Test** | `EdgeCaseTestRunner` (`EdgeCaseHandler.kt`): 7 synthetic in-memory edge-case scenarios (100 MB simulated stream, depth > 50 recursion, simulated cloud offline, simulated read error, simulated `SecurityException`, moved folder, null provider stream) | **Simulated only — not real storage I/O** |
| **Android Emulator** | Full app runtime flows | **Not Run** |
| **Physical Device** | Real device SAF, MediaStore, Photo Picker, and OEM behavior | **Not Tested (Pending)** |

---

## 10. Physical-Device Testing Still Pending

Before production or field use, the following manual/instrumented checks must be run on real devices across Android API 26–35+:

1. **Real SAF Providers:** Pick folders from Internal Storage, SD Card, USB OTG, and cloud providers (e.g., Google Drive); verify folder deletion/rename, SD unmount (`TargetUnavailable`), and permission revocation (`PermissionRevoked`) plus re-grant preserving target identity.
2. **Real MediaStore Queries:** Verify `FULL`, `PARTIAL` (`READ_MEDIA_VISUAL_USER_SELECTED` on Android 14+), and `DENIED` transitions from system Settings, and verify `IS_TRASHED` (`MATCH_INCLUDE`) behavior on API 30+ real media trash bins.
3. **Real System Photo Picker:** Verify `PickMultipleVisualMedia` across images and videos, check whether `takePersistableUriPermission` succeeds or stays `TEMPORARY`, and confirm `EXPIRED` handling after process kill / device reboot.
4. **Real Cloud-Backed Files & Large Media:** Verify offline cloud file error mapping and streaming SHA-256 performance/thermal behavior on multi-gigabyte real video files.
5. **OEM Device Matrix:** Test on physical Samsung (One UI), Huawei (EMUI/HarmonyOS), and Redmi/Xiaomi (MIUI/HyperOS) devices.
