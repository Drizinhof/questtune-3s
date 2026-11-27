package com.questtune.quest3s.storage

import com.questtune.quest3s.model.ControlApplyEntry
import com.questtune.quest3s.model.ControlExecutionStatus
import com.questtune.quest3s.model.HelperConfig
import com.questtune.quest3s.model.OperationAuditReport
import com.questtune.quest3s.model.OperationType
import com.questtune.quest3s.model.PerformanceControl
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.ProfilePreset
import com.questtune.quest3s.model.RestoreSnapshot
import com.questtune.quest3s.model.SnapshotState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

interface ProfileStorage {
    fun loadAllProfiles(): Map<String, PerformanceProfile>
    fun getProfile(packageName: String): PerformanceProfile?
    fun saveProfile(profile: PerformanceProfile)
    fun deleteProfile(packageName: String)

    fun loadActiveSnapshot(): RestoreSnapshot?
    fun saveActiveSnapshot(snapshot: RestoreSnapshot)
    fun clearActiveSnapshot()

    fun loadHelperConfig(): HelperConfig
    fun saveHelperConfig(config: HelperConfig)

    fun loadLastAuditReport(): OperationAuditReport?
    fun saveLastAuditReport(report: OperationAuditReport)
}

/**
 * Armazenamento local em JSON com escrita atômica (arquivo temporário + rename),
 * garantindo persistência dos perfis e do snapshot anterior mesmo após reabrir o app
 * ou ocorrer falha parcial durante a escrita.
 */
