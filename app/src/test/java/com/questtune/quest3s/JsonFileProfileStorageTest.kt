package com.questtune.quest3s

import com.questtune.quest3s.model.HelperConfig
import com.questtune.quest3s.model.PerformanceControl
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.ProfilePreset
import com.questtune.quest3s.model.RestoreSnapshot
import com.questtune.quest3s.model.SnapshotState
import com.questtune.quest3s.storage.JsonFileProfileStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonFileProfileStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsProfilesPerPackageAndHelperConfigAcrossInstances() {
        val dir = tempFolder.newFolder("profiles_store")
        val writer = JsonFileProfileStorage(dir)

        val p1 = PerformanceProfile.forPreset("com.studio.alpha", ProfilePreset.SHARPNESS)
        val p2 = PerformanceProfile(
            packageName = "com.sideload.beta",
            preset = ProfilePreset.CUSTOM,
            textureWidth = 1720,
            textureHeight = 1800,
            refreshRateHz = 120
        )
        writer.saveProfile(p1)
        writer.saveProfile(p2)
        writer.saveHelperConfig(HelperConfig("http://192.168.1.50:8765/"))

        val reader = JsonFileProfileStorage(dir)
        val all = reader.loadAllProfiles()
        assertEquals(2, all.size)
        assertEquals(ProfilePreset.SHARPNESS, all["com.studio.alpha"]?.preset)
        assertEquals(120, all["com.sideload.beta"]?.refreshRateHz)
        assertEquals("http://192.168.1.50:8765", reader.loadHelperConfig().baseUrl)
    }

    @Test
    fun persistsActiveSnapshotWithNullValuesAcrossRestarts() {
        val dir = tempFolder.newFolder("snapshot_store")
        val writer = JsonFileProfileStorage(dir)

        val snapshot = RestoreSnapshot(
            snapshotId = "snap-01",
            capturedAtEpochMs = 123456789L,
            targetPackageName = "com.studio.alpha",
            deviceSerial = "ABC123",
            previousValues = mapOf(
                PerformanceControl.TEXTURE_WIDTH to "1680",
                PerformanceControl.REFRESH_RATE to null
            ),
            state = SnapshotState.ACTIVE_BEFORE_RESTORE
        )
        writer.saveActiveSnapshot(snapshot)

        val reader = JsonFileProfileStorage(dir)
        val loaded = reader.loadActiveSnapshot()
        assertNotNull(loaded)
        assertEquals("snap-01", loaded?.snapshotId)
        assertEquals("1680", loaded?.previousValues?.get(PerformanceControl.TEXTURE_WIDTH))
        assertNull(loaded?.previousValues?.get(PerformanceControl.REFRESH_RATE))
    }
}
