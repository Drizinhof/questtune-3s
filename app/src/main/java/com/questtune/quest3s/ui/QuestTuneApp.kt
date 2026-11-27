package com.questtune.quest3s.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.questtune.quest3s.model.AppEntry
import com.questtune.quest3s.model.CapabilityStatus
import com.questtune.quest3s.model.ControlApplyEntry
import com.questtune.quest3s.model.ControlExecutionStatus
import com.questtune.quest3s.model.DeviceCapabilitiesReport
import com.questtune.quest3s.model.LibrarySourceFilter
import com.questtune.quest3s.model.LibraryViewMode
import com.questtune.quest3s.model.OperationAuditReport
import com.questtune.quest3s.model.PerformanceControl
import com.questtune.quest3s.model.PerformanceProfile
import com.questtune.quest3s.model.ProfilePreset
import com.questtune.quest3s.model.RestoreSnapshot
import com.questtune.quest3s.model.SnapshotState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuestTuneApp(viewModel: QuestTuneViewModel) {
    val state by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "QuestTune 3S",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Perfis locais • Sem conta • ADB oficial via Mac Intel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                actions = {
                    IconButton(onClick = { viewModel.toggleViewMode() }) {
                        Icon(
                            imageVector = if (state.viewMode == LibraryViewMode.GRID) {
                                Icons.Default.ViewList
                            } else {
                                Icons.Default.GridView
                            },
                            contentDescription = "Alternar grade ou lista"
                        )
                    }
                    IconButton(onClick = { viewModel.refreshAll() }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Atualizar biblioteca e conexão"
                        )
                    }
                    IconButton(onClick = { viewModel.setHelperSettingsVisible(true) }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurar auxiliar ADB no Mac"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            HelperStatusCard(
                capabilities = state.capabilities,
                helperUrl = state.helperConfig.baseUrl,
                onReconnect = { viewModel.refreshCapabilities() },
                onConfigure = { viewModel.setHelperSettingsVisible(true) }
            )

            state.activeSnapshot?.let { snapshot ->
                PendingRestoreBanner(
                    snapshot = snapshot,
                    enabled = !state.isBusy,
                    onRestore = { viewModel.restorePreviousState() }
                )
            }

            state.statusBannerMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissStatusMessage() }) {
                            Text("OK")
                        }
                    }
                }
            }

            state.lastAuditReport?.let { report ->
                AuditSummaryCard(report = report)
            }

            // Busca e filtros de origem
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.updateSearchQuery(it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("Buscar app ou ID de pacote...") }
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LibrarySourceFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.sourceFilter == filter,
                        onClick = { viewModel.updateSourceFilter(filter) },
                        label = { Text(filter.label) }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "${state.filteredApps.size} apps",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (state.filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Nenhum app iniciável encontrado para este filtro.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (state.viewMode == LibraryViewMode.GRID) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 230.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.filteredApps, key = { it.packageName }) { app ->
                        AppItemCard(
                            app = app,
                            profile = state.profileFor(app.packageName),
                            hasSavedProfile = state.hasSavedProfile(app.packageName),
                            onClick = { viewModel.selectApp(app) }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.filteredApps, key = { it.packageName }) { app ->
                        AppItemCard(
                            app = app,
                            profile = state.profileFor(app.packageName),
                            hasSavedProfile = state.hasSavedProfile(app.packageName),
                            onClick = { viewModel.selectApp(app) }
                        )
                    }
                }
            }
        }
    }

    // Modal de detalhes do app selecionado: Jogar, Trocar perfil e Editar
    state.selectedApp?.let { app ->
        val profile = state.profileFor(app.packageName)
        AppActionDialog(
            app = app,
            profile = profile,
            capabilities = state.capabilities,
            onDismiss = { viewModel.selectApp(null) },
            onPlay = {
                viewModel.selectApp(null)
                viewModel.applyAndLaunch(app)
            },
            onPlayWithoutApply = {
                viewModel.selectApp(null)
                viewModel.launchWithoutApplying(app)
            },
            onSwitchProfile = {
                viewModel.selectApp(null)
                viewModel.openProfileSwitcher(app)
            },
            onEdit = {
                viewModel.selectApp(null)
                viewModel.openEditor(app)
            }
        )
    }

    // Seletor rápido de perfil
    state.showingProfileSwitcherFor?.let { app ->
        val currentProfile = state.profileFor(app.packageName)
        ProfileSwitcherDialog(
            app = app,
            currentPreset = currentProfile.preset,
            onDismiss = { viewModel.openProfileSwitcher(null) },
            onSelectPreset = { preset ->
                viewModel.switchPresetForApp(app.packageName, preset)
                if (preset == ProfilePreset.CUSTOM) {
                    viewModel.openEditor(app)
                }
            }
        )
    }

    // Editor de perfil por ID de pacote
    state.editingApp?.let { app ->
        val currentProfile = state.profileFor(app.packageName)
        ProfileEditorDialog(
            app = app,
            initialProfile = currentProfile,
            capabilities = state.capabilities,
            onDismiss = { viewModel.openEditor(null) },
            onSave = { edited -> viewModel.saveEditedProfile(edited) }
        )
    }

    // Configuração do auxiliar local no Mac Intel
    if (state.showingHelperSettings) {
        HelperSettingsDialog(
            currentUrl = state.helperConfig.baseUrl,
            onDismiss = { viewModel.setHelperSettingsVisible(false) },
            onSave = { newUrl -> viewModel.saveHelperUrl(newUrl) }
        )
    }
}

