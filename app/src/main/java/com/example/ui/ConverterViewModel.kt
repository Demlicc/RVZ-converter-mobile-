package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.OutputFolderPreferences
import com.example.model.ConversionJobState
import com.example.model.ConversionLogEntry
import com.example.model.ConversionOptions
import com.example.model.DiscConversionStatus
import com.example.model.LogLevel
import com.example.model.SortColumn
import com.example.model.WiiDiscItem
import com.example.worker.DiscConversionWorker
import com.example.worker.DiscConverterEngine
import com.example.worker.PreviewDiscCatalog
import com.example.worker.WiiDiscHeaderParser
import com.example.worker.WorkerEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class ConverterUiState(
    val discs: List<WiiDiscItem> = emptyList(),
    val searchQuery: String = "",
    val sortColumn: SortColumn = SortColumn.TITLE,
    val sortAscending: Boolean = true,
    val isScanningFiles: Boolean = false,
    val options: ConversionOptions = ConversionOptions(),
    val conversionDialogVisible: Boolean = false,
    val conversionTargetIds: List<String> = emptyList(),
    val jobState: ConversionJobState = ConversionJobState(),
    val inspectedDisc: WiiDiscItem? = null,
    val licenseDialogVisible: Boolean = false,
    val settingsDialogVisible: Boolean = false,
    val startupFolderDialogVisible: Boolean = false,
    val startupFolderPermissionLost: Boolean = false,
    val pendingSubfolderPromptUri: Uri? = null,
    val pendingSubfolderBaseLabel: String = "",
    val pendingSubfolderBasePath: String = "",
    val pendingSubfolderPreviewPath: String = "",
    val statusBarMessage: String = "Bereit · Keine Dateien in Warteschlange",
) {
    val filteredDiscs: List<WiiDiscItem>
        get() {
            val query = searchQuery.trim().lowercase()
            val filtered = if (query.isEmpty()) {
                discs
            } else {
                discs.filter {
                    it.gameTitle.lowercase().contains(query) ||
                        it.gameId.lowercase().contains(query) ||
                        it.fileName.lowercase().contains(query)
                }
            }

            val comparator: Comparator<WiiDiscItem> = when (sortColumn) {
                SortColumn.TITLE -> compareBy { it.gameTitle.lowercase() }
                SortColumn.GAME_ID -> compareBy { it.gameId }
                SortColumn.REGION -> compareBy { it.region.code }
                SortColumn.SIZE -> compareBy { it.sourceSizeBytes }
            }
            return if (sortAscending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())
        }

    val totalSourceBytes: Long
        get() = discs.sumOf { it.sourceSizeBytes }

    val isPreviewMode: Boolean
        get() = discs.isNotEmpty() && discs.any { it.isPreviewSample }
}

class ConverterViewModel(application: Application) : AndroidViewModel(application) {

    private val worker: DiscConverterEngine = DiscConversionWorker()
    private val logIdCounter = AtomicLong(1L)
    private var conversionJob: Job? = null
    private var conversionWakeLock: PowerManager.WakeLock? = null

