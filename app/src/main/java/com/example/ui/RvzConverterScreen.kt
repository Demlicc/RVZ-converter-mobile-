package com.example.ui

import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.ConversionDialog
import com.example.ui.components.DiscFilterAndSortBar
import com.example.ui.components.DiscLibraryList
import com.example.ui.components.DolphinBottomStatusBar
import com.example.ui.components.DolphinTopToolbar
import com.example.ui.components.CreateAppSubfolderPromptDialog
import com.example.ui.components.EmptyDiscLibraryState
import com.example.ui.components.HeaderDetailsDialog
import com.example.ui.components.LicenseInfoDialog
import com.example.ui.components.SettingsDialog
import com.example.ui.components.StartupOutputFolderDialog
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RvzConverterScreen(
    viewModel: ConverterViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var isDragHovering by remember { mutableStateOf(false) }

    val openFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            viewModel.addFilesFromUris(uris)
        }
    }

    val openSourceFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.addFolderFromTreeUri(treeUri)
        }
    }

    val pickTargetFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.setTargetFolder(treeUri)
        }
    }

    val dragAndDropCallback = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                isDragHovering = true
            }

            override fun onExited(event: DragAndDropEvent) {
                isDragHovering = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isDragHovering = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isDragHovering = false
                val clipData = event.toAndroidDragEvent().clipData ?: return false
                val uris = buildList {
                    for (i in 0 until clipData.itemCount) {
                        clipData.getItemAt(i).uri?.let { add(it) }
                    }
                }
                if (uris.isNotEmpty()) {
                    viewModel.addFilesFromUris(uris)
                    return true
                }
                return false
            }
        }
    }

    val triggerAddFiles = {
        openFilesLauncher.launch(arrayOf("application/octet-stream", "*/*"))
    }
    val triggerAddFolder = {
        openSourceFolderLauncher.launch(null)
    }

    BackHandler(enabled = uiState.isPreviewMode && !uiState.jobState.isRunning) {
        viewModel.exitPreviewToStart()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(DolphinObsidian, ColorConstants.ObsidianBottom)
                )
            )
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event ->
                    val desc = event.toAndroidDragEvent().clipDescription
                    desc?.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST) == true ||
                        desc?.hasMimeType("application/octet-stream") == true ||
                        desc != null
                },
                target = dragAndDropCallback,
            ),
    ) {
        val isWideLayout = maxWidth >= 720.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            DolphinTopToolbar(
                hasDiscs = uiState.discs.isNotEmpty(),
                isPreviewMode = uiState.isPreviewMode,
                isBusy = uiState.jobState.isRunning,
                isWideLayout = isWideLayout,
                onAddFiles = triggerAddFiles,
                onAddFolder = triggerAddFolder,
                onConvertAll = { viewModel.openBatchConversionDialog() },
                onClearList = { viewModel.clearAllDiscs() },
                onExitPreview = { viewModel.exitPreviewToStart() },
                onOpenSettings = { viewModel.openSettingsDialog() },
            )

            if (uiState.isScanningFiles) {
                LinearProgressIndicator(
                    color = DolphinBluePrimary,
                    trackColor = DolphinSurface,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (uiState.discs.isEmpty()) {
                    EmptyDiscLibraryState(
                        onAddFiles = triggerAddFiles,
                        onAddFolder = triggerAddFolder,
                        onLoadPreview = { viewModel.loadPreviewCatalog() },
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        DiscFilterAndSortBar(
                            searchQuery = uiState.searchQuery,
                            sortColumn = uiState.sortColumn,
                            sortAscending = uiState.sortAscending,
                            onSearchChange = viewModel::updateSearchQuery,
                            onSortClick = viewModel::toggleSort,
                        )

                        val filtered = uiState.filteredDiscs
                        if (filtered.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Keine passenden Disc-Images für „${uiState.searchQuery}“ gefunden.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            DiscLibraryList(
                                discs = filtered,
                                isWideLayout = isWideLayout,
                                isBusy = uiState.jobState.isRunning,
                                onConvertSingle = viewModel::openSingleConversionDialog,
                                onInspectDisc = viewModel::inspectDisc,
                                onRemoveDisc = { viewModel.removeDisc(it.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                if (isDragHovering) {
                    Surface(
                        color = DolphinBluePrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(2.dp, DolphinBluePrimary),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "RVZ-Dateien hier ablegen, um sie zur Bibliothek hinzuzufügen",
                                style = MaterialTheme.typography.titleMedium,
                                color = DolphinBluePrimary,
                            )
                        }
                    }
                }
            }

            DolphinBottomStatusBar(
                discCount = uiState.discs.size,
                totalBytes = uiState.totalSourceBytes,
                targetFormat = uiState.options.targetFormat,
                targetFolderLabel = uiState.options.targetFolderLabel,
                statusMessage = uiState.statusBarMessage,
                isRunning = uiState.jobState.isRunning,
                onOpenLicense = { viewModel.openLicenseDialog() },
            )
        }
    }

    if (uiState.conversionDialogVisible) {
        val targetItems = uiState.discs.filter { it.id in uiState.conversionTargetIds }
        ConversionDialog(
            targetItems = targetItems,
            options = uiState.options,
            jobState = uiState.jobState,
            onPickTargetFolder = { pickTargetFolderLauncher.launch(null) },
            onToggleIntegrity = viewModel::setVerifyIntegrity,
            onStartConversion = viewModel::startConversion,
            onCancelConversion = viewModel::cancelConversion,
            onDismiss = viewModel::dismissConversionDialog,
        )
    }

    uiState.inspectedDisc?.let { disc ->
        HeaderDetailsDialog(
            disc = disc,
            isBusy = uiState.jobState.isRunning,
            onConvertThisDisc = { viewModel.openSingleConversionDialog(disc) },
            onDismiss = { viewModel.inspectDisc(null) },
        )
    }

    if (uiState.settingsDialogVisible) {
        SettingsDialog(
            options = uiState.options,
            isBusy = uiState.jobState.isRunning,
            onPickTargetFolder = { pickTargetFolderLauncher.launch(null) },
            onUseDefaultFolder = { viewModel.useDefaultOutputFolder() },
            onToggleAppSubfolder = viewModel::setUseAppSubfolder,
            onToggleIntegrity = viewModel::setVerifyIntegrity,
            onDismiss = { viewModel.dismissSettingsDialog() },
        )
    }

    if (uiState.licenseDialogVisible) {
        LicenseInfoDialog(
            onDismiss = { viewModel.dismissLicenseDialog() },
        )
    }

    if (uiState.startupFolderDialogVisible && uiState.pendingSubfolderPromptUri == null) {
        StartupOutputFolderDialog(
            permissionLost = uiState.startupFolderPermissionLost,
            onPickTargetFolder = { pickTargetFolderLauncher.launch(null) },
            onUseDefaultFolder = { viewModel.useDefaultOutputFolder() },
        )
    }

    if (uiState.pendingSubfolderPromptUri != null) {
        CreateAppSubfolderPromptDialog(
            baseLabel = uiState.pendingSubfolderBaseLabel,
            basePath = uiState.pendingSubfolderBasePath,
            previewPathWithSubfolder = uiState.pendingSubfolderPreviewPath,
            onCreateAndUseSubfolder = { viewModel.confirmPendingTargetFolder(createSubfolder = true) },
            onUseMainFolderDirectly = { viewModel.confirmPendingTargetFolder(createSubfolder = false) },
            onDismiss = { viewModel.dismissPendingSubfolderPrompt() },
        )
    }
}

private object ColorConstants {
    val ObsidianBottom = androidx.compose.ui.graphics.Color(0xFF070A0E)
}