class JsonFileProfileStorage(
    private val storageDir: File
) : ProfileStorage {

    private val profilesFile = File(storageDir, "profiles.json")
    private val snapshotFile = File(storageDir, "restore_snapshot.json")
    private val helperConfigFile = File(storageDir, "helper_config.json")
    private val lastReportFile = File(storageDir, "last_audit_report.json")

    init {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
    }

    override fun loadAllProfiles(): Map<String, PerformanceProfile> {
        if (!profilesFile.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(profilesFile.readText(Charsets.UTF_8))
            val result = linkedMapOf<String, PerformanceProfile>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val obj = root.getJSONObject(pkg)
                result[pkg] = profileFromJson(pkg, obj)
            }
            result
        }.getOrDefault(emptyMap())
    }

    override fun getProfile(packageName: String): PerformanceProfile? =
        loadAllProfiles()[packageName]

    override fun saveProfile(profile: PerformanceProfile) {
        val current = loadAllProfiles().toMutableMap()
        current[profile.packageName] = profile
        val root = JSONObject()
        current.forEach { (pkg, item) ->
            root.put(pkg, profileToJson(item))
        }
        atomicWrite(profilesFile, root.toString(2))
    }

    override fun deleteProfile(packageName: String) {
        val current = loadAllProfiles().toMutableMap()
        if (current.remove(packageName) != null) {
            val root = JSONObject()
            current.forEach { (pkg, item) ->
                root.put(pkg, profileToJson(item))
            }
            atomicWrite(profilesFile, root.toString(2))
        }
    }

    override fun loadActiveSnapshot(): RestoreSnapshot? {
        if (!snapshotFile.exists()) return null
        return runCatching {
            val obj = JSONObject(snapshotFile.readText(Charsets.UTF_8))
            val state = SnapshotState.valueOf(obj.getString("state"))
            if (state == SnapshotState.RESTORED) return null
            val prevObj = obj.getJSONObject("previousValues")
            val prevMap = linkedMapOf<PerformanceControl, String?>()
            val keys = prevObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val control = PerformanceControl.entries.firstOrNull { it.name == key } ?: continue
                val value = if (prevObj.isNull(key)) null else prevObj.getString(key)
                prevMap[control] = value
            }
            RestoreSnapshot(
                snapshotId = obj.getString("snapshotId"),
                capturedAtEpochMs = obj.getLong("capturedAtEpochMs"),
                targetPackageName = obj.getString("targetPackageName"),
                deviceSerial = if (obj.isNull("deviceSerial")) null else obj.optString("deviceSerial"),
                previousValues = prevMap,
                state = state
            )
        }.getOrNull()
    }

    override fun saveActiveSnapshot(snapshot: RestoreSnapshot) {
        val obj = JSONObject().apply {
            put("snapshotId", snapshot.snapshotId)
            put("capturedAtEpochMs", snapshot.capturedAtEpochMs)
            put("targetPackageName", snapshot.targetPackageName)
            put("deviceSerial", snapshot.deviceSerial ?: JSONObject.NULL)
            put("state", snapshot.state.name)
            val prevObj = JSONObject()
            snapshot.previousValues.forEach { (control, value) ->
                prevObj.put(control.name, value ?: JSONObject.NULL)
            }
            put("previousValues", prevObj)
        }
        atomicWrite(snapshotFile, obj.toString(2))
    }

    override fun clearActiveSnapshot() {
        if (snapshotFile.exists()) {
            snapshotFile.delete()
        }
    }

    override fun loadHelperConfig(): HelperConfig {
        if (!helperConfigFile.exists()) return HelperConfig()
        return runCatching {
            val obj = JSONObject(helperConfigFile.readText(Charsets.UTF_8))
            val url = obj.optString("baseUrl", HelperConfig.DEFAULT_HELPER_URL).trim()
            HelperConfig(baseUrl = if (url.isBlank()) HelperConfig.DEFAULT_HELPER_URL else url)
        }.getOrDefault(HelperConfig())
    }

    override fun saveHelperConfig(config: HelperConfig) {
        val normalized = config.baseUrl.trim().trimEnd('/').ifBlank { HelperConfig.DEFAULT_HELPER_URL }
        val obj = JSONObject().put("baseUrl", normalized)
        atomicWrite(helperConfigFile, obj.toString(2))
    }

    override fun loadLastAuditReport(): OperationAuditReport? {
        if (!lastReportFile.exists()) return null
        return runCatching {
            val obj = JSONObject(lastReportFile.readText(Charsets.UTF_8))
            val entriesArray = obj.getJSONArray("entries")
            val entries = mutableListOf<ControlApplyEntry>()
            for (i in 0 until entriesArray.length()) {
                val item = entriesArray.getJSONObject(i)
                val control = PerformanceControl.valueOf(item.getString("control"))
                entries += ControlApplyEntry(
                    control = control,
                    isGlobalScope = item.optBoolean("isGlobalScope", true),
                    previousValue = if (item.isNull("previousValue")) null else item.optString("previousValue"),
                    requestedValue = if (item.isNull("requestedValue")) null else item.optString("requestedValue"),
                    confirmedValue = if (item.isNull("confirmedValue")) null else item.optString("confirmedValue"),
                    status = ControlExecutionStatus.valueOf(item.getString("status")),
                    note = if (item.isNull("note")) null else item.optString("note")
                )
            }
            OperationAuditReport(
                operationType = OperationType.valueOf(obj.getString("operationType")),
                targetPackageName = if (obj.isNull("targetPackageName")) null else obj.optString("targetPackageName"),
                timestampEpochMs = obj.getLong("timestampEpochMs"),
                succeededFully = obj.getBoolean("succeededFully"),
                partialFailure = obj.getBoolean("partialFailure"),
                disconnected = obj.getBoolean("disconnected"),
                summaryMessage = obj.getString("summaryMessage"),
                entries = entries
            )
        }.getOrNull()
    }

    override fun saveLastAuditReport(report: OperationAuditReport) {
        val entriesArray = JSONArray()
        report.entries.forEach { entry ->
            entriesArray.put(
                JSONObject().apply {
                    put("control", entry.control.name)
                    put("isGlobalScope", entry.isGlobalScope)
                    put("previousValue", entry.previousValue ?: JSONObject.NULL)
                    put("requestedValue", entry.requestedValue ?: JSONObject.NULL)
                    put("confirmedValue", entry.confirmedValue ?: JSONObject.NULL)
                    put("status", entry.status.name)
                    put("note", entry.note ?: JSONObject.NULL)
                }
            )
        }
        val obj = JSONObject().apply {
            put("operationType", report.operationType.name)
            put("targetPackageName", report.targetPackageName ?: JSONObject.NULL)
            put("timestampEpochMs", report.timestampEpochMs)
            put("succeededFully", report.succeededFully)
            put("partialFailure", report.partialFailure)
            put("disconnected", report.disconnected)
            put("summaryMessage", report.summaryMessage)
            put("entries", entriesArray)
        }
        atomicWrite(lastReportFile, obj.toString(2))
    }

    private fun profileToJson(profile: PerformanceProfile): JSONObject = JSONObject().apply {
        put("preset", profile.preset.name)
        put("textureWidth", profile.textureWidth)
        put("textureHeight", profile.textureHeight)
        put("refreshRateHz", profile.refreshRateHz)
        put("foveationLevel", profile.foveationLevel ?: JSONObject.NULL)
        put("foveationDynamic", profile.foveationDynamic ?: JSONObject.NULL)
        put("cpuLevel", profile.cpuLevel ?: JSONObject.NULL)
        put("gpuLevel", profile.gpuLevel ?: JSONObject.NULL)
        put("updatedAtEpochMs", profile.updatedAtEpochMs)
    }

    private fun profileFromJson(packageName: String, obj: JSONObject): PerformanceProfile {
        val preset = runCatching { ProfilePreset.valueOf(obj.getString("preset")) }
            .getOrDefault(ProfilePreset.CUSTOM)
        return PerformanceProfile(
            packageName = packageName,
            preset = preset,
            textureWidth = obj.optInt("textureWidth", PerformanceProfile.QUEST_3S_DEFAULT_WIDTH),
            textureHeight = obj.optInt("textureHeight", PerformanceProfile.QUEST_3S_DEFAULT_HEIGHT),
            refreshRateHz = obj.optInt("refreshRateHz", 90),
            foveationLevel = if (obj.isNull("foveationLevel")) null else obj.optInt("foveationLevel"),
            foveationDynamic = if (obj.isNull("foveationDynamic")) null else obj.optInt("foveationDynamic"),
            cpuLevel = if (obj.isNull("cpuLevel")) null else obj.optInt("cpuLevel"),
            gpuLevel = if (obj.isNull("gpuLevel")) null else obj.optInt("gpuLevel"),
            updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L)
        )
    }

    private fun atomicWrite(target: File, content: String) {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        val tmp = File(storageDir, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