@Composable
private fun HelperStatusCard(
    capabilities: DeviceCapabilitiesReport?,
    helperUrl: String,
    onReconnect: () -> Unit,
    onConfigure: () -> Unit
) {
    val isConnected = capabilities?.helperConnected == true && !capabilities.deviceSerial.isNullOrBlank()
    val containerColor = if (isConnected) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isConnected) {
                        "Auxiliar ADB (Mac Intel): Conectado"
                    } else {
                        "Auxiliar ADB (Mac Intel): Desconectado"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row {
                    TextButton(onClick = onReconnect) { Text("Testar") }
                    TextButton(onClick = onConfigure) { Text("Endereço") }
                }
            }
            Text(
                text = if (isConnected) {
                    "Dispositivo: ${capabilities?.deviceModel ?: "Quest"} (${capabilities?.deviceSerial}) • Servidor ADB oficial reutilizado • $helperUrl"
                } else {
                    "Dependência explícita: a aplicação/releitura via ADB oficial requer o auxiliar local rodando no Mac Intel ($helperUrl). ${capabilities?.errorMessage ?: ""}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PendingRestoreBanner(
    snapshot: RestoreSnapshot,
    enabled: Boolean,
    onRestore: () -> Unit
) {
    val isPartial = snapshot.state == SnapshotState.PARTIAL_FAILURE_NEEDS_RESTORE
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isPartial) {
                        "Restauração pendente (após falha parcial)"
                    } else {
                        "Ajuste global ativo — estado anterior salvo"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    text = "Último pacote: ${snapshot.targetPackageName} • ${snapshot.previousValues.size} propriedades globais registradas.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Button(
                onClick = onRestore,
                enabled = enabled,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
            ) {
                Icon(Icons.Default.Restore, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Restaurar")
            }
        }
    }
}

@Composable
private fun AuditSummaryCard(report: OperationAuditReport) {
    var expanded by remember(report.timestampEpochMs) { mutableStateOf(true) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "${report.operationType.label} — Auditoria de releitura",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Ocultar" else "Detalhes")
                }
            }
            Text(
                text = report.summaryMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (expanded && report.entries.isNotEmpty()) {
                report.entries.forEach { entry ->
                    AuditEntryRow(entry = entry)
                }
            }
        }
    }
}

