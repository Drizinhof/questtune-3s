package com.questtune.quest3s

import com.questtune.quest3s.apply.AdbBridgeClient
import com.questtune.quest3s.apply.AdbBridgeDisconnectedException
import com.questtune.quest3s.apply.PerformanceApplier
import com.questtune.quest3s.apply.RemoteCapabilitiesPayload
import com.questtune.quest3s.capabilities.Quest3SCapabilityDetector
import com.questtune.quest3s.model.ControlExecutionStatus
import com.questtune.quest3s.model.PerformanceControl
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.ProfilePreset
import com.questtune.quest3s.model.SnapshotState
import com.questtune.quest3s.storage.JsonFileProfileStorage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PerformanceApplierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeAdbBridgeClient(
        initialProps: Map<String, String?> = emptyMap()
    ) : AdbBridgeClient {
        val props = initialProps.toMutableMap()
        val writeLog = mutableListOf<Pair<String, String>>()
        var failOnWriteCallNumber: Int? = null
        var failOnReadCallNumber: Int? = null
        var forceDisconnectAll: Boolean = false
        var readCallCount = 0
        var writeCallCount = 0

        override suspend fun fetchCapabilities(baseUrl: String): RemoteCapabilitiesPayload {
            if (forceDisconnectAll) throw AdbBridgeDisconnectedException("Desconectado")
            return RemoteCapabilitiesPayload(
                deviceConnected = true,
                adbServerReused = true,
                deviceSerial = "QUEST3S-TEST-001",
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
        }

        override suspend fun getProperty(baseUrl: String, propertyName: String): String? {
            readCallCount++
            if (forceDisconnectAll || failOnReadCallNumber == readCallCount) {
                throw AdbBridgeDisconnectedException("Cabo desconectado durante leitura")
            }
            return props[propertyName]?.ifEmpty { null }
        }

        override suspend fun setProperty(baseUrl: String, propertyName: String, value: String) {
            writeCallCount++
            if (forceDisconnectAll || failOnWriteCallNumber == writeCallCount) {
                throw AdbBridgeDisconnectedException("Cabo desconectado durante escrita")
            }
            writeLog += propertyName to value
            props[propertyName] = value.ifEmpty { null }
        }
    }

    @Test
    fun applySavesSnapshotBeforeWriteConfirmsReadbackAndSkipsUnconfirmedControls() = runTest {
        val dir = tempFolder.newFolder("state_ok")
        val storage = JsonFileProfileStorage(dir)
        val bridge = FakeAdbBridgeClient(
            initialProps = mapOf(
                PerformanceControl.TEXTURE_WIDTH.adbProperty to "1680",
                PerformanceControl.TEXTURE_HEIGHT.adbProperty to "1760",
                PerformanceControl.REFRESH_RATE.adbProperty to null // anteriormente não definido
            )
        )
        val detector = Quest3SCapabilityDetector(bridge)
        val applier = PerformanceApplier(bridge, storage)

        val caps = detector.detect("http://127.0.0.1:8765")
        val profile = PerformanceProfile.forPreset("com.demo.game1", ProfilePreset.SHARPNESS)
            .copy(foveationLevel = 2, cpuLevel = 3)

        val report = applier.applyProfile(profile, caps, "http://127.0.0.1:8765")

        assertTrue(report.succeededFully)
        assertFalse(report.partialFailure)
        assertFalse(report.disconnected)
        assertTrue(applier.hasPendingRestore())

        // Apenas os 3 controles confirmados devem ser gravados; foveação e CPU devem ser pulados
        assertEquals(3, bridge.writeLog.size)
        val widthEntry = report.entries.first { it.control == PerformanceControl.TEXTURE_WIDTH }
        assertEquals("1680", widthEntry.previousValue)
        assertEquals("1848", widthEntry.requestedValue)
        assertEquals("1848", widthEntry.confirmedValue)
        assertTrue(widthEntry.isGlobalScope)
        assertEquals(ControlExecutionStatus.CONFIRMED, widthEntry.status)

        val fovEntry = report.entries.first { it.control == PerformanceControl.FOVEATION_LEVEL }
        assertEquals(ControlExecutionStatus.SKIPPED_UNCONFIRMED, fovEntry.status)
        val cpuEntry = report.entries.first { it.control == PerformanceControl.CPU_LEVEL }
        assertEquals(ControlExecutionStatus.SKIPPED_UNCONFIRMED, cpuEntry.status)
    }

    @Test
    fun disconnectBeforeAnyWriteAbortsCleanlyWithZeroWrites() = runTest {
        val dir = tempFolder.newFolder("state_disconnect_before_write")
        val storage = JsonFileProfileStorage(dir)
        val bridge = FakeAdbBridgeClient()
        val detector = Quest3SCapabilityDetector(bridge)
        val applier = PerformanceApplier(bridge, storage)

        val caps = detector.detect("http://127.0.0.1:8765")
        // Simula desconexão na segunda leitura do estado anterior (antes de qualquer setprop)
        bridge.failOnReadCallNumber = 2

        val profile = PerformanceProfile.forPreset("com.demo.game1", ProfilePreset.FLUIDITY)
        val report = applier.applyProfile(profile, caps, "http://127.0.0.1:8765")

        assertFalse(report.succeededFully)
        assertTrue(report.disconnected)
        assertEquals(0, bridge.writeLog.size)
        assertFalse(applier.hasPendingRestore())
    }

    @Test
    fun disconnectMidApplyKeepsSnapshotForRestoreEvenAfterReopeningApp() = runTest {
        val dir = tempFolder.newFolder("state_mid_apply_reopen")
        val storageSession1 = JsonFileProfileStorage(dir)
        val bridge = FakeAdbBridgeClient(
            initialProps = mapOf(
                PerformanceControl.TEXTURE_WIDTH.adbProperty to "1680",
                PerformanceControl.TEXTURE_HEIGHT.adbProperty to "1760",
                PerformanceControl.REFRESH_RATE.adbProperty to null
            )
        )
        val detector = Quest3SCapabilityDetector(bridge)
        val applierSession1 = PerformanceApplier(bridge, storageSession1)

        val caps = detector.detect("http://127.0.0.1:8765")
        // Primeira escrita (textureWidth) sucede; segunda escrita (textureHeight) desconecta
        bridge.failOnWriteCallNumber = 2

        val profile = PerformanceProfile.forPreset("com.demo.game2", ProfilePreset.BATTERY)
        val applyReport = applierSession1.applyProfile(profile, caps, "http://127.0.0.1:8765")

        assertFalse(applyReport.succeededFully)
        assertTrue(applyReport.partialFailure)
        assertTrue(applyReport.disconnected)
        assertEquals("1344", bridge.props[PerformanceControl.TEXTURE_WIDTH.adbProperty])

        // Simula fechar e reabrir o app com nova instância de Storage e PerformanceApplier
        val storageSession2 = JsonFileProfileStorage(dir)
        val applierSession2 = PerformanceApplier(bridge, storageSession2)

        assertTrue(applierSession2.hasPendingRestore())
        val persistedSnapshot = applierSession2.getPendingRestoreSnapshot()
        assertNotNull(persistedSnapshot)
        assertEquals(SnapshotState.PARTIAL_FAILURE_NEEDS_RESTORE, persistedSnapshot?.state)

        // Reconecta cabo/auxiliar e executa Restaurar na sessão 2
        bridge.failOnWriteCallNumber = null
        val restoreReport = applierSession2.restorePreviousState("http://127.0.0.1:8765")

        assertTrue(restoreReport.succeededFully)
        assertFalse(restoreReport.partialFailure)
        assertFalse(applierSession2.hasPendingRestore())
        assertEquals("1680", bridge.props[PerformanceControl.TEXTURE_WIDTH.adbProperty])
        assertEquals("1760", bridge.props[PerformanceControl.TEXTURE_HEIGHT.adbProperty])
        assertNull(bridge.props[PerformanceControl.REFRESH_RATE.adbProperty])
    }

    @Test
    fun disconnectDuringRestorePreservesSnapshotUntilRetrySucceeds() = runTest {
        val dir = tempFolder.newFolder("state_disconnect_restore")
        val storage = JsonFileProfileStorage(dir)
        val bridge = FakeAdbBridgeClient(
            initialProps = mapOf(
                PerformanceControl.TEXTURE_WIDTH.adbProperty to "1680",
                PerformanceControl.TEXTURE_HEIGHT.adbProperty to "1760",
                PerformanceControl.REFRESH_RATE.adbProperty to "72"
            )
        )
        val detector = Quest3SCapabilityDetector(bridge)
        val applier = PerformanceApplier(bridge, storage)

        val caps = detector.detect("http://127.0.0.1:8765")
        val profile = PerformanceProfile.forPreset("com.demo.game1", ProfilePreset.FLUIDITY)
        val applyReport = applier.applyProfile(profile, caps, "http://127.0.0.1:8765")
        assertTrue(applyReport.succeededFully)

        // Simula desconexão durante tentativa de restaurar
        bridge.forceDisconnectAll = true
        val failedRestore = applier.restorePreviousState("http://127.0.0.1:8765")
        assertFalse(failedRestore.succeededFully)
        assertTrue(failedRestore.disconnected)
        // Snapshot deve continuar ativo para permitir nova tentativa
        assertTrue(applier.hasPendingRestore())

        // Reconecta e tenta restaurar novamente
        bridge.forceDisconnectAll = false
        val secondRestore = applier.restorePreviousState("http://127.0.0.1:8765")
        assertTrue(secondRestore.succeededFully)
        assertFalse(applier.hasPendingRestore())
        assertEquals("1680", bridge.props[PerformanceControl.TEXTURE_WIDTH.adbProperty])
        assertEquals("1760", bridge.props[PerformanceControl.TEXTURE_HEIGHT.adbProperty])
        assertEquals("72", bridge.props[PerformanceControl.REFRESH_RATE.adbProperty])
    }
}
