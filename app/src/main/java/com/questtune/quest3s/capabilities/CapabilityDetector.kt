package com.questtune.quest3s.capabilities

import com.questtune.quest3s.apply.AdbBridgeClient
import com.questtune.quest3s.apply.AdbBridgeDisconnectedException
import com.questtune.quest3s.model.CapabilityStatus
import com.questtune.quest3s.model.ControlCapability
import com.questtune.quest3s.model.DeviceCapabilitiesReport
import com.questtune.quest3s.model.PerformanceControl

interface CapabilityDetector {
    suspend fun detect(helperBaseUrl: String): DeviceCapabilitiesReport
}

/**
 * Detecta capacidades reais a partir do auxiliar ADB local no Mac Intel.
 *
 * Controles não confirmados no firmware do Quest 3S permanecem desabilitados,
 * exibindo exatamente o que precisa ser validado via ADB oficial no visor.
 */
class Quest3SCapabilityDetector(
    private val bridgeClient: AdbBridgeClient
) : CapabilityDetector {

    override suspend fun detect(helperBaseUrl: String): DeviceCapabilitiesReport {
        val dependencyNotice =
            "Depende do auxiliar local ADB no Mac Intel ($helperBaseUrl), reutilizando o servidor ADB oficial sem encerrá-lo."

        return try {
            val remote = bridgeClient.fetchCapabilities(helperBaseUrl)
            val controls = PerformanceControl.entries.map { control ->
                val remoteFlag = remote.controlConfirmedOnFirmware[control.adbProperty]
                val isConfirmed = remoteFlag ?: control.defaultConfirmedOnQuest3S
                val remoteNote = remote.controlNotes[control.adbProperty]
                if (!remote.deviceConnected) {
                    ControlCapability(
                        control = control,
                        status = CapabilityStatus.UNAVAILABLE_DISCONNECTED,
                        reason = "Nenhum visor Quest conectado ao servidor ADB no Mac Intel.",
                        whatNeedsTesting = control.validationInstructions
                    )
                } else if (isConfirmed) {
                    ControlCapability(
                        control = control,
                        status = CapabilityStatus.CONFIRMED_ENABLED,
                        reason = remoteNote
                            ?: "Habilitado via ADB oficial (escopo global; resetado ao reiniciar o visor)."
                    )
                } else {
                    ControlCapability(
                        control = control,
                        status = CapabilityStatus.DISABLED_UNCONFIRMED_ON_FIRMWARE,
                        reason = remoteNote
                            ?: "Desabilitado: controle ainda não confirmado no firmware do Meta Quest 3S.",
                        whatNeedsTesting = control.validationInstructions
                    )
                }
            }

            DeviceCapabilitiesReport(
                helperConnected = true,
                helperUrl = helperBaseUrl,
                adbServerReused = remote.adbServerReused,
                deviceSerial = remote.deviceSerial,
                deviceModel = remote.deviceModel,
                androidRelease = remote.androidRelease,
                sdkInt = remote.sdkInt,
                macDependencyNotice = dependencyNotice,
                errorMessage = if (!remote.deviceConnected) {
                    "Auxiliar do Mac ativo, mas nenhum Quest 3S está autorizado em 'adb devices'."
                } else {
                    null
                },
                controls = controls
            )
        } catch (ex: AdbBridgeDisconnectedException) {
            disconnectedReport(helperBaseUrl, dependencyNotice, ex.message ?: "Auxiliar ADB do Mac inacessível.")
        } catch (ex: Exception) {
            disconnectedReport(helperBaseUrl, dependencyNotice, "Erro ao consultar capacidades: ${ex.message}")
        }
    }

    private fun disconnectedReport(
        helperBaseUrl: String,
        dependencyNotice: String,
        message: String
    ): DeviceCapabilitiesReport {
        return DeviceCapabilitiesReport(
            helperConnected = false,
            helperUrl = helperBaseUrl,
            adbServerReused = false,
            deviceSerial = null,
            deviceModel = null,
            androidRelease = null,
            sdkInt = null,
            macDependencyNotice = dependencyNotice,
            errorMessage = message,
            controls = PerformanceControl.entries.map { control ->
                ControlCapability(
                    control = control,
                    status = CapabilityStatus.UNAVAILABLE_DISCONNECTED,
                    reason = "Conecte o auxiliar local no Mac Intel para habilitar ou validar este controle.",
                    whatNeedsTesting = control.validationInstructions
                )
            }
        )
    }
}
