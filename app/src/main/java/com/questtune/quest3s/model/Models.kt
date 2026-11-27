package com.questtune.quest3s.model

enum class AppSourceType(val displayName: String) {
    STORE_OR_SYSTEM("Loja / Sistema"),
    SIDELOADED("Sideload"),
    UNKNOWN("Origem indefinida")
}

enum class LibraryViewMode {
    GRID,
    LIST
}

enum class LibrarySourceFilter(val label: String) {
    ALL("Todos"),
    STORE("Loja"),
    SIDELOAD("Sideload")
}

data class AppEntry(
    val packageName: String,
    val label: String,
    val sourceType: AppSourceType,
    val isVrActivity: Boolean
)

/**
 * Controles suportados pela arquitetura do QuestTune 3S.
 *
 * Todos os ajustes via `setprop debug.oculus.*` têm escopo GLOBAL no runtime do visor
 * e não persistem após reinicialização, conforme documentação oficial Meta Horizon OS.
 */
enum class PerformanceControl(
    val adbProperty: String,
    val displayName: String,
    val unit: String,
    val isGlobalScope: Boolean,
    val defaultConfirmedOnQuest3S: Boolean,
    val validationInstructions: String
) {
    TEXTURE_WIDTH(
        adbProperty = "debug.oculus.textureWidth",
        displayName = "Largura da textura",
        unit = "px",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = true,
        validationInstructions = "Validar com: adb shell getprop debug.oculus.textureWidth && adb shell setprop debug.oculus.textureWidth 1680"
    ),
    TEXTURE_HEIGHT(
        adbProperty = "debug.oculus.textureHeight",
        displayName = "Altura da textura",
        unit = "px",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = true,
        validationInstructions = "Validar com: adb shell getprop debug.oculus.textureHeight && adb shell setprop debug.oculus.textureHeight 1760"
    ),
    REFRESH_RATE(
        adbProperty = "debug.oculus.refreshRate",
        displayName = "Taxa de atualização",
        unit = "Hz",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = true,
        validationInstructions = "Validar com: adb shell setprop debug.oculus.refreshRate 90 e confirmar releitura com getprop em 72, 90 e 120 Hz"
    ),
    FOVEATION_LEVEL(
        adbProperty = "debug.oculus.foveation.level",
        displayName = "Foveação fixa (FFR)",
        unit = "nível 0–4",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = false,
        validationInstructions = "Desabilitado até confirmação no firmware atual do Quest 3S: executar 'adb shell setprop debug.oculus.foveation.level 2', releitura via getprop e validar efeito visual sem conflito com FFR dinâmico."
    ),
    FOVEATION_DYNAMIC(
        adbProperty = "debug.oculus.foveation.dynamic",
        displayName = "Foveação dinâmica",
        unit = "0/1",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = false,
        validationInstructions = "Desabilitado até confirmação no firmware atual do Quest 3S: testar 'adb shell setprop debug.oculus.foveation.dynamic 0' e confirmar com getprop se o runtime respeita o override."
    ),
    CPU_LEVEL(
        adbProperty = "debug.oculus.cpuLevel",
        displayName = "Nível de CPU",
        unit = "nível 0–5",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = false,
        validationInstructions = "Desabilitado até confirmação no firmware atual do Quest 3S: testar 'adb shell setprop debug.oculus.cpuLevel 3', confirmar releitura via getprop e verificar com OVR Metrics Tool se o clock respeita o nível."
    ),
    GPU_LEVEL(
        adbProperty = "debug.oculus.gpuLevel",
        displayName = "Nível de GPU",
        unit = "nível 0–5",
        isGlobalScope = true,
        defaultConfirmedOnQuest3S = false,
        validationInstructions = "Desabilitado até confirmação no firmware atual do Quest 3S: testar 'adb shell setprop debug.oculus.gpuLevel 3', confirmar releitura via getprop e verificar com OVR Metrics Tool se o nível é aplicado."
    );

    companion object {
        fun fromAdbProperty(property: String): PerformanceControl? =
            entries.firstOrNull { it.adbProperty == property }
    }
}

enum class ProfilePreset(
    val displayName: String,
    val shortDescription: String
) {
    TURBO("Turbo", "Imagem mais nítida a 90 Hz"),
    HZ_120("120 Hz", "Solicita 120 Hz. O jogo precisa suportar a taxa."),
    SHARPNESS(
        displayName = "Nitidez",
        shortDescription = "Resolução elevada (~110% do padrão 1680×1760) em 72 Hz"
    ),
    FLUIDITY(
        displayName = "Desempenho",
        shortDescription = "Taxa de 90 Hz com resolução balanceada (~90% do padrão)"
    ),
    BATTERY(
        displayName = "Economia",
        shortDescription = "Resolução reduzida (~80% do padrão) em 72 Hz para menor consumo"
    ),
    CUSTOM(
        displayName = "Personalizado",
        shortDescription = "Ajuste manual por ID de pacote"
    )
}

