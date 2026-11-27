package com.questtune.quest3s

import com.questtune.quest3s.apply.AdbBridgeClient
import com.questtune.quest3s.apply.AdbBridgeDisconnectedException
import com.questtune.quest3s.apply.RemoteCapabilitiesPayload
import com.questtune.quest3s.capabilities.Quest3SCapabilityDetector
import com.questtune.quest3s.model.CapabilityStatus
import com.questtune.quest3s.model.PerformanceControl
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityDetectorTest {

    @Test
    fun offlineHelperExposesMacDependencyAndDisablesAllControls() = runTest {
        val offlineClient = object : AdbBridgeClient {
            override suspend fun fetchCapabilities(baseUrl: String): RemoteCapabilitiesPayload {
                throw AdbBridgeDisconnectedException("Connection refused")
            }

            override suspend fun getProperty(baseUrl: String, propertyName: String): String? = null
            override suspend fun setProperty(baseUrl: String, propertyName: String, value: String) = Unit
        }

        val detector = Quest3SCapabilityDetector(offlineClient)
        val report = detector.detect("http://127.0.0.1:8765")

        assertFalse(report.helperConnected)
        assertTrue(report.macDependencyNotice.contains("Mac Intel"))
        assertTrue(report.controls.all { it.status == CapabilityStatus.UNAVAILABLE_DISCONNECTED })
    }

    @Test
    fun connectedQuest3SDisablesUnconfirmedControlsWithTestingInstructions() = runTest {
        val onlineClient = object : AdbBridgeClient {
            override suspend fun fetchCapabilities(baseUrl: String): RemoteCapabilitiesPayload =
                RemoteCapabilitiesPayload(
                    deviceConnected = true,
                    adbServerReused = true,
                    deviceSerial = "Q3S-123",
                    deviceModel = "Quest 3S",
                    androidRelease = "14",
                    sdkInt = 34,
                    controlConfirmedOnFirmware = mapOf(
                        PerformanceControl.TEXTURE_WIDTH.adbProperty to true,
                        PerformanceControl.TEXTURE_HEIGHT.adbProperty to true,
                        PerformanceControl.REFRESH_RATE.adbProperty to true,
                        PerformanceControl.FOVEATION_LEVEL.adbProperty to false,
                        PerformanceControl.FOVEATION_DYNAMIC.adbProperty to false,
                        PerformanceControl.CPU_LEVEL.adbProperty to false,
                        PerformanceControl.GPU_LEVEL.adbProperty to false
                    ),
                    controlNotes = emptyMap()
                )

            override suspend fun getProperty(baseUrl: String, propertyName: String): String? = null
            override suspend fun setProperty(baseUrl: String, propertyName: String, value: String) = Unit
        }

        val detector = Quest3SCapabilityDetector(onlineClient)
        val report = detector.detect("http://127.0.0.1:8765")

        assertTrue(report.helperConnected)
        assertTrue(report.adbServerReused)
        assertEquals(
            CapabilityStatus.CONFIRMED_ENABLED,
            report.capabilityFor(PerformanceControl.REFRESH_RATE).status
        )
        val cpuCap = report.capabilityFor(PerformanceControl.CPU_LEVEL)
        assertEquals(CapabilityStatus.DISABLED_UNCONFIRMED_ON_FIRMWARE, cpuCap.status)
        assertFalse(cpuCap.isEnabled)
        assertNotNull(cpuCap.whatNeedsTesting)
    }
}
