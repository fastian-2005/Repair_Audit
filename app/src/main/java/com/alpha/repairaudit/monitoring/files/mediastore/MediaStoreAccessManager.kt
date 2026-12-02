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
    private val queryCategoryPage: ((category: MediaCategory, limit: Int, offset: Int) -> MediaStoreQueryResult)? = null,
    private val fileHasher: FileAccessAndHasher,
    private val parseUri: (String) -> Uri? = {
        try {
            Uri.parse(it)
        } catch (_: Exception) {
            null
        }
    },
    private val sdkVersionProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val queryCategoryUpperBound: ((category: MediaCategory) -> MediaStoreQueryResult)? = null,
    private val queryCategoryAfterId: ((
        category: MediaCategory,
        limit: Int,
        afterId: String?,
        upperBoundId: String
    ) -> MediaStoreQueryResult)? = null,
    private val mediaStoreConsistencyToken: (() -> String?)? = null,
    /**
     * Maximum enumeration passes for one category when the MediaStore version/generation moves
     * during a pass. Later passes re-enumerate the whole category and reuse hashes computed earlier
     * in the same call only for items whose id, URI, size and modification time are unchanged.
     */
    private val maxConsistencyAttempts: Int = 3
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
        onItemProcessed: ((index: Int, item: MediaStoreItem) -> Unit)? = null,
        onRescanStarted: (() -> Unit)? = null
    ): MediaStoreScanResult {
        val attempts = maxConsistencyAttempts.coerceAtLeast(1)
        var inRunHashes: Map<String, InRunHash> = emptyMap()
        var attempt = 1
        while (true) {
            val result = scanCategoryPass(
                category, limit, priorHashProvider, onProgress, pageSize, onItemProcessed, inRunHashes
            )
            if (SNAPSHOT_CHANGED_ERROR !in result.errors || attempt >= attempts) {
                if (attempt > 1 && SNAPSHOT_CHANGED_ERROR in result.errors) {
                    return result.copy(
                        errors = result.errors +
                            "MediaStore kept changing during $attempt enumeration passes; the inventory is PARTIAL."
                    )
                }
                return result
            }
            // The snapshot moved: enumerate again, reusing this call's hashes for unchanged items.
            inRunHashes = result.items.asSequence()
                .filter { it.hashStatus == FileHashStatus.SUCCESS && it.sha256 != null }
                .mapNotNull { item ->
                    val id = item.mediaId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val size = item.sizeBytes ?: return@mapNotNull null
                    val modified = item.dateModifiedEpochMillis ?: return@mapNotNull null
                    id to InRunHash(item.documentUri, size, modified, item.sha256!!)
                }
                .toMap()
            attempt++
            currentCoroutineContext().ensureActive()
            onRescanStarted?.invoke()
        }
    }

    private data class InRunHash(
        val documentUri: String,
        val sizeBytes: Long,
        val modifiedAtEpochMillis: Long,
        val sha256: String
    )

    private suspend fun scanCategoryPass(
        category: MediaCategory,
        limit: Int,
        priorHashProvider: ((MediaStoreItem) -> ReusedHashInfo?)?,
        onProgress: ((hashedCount: Int, totalCount: Int) -> Unit)?,
        pageSize: Int,
        onItemProcessed: ((index: Int, item: MediaStoreItem) -> Unit)?,
        inRunHashes: Map<String, InRunHash>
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

        val effectivePageSize = pageSize.coerceAtLeast(1)
        val initialLimit = minOf(limit.coerceAtLeast(0), effectivePageSize)
        val consistencyTokenBefore = readConsistencyToken()
        val keysetPagination = queryCategoryUpperBound != null && queryCategoryAfterId != null
        var upperBoundId: String? = null
        val queryResult = if (keysetPagination) {
            val bounds = queryCategoryUpperBound.invoke(category)
            if (bounds.error != null) {
                return@withContext MediaStoreScanResult(
                    category = category,
                    accessLevel = access.accessLevel,
                    totalItemsCount = 0,
                    hashedItemsCount = 0,
                    failedItemsCount = 0,
                    items = emptyList(),
                    errors = listOf(bounds.error),
                    isTruncated = false,
                    isComplete = false,
                    isEnumerationComplete = false
                )
            }
            upperBoundId = bounds.items.firstOrNull()?.mediaId
            if (upperBoundId == null) {
                MediaStoreQueryResult(emptyList())
            } else {
                queryCategoryAfterId!!.invoke(category, initialLimit, null, upperBoundId!!)
            }
        } else if (queryCategoryPage != null) {
            queryCategoryPage.invoke(category, initialLimit, 0)
        } else {
            queryItems(category, initialLimit)
        }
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

        val processedItems = ArrayList<MediaStoreItem>()
        val errors = mutableListOf<String>()
        var hashedCount = 0
        var failedCount = 0
        val effectiveLimit = limit.coerceAtLeast(0)
        var offset = 0
        var lastMediaId: String? = null
        var isFirstPage = true
        var isTruncated = queryCategoryPage == null && !keysetPagination && queryResult.isTruncated
        var enumerationComplete = !(queryCategoryPage == null && !keysetPagination && queryResult.isTruncated)
        if (queryCategoryPage == null && !keysetPagination && queryResult.isTruncated) {
            errors.add("MediaStore query was truncated at the configured limit ($limit items).")
        }
        val seenMediaIds = mutableSetOf<String>()
        val seenUris = mutableSetOf<String>()
        var repeatedRecordCount = 0
        var globalIndex = 0
        var reachedOverallLimit = false

        while (true) {
            currentCoroutineContext().ensureActive()
            val remaining = effectiveLimit - processedItems.size
            if (remaining <= 0) {
                reachedOverallLimit = true
                isTruncated = true
                errors.add("MediaStore scan reached its configured limit ($effectiveLimit items); additional items may exist.")
                enumerationComplete = false
                break
            }

            val requestedPageSize = minOf(effectivePageSize, remaining)
            val pageResult = if (isFirstPage) {
                queryResult
            } else if (keysetPagination) {
                queryCategoryAfterId!!.invoke(category, requestedPageSize, lastMediaId, upperBoundId!!)
            } else {
                queryCategoryPage?.invoke(category, requestedPageSize, offset)
                    ?: break
            }

            if (pageResult.error != null) {
                errors.add(pageResult.error)
                enumerationComplete = false
                break
            }
            val pageItems = pageResult.items
                .filter { item ->
                    val mediaKey = item.mediaId?.takeIf { it.isNotBlank() }
                    val uriKey = item.documentUri.takeIf { it.isNotBlank() }
                    val duplicate = (mediaKey != null && mediaKey in seenMediaIds) ||
                        (uriKey != null && uriKey in seenUris)
                    if (!duplicate) {
                        mediaKey?.let(seenMediaIds::add)
                        uriKey?.let(seenUris::add)
                        true
                    } else {
                        repeatedRecordCount++
                        false
                    }
                }
                .take(remaining)

            if (pageItems.isEmpty()) {
                if (repeatedRecordCount > 0) {
                    isTruncated = true
                    errors.add("MediaStore pagination returned duplicate records across pages; collection consistency could not be verified.")
                    enumerationComplete = false
                }
                break
            }

            for (item in pageItems) {
                currentCoroutineContext().ensureActive()

                val uriStr = item.documentUri
                val parsedUri = parseUri(uriStr)

                val inRunHash = item.mediaId?.let { inRunHashes[it] }?.takeIf { cached ->
                    cached.documentUri == uriStr &&
                        cached.sizeBytes == item.sizeBytes &&
                        cached.modifiedAtEpochMillis == item.dateModifiedEpochMillis
                }
                val reusedSha256 = inRunHash?.sha256 ?: priorHashProvider?.invoke(item)?.sha256
                val hashResult = if (reusedSha256 != null) {
                    FileHashResult(
                        documentUri = uriStr,
                        sha256 = reusedSha256,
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
                onProgress?.invoke(globalIndex + 1, maxOf(globalIndex + 1, processedItems.size))
                globalIndex++
            }

            if (keysetPagination) {
                val pageIds = pageItems.mapNotNull { it.mediaId?.toLongOrNull() }
                if (pageIds.size != pageItems.size ||
                    pageIds.zipWithNext().any { (before, after) -> after <= before } ||
                    (lastMediaId?.toLongOrNull()?.let { previous -> pageIds.firstOrNull()?.let { it <= previous } } == true) ||
                    (upperBoundId?.toLongOrNull()?.let { upper -> pageIds.any { it > upper } } == true)
                ) {
                    errors.add("MediaStore keyset pagination returned missing or out-of-order _ID values.")
                    enumerationComplete = false
                    break
                }
                lastMediaId = pageItems.lastOrNull()?.mediaId
            } else {
                offset += pageResult.items.size
            }
            isFirstPage = false
            if (processedItems.size >= effectiveLimit) {
                if (queryCategoryPage == null && !keysetPagination) break
                continue
            }
            if (repeatedRecordCount > 0) {
                isTruncated = true
                errors.add("MediaStore pagination returned duplicate records across pages; collection consistency could not be verified.")
                enumerationComplete = false
                break
            }
            if (pageResult.items.size < requestedPageSize) break
            if (queryCategoryPage == null && !keysetPagination) break
        }

        val consistencyWarnings = mutableListOf<String>()
        if (mediaStoreConsistencyToken == null) {
            val warning = "MediaStore snapshot consistency could not be verified on this Android version; the inventory is PARTIAL despite stable _ID pagination."
            consistencyWarnings += warning
            errors += warning
            enumerationComplete = false
        } else {
            val consistencyTokenAfter = readConsistencyToken()
            when {
                consistencyTokenBefore == null || consistencyTokenAfter == null -> {
                    val warning = "MediaStore version/generation was unavailable; snapshot consistency could not be verified, so the inventory is PARTIAL."
                    consistencyWarnings += warning
                    errors += warning
                    enumerationComplete = false
                }
                consistencyTokenBefore != consistencyTokenAfter -> {
                    errors += SNAPSHOT_CHANGED_ERROR
                    enumerationComplete = false
                }
            }
        }

        return@withContext MediaStoreScanResult(
            category = category,
            accessLevel = access.accessLevel,
            totalItemsCount = processedItems.size,
            hashedItemsCount = hashedCount,
            failedItemsCount = failedCount,
            items = processedItems,
            errors = errors,
            isTruncated = isTruncated,
            isComplete = errors.isEmpty() && enumerationComplete,
            isEnumerationComplete = enumerationComplete,
            consistencyWarnings = consistencyWarnings
        )
    }

    private fun readConsistencyToken(): String? = try {
        mediaStoreConsistencyToken?.invoke()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        null
    }

    companion object {
        internal const val SNAPSHOT_CHANGED_ERROR =
            "MediaStore version or generation changed during enumeration; this result is not a consistent snapshot."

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
                queryCategoryPage = { category, limit, offset ->
                    queryCategoryFromContentResolver(contentResolver, category, limit, offset = offset)
                },
                fileHasher = fileHasher,
                parseUri = { try { Uri.parse(it) } catch (_: Exception) { null } },
                sdkVersionProvider = { Build.VERSION.SDK_INT },
                ioDispatcher = Dispatchers.IO,
                queryCategoryUpperBound = { category ->
                    queryCategoryFromContentResolver(
                        contentResolver, category, limit = 1, sortById = true, descending = true
                    )
                },
                queryCategoryAfterId = { category, limit, afterId, upperBoundId ->
                    queryCategoryFromContentResolver(
                        contentResolver, category, limit, afterId = afterId, upperBoundId = upperBoundId,
                        sortById = true
                    )
                },
                mediaStoreConsistencyToken = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val volume = MediaStore.VOLUME_EXTERNAL
                        "${MediaStore.getVersion(context, volume)}:${MediaStore.getGeneration(context, volume)}"
                    } else {
                        null
                    }
                }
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
            offset: Int = 0,
            afterId: String? = null,
            upperBoundId: String? = null,
            sortById: Boolean = false,
            descending: Boolean = false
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
                    if (sortById) arrayOf(MediaStore.MediaColumns._ID)
                    else arrayOf(MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns._ID)
                )
                putInt(
                    ContentResolver.QUERY_ARG_SORT_DIRECTION,
                    if (sortById && !descending) ContentResolver.QUERY_SORT_DIRECTION_ASCENDING
                    else ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
                )
                putInt(ContentResolver.QUERY_ARG_LIMIT, queryLimitPlusOne)
                if (sortById) {
                    val conditions = mutableListOf<String>()
                    val arguments = mutableListOf<String>()
                    afterId?.let {
                        conditions += "${MediaStore.MediaColumns._ID} > ?"
                        arguments += it
                    }
                    upperBoundId?.let {
                        conditions += "${MediaStore.MediaColumns._ID} <= ?"
                        arguments += it
                    }
                    if (conditions.isNotEmpty()) {
                        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, conditions.joinToString(" AND "))
                        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arguments.toTypedArray())
                    }
                } else if (offset > 0) {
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
            var missingMediaId = false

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
                    if (mediaId.isNullOrBlank()) {
                        missingMediaId = true
                        continue
                    }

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
                error = if (missingMediaId) "MediaStore returned a row without a stable _ID; enumeration is incomplete." else null
            )
        }
    }
}
