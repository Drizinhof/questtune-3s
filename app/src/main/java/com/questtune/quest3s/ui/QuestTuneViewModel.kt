package com.questtune.quest3s.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.questtune.quest3s.apply.PerformanceApplier
import com.questtune.quest3s.capabilities.CapabilityDetector
import com.questtune.quest3s.library.AppLauncher
import com.questtune.quest3s.library.AppLibraryRepository
import com.questtune.quest3s.model.AppEntry
import com.questtune.quest3s.model.AppSourceType
import com.questtune.quest3s.model.DeviceCapabilitiesReport
import com.questtune.quest3s.model.HelperConfig
import com.questtune.quest3s.model.LibrarySourceFilter
import com.questtune.quest3s.model.LibraryViewMode
import com.questtune.quest3s.model.OperationAuditReport
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.ProfilePreset
import com.questtune.quest3s.model.RestoreSnapshot
import com.questtune.quest3s.storage.ProfileStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class QuestTuneUiState(
    val apps: List<AppEntry> = emptyList(),
    val profilesByPackage: Map<String, PerformanceProfile> = emptyMap(),
    val searchQuery: String = "",
    val sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
    val viewMode: LibraryViewMode = LibraryViewMode.GRID,
    val selectedApp: AppEntry? = null,
    val editingApp: AppEntry? = null,
    val showingProfileSwitcherFor: AppEntry? = null,
    val showingHelperSettings: Boolean = false,
    val helperConfig: HelperConfig = HelperConfig(),
    val capabilities: DeviceCapabilitiesReport? = null,
    val activeSnapshot: RestoreSnapshot? = null,
    val lastAuditReport: OperationAuditReport? = null,
    val isBusy: Boolean = false,
    val statusBannerMessage: String? = null
) {
    val filteredApps: List<AppEntry>
        get() {
            val q = searchQuery.trim().lowercase()
            return apps.filter { app ->
                val matchesQuery = q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                val matchesSource = when (sourceFilter) {
                    LibrarySourceFilter.ALL -> true
                    LibrarySourceFilter.STORE -> app.sourceType == AppSourceType.STORE_OR_SYSTEM
                    LibrarySourceFilter.SIDELOAD -> app.sourceType == AppSourceType.SIDELOADED
                }
                matchesQuery && matchesSource
            }
        }

    fun profileFor(packageName: String): PerformanceProfile =
        profilesByPackage[packageName] ?: PerformanceProfile.forPreset(packageName, ProfilePreset.FLUIDITY)

    fun hasSavedProfile(packageName: String): Boolean =
        profilesByPackage.containsKey(packageName)
}