@Composable
private fun AuditEntryRow(entry: ControlApplyEntry) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${entry.control.displayName} (${if (entry.isGlobalScope) "Global" else "App"})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = entry.status.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = when (entry.status) {
                        ControlExecutionStatus.CONFIRMED -> MaterialTheme.colorScheme.primary
                        ControlExecutionStatus.SKIPPED_UNCONFIRMED -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.error
                    }
                )
            }
            Text(
                text = "Anterior: ${entry.previousValue ?: "(vazio)"}  |  Solicitado: ${entry.requestedValue ?: "-"}  |  Confirmado: ${entry.confirmedValue ?: "-"}",
                style = MaterialTheme.typography.bodySmall
            )
            entry.note?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppItemCard(
    app: AppEntry,
    profile: PerformanceProfile,
    hasSavedProfile: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onClick,
                    label = {
                        Text(
                            text = if (hasSavedProfile) profile.preset.displayName else "Padrão (${profile.preset.displayName})",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
                AssistChip(
                    onClick = onClick,
                    label = {
                        Text(
                            text = app.sourceType.displayName,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }
            Text(
                text = "${profile.textureWidth}×${profile.textureHeight} • ${profile.refreshRateHz} Hz (Global)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AppActionDialog(
    app: AppEntry,
    profile: PerformanceProfile,
    capabilities: DeviceCapabilitiesReport?,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onPlayWithoutApply: () -> Unit,
    onSwitchProfile: () -> Unit,
    onEdit: () -> Unit
) {
    val canApply = capabilities?.helperConnected == true && !capabilities.deviceSerial.isNullOrBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.label, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Pacote: ${app.packageName}\nOrigem: ${app.sourceType.displayName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Perfil selecionado: ${profile.preset.displayName}",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Textura: ${profile.textureWidth} × ${profile.textureHeight} px (Global)\nTaxa de atualização: ${profile.refreshRateHz} Hz (Global)",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Antes da escrita, o estado anterior será salvo localmente e confirmado por releitura.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!canApply) {
                    Text(
                        text = "Auxiliar ADB do Mac desconectado: você pode trocar/editar o perfil ou iniciar o app sem aplicar ajustes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onPlay,
                        enabled = canApply,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Jogar (aplicar perfil e iniciar)")
                    }
                    if (!canApply) {
                        OutlinedButton(
                            onClick = onPlayWithoutApply,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Jogar sem aplicar perfil")
                        }
                    }
                    OutlinedButton(
                        onClick = onSwitchProfile,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Trocar perfil")
                    }
                    OutlinedButton(
                        onClick = onEdit,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Editar")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        }
    )
}

@Composable
private fun ProfileSwitcherDialog(
    app: AppEntry,
    currentPreset: ProfilePreset,
    onDismiss: () -> Unit,
    onSelectPreset: (ProfilePreset) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trocar perfil — ${app.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProfilePreset.entries.forEach { preset ->
                    val selected = preset == currentPreset
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectPreset(preset) },
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        )
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = preset.displayName + if (selected) " (atual)" else "",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = preset.shortDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun ProfileEditorDialog(
    app: AppEntry,
    initialProfile: PerformanceProfile,
    capabilities: DeviceCapabilitiesReport?,
    onDismiss: () -> Unit,
    onSave: (PerformanceProfile) -> Unit
) {
    var selectedPreset by remember { mutableStateOf(initialProfile.preset) }
    var widthText by remember { mutableStateOf(initialProfile.textureWidth.toString()) }
    var heightText by remember { mutableStateOf(initialProfile.textureHeight.toString()) }
    var refreshRate by remember { mutableIntStateOf(initialProfile.refreshRateHz) }

    val unconfirmedControls = listOf(
        PerformanceControl.FOVEATION_LEVEL,
        PerformanceControl.FOVEATION_DYNAMIC,
        PerformanceControl.CPU_LEVEL,
        PerformanceControl.GPU_LEVEL
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar perfil — ${app.label}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "ID do pacote: ${app.packageName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Todos os ajustes abaixo alteram propriedades globais do visor até Restaurar ou reiniciar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProfilePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedPreset == preset,
                            onClick = {
                                selectedPreset = preset
                                if (preset != ProfilePreset.CUSTOM) {
                                    val template = PerformanceProfile.forPreset(app.packageName, preset)
                                    widthText = template.textureWidth.toString()
                                    heightText = template.textureHeight.toString()
                                    refreshRate = template.refreshRateHz
                                }
                            },
                            label = { Text(preset.displayName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = {
                            widthText = it.filter(Char::isDigit)
                            selectedPreset = ProfilePreset.CUSTOM
                        },
                        label = { Text("Largura (px)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = {
                            heightText = it.filter(Char::isDigit)
                            selectedPreset = ProfilePreset.CUSTOM
                        },
                        label = { Text("Altura (px)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "Taxa de atualização (Escopo: Global)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PerformanceProfile.SUPPORTED_REFRESH_RATES.forEach { hz ->
                        FilterChip(
                            selected = refreshRate == hz,
                            onClick = {
                                refreshRate = hz
                                selectedPreset = ProfilePreset.CUSTOM
                            },
                            label = { Text("$hz Hz") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Controles pendentes de confirmação no firmware (desabilitados)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.tertiary
                )
                unconfirmedControls.forEach { control ->
                    val cap = capabilities?.capabilityFor(control)
                    val isUnconfirmed = cap == null || cap.status != CapabilityStatus.CONFIRMED_ENABLED
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${control.displayName} (${control.adbProperty}) — ${if (isUnconfirmed) "Desabilitado" else "Habilitado"}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = cap?.whatNeedsTesting ?: control.validationInstructions,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val w = (widthText.toIntOrNull() ?: PerformanceProfile.QUEST_3S_DEFAULT_WIDTH)
                        .coerceIn(720, 3200)
                    val h = (heightText.toIntOrNull() ?: PerformanceProfile.QUEST_3S_DEFAULT_HEIGHT)
                        .coerceIn(720, 3200)
                    onSave(
                        PerformanceProfile(
                            packageName = app.packageName,
                            preset = selectedPreset,
                            textureWidth = w,
                            textureHeight = h,
                            refreshRateHz = refreshRate,
                            updatedAtEpochMs = System.currentTimeMillis()
                        )
                    )
                }
            ) {
                Text("Salvar perfil")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun HelperSettingsDialog(
    currentUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var urlInput by remember { mutableStateOf(currentUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auxiliar local ADB (Mac Intel)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "O QuestTune 3S delega comandos ADB oficiais (getprop/setprop) ao auxiliar local no Mac Intel, reutilizando o servidor ADB existente sem encerrá-lo.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("URL do auxiliar") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "• Cabo USB-C (recomendado): http://127.0.0.1:8765 após rodar 'adb reverse tcp:8765 tcp:8765'.\n• Wi-Fi local: http://<IP-DO-MAC>:8765 iniciando o auxiliar com '--bind 0.0.0.0'.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(urlInput) }) { Text("Salvar e testar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
