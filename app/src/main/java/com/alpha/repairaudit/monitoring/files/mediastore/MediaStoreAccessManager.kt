package com.alpha.repairaudit.monitoring.files.mediastore

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.alpha.repairaudit.core.model.FileAccessStatus
import com.alpha.repairaudit.core.model.FileHashStatus
import com.alpha.repairaudit.monitoring.files.FileAccessAndHasher
import com.alpha.repairaudit.monitoring.files.FileHashResult
import com.alpha.repairaudit.monitoring.files.ReusedHashInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Manages MediaStore access, permission verification across Android SDK versions (API 26-34+),
 * category queries (Images, Video, Audio), and streaming SHA-256 hash calculation
 * in accordance with Subtask B1.7.
 */
class MediaStoreAccessManager(
    private val checkPermission: (permission: String) -> Boolean,
    private val queryCategory: (category: MediaCategory, limit: Int) -> MediaStoreQueryResult,
    private val fileHasher: FileAccessAndHasher,
    private val parseUri: (String) -> Uri? = {
        try {
            Uri.parse(it)
        } catch (_: Exception) {
            null
        }
    },
    private val sdkVersionProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    /**
     * Evaluates runtime permissions for a given [MediaCategory] and returns its [MediaCategoryAccess] status.
     * Handles full, partial (API 34+ READ_MEDIA_VISUAL_USER_SELECTED), and denied access levels.
     */
    fun checkCategoryAccess(category: MediaCategory): MediaCategoryAccess {
        val sdk = sdkVersionProvider()
        val requiredPerms = getRequiredPermissionsForCategory(category, sdk)
        val grantedPerms = requiredPerms.filter { checkPermission(it) }

        val accessLevel = when {
            sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                // Android 14+ (API 34+) partial visual media access
                when (category) {
                    MediaCategory.IMAGES, MediaCategory.VIDEO -> {
                        val fullPerm = if (category == MediaCategory.IMAGES) {
                            Manifest.permission.READ_MEDIA_IMAGES
                        } else {
                            Manifest.permission.READ_MEDIA_VIDEO
                        }
                        val userSelectedPerm = Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED

                        if (checkPermission(fullPerm)) {
                            PermissionAccessLevel.FULL
                        } else if (checkPermission(userSelectedPerm)) {
                            PermissionAccessLevel.PARTIAL
                        } else {
                            PermissionAccessLevel.DENIED
                        }
                    }
                    MediaCategory.AUDIO -> {
                        if (checkPermission(Manifest.permission.READ_MEDIA_AUDIO)) {
                            PermissionAccessLevel.FULL
                        } else {
                            PermissionAccessLevel.DENIED
                        }
                    }
                }
            }
            sdk >= Build.VERSION_CODES.TIRAMISU -> {
                val targetPerm = when (category) {
                    MediaCategory.IMAGES -> Manifest.permission.READ_MEDIA_IMAGES
                    MediaCategory.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                    MediaCategory.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                }
                if (checkPermission(targetPerm)) PermissionAccessLevel.FULL else PermissionAccessLevel.DENIED
            }
            else -> {
                if (checkPermission(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                    PermissionAccessLevel.FULL
                } else {
                    PermissionAccessLevel.DENIED
                }
            }
        }

        val detailsStr = when (accessLevel) {
            PermissionAccessLevel.FULL -> "Full media collection access granted"
            PermissionAccessLevel.PARTIAL -> "Partial media access (user-selected items only)"
            PermissionAccessLevel.DENIED -> "Required permission denied: ${requiredPerms.joinToString()}"
            PermissionAccessLevel.UNSUPPORTED -> "Category not supported on current Android SDK ($sdk)"
        }

        return MediaCategoryAccess(
            category = category,
            accessLevel = accessLevel,
            requiredPermissions = requiredPerms,
            grantedPermissions = grantedPerms,
            accessibleItemsCount = 0,
            details = detailsStr
        )
    }

    /**
     * Inspects accessibility across all supported V1 MediaStore categories (Images, Video, Audio).
     */
    fun checkAllCategoriesAccess(): Map<MediaCategory, MediaCategoryAccess> {
        return MediaCategory.entries.associateWith { category ->
            checkCategoryAccess(category)
        }
    }

    /**
     * Safely queries enumerated items for a given [MediaCategory] up to [limit] records off the main thread.
     * Distinguishes query errors, null cursors, and truncation from genuinely empty collections.
     */
    suspend fun queryItems(category: MediaCategory, limit: Int = 1000): MediaStoreQueryResult = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()

        if (limit <= 0) {
            return@withContext MediaStoreQueryResult(
                items = emptyList(),
                isTruncated = false,
                error = "Invalid MediaStore query limit: $limit"
            )
        }

        val access = checkCategoryAccess(category)
        if (access.accessLevel == PermissionAccessLevel.DENIED || access.accessLevel == PermissionAccessLevel.UNSUPPORTED) {
            return@withContext MediaStoreQueryResult(
                items = emptyList(),
                isTruncated = false,
                error = access.details ?: "Access denied for ${category.name}"
            )
        }

        try {
            queryCategory(category, limit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (secEx: SecurityException) {
            MediaStoreQueryResult(
                items = emptyList(),
                isTruncated = false,
                error = "SecurityException querying ${category.name}: ${secEx.localizedMessage ?: "Permission denied"}"
            )
        } catch (ex: Exception) {
            MediaStoreQueryResult(
                items = emptyList(),
                isTruncated = false,
                error = "Failed querying ${category.name}: ${ex.localizedMessage ?: ex::class.java.simpleName}"
            )
        }
    }

    /**
     * Scans items in a [MediaCategory] off the main thread and streamingly computes SHA-256 hashes using 64KB buffers,
     * optionally consulting [priorHashProvider] for incremental scans (B7.2) to reuse verified hashes for unchanged items.
     * Reports query failures, null cursors, and result truncation accurately as incomplete ([MediaStoreScanResult.isComplete] = false).
     */
    suspend fun scanCategoryWithHashes(
        category: MediaCategory,
        limit: Int = 100,
        priorHashProvider: ((MediaStoreItem) -> ReusedHashInfo?)? = null,
        onProgress: ((hashedCount: Int, totalCount: Int) -> Unit)? = null,
        pageSize: Int = 250,
        onItemProcessed: ((index: Int, item: MediaStoreItem) -> Unit)? = null
    ): MediaStoreScanResult = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()

        val access = checkCategoryAccess(category)
        if (access.accessLevel == PermissionAccessLevel.DENIED || access.accessLevel == PermissionAccessLevel.UNSUPPORTED) {
            return@withContext MediaStoreScanResult(
                category = category,
                accessLevel = access.accessLevel,
                totalItemsCount = 0,
                hashedItemsCount = 0,
                failedItemsCount = 0,
                items = emptyList(),
                errors = listOf(access.details ?: "Permission denied for ${category.name}"),
                isTruncated = false,
                isComplete = false
            )
        }

        val queryResult = queryItems(category, limit)
        if (queryResult.error != null) {
            return@withContext MediaStoreScanResult(
                category = category,
                accessLevel = access.accessLevel,
                totalItemsCount = 0,
                hashedItemsCount = 0,
                failedItemsCount = 0,
                items = emptyList(),
                errors = listOf(queryResult.error),
                isTruncated = queryResult.isTruncated,
                isComplete = false
            )
        }

        val rawItems = queryResult.items
        if (rawItems.isEmpty()) {
            return@withContext MediaStoreScanResult(
                category = category,
                accessLevel = access.accessLevel,
                totalItemsCount = 0,
                hashedItemsCount = 0,
                failedItemsCount = 0,
                items = emptyList(),
                errors = if (queryResult.isTruncated) {
                    listOf("MediaStore query was truncated for ${category.name}.")
                } else {
                    emptyList()
                },
                isTruncated = queryResult.isTruncated,
                isComplete = !queryResult.isTruncated
            )
        }

        val processedItems = ArrayList<MediaStoreItem>(rawItems.size)
        val errors = mutableListOf<String>()
        var hashedCount = 0
        var failedCount = 0
        val effectivePageSize = pageSize.coerceAtLeast(1)
        var globalIndex = 0

        for (page in rawItems.chunked(effectivePageSize)) {
            currentCoroutineContext().ensureActive()
            for (item in page) {
                currentCoroutineContext().ensureActive()

                val uriStr = item.documentUri
                val parsedUri = parseUri(uriStr)

                val reusedHash = priorHashProvider?.invoke(item)
                val hashResult = if (reusedHash != null) {
                    FileHashResult(
                        documentUri = uriStr,
                        sha256 = reusedHash.sha256,
                        hashStatus = FileHashStatus.SUCCESS,
                        accessStatus = FileAccessStatus.READABLE,
                        bytesRead = item.sizeBytes ?: 0L,
                        details = null
                    )
                } else if (parsedUri != null) {
                    try {
                        fileHasher.hashFile(parsedUri, item.sizeBytes)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (secEx: SecurityException) {
                        FileHashResult(
                            documentUri = uriStr,
                            sha256 = null,
                            hashStatus = FileHashStatus.PERMISSION_DENIED,
                            accessStatus = FileAccessStatus.PERMISSION_DENIED,
                            bytesRead = 0L,
                            details = "SecurityException: ${secEx.localizedMessage}"
                        )
                    } catch (ex: Exception) {
                        FileHashResult(
                            documentUri = uriStr,
                            sha256 = null,
                            hashStatus = FileHashStatus.READ_ERROR,
                            accessStatus = FileAccessStatus.READ_ERROR,
                            bytesRead = 0L,
                            details = "Stream read error: ${ex.localizedMessage}"
                        )
                    }
                } else {
                    FileHashResult(
                        documentUri = uriStr,
                        sha256 = null,
                        hashStatus = FileHashStatus.PROVIDER_UNAVAILABLE,
                        accessStatus = FileAccessStatus.PROVIDER_UNAVAILABLE,
                        bytesRead = 0L,
                        details = "Invalid or unparseable item URI: $uriStr"
                    )
                }

                if (hashResult.hashStatus == FileHashStatus.SUCCESS) {
                    hashedCount++
                } else {
                    failedCount++
                    hashResult.details?.let { errors.add("Item ${item.mediaId ?: item.documentUri}: $it") }
                }

                val finalItem = item.copy(
                    sha256 = hashResult.sha256,
                    hashStatus = hashResult.hashStatus,
                    accessStatus = hashResult.accessStatus,
                    failureDetails = hashResult.details
                )
                processedItems.add(finalItem)
                onItemProcessed?.invoke(globalIndex, finalItem)
                onProgress?.invoke(globalIndex + 1, rawItems.size)
                globalIndex++
            }
        }

        if (queryResult.isTruncated) {
            errors.add("Result truncated at query limit ($limit items); additional items exist in ${category.name}.")
        }

        return@withContext MediaStoreScanResult(
            category = category,
            accessLevel = access.accessLevel,
            totalItemsCount = processedItems.size,
            hashedItemsCount = hashedCount,
            failedItemsCount = failedCount,
            items = processedItems,
            errors = errors,
            isTruncated = queryResult.isTruncated,
            isComplete = errors.isEmpty() && !queryResult.isTruncated,
            isEnumerationComplete = !queryResult.isTruncated
        )
    }

    companion object {
        fun getRequiredPermissionsForCategory(category: MediaCategory, sdkVersion: Int): List<String> {
            return when {
                sdkVersion >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                    when (category) {
                        MediaCategory.IMAGES -> listOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                        )
                        MediaCategory.VIDEO -> listOf(
                            Manifest.permission.READ_MEDIA_VIDEO,
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                        )
                        MediaCategory.AUDIO -> listOf(Manifest.permission.READ_MEDIA_AUDIO)
                    }
                }
                sdkVersion >= Build.VERSION_CODES.TIRAMISU -> {
                    when (category) {
                        MediaCategory.IMAGES -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
                        MediaCategory.VIDEO -> listOf(Manifest.permission.READ_MEDIA_VIDEO)
                        MediaCategory.AUDIO -> listOf(Manifest.permission.READ_MEDIA_AUDIO)
                    }
                }
                else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }

        /**
         * Standard production factory using Android Context and ContentResolver.
         */
        fun create(context: Context): MediaStoreAccessManager {
            val contentResolver = context.contentResolver
            val fileHasher = FileAccessAndHasher.create(context)
            return MediaStoreAccessManager(
                checkPermission = { permission ->
                    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                },
                queryCategory = { category, limit ->
                    queryCategoryFromContentResolver(contentResolver, category, limit)
                },
                fileHasher = fileHasher,
                parseUri = { try { Uri.parse(it) } catch (_: Exception) { null } },
                sdkVersionProvider = { Build.VERSION.SDK_INT },
                ioDispatcher = Dispatchers.IO
            )
        }

        /**
         * Queries MediaStore collection cursor via ContentResolver using Bundle query args (`limit + 1`
         * for truncation detection and `QUERY_ARG_MATCH_TRASHED = MATCH_INCLUDE` on API 30+ to surface trashed items).
         */
        internal fun queryCategoryFromContentResolver(
            contentResolver: ContentResolver,
            category: MediaCategory,
            limit: Int,
            sdkVersion: Int = Build.VERSION.SDK_INT,
            offset: Int = 0
        ): MediaStoreQueryResult {
            val contentUri = when (category) {
                MediaCategory.IMAGES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                MediaCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                MediaCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }

            val projectionList = mutableListOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED
            )

            if (sdkVersion >= Build.VERSION_CODES.Q) {
                projectionList.add(MediaStore.MediaColumns.RELATIVE_PATH)
                projectionList.add(MediaStore.MediaColumns.IS_PENDING)
            }
            if (sdkVersion >= Build.VERSION_CODES.R) {
                projectionList.add(MediaStore.MediaColumns.IS_TRASHED)
            }

            val queryLimitPlusOne = (limit.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val queryArgs = Bundle().apply {
                putStringArray(
                    ContentResolver.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.MediaColumns.DATE_MODIFIED)
                )
                putInt(
                    ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
                )
                putInt(ContentResolver.QUERY_ARG_LIMIT, queryLimitPlusOne)
                if (offset > 0) {
                    putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
                }
                if (sdkVersion >= Build.VERSION_CODES.R) {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                }
            }

            val cursor = contentResolver.query(
                contentUri,
                projectionList.toTypedArray(),
                queryArgs,
                null
            )

            return readCursorToQueryResult(
                cursor = cursor,
                contentUri = contentUri,
                category = category,
                limit = limit,
                sdkVersion = sdkVersion
            )
        }

        /**
         * Reads a MediaStore [Cursor] into a [MediaStoreQueryResult], treating a null cursor as an error
         * and detecting truncation when more than [limit] valid items are returned.
         */
        internal fun readCursorToQueryResult(
            cursor: Cursor?,
            contentUri: Uri,
            category: MediaCategory,
            limit: Int,
            sdkVersion: Int = Build.VERSION.SDK_INT
        ): MediaStoreQueryResult {
            if (cursor == null) {
                return MediaStoreQueryResult(
                    items = emptyList(),
                    isTruncated = false,
                    error = "MediaStore provider returned null cursor for ${category.name}"
                )
            }

            val items = mutableListOf<MediaStoreItem>()
            var isTruncated = false

            cursor.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val addedIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val modIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)

                val relPathIdx = if (sdkVersion >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else -1

                val pendingIdx = if (sdkVersion >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                } else -1

                val trashedIdx = if (sdkVersion >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else -1

                while (c.moveToNext()) {
                    val mediaId = if (idIdx >= 0 && !c.isNull(idIdx)) c.getString(idIdx) else null
                    if (mediaId.isNullOrBlank()) continue

                    if (items.size >= limit) {
                        isTruncated = true
                        break
                    }

                    val displayName = if (nameIdx >= 0 && !c.isNull(nameIdx)) c.getString(nameIdx) else null
                    val mimeType = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) c.getString(mimeIdx) else null
                    val sizeBytes = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).takeIf { it >= 0 } else null

                    val dateAddedSec = if (addedIdx >= 0 && !c.isNull(addedIdx)) c.getLong(addedIdx).takeIf { it >= 0 } else null
                    val dateAddedMs = dateAddedSec?.let { it * 1000L }

                    val dateModSec = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx).takeIf { it >= 0 } else null
                    val dateModMs = dateModSec?.let { it * 1000L }

                    val relativePath = if (relPathIdx >= 0 && !c.isNull(relPathIdx)) c.getString(relPathIdx) else null

                    val isPending = if (pendingIdx >= 0 && !c.isNull(pendingIdx)) c.getInt(pendingIdx) == 1 else null
                    val isTrashed = if (trashedIdx >= 0 && !c.isNull(trashedIdx)) c.getInt(trashedIdx) == 1 else null

                    val docUri = try {
                        Uri.withAppendedPath(contentUri, mediaId).toString()
                    } catch (_: Exception) {
                        "$contentUri/$mediaId"
                    }

                    items.add(
                        MediaStoreItem(
                            documentUri = docUri,
                            mediaId = mediaId,
                            displayName = displayName,
                            mimeType = mimeType,
                            sizeBytes = sizeBytes,
                            dateModifiedEpochMillis = dateModMs,
                            category = category,
                            relativePath = relativePath,
                            isTrashed = isTrashed,
                            isPending = isPending,
                            accessStatus = FileAccessStatus.READABLE,
                            dateAddedEpochMillis = dateAddedMs
                        )
                    )
                }
            }

            return MediaStoreQueryResult(
                items = items,
                isTruncated = isTruncated,
                error = null
            )
        }
    }
}