class QuestTuneViewModel(
    private val libraryRepository: AppLibraryRepository,
    private val appLauncher: AppLauncher,
    private val storage: ProfileStorage,
    private val capabilityDetector: CapabilityDetector,
    private val applier: PerformanceApplier
) : ViewModel() {

    private val _uiState = MutableStateFlow(QuestTuneUiState())
    val uiState: StateFlow<QuestTuneUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val apps = withContext(Dispatchers.IO) { libraryRepository.loadLaunchableApps() }
            val profiles = withContext(Dispatchers.IO) { storage.loadAllProfiles() }
            val config = withContext(Dispatchers.IO) { storage.loadHelperConfig() }
            val snapshot = withContext(Dispatchers.IO) { storage.loadActiveSnapshot() }
            val lastReport = withContext(Dispatchers.IO) { storage.loadLastAuditReport() }

            _uiState.update {
                it.copy(
                    apps = apps,
                    profilesByPackage = profiles,
                    helperConfig = config,
                    activeSnapshot = snapshot,
                    lastAuditReport = lastReport,
                    isBusy = false
                )
            }
            val capabilities = capabilityDetector.detect(config.baseUrl)
            _uiState.update { current ->
                if (current.helperConfig.baseUrl == config.baseUrl) {
                    current.copy(capabilities = capabilities)
                } else {
                    current
                }
            }
        }
    }

    fun refreshCapabilities() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val url = _uiState.value.helperConfig.baseUrl
            val caps = capabilityDetector.detect(url)
            _uiState.update {
                it.copy(
                    capabilities = caps,
                    isBusy = false,
                    statusBannerMessage = if (caps.helperConnected && !caps.deviceSerial.isNullOrBlank()) {
                        "USB conectado. Perfis disponíveis."
                    } else {
                        "Conecte o Quest por USB e abra o auxiliar no computador."
                    }
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun updateSourceFilter(filter: LibrarySourceFilter) {
        _uiState.update { it.copy(sourceFilter = filter) }
    }

    fun toggleViewMode() {
        _uiState.update {
            it.copy(
                viewMode = if (it.viewMode == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
            )
        }
    }

    fun selectApp(app: AppEntry?) {
        _uiState.update { it.copy(selectedApp = app) }
    }

    fun openProfileSwitcher(app: AppEntry?) {
        _uiState.update { it.copy(showingProfileSwitcherFor = app) }
    }

    fun openEditor(app: AppEntry?) {
        _uiState.update { it.copy(editingApp = app) }
    }

    fun setHelperSettingsVisible(visible: Boolean) {
        _uiState.update { it.copy(showingHelperSettings = visible) }
    }

    fun saveHelperUrl(url: String) {
        viewModelScope.launch {
            val config = HelperConfig(baseUrl = url.trim().ifBlank { HelperConfig.DEFAULT_HELPER_URL })
            withContext(Dispatchers.IO) { storage.saveHelperConfig(config) }
            _uiState.update { it.copy(helperConfig = config, showingHelperSettings = false) }
            refreshCapabilities()
        }
    }

    fun switchPresetForApp(packageName: String, preset: ProfilePreset) {
        viewModelScope.launch {
            val profile = if (preset == ProfilePreset.CUSTOM) {
                val current = _uiState.value.profileFor(packageName)
                current.copy(preset = ProfilePreset.CUSTOM, updatedAtEpochMs = System.currentTimeMillis())
            } else {
                PerformanceProfile.forPreset(packageName, preset)
            }
            withContext(Dispatchers.IO) { storage.saveProfile(profile) }
            val updated = withContext(Dispatchers.IO) { storage.loadAllProfiles() }
            _uiState.update {
                it.copy(
                    profilesByPackage = updated,
                    showingProfileSwitcherFor = null,
                    statusBannerMessage = "Perfil '${preset.displayName}' selecionado para $packageName."
                )
            }
        }
    }

    fun saveEditedProfile(profile: PerformanceProfile) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { storage.saveProfile(profile) }
            val updated = withContext(Dispatchers.IO) { storage.loadAllProfiles() }
            _uiState.update {
                it.copy(
                    profilesByPackage = updated,
                    editingApp = null,
                    statusBannerMessage = "Perfil salvo localmente para ${profile.packageName}."
                )
            }
        }
    }

    fun applyAndLaunch(app: AppEntry, preset: ProfilePreset? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val baseUrl = _uiState.value.helperConfig.baseUrl
            val caps = capabilityDetector.detect(baseUrl)
            val profile = preset?.let { PerformanceProfile.forPreset(app.packageName, it) }
                ?: _uiState.value.profileFor(app.packageName)

            val report = applier.applyProfile(
                profile = profile,
                capabilities = caps,
                helperBaseUrl = baseUrl
            )
            val snapshot = withContext(Dispatchers.IO) { storage.loadActiveSnapshot() }

            var launchSuffix = ""
            if (report.succeededFully) {
                val launched = appLauncher.launch(app.packageName)
                launchSuffix = if (launched) " App iniciado." else " Perfil aplicado, mas não foi possível iniciar o pacote."
            }

            _uiState.update {
                it.copy(
                    capabilities = caps,
                    activeSnapshot = snapshot,
                    lastAuditReport = report,
                    isBusy = false,
                    statusBannerMessage = report.summaryMessage + launchSuffix
                )
            }
        }
    }

    fun launchWithoutApplying(app: AppEntry) {
        val launched = appLauncher.launch(app.packageName)
        _uiState.update {
            it.copy(
                statusBannerMessage = if (launched) {
                    "Iniciando ${app.label} sem alterar propriedades globais."
                } else {
                    "Não foi possível iniciar ${app.packageName}."
                }
            )
        }
    }

    fun restorePreviousState() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val baseUrl = _uiState.value.helperConfig.baseUrl
            val report = applier.restorePreviousState(baseUrl)
            val snapshot = withContext(Dispatchers.IO) { storage.loadActiveSnapshot() }
            val caps = capabilityDetector.detect(baseUrl)

            _uiState.update {
                it.copy(
                    capabilities = caps,
                    activeSnapshot = snapshot,
                    lastAuditReport = report,
                    isBusy = false,
                    statusBannerMessage = report.summaryMessage
                )
            }
        }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    class Factory(
        private val libraryRepository: AppLibraryRepository,
        private val appLauncher: AppLauncher,
        private val storage: ProfileStorage,
        private val capabilityDetector: CapabilityDetector,
        private val applier: PerformanceApplier
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return QuestTuneViewModel(
                libraryRepository = libraryRepository,
                appLauncher = appLauncher,
                storage = storage,
                capabilityDetector = capabilityDetector,
                applier = applier
            ) as T
        }
    }
}
