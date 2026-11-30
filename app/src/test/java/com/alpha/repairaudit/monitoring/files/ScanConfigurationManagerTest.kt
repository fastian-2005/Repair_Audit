package com.alpha.repairaudit.monitoring.files

import com.alpha.repairaudit.core.model.ScanTarget
import com.alpha.repairaudit.core.model.ScanTargetType
import com.alpha.repairaudit.fake.FakeFileInventoryRepository
import com.alpha.repairaudit.fake.FakeStore
import com.alpha.repairaudit.monitoring.files.mediastore.MediaCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [ScanConfigurationManager] (B6.1) verifying that selected SAF folders and
 * MediaStore categories are stored, retrieved, observed, and toggled without cross-contamination.
 */
class ScanConfigurationManagerTest {

    @Test
    fun overlappingSafAndMediaTargetsProduceExplicitWarnings() = runBlocking {
        val parent = ScanTarget("saf-parent", ScanTargetType.SAF_FOLDER, "Documents",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val child = ScanTarget("saf-child", ScanTargetType.SAF_FOLDER, "Work",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FWork")

        val snap = manager.saveScope(listOf(parent, child), setOf(MediaCategory.IMAGES))

        assertTrue(snap.overlapWarnings.any { it.contains("cross-provider physical-file identity") })
    }

    private lateinit var store: FakeStore
    private lateinit var repo: FakeFileInventoryRepository
    private lateinit var manager: ScanConfigurationManager

    @Before
    fun setUp() {
        store = FakeStore()
        repo = FakeFileInventoryRepository(store)
        manager = ScanConfigurationManager(repo)
    }

    // ── SAF Folder targets ───────────────────────────────────────────────────

    @Test
    fun getConfiguration_empty_returnsEmptySnapshot() = runBlocking {
        val snap = manager.getConfiguration()
        assertTrue(snap.safTargets.isEmpty())
        assertTrue(snap.mediaTargets.isEmpty())
        assertTrue(snap.selectedMediaCategories.isEmpty())
        assertTrue(snap.isEmpty)
    }

    @Test
    fun replaceSafTargets_storesSafTargetsAndLeavesMediaIntact() = runBlocking {
        // Pre-configure media so we can verify it stays untouched
        manager.saveScope(emptyList(), setOf(MediaCategory.IMAGES, MediaCategory.AUDIO))

        val saf1 = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        val result = manager.replaceSafTargets(listOf(saf1))

        assertEquals(1, result.safTargets.size)
        assertEquals("saf-1", result.safTargets[0].id)
        // MediaStore selection must be preserved
        assertEquals(setOf(MediaCategory.IMAGES, MediaCategory.AUDIO), result.selectedMediaCategories)
        assertEquals(2, result.mediaTargets.size)
    }

    @Test
    fun replaceSafTargets_deduplicatesByTargetId() = runBlocking {
        val saf = ScanTarget("saf-dup", ScanTargetType.SAF_FOLDER, "Dup",
            "content://com.android.externalstorage.documents/tree/primary%3ADup")
        manager.replaceSafTargets(listOf(saf, saf, saf))
        val snap = manager.getConfiguration()
        assertEquals(1, snap.safTargets.size)
    }

    @Test
    fun replaceSafTargets_rejectsNonSafEntries() = runBlocking {
        val badTarget = ScanTarget("ms-img", ScanTargetType.MEDIASTORE_IMAGES, "Images")
        var threw = false
        try {
            manager.replaceSafTargets(listOf(badTarget))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException for non-SAF entry in safTargets", threw)
    }

    // ── MediaStore category targets ──────────────────────────────────────────

    @Test
    fun replaceMediaCategories_storesAllThreeCategories() = runBlocking {
        val snap = manager.replaceMediaCategories(setOf(MediaCategory.IMAGES, MediaCategory.VIDEO, MediaCategory.AUDIO))
        assertEquals(3, snap.mediaTargets.size)
        assertEquals(setOf(MediaCategory.IMAGES, MediaCategory.VIDEO, MediaCategory.AUDIO), snap.selectedMediaCategories)
        // SAF targets should still be empty
        assertTrue(snap.safTargets.isEmpty())
    }

    @Test
    fun replaceMediaCategories_preservesSafTargets() = runBlocking {
        val saf = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs",
            "content://com.android.externalstorage.documents/tree/primary%3ADocs")
        manager.replaceSafTargets(listOf(saf))

        manager.replaceMediaCategories(setOf(MediaCategory.VIDEO))
        val snap = manager.getConfiguration()
        assertEquals(1, snap.safTargets.size)
        assertEquals("saf-1", snap.safTargets[0].id)
        assertEquals(setOf(MediaCategory.VIDEO), snap.selectedMediaCategories)
    }

    @Test
    fun setMediaCategoryEnabled_togglesToTrue() = runBlocking {
        val snap = manager.setMediaCategoryEnabled(MediaCategory.AUDIO, true)
        assertTrue(MediaCategory.AUDIO in snap.selectedMediaCategories)
    }

    @Test
    fun setMediaCategoryEnabled_togglesToFalse() = runBlocking {
        manager.saveScope(emptyList(), setOf(MediaCategory.IMAGES, MediaCategory.AUDIO))
        val snap = manager.setMediaCategoryEnabled(MediaCategory.AUDIO, false)
        assertFalse(MediaCategory.AUDIO in snap.selectedMediaCategories)
        assertTrue(MediaCategory.IMAGES in snap.selectedMediaCategories)
    }

    @Test
    fun setMediaCategoryEnabled_toFalseWhenNotPresent_doesNotThrow() = runBlocking {
        // Should be a no-op
        val snap = manager.setMediaCategoryEnabled(MediaCategory.VIDEO, false)
        assertFalse(MediaCategory.VIDEO in snap.selectedMediaCategories)
    }

    // ── Canonical MediaStore targets ─────────────────────────────────────────

    @Test
    fun canonicalMediaTarget_imagesUsesCanonicalId() {
        val target = ScanConfigurationManager.canonicalMediaTarget(MediaCategory.IMAGES)
        assertEquals("target-images", target.id)
        assertEquals(ScanTargetType.MEDIASTORE_IMAGES, target.type)
    }

    @Test
    fun canonicalMediaTarget_videoUsesCanonicalId() {
        val target = ScanConfigurationManager.canonicalMediaTarget(MediaCategory.VIDEO)
        assertEquals("target-video", target.id)
        assertEquals(ScanTargetType.MEDIASTORE_VIDEO, target.type)
    }

    @Test
    fun canonicalMediaTarget_audioUsesCanonicalId() {
        val target = ScanConfigurationManager.canonicalMediaTarget(MediaCategory.AUDIO)
        assertEquals("target-audio", target.id)
        assertEquals(ScanTargetType.MEDIASTORE_AUDIO, target.type)
    }

    // ── allTargets / getReusableSessionTargets ───────────────────────────────

    @Test
    fun getReusableSessionTargets_returnsSafPlusMediaTargets() = runBlocking {
        val saf = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Docs",
            "content://com.android.externalstorage.documents/tree/primary%3ADocs")
        manager.saveScope(listOf(saf), setOf(MediaCategory.IMAGES))
        val targets = manager.getReusableSessionTargets()
        assertEquals(2, targets.size)
        assertTrue(targets.any { it.id == "saf-1" })
        assertTrue(targets.any { it.id == "target-images" })
    }

    @Test
    fun allTargets_combinesSafAndMediaInOrder() = runBlocking {
        val saf1 = ScanTarget("saf-a", ScanTargetType.SAF_FOLDER, "A",
            "content://com.android.externalstorage.documents/tree/primary%3AA")
        val saf2 = ScanTarget("saf-b", ScanTargetType.SAF_FOLDER, "B",
            "content://com.android.externalstorage.documents/tree/primary%3AB")
        manager.saveScope(listOf(saf1, saf2), setOf(MediaCategory.VIDEO, MediaCategory.AUDIO))
        val snap = manager.getConfiguration()
        val all = snap.allTargets
        // SAF first, then media
        assertEquals(4, all.size)
        assertTrue(all[0].type == ScanTargetType.SAF_FOLDER)
        assertTrue(all[1].type == ScanTargetType.SAF_FOLDER)
    }

    // ── Observation / Flow ───────────────────────────────────────────────────

    @Test
    fun observeConfiguration_emitsInitialEmpty() = runBlocking {
        val snap = manager.observeConfiguration().first()
        assertTrue(snap.isEmpty)
    }

    @Test
    fun observeConfiguration_emitsUpdatedStateAfterSave() = runBlocking {
        manager.saveScope(emptyList(), setOf(MediaCategory.IMAGES))
        val snap = manager.observeConfiguration().first()
        assertEquals(setOf(MediaCategory.IMAGES), snap.selectedMediaCategories)
    }

    // ── Round-trip / persistence ─────────────────────────────────────────────

    @Test
    fun saveAndReload_preservesMixedSafAndMediaScope() = runBlocking {
        val saf = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Documents",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        manager.saveScope(listOf(saf), setOf(MediaCategory.IMAGES, MediaCategory.AUDIO))

        // Create new manager over the same repo to simulate app restart
        val manager2 = ScanConfigurationManager(repo)
        val snap = manager2.getConfiguration()

        assertEquals(1, snap.safTargets.size)
        assertEquals("saf-1", snap.safTargets[0].id)
        assertEquals(2, snap.mediaTargets.size)
        assertEquals(setOf(MediaCategory.IMAGES, MediaCategory.AUDIO), snap.selectedMediaCategories)
    }

    @Test
    fun saveScope_emptyCategories_onlySafTargetsPersisted() = runBlocking {
        val saf = ScanTarget("saf-1", ScanTargetType.SAF_FOLDER, "Only-SAF",
            "content://com.android.externalstorage.documents/tree/primary%3AOnly-SAF")
        manager.saveScope(listOf(saf), emptySet())
        val snap = manager.getConfiguration()
        assertEquals(1, snap.safTargets.size)
        assertTrue(snap.mediaTargets.isEmpty())
        assertFalse(snap.isEmpty)
    }
}