data class PerformanceProfile(
    val packageName: String,
    val preset: ProfilePreset,
    val textureWidth: Int,
    val textureHeight: Int,
    val refreshRateHz: Int,
    val foveationLevel: Int? = null,
    val foveationDynamic: Int? = null,
    val cpuLevel: Int? = null,
    val gpuLevel: Int? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    fun requestedValues(): Map<PerformanceControl, String> = buildMap {
        put(PerformanceControl.TEXTURE_WIDTH, textureWidth.toString())
        put(PerformanceControl.TEXTURE_HEIGHT, textureHeight.toString())
        put(PerformanceControl.REFRESH_RATE, refreshRateHz.toString())
        foveationLevel?.let { put(PerformanceControl.FOVEATION_LEVEL, it.toString()) }
        foveationDynamic?.let { put(PerformanceControl.FOVEATION_DYNAMIC, it.toString()) }
        cpuLevel?.let { put(PerformanceControl.CPU_LEVEL, it.toString()) }
        gpuLevel?.let { put(PerformanceControl.GPU_LEVEL, it.toString()) }
    }

    companion object {
        // Base documentada para Meta Quest 3S: 1680 x 1760 px por olho, taxas 72/90/120 Hz.
        const val QUEST_3S_DEFAULT_WIDTH = 1680
        const val QUEST_3S_DEFAULT_HEIGHT = 1760
        val SUPPORTED_REFRESH_RATES = listOf(72, 90, 120)

        fun forPreset(packageName: String, preset: ProfilePreset): PerformanceProfile {
            return when (preset) {
                ProfilePreset.TURBO -> PerformanceProfile(packageName, preset, 1848, 1936, 90)
                ProfilePreset.HZ_120 -> PerformanceProfile(
                    packageName, preset, QUEST_3S_DEFAULT_WIDTH, QUEST_3S_DEFAULT_HEIGHT, 120
                )
                ProfilePreset.SHARPNESS -> PerformanceProfile(
                    packageName = packageName,
                    preset = ProfilePreset.SHARPNESS,
                    textureWidth = 1848,
                    textureHeight = 1936,
                    refreshRateHz = 72
                )
                ProfilePreset.FLUIDITY -> PerformanceProfile(
                    packageName = packageName,
                    preset = ProfilePreset.FLUIDITY,
                    textureWidth = 1512,
                    textureHeight = 1584,
                    refreshRateHz = 90
                )
                ProfilePreset.BATTERY -> PerformanceProfile(
                    packageName = packageName,
                    preset = ProfilePreset.BATTERY,
                    textureWidth = 1344,
                    textureHeight = 1408,
                    refreshRateHz = 72
                )
                ProfilePreset.CUSTOM -> PerformanceProfile(
                    packageName = packageName,
                    preset = ProfilePreset.CUSTOM,
                    textureWidth = QUEST_3S_DEFAULT_WIDTH,
                    textureHeight = QUEST_3S_DEFAULT_HEIGHT,
                    refreshRateHz = 90
                )
            }
        }
    }
}

enum class CapabilityStatus {
    CONFIRMED_ENABLED,
    DISABLED_UNCONFIRMED_ON_FIRMWARE,
    UNAVAILABLE_DISCONNECTED
}

data class ControlCapability(
    val control: PerformanceControl,
    val status: CapabilityStatus,
    val reason: String,
    val whatNeedsTesting: String? = null
) {
    val isEnabled: Boolean get() = status == CapabilityStatus.CONFIRMED_ENABLED
}

data class DeviceCapabilitiesReport(
    val helperConnected: Boolean,
    val helperUrl: String,
    val adbServerReused: Boolean,
    val deviceSerial: String?,
    val deviceModel: String?,
    val androidRelease: String?,
    val sdkInt: Int?,
    val macDependencyNotice: String,
    val errorMessage: String? = null,
    val controls: List<ControlCapability>
) {
    fun capabilityFor(control: PerformanceControl): ControlCapability =
        controls.firstOrNull { it.control == control }
            ?: ControlCapability(
                control = control,
                status = CapabilityStatus.UNAVAILABLE_DISCONNECTED,
                reason = "Capacidade não detectada.",
                whatNeedsTesting = control.validationInstructions
            )
}

enum class ControlExecutionStatus(val label: String) {
    CONFIRMED("Confirmado"),
    MISMATCH("Divergente na releitura"),
    SKIPPED_UNCONFIRMED("Desabilitado (não confirmado no firmware)"),
    FAILED_WRITE("Falha na escrita"),
    FAILED_READBACK("Falha na releitura"),
    DISCONNECTED("Desconectado")
}

data class ControlApplyEntry(
    val control: PerformanceControl,
    val isGlobalScope: Boolean,
    val previousValue: String?,
    val requestedValue: String?,
    val confirmedValue: String?,
    val status: ControlExecutionStatus,
    val note: String? = null
)

enum class SnapshotState {
    ACTIVE_BEFORE_RESTORE,
    PARTIAL_FAILURE_NEEDS_RESTORE,
    RESTORED
}

data class RestoreSnapshot(
    val snapshotId: String,
    val capturedAtEpochMs: Long,
    val targetPackageName: String,
    val deviceSerial: String?,
    val previousValues: Map<PerformanceControl, String?>,
    val state: SnapshotState
)

data class OperationAuditReport(
    val operationType: OperationType,
    val targetPackageName: String?,
    val timestampEpochMs: Long,
    val succeededFully: Boolean,
    val partialFailure: Boolean,
    val disconnected: Boolean,
    val summaryMessage: String,
    val entries: List<ControlApplyEntry>
)

enum class OperationType(val label: String) {
    APPLY("Aplicação de perfil"),
    RESTORE("Restauração de estado anterior")
}

data class HelperConfig(
    val baseUrl: String = DEFAULT_HELPER_URL
) {
    companion object {
        // Padrão recomendado via cabo USB-C com `adb reverse tcp:8765 tcp:8765` no Mac Intel.
        const val DEFAULT_HELPER_URL = "http://127.0.0.1:8765"
    }
}