    private val _uiState = MutableStateFlow(ConverterUiState())
    val uiState: StateFlow<ConverterUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = OutputFolderPreferences.load(getApplication())
            _uiState.update { state ->
                state.copy(
                    options = state.options.copy(
                        targetFolderUri = saved.folderUri,
                        targetFolderLabel = saved.folderLabel,
                        targetFolderPath = saved.folderPath,
                        useAppSubfolder = saved.useAppSubfolder,
                        verifyIntegrity = saved.verifyIntegrity,
                    ),
                    startupFolderDialogVisible = !saved.isSetupCompleted,
                    startupFolderPermissionLost = saved.permissionLost,
                    statusBarMessage = when {
                        saved.permissionLost -> "Ordner-Berechtigung abgelaufen · Zielordner neu wählen"
                        saved.isSetupCompleted -> "Bereit · Ziel: ${saved.folderPath}"
                        else -> state.statusBarMessage
                    },
                )
            }
        }
    }

    fun addFilesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanningFiles = true,
                    statusBarMessage = "Lese Disc-Header (${uris.size} Datei(en))…",
                )
            }
            val parsedItems = uris.mapNotNull { uri ->
                WiiDiscHeaderParser.parseUri(context, uri)
            }
            appendDiscs(parsedItems)
        }
    }

    fun addFolderFromTreeUri(treeUri: Uri) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanningFiles = true,
                    statusBarMessage = "Durchsuche Ordner nach Wii Disc-Images…",
                )
            }
            val foundItems = WiiDiscHeaderParser.scanFolderTree(context, treeUri)
            appendDiscs(foundItems)
        }
    }

    fun loadPreviewCatalog() {
        val samples = PreviewDiscCatalog.loadSampleBatch()
        _uiState.update { state ->
            val existingIds = state.discs.map { it.id }.toSet()
            val merged = state.discs + samples.filterNot { it.id in existingIds }
            state.copy(
                discs = merged,
                statusBarMessage = "Vorschau-Bibliothek geladen (${merged.size} Disc-Images)",
            )
        }
    }

    private fun appendDiscs(newItems: List<WiiDiscItem>) {
        _uiState.update { state ->
            val existingKeys = state.discs.map { "${it.fileName}_${it.sourceSizeBytes}" }.toSet()
            val uniqueNew = newItems.filterNot { "${it.fileName}_${it.sourceSizeBytes}" in existingKeys }
            val updated = state.discs + uniqueNew
            val msg = if (uniqueNew.isEmpty()) {
                "Keine neuen unterstützten Disc-Images gefunden (.rvz/.wia/.iso)"
            } else {
                "${uniqueNew.size} Disc-Image(s) hinzugefügt"
            }
            state.copy(
                discs = updated,
                isScanningFiles = false,
                statusBarMessage = msg,
            )
        }
    }

    fun removeDisc(discId: String) {
        _uiState.update { state ->
            val updated = state.discs.filterNot { it.id == discId }
            state.copy(
                discs = updated,
                statusBarMessage = if (updated.isEmpty()) "Liste geleert" else "${updated.size} Datei(en) geladen",
            )
        }
    }

    fun clearAllDiscs() {
        if (_uiState.value.jobState.isRunning) return
        _uiState.update {
            it.copy(
                discs = emptyList(),
                searchQuery = "",
                statusBarMessage = "Warteschlange geleert",
            )
        }
    }

    fun exitPreviewToStart() {
        if (_uiState.value.jobState.isRunning) return
        _uiState.update { state ->
            val remainingLocal = state.discs.filterNot { it.isPreviewSample }
            state.copy(
                discs = remainingLocal,
                searchQuery = "",
                statusBarMessage = if (remainingLocal.isEmpty()) {
                    "Bereit · Keine Dateien in Warteschlange"
                } else {
                    "Vorschau beendet · ${remainingLocal.size} lokale Datei(en)"
                },
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleSort(column: SortColumn) {
        _uiState.update { state ->
            if (state.sortColumn == column) {
                state.copy(sortAscending = !state.sortAscending)
            } else {
                state.copy(sortColumn = column, sortAscending = true)
            }
        }
    }

    fun inspectDisc(disc: WiiDiscItem?) {
        _uiState.update { it.copy(inspectedDisc = disc) }
    }

    fun openLicenseDialog() {
        _uiState.update { it.copy(licenseDialogVisible = true) }
    }

    fun dismissLicenseDialog() {
        _uiState.update { it.copy(licenseDialogVisible = false) }
    }

    fun openSettingsDialog() {
        _uiState.update { it.copy(settingsDialogVisible = true) }
    }

    fun dismissSettingsDialog() {
        _uiState.update { it.copy(settingsDialogVisible = false) }
    }

    fun openSingleConversionDialog(disc: WiiDiscItem) {
        _uiState.update {
            it.copy(
                conversionDialogVisible = true,
                conversionTargetIds = listOf(disc.id),
                jobState = ConversionJobState(targetItems = listOf(disc)),
            )
        }
    }

    fun openBatchConversionDialog() {
        val allDiscs = _uiState.value.discs
        if (allDiscs.isEmpty()) return
        _uiState.update {
            it.copy(
                conversionDialogVisible = true,
                conversionTargetIds = allDiscs.map { d -> d.id },
                jobState = ConversionJobState(targetItems = allDiscs),
            )
        }
    }

    fun dismissConversionDialog() {
        if (_uiState.value.jobState.isRunning) return
        _uiState.update {
            it.copy(
                conversionDialogVisible = false,
                jobState = ConversionJobState(),
            )
        }
    }

    fun setTargetFolder(treeUri: Uri) {
        val context = getApplication<Application>()
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val baseLabel = OutputFolderPreferences.queryTreeDisplayName(context, treeUri)
        if (OutputFolderPreferences.isSameAsAppSubfolderName(context, treeUri)) {
            confirmTargetFolder(treeUri, useAppSubfolder = false)
            return
        }
        val basePath = OutputFolderPreferences.resolveReadableFolderPath(
            context = context,
            treeUri = treeUri,
            useAppSubfolder = false,
        )
        val previewWithSubfolder = OutputFolderPreferences.resolveReadableFolderPath(
            context = context,
            treeUri = treeUri,
            useAppSubfolder = true,
        )
        _uiState.update {
            it.copy(
                pendingSubfolderPromptUri = treeUri,
                pendingSubfolderBaseLabel = baseLabel,
                pendingSubfolderBasePath = basePath,
                pendingSubfolderPreviewPath = previewWithSubfolder,
            )
        }
    }

    fun confirmPendingTargetFolder(createSubfolder: Boolean) {
        val treeUri = _uiState.value.pendingSubfolderPromptUri ?: return
        _uiState.update {
            it.copy(
                pendingSubfolderPromptUri = null,
                pendingSubfolderBaseLabel = "",
                pendingSubfolderBasePath = "",
                pendingSubfolderPreviewPath = "",
            )
        }
        confirmTargetFolder(treeUri, useAppSubfolder = createSubfolder)
    }

    fun dismissPendingSubfolderPrompt() {
        _uiState.update {
            it.copy(
                pendingSubfolderPromptUri = null,
                pendingSubfolderBaseLabel = "",
                pendingSubfolderBasePath = "",
                pendingSubfolderPreviewPath = "",
            )
        }
    }

    private fun confirmTargetFolder(treeUri: Uri, useAppSubfolder: Boolean) {
        val context = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val baseLabel = OutputFolderPreferences.queryTreeDisplayName(context, treeUri)
            val subfolderCreatedOrFound = if (useAppSubfolder) {
                runCatching {
                    OutputFolderPreferences.ensureAppSubfolderDocumentUri(context, treeUri)
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            val effectiveSubfolder = useAppSubfolder && subfolderCreatedOrFound
            val resolvedPath = OutputFolderPreferences.resolveReadableFolderPath(
                context = context,
                treeUri = treeUri,
                useAppSubfolder = effectiveSubfolder,
            )
            val displayLabel = if (effectiveSubfolder && !baseLabel.equals(ConversionOptions.APP_OUTPUT_SUBFOLDER_NAME, ignoreCase = true)) {
                "$baseLabel / ${ConversionOptions.APP_OUTPUT_SUBFOLDER_NAME}"
            } else {
                baseLabel
            }
            OutputFolderPreferences.saveCustomFolder(
                context = context,
                treeUri = treeUri,
                label = displayLabel,
                path = resolvedPath,
                useAppSubfolder = effectiveSubfolder,
            )
            _uiState.update {
                it.copy(
                    options = it.options.copy(
                        targetFolderUri = treeUri,
                        targetFolderLabel = displayLabel,
                        targetFolderPath = resolvedPath,
                        useAppSubfolder = effectiveSubfolder,
                    ),
                    startupFolderDialogVisible = false,
                    startupFolderPermissionLost = false,
                    statusBarMessage = "Fester Zielpfad gespeichert: $resolvedPath",
                )
            }
        }
    }

    fun setUseAppSubfolder(enabled: Boolean) {
        val currentUri = _uiState.value.options.targetFolderUri ?: return
        confirmTargetFolder(currentUri, useAppSubfolder = enabled)
    }

    fun useDefaultOutputFolder() {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val defaultPath = OutputFolderPreferences.saveDefaultAppFolder(context)
            _uiState.update {
                it.copy(
                    options = it.options.copy(
                        targetFolderUri = null,
                        targetFolderLabel = OutputFolderPreferences.DEFAULT_FOLDER_LABEL,
                        targetFolderPath = defaultPath,
                        useAppSubfolder = true,
                    ),
                    startupFolderDialogVisible = false,
                    startupFolderPermissionLost = false,
                    statusBarMessage = "Zielpfad gespeichert: $defaultPath",
                )
            }
        }
    }

    fun setVerifyIntegrity(enabled: Boolean) {
        _uiState.update { it.copy(options = it.options.copy(verifyIntegrity = enabled)) }
        val context = getApplication<Application>()
        viewModelScope.launch {
            OutputFolderPreferences.saveVerifyIntegrity(context, enabled)
        }
    }

    fun startConversion() {
        val state = _uiState.value
        if (state.jobState.isRunning) return

        val targets = state.discs.filter { it.id in state.conversionTargetIds }
        if (targets.isEmpty()) return

        val options = state.options
        val context = getApplication<Application>()

        _uiState.update { current ->
            current.copy(
                discs = current.discs.map { d ->
                    if (d.id in current.conversionTargetIds) {
                        d.copy(status = DiscConversionStatus.QUEUED, progress = 0f, outputSummary = null)
                    } else d
                },
                jobState = ConversionJobState(
                    isRunning = true,
                    isFinished = false,
                    isCancelled = false,
                    targetItems = targets,
                    totalItems = targets.size,
                    currentFileName = targets.first().fileName,
                    currentPhaseLabel = "Initialisiere Worker…",
                    logs = emptyList(),
                ),
                statusBarMessage = "Konvertierung gestartet (${targets.size} Datei(en))…",
            )
        }

        acquireConversionWakeLock()
        conversionJob = viewModelScope.launch {
            try {
                worker.convertBatch(context, targets, options).collect { event ->
                    when (event) {
                        is WorkerEvent.ItemStatusUpdated -> {
                        _uiState.update { s ->
                            s.copy(
                                discs = s.discs.map { item ->
                                    if (item.id == event.itemId) {
                                        item.copy(
                                            status = event.status,
                                            progress = event.progress,
                                            outputSummary = event.outputSummary ?: item.outputSummary,
                                        )
                                    } else item
                                },
                            )
                        }
                    }

                    is WorkerEvent.ProgressTick -> {
                        _uiState.update { s ->
                            s.copy(
                                jobState = s.jobState.copy(
                                    currentItemIndex = event.itemIndex,
                                    totalItems = event.totalItems,
                                    currentFileName = event.fileName,
                                    currentPhaseLabel = event.phaseLabel,
                                    currentFileProgress = event.fileProgress,
                                    overallProgress = event.overallProgress,
                                    speedMbPerSec = event.speedMbPerSec,
                                    etaSeconds = event.etaSeconds,
                                ),
                                statusBarMessage = String.format(
                                    java.util.Locale.US,
                                    "Konvertiere %d/%d · %.1f MB/s",
                                    event.itemIndex + 1,
                                    event.totalItems,
                                    event.speedMbPerSec,
                                ),
                            )
                        }
                    }

                    is WorkerEvent.LogEmitted -> {
                        val entry = ConversionLogEntry(
                            id = logIdCounter.getAndIncrement(),
                            timestamp = event.timestamp,
                            level = event.level,
                            message = event.message,
                        )
                        _uiState.update { s ->
                            s.copy(
                                jobState = s.jobState.copy(
                                    logs = (s.jobState.logs + entry).takeLast(120),
                                ),
                            )
                        }
                    }

                    is WorkerEvent.BatchFinished -> {
                        _uiState.update { s ->
                            s.copy(
                                jobState = s.jobState.copy(
                                    isRunning = false,
                                    isFinished = true,
                                    overallProgress = 1f,
                                    currentFileProgress = 1f,
                                    etaSeconds = 0L,
                                    completedCount = event.completedCount,
                                    failedCount = event.failedCount,
                                    currentPhaseLabel = if (event.failedCount == 0) {
                                        "Alle Konvertierungen abgeschlossen"
                                    } else {
                                        "${event.completedCount} abgeschlossen, ${event.failedCount} fehlgeschlagen"
                                    },
                                ),
                                statusBarMessage = "Fertig · ${event.completedCount} konvertiert" +
                                    if (event.failedCount > 0) ", ${event.failedCount} fehlgeschlagen" else "",
                            )
                        }
                    }
                }
            }
            } finally {
                releaseConversionWakeLock()
            }
        }
    }

    fun cancelConversion() {
        conversionJob?.cancel()
        conversionJob = null
        releaseConversionWakeLock()
        _uiState.update { s ->
            val cancelLog = ConversionLogEntry(
                id = logIdCounter.getAndIncrement(),
                timestamp = "--:--:--",
                level = LogLevel.WARNING,
                message = "Konvertierung durch Benutzer abgebrochen.",
            )
            s.copy(
                discs = s.discs.map { d ->
                    if (d.status == DiscConversionStatus.QUEUED ||
                        d.status == DiscConversionStatus.VERIFYING ||
                        d.status == DiscConversionStatus.CONVERTING
                    ) {
                        d.copy(status = DiscConversionStatus.CANCELLED)
                    } else d
                },
                jobState = s.jobState.copy(
                    isRunning = false,
                    isFinished = true,
                    isCancelled = true,
                    currentPhaseLabel = "Vorgang abgebrochen",
                    logs = s.jobState.logs + cancelLog,
                ),
                statusBarMessage = "Konvertierung abgebrochen",
            )
        }
    }

    private fun acquireConversionWakeLock() {
        runCatching {
            val powerManager = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wakeLock = conversionWakeLock ?: powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RVZConverter:DiscConversionWakeLock",
            ).apply {
                setReferenceCounted(false)
                conversionWakeLock = this
            }
            if (!wakeLock.isHeld) {
                wakeLock.acquire(4L * 60L * 60L * 1000L)
            }
        }
    }

    private fun releaseConversionWakeLock() {
        runCatching {
            conversionWakeLock?.let { wakeLock ->
                if (wakeLock.isHeld) {
                    wakeLock.release()
                }
            }
        }
    }

    override fun onCleared() {
        conversionJob?.cancel()
        conversionJob = null
        releaseConversionWakeLock()
        super.onCleared()
    }
}
