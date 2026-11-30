package com.alpha.repairaudit.ui.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategoryAccess
import com.alpha.repairaudit.monitoring.files.mediastore.PermissionAccessLevel

/**
 * Overall outcome after requesting or evaluating Android media permissions for a selected scope.
 */
enum class StoragePermissionOutcome {
    /** All selected media categories have full collection access. */
    GRANTED,

    /** Android 14+ limited visual media access (user-selected photos/videos) or mixed partial access. */
    LIMITED,

    /** One or more selected categories were denied, and the user can still be prompted again. */
    DENIED,

    /** One or more required permissions were denied with "Don't ask again" (rationale false). */
    PERMANENTLY_DENIED,

    /** No media categories are currently selected in the monitoring scope. */
    NO_SCOPE_SELECTED
}

/**
 * Exact Android runtime permissions required for a selected set of [MediaCategory] items.
 */
data class ScopePermissionPlan(
    val selectedCategories: Set<MediaCategory>,
    val permissionsToRequest: List<String>,
    val sdkInt: Int
)

/**
 * Evaluated permission response combining the overall [StoragePermissionOutcome],
 * guidance message, and whether the UI should surface an App Settings shortcut.
 */
data class StoragePermissionEvaluation(
    val outcome: StoragePermissionOutcome,
    val message: String,
    val shouldOfferSelectMoreVisualMedia: Boolean,
    val shouldOfferAppSettings: Boolean
)

/**
 * Pure, testable controller for B4.2 Storage Permission Handling across Android SDK levels (26–37):
 * computes scope-driven permission requests and accurately classifies granted, limited,
 * denied, and permanently denied outcomes.
 */
object StoragePermissionController {

    /**
     * Resolves only the Android media permissions required for [selectedCategories] on [sdkInt].
     */
    fun buildPermissionPlan(
        selectedCategories: Set<MediaCategory>,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): ScopePermissionPlan {
        if (selectedCategories.isEmpty()) {
            return ScopePermissionPlan(
                selectedCategories = emptySet(),
                permissionsToRequest = emptyList(),
                sdkInt = sdkInt
            )
        }

        val permissions = linkedSetOf<String>()
        when {
            sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                if (MediaCategory.IMAGES in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
                }
                if (MediaCategory.VIDEO in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                if (MediaCategory.AUDIO in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_AUDIO)
                }
                if (MediaCategory.IMAGES in selectedCategories || MediaCategory.VIDEO in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
            }
            sdkInt >= Build.VERSION_CODES.TIRAMISU -> {
                if (MediaCategory.IMAGES in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
                }
                if (MediaCategory.VIDEO in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                if (MediaCategory.AUDIO in selectedCategories) {
                    permissions.add(Manifest.permission.READ_MEDIA_AUDIO)
                }
            }
            else -> {
                permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }

        return ScopePermissionPlan(
            selectedCategories = selectedCategories,
            permissionsToRequest = permissions.toList(),
            sdkInt = sdkInt
        )
    }

    /**
     * Evaluates the outcome after an `ActivityResultContracts.RequestMultiplePermissions` callback
     * (or an explicit permission check), distinguishing full grant, Android 14+ limited access,
     * standard denial, and permanent denial requiring App Settings.
     */
    fun evaluateOutcome(
        selectedCategories: Set<MediaCategory>,
        categoryAccessMap: Map<MediaCategory, MediaCategoryAccess>,
        grantResults: Map<String, Boolean> = emptyMap(),
        shouldShowRationale: Map<String, Boolean> = emptyMap(),
        wasRequestedByUser: Boolean = grantResults.isNotEmpty()
    ): StoragePermissionEvaluation {
        if (selectedCategories.isEmpty()) {
            return StoragePermissionEvaluation(
                outcome = StoragePermissionOutcome.NO_SCOPE_SELECTED,
                message = "Select at least one media category (Images, Video, or Audio) in your monitoring scope before requesting permissions.",
                shouldOfferSelectMoreVisualMedia = false,
                shouldOfferAppSettings = false
            )
        }

        val selectedStatuses = selectedCategories.mapNotNull { categoryAccessMap[it] }
        val allFull = selectedStatuses.size == selectedCategories.size &&
            selectedStatuses.all { it.accessLevel == PermissionAccessLevel.FULL }

        if (allFull) {
            return StoragePermissionEvaluation(
                outcome = StoragePermissionOutcome.GRANTED,
                message = "Full access granted for selected scope (${selectedCategories.joinToString { it.name }}).",
                shouldOfferSelectMoreVisualMedia = false,
                shouldOfferAppSettings = false
            )
        }

        val hasAnyPartial = selectedStatuses.any { it.accessLevel == PermissionAccessLevel.PARTIAL }
        val deniedCategories = selectedStatuses.filter { it.accessLevel == PermissionAccessLevel.DENIED }

        if (hasAnyPartial) {
            val partialNames = selectedStatuses
                .filter { it.accessLevel == PermissionAccessLevel.PARTIAL }
                .joinToString { it.category.name }
            val extraDeniedNote = if (deniedCategories.isNotEmpty()) {
                " Denied: ${deniedCategories.joinToString { it.category.name }}."
            } else {
                ""
            }
            return StoragePermissionEvaluation(
                outcome = StoragePermissionOutcome.LIMITED,
                message = "Limited visual media access granted ($partialNames: user-selected items only).$extraDeniedNote You can select more photos/videos or grant full access in App Settings.",
                shouldOfferSelectMoreVisualMedia = true,
                shouldOfferAppSettings = true
            )
        }

        val deniedPermissionsFromCallback = grantResults
            .filterValues { granted -> !granted }
            .keys

        val permanentlyDenied = wasRequestedByUser && deniedPermissionsFromCallback.any { perm ->
            shouldShowRationale[perm] == false
        }

        return if (permanentlyDenied) {
            StoragePermissionEvaluation(
                outcome = StoragePermissionOutcome.PERMANENTLY_DENIED,
                message = "Media permissions were denied with 'Don't ask again' or restricted by system policy. Open App Settings to enable access, or use System Photo Picker for individual selections.",
                shouldOfferSelectMoreVisualMedia = false,
                shouldOfferAppSettings = true
            )
        } else {
            StoragePermissionEvaluation(
                outcome = StoragePermissionOutcome.DENIED,
                message = "Media permissions denied for selected scope (${deniedCategories.joinToString { it.category.name }}). Affected MediaStore categories cannot be scanned unless granted or picked via System Photo Picker.",
                shouldOfferSelectMoreVisualMedia = false,
                shouldOfferAppSettings = true
            )
        }
    }

    /**
     * Builds an [Intent] opening the application's Android Settings page so the user can modify
     * denied or limited media permissions.
     */
    fun buildAppSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
}
