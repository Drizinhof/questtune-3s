package com.questtune.quest3s.apply

import com.questtune.quest3s.model.CapabilityStatus
import com.questtune.quest3s.model.ControlApplyEntry
import com.questtune.quest3s.model.ControlExecutionStatus
import com.questtune.quest3s.model.DeviceCapabilitiesReport
import com.questtune.quest3s.model.OperationAuditReport
import com.questtune.quest3s.model.OperationType
import com.questtune.quest3s.model.PerformanceControl
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.RestoreSnapshot
import com.questtune.quest3s.model.SnapshotState
import com.questtune.quest3s.storage.ProfileStorage
import java.util.UUID

/**
 * Motor transacional de aplicação e restauração de perfis.
 *
 * Regras de segurança garantidas:
 * 1. Lê e persiste o estado anterior (snapshot) em disco ANTES de qualquer escrita.
 * 2. Preserva o baseline original caso já exista um snapshot ativo não restaurado.
 * 3. Ignora controles não confirmados no firmware, expondo o motivo e o teste necessário.
 * 4. Confirma cada escrita por releitura (`getprop`) e registra anterior/solicitado/confirmado.
 * 5. Mantém o snapshot persistido em caso de desconexão ou falha parcial, permitindo Restaurar
 *    mesmo após reabrir o app ou reconectar o cabo/rede.
 */
class PerformanceApplier(
    private val bridgeClient: AdbBridgeClient,
    private val storage: ProfileStorage,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    fun hasPendingRestore(): Boolean = storage.loadActiveSnapshot() != null

    fun getPendingRestoreSnapshot(): RestoreSnapshot? = storage.loadActiveSnapshot()

    suspend fun applyProfile(
        profile: PerformanceProfile,
        capabilities: DeviceCapabilitiesReport,
        helperBaseUrl: String
    ): OperationAuditReport {
        val now = clockMs()
        val requested = profile.requestedValues()

        if (!capabilities.helperConnected || capabilities.deviceSerial.isNullOrBlank()) {
            val entries = requested.map { (control, reqValue) ->
                ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = null,
                    requestedValue = reqValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Auxiliar ADB do Mac desconectado ou nenhum Quest 3S conectado."
                )
            }
            return OperationAuditReport(
                operationType = OperationType.APPLY,
                targetPackageName = profile.packageName,
                timestampEpochMs = now,
                succeededFully = false,
                partialFailure = false,
                disconnected = true,
                summaryMessage = "Aplicação cancelada antes da escrita: auxiliar ADB do Mac desconectado.",
                entries = entries
            ).also { storage.saveLastAuditReport(it) }
        }

        val enabledControls = mutableListOf<Pair<PerformanceControl, String>>()
        val skippedEntries = mutableListOf<ControlApplyEntry>()

        requested.forEach { (control, reqValue) ->
            val cap = capabilities.capabilityFor(control)
            when (cap.status) {
                CapabilityStatus.CONFIRMED_ENABLED -> enabledControls += control to reqValue
                CapabilityStatus.DISABLED_UNCONFIRMED_ON_FIRMWARE -> {
                    skippedEntries += ControlApplyEntry(
                        control = control,
                        isGlobalScope = control.isGlobalScope,
                        previousValue = null,
                        requestedValue = reqValue,
                        confirmedValue = null,
                        status = ControlExecutionStatus.SKIPPED_UNCONFIRMED,
                        note = cap.whatNeedsTesting ?: control.validationInstructions
                    )
                }
                CapabilityStatus.UNAVAILABLE_DISCONNECTED -> {
                    skippedEntries += ControlApplyEntry(
                        control = control,
                        isGlobalScope = control.isGlobalScope,
                        previousValue = null,
                        requestedValue = reqValue,
                        confirmedValue = null,
                        status = ControlExecutionStatus.DISCONNECTED,
                        note = cap.reason
                    )
                }
            }
        }

        // Passo 1: Ler estado anterior de todos os controles habilitados ANTES de escrever qualquer valor.
        val currentReadValues = linkedMapOf<PerformanceControl, String?>()
        for ((control, _) in enabledControls) {
            try {
                currentReadValues[control] = bridgeClient.getProperty(helperBaseUrl, control.adbProperty)
            } catch (ex: AdbBridgeDisconnectedException) {
                val entries = enabledControls.map { (c, req) ->
                    ControlApplyEntry(
                        control = c,
                        isGlobalScope = c.isGlobalScope,
                        previousValue = currentReadValues[c],
                        requestedValue = req,
                        confirmedValue = null,
                        status = ControlExecutionStatus.DISCONNECTED,
                        note = "Desconexão durante leitura do estado anterior; nenhuma escrita foi realizada."
                    )
                } + skippedEntries
                return OperationAuditReport(
                    operationType = OperationType.APPLY,
                    targetPackageName = profile.packageName,
                    timestampEpochMs = now,
                    succeededFully = false,
                    partialFailure = false,
                    disconnected = true,
                    summaryMessage = "Conexão perdida antes da escrita (${ex.message}). Nenhuma propriedade foi alterada.",
                    entries = entries
                ).also { storage.saveLastAuditReport(it) }
            } catch (ex: Exception) {
                val entries = enabledControls.map { (c, req) ->
                    ControlApplyEntry(
                        control = c,
                        isGlobalScope = c.isGlobalScope,
                        previousValue = currentReadValues[c],
                        requestedValue = req,
                        confirmedValue = null,
                        status = ControlExecutionStatus.FAILED_READBACK,
                        note = "Falha ao ler estado anterior antes da escrita: ${ex.message}"
                    )
                } + skippedEntries
                return OperationAuditReport(
                    operationType = OperationType.APPLY,
                    targetPackageName = profile.packageName,
                    timestampEpochMs = now,
                    succeededFully = false,
                    partialFailure = false,
                    disconnected = false,
                    summaryMessage = "Falha ao capturar estado anterior; aplicação abortada antes de escrever.",
                    entries = entries
                ).also { storage.saveLastAuditReport(it) }
            }
        }

        // Passo 2: Persistir snapshot em disco ANTES da primeira escrita (preservando baseline original).
        val existingSnapshot = storage.loadActiveSnapshot()
        val mergedBaseline = linkedMapOf<PerformanceControl, String?>()
        if (existingSnapshot != null) {
            mergedBaseline.putAll(existingSnapshot.previousValues)
        }
        currentReadValues.forEach { (control, value) ->
            if (!mergedBaseline.containsKey(control)) {
                mergedBaseline[control] = value
            }
        }

        val activeSnapshot = RestoreSnapshot(
            snapshotId = existingSnapshot?.snapshotId ?: UUID.randomUUID().toString(),
            capturedAtEpochMs = existingSnapshot?.capturedAtEpochMs ?: now,
            targetPackageName = profile.packageName,
            deviceSerial = capabilities.deviceSerial,
            previousValues = mergedBaseline,
            state = SnapshotState.ACTIVE_BEFORE_RESTORE
        )
        storage.saveActiveSnapshot(activeSnapshot)

        // Passo 3: Escrever e confirmar por releitura cada controle habilitado.
        val appliedEntries = mutableListOf<ControlApplyEntry>()
        var anyWriteStarted = false
        var anyFailure = false
        var disconnectedMidApply = false

        for ((index, pair) in enabledControls.withIndex()) {
            val (control, requestedValue) = pair
            val previousValue = currentReadValues[control]

            if (disconnectedMidApply) {
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Não aplicado devido à desconexão anterior."
                )
                continue
            }

            try {
                anyWriteStarted = true
                bridgeClient.setProperty(helperBaseUrl, control.adbProperty, requestedValue)
            } catch (ex: AdbBridgeDisconnectedException) {
                disconnectedMidApply = true
                anyFailure = true
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Desconexão durante escrita (${ex.message}). Use Restaurar ao reconectar."
                )
                continue
            } catch (ex: Exception) {
                anyFailure = true
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.FAILED_WRITE,
                    note = "Erro ao gravar propriedade: ${ex.message}"
                )
                continue
            }

            // Releitura obrigatória para confirmação.
            try {
                val confirmedValue = bridgeClient.getProperty(helperBaseUrl, control.adbProperty)
                val matches = confirmedValue == requestedValue
                if (!matches) anyFailure = true
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = confirmedValue,
                    status = if (matches) ControlExecutionStatus.CONFIRMED else ControlExecutionStatus.MISMATCH,
                    note = if (matches) {
                        "Escopo global confirmado por releitura."
                    } else {
                        "Solicitado '$requestedValue', mas releitura retornou '${confirmedValue ?: "(vazio)"}'."
                    }
                )
            } catch (ex: AdbBridgeDisconnectedException) {
                disconnectedMidApply = true
                anyFailure = true
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Escrita enviada, mas desconectou antes da releitura (${ex.message})."
                )
            } catch (ex: Exception) {
                anyFailure = true
                appliedEntries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = previousValue,
                    requestedValue = requestedValue,
                    confirmedValue = null,
                    status = ControlExecutionStatus.FAILED_READBACK,
                    note = "Falha na releitura após escrita: ${ex.message}"
                )
            }

            if (index == enabledControls.lastIndex) break
        }

        val partialFailure = anyWriteStarted && anyFailure
        if (partialFailure) {
            storage.saveActiveSnapshot(
                activeSnapshot.copy(state = SnapshotState.PARTIAL_FAILURE_NEEDS_RESTORE)
            )
        }

        val allEntries = appliedEntries + skippedEntries
        val confirmedCount = appliedEntries.count { it.status == ControlExecutionStatus.CONFIRMED }
        val summary = when {
            disconnectedMidApply ->
                "Falha parcial por desconexão: $confirmedCount/${enabledControls.size} controles confirmados. Snapshot mantido para Restaurar."
            partialFailure ->
                "Falha parcial: $confirmedCount/${enabledControls.size} controles confirmados por releitura. Snapshot mantido para Restaurar."
            else ->
                "Perfil '${profile.preset.displayName}' aplicado e confirmado ($confirmedCount/${enabledControls.size} controles globais). Estado anterior salvo para Restaurar."
        }

        return OperationAuditReport(
            operationType = OperationType.APPLY,
            targetPackageName = profile.packageName,
            timestampEpochMs = now,
            succeededFully = !anyFailure && !disconnectedMidApply,
            partialFailure = partialFailure,
            disconnected = disconnectedMidApply,
            summaryMessage = summary,
            entries = allEntries
        ).also { storage.saveLastAuditReport(it) }
    }

    suspend fun restorePreviousState(helperBaseUrl: String): OperationAuditReport {
        val now = clockMs()
        val snapshot = storage.loadActiveSnapshot()
            ?: return OperationAuditReport(
                operationType = OperationType.RESTORE,
                targetPackageName = null,
                timestampEpochMs = now,
                succeededFully = true,
                partialFailure = false,
                disconnected = false,
                summaryMessage = "Nenhum estado anterior pendente para restaurar.",
                entries = emptyList()
            )

        val entries = mutableListOf<ControlApplyEntry>()
        var anyFailure = false
        var disconnected = false

        for ((control, targetPreviousValue) in snapshot.previousValues) {
            val writeValue = targetPreviousValue ?: ""
            if (disconnected) {
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = null,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Restauração interrompida por desconexão; tente novamente ao reconectar."
                )
                continue
            }

            val currentBeforeRestore = try {
                bridgeClient.getProperty(helperBaseUrl, control.adbProperty)
            } catch (ex: AdbBridgeDisconnectedException) {
                disconnected = true
                anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = null,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Desconectado ao tentar restaurar (${ex.message}). Snapshot preservado."
                )
                continue
            } catch (_: Exception) {
                null
            }

            try {
                bridgeClient.setProperty(helperBaseUrl, control.adbProperty, writeValue)
            } catch (ex: AdbBridgeDisconnectedException) {
                disconnected = true
                anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = currentBeforeRestore,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Desconectado durante restauração (${ex.message}). Snapshot preservado."
                )
                continue
            } catch (ex: Exception) {
                anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = currentBeforeRestore,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.FAILED_WRITE,
                    note = "Falha ao restaurar propriedade: ${ex.message}"
                )
                continue
            }

            try {
                val confirmed = bridgeClient.getProperty(helperBaseUrl, control.adbProperty)
                val normalizedExpected = targetPreviousValue?.ifEmpty { null }
                val normalizedConfirmed = confirmed?.ifEmpty { null }
                val matches = normalizedConfirmed == normalizedExpected
                if (!matches) anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = currentBeforeRestore,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = confirmed ?: "(vazio/padrão)",
                    status = if (matches) ControlExecutionStatus.CONFIRMED else ControlExecutionStatus.MISMATCH,
                    note = if (matches) {
                        "Valor anterior restaurado e confirmado por releitura."
                    } else {
                        "Esperado '${targetPreviousValue ?: "(vazio)"}', releitura retornou '${confirmed ?: "(vazio)"}'."
                    }
                )
            } catch (ex: AdbBridgeDisconnectedException) {
                disconnected = true
                anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = currentBeforeRestore,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.DISCONNECTED,
                    note = "Desconectado antes da releitura de restauração (${ex.message}). Snapshot preservado."
                )
            } catch (ex: Exception) {
                anyFailure = true
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = control.isGlobalScope,
                    previousValue = currentBeforeRestore,
                    requestedValue = targetPreviousValue ?: "(vazio/padrão)",
                    confirmedValue = null,
                    status = ControlExecutionStatus.FAILED_READBACK,
                    note = "Erro na releitura de restauração: ${ex.message}"
                )
            }
        }

        if (!anyFailure && !disconnected) {
            storage.saveActiveSnapshot(snapshot.copy(state = SnapshotState.RESTORED))
            storage.clearActiveSnapshot()
        } else {
            storage.saveActiveSnapshot(snapshot.copy(state = SnapshotState.PARTIAL_FAILURE_NEEDS_RESTORE))
        }

        val confirmedCount = entries.count { it.status == ControlExecutionStatus.CONFIRMED }
        val summary = when {
            disconnected ->
                "Restauração interrompida por desconexão ($confirmedCount/${snapshot.previousValues.size} confirmados). Snapshot mantido para nova tentativa."
            anyFailure ->
                "Restauração parcial ($confirmedCount/${snapshot.previousValues.size} confirmados). Snapshot mantido para nova tentativa."
            else ->
                "Estado anterior restaurado e confirmado por releitura ($confirmedCount/${snapshot.previousValues.size} controles globais)."
        }

        return OperationAuditReport(
            operationType = OperationType.RESTORE,
            targetPackageName = snapshot.targetPackageName,
            timestampEpochMs = now,
            succeededFully = !anyFailure && !disconnected,
            partialFailure = anyFailure,
            disconnected = disconnected,
            summaryMessage = summary,
            entries = entries
        ).also { storage.saveLastAuditReport(it) }
    }
}
