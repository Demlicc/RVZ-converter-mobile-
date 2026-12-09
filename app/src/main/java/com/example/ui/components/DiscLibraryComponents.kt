package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DiscConversionStatus
import com.example.model.DiscRegion
import com.example.model.SortColumn
import com.example.model.TargetFormat
import com.example.model.WiiDiscItem
import com.example.model.formatByteSize
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinBorder
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface
import com.example.ui.theme.DolphinSurfaceElevated
import com.example.ui.theme.DolphinSurfaceHighest
import com.example.ui.theme.DolphinTextMuted
import com.example.ui.theme.DolphinTextSecondary
import com.example.ui.theme.RegionNtscJColor
import com.example.ui.theme.RegionNtscKColor
import com.example.ui.theme.RegionNtscUColor
import com.example.ui.theme.RegionPalColor
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun DolphinTopToolbar(
    hasDiscs: Boolean,
    isPreviewMode: Boolean,
    isBusy: Boolean,
    isWideLayout: Boolean,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onConvertAll: () -> Unit,
    onClearList: () -> Unit,
    onExitPreview: () -> Unit,
    onOpenLicense: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = DolphinSurface,
        border = BorderStroke(1.dp, DolphinBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        DolphinBluePrimary.copy(alpha = 0.25f),
                                        Color(0xFF0C4A6E).copy(alpha = 0.65f),
                                    )
                                )
                            )
                            .border(1.dp, DolphinBluePrimary.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Album,
                            contentDescription = null,
                            tint = DolphinBluePrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isPreviewMode) {
                                Surface(
                                    color = DolphinBluePrimary.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, DolphinBluePrimary.copy(alpha = 0.45f)),
                                ) {
                                    Text(
                                        text = stringResource(R.string.badge_preview_mode),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = DolphinBluePrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = DolphinTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onOpenLicense,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_license_dialog_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = stringResource(R.string.action_license_info),
                            tint = DolphinTextSecondary,
                        )
                    }

                    if (isPreviewMode) {
                        Surface(
                            onClick = onExitPreview,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(10.dp),
                            color = DolphinSurfaceElevated,
                            border = BorderStroke(1.dp, DolphinBorder),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("exit_preview_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Vorschau schließen und zur Startseite zurück",
                                    tint = if (isBusy) DolphinTextMuted else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    } else if (hasDiscs) {
                        IconButton(
                            onClick = onClearList,
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("clear_list_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = stringResource(R.string.action_clear_list),
                                tint = if (isBusy) DolphinTextMuted else DolphinTextSecondary,
                            )
                        }
                    }
                }
            }

            if (isWideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolbarActionButtons(
                        hasDiscs = hasDiscs,
                        isBusy = isBusy,
                        onAddFiles = onAddFiles,
                        onAddFolder = onAddFolder,
                        onConvertAll = onConvertAll,
                        isWide = true,
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onAddFiles,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("add_files_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NoteAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_add_files),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        OutlinedButton(
                            onClick = onAddFolder,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DolphinBorder),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("add_folder_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_add_folder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Button(
                        onClick = onConvertAll,
                        enabled = hasDiscs && !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DolphinBluePrimary,
                            contentColor = Color(0xFF031522),
                            disabledContainerColor = DolphinSurfaceHighest,
                            disabledContentColor = DolphinTextMuted,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("convert_all_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Transform,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_convert_all),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ToolbarActionButtons(
    hasDiscs: Boolean,
    isBusy: Boolean,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onConvertAll: () -> Unit,
    isWide: Boolean,
) {
    FilledTonalButton(
        onClick = onAddFiles,
        enabled = !isBusy,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("add_files_button"),
    ) {
        Icon(Icons.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.action_add_files))
    }

    OutlinedButton(
        onClick = onAddFolder,
        enabled = !isBusy,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, DolphinBorder),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("add_folder_button"),
    ) {
        Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.action_add_folder))
    }

    if (isWide) {
        Spacer(Modifier.weight(1f))
    }

    Button(
        onClick = onConvertAll,
        enabled = hasDiscs && !isBusy,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = DolphinBluePrimary,
            contentColor = Color(0xFF031522),
            disabledContainerColor = DolphinSurfaceHighest,
            disabledContentColor = DolphinTextMuted,
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("convert_all_button"),
    ) {
        Icon(Icons.Filled.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.action_convert_all), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun DiscFilterAndSortBar(
    searchQuery: String,
    sortColumn: SortColumn,
    sortAscending: Boolean,
    onSearchChange: (String) -> Unit,
    onSortClick: (SortColumn) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = {
                Text(
                    text = stringResource(R.string.search_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DolphinTextMuted,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = DolphinTextSecondary,
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchChange("") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Suche löschen",
                            tint = DolphinTextSecondary,
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = DolphinBluePrimary,
                unfocusedBorderColor = DolphinBorder,
                focusedContainerColor = DolphinSurface,
                unfocusedContainerColor = DolphinSurface,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("search_input"),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Sort,
                contentDescription = null,
                tint = DolphinTextMuted,
                modifier = Modifier.size(16.dp),
            )
            SortChip("Titel", SortColumn.TITLE, sortColumn, sortAscending, onSortClick)
            SortChip("Game-ID", SortColumn.GAME_ID, sortColumn, sortAscending, onSortClick)
            SortChip("Region", SortColumn.REGION, sortColumn, sortAscending, onSortClick)
            SortChip("Größe", SortColumn.SIZE, sortColumn, sortAscending, onSortClick)
        }
    }
}

@Composable
private fun SortChip(
    label: String,
    column: SortColumn,
    activeColumn: SortColumn,
    ascending: Boolean,
    onClick: (SortColumn) -> Unit,
) {
    val selected = column == activeColumn
    Surface(
        onClick = { onClick(column) },
        shape = RoundedCornerShape(8.dp),
        color = if (selected) DolphinBluePrimary.copy(alpha = 0.16f) else DolphinSurface,
        border = BorderStroke(1.dp, if (selected) DolphinBluePrimary.copy(alpha = 0.6f) else DolphinBorder),
        modifier = Modifier.minimumInteractiveComponentSize(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) DolphinBluePrimary else DolphinTextSecondary,
            )
            if (selected) {
                Icon(
                    imageVector = if (ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                    contentDescription = null,
                    tint = DolphinBluePrimary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@Composable
fun DiscLibraryList(
    discs: List<WiiDiscItem>,
    isWideLayout: Boolean,
    isBusy: Boolean,
    onConvertSingle: (WiiDiscItem) -> Unit,
    onInspectDisc: (WiiDiscItem) -> Unit,
    onRemoveDisc: (WiiDiscItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        if (isWideLayout) {
            Surface(
                color = DolphinSurfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)),
                border = BorderStroke(1.dp, DolphinBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "SPIELTITEL & DATEI",
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinTextMuted,
                        modifier = Modifier.weight(2.6f),
                    )
                    Text(
                        "GAME-ID",
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinTextMuted,
                        modifier = Modifier.weight(0.9f),
                    )
                    Text(
                        "REGION",
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinTextMuted,
                        modifier = Modifier.weight(0.9f),
                    )
                    Text(
                        "GRÖSSE",
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinTextMuted,
                        modifier = Modifier.weight(0.9f),
                    )
                    Text(
                        "AKTION",
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinTextMuted,
                        modifier = Modifier.width(64.dp),
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(discs, key = { it.id }) { disc ->
                DiscLibraryRowCard(
                    disc = disc,
                    isWideLayout = isWideLayout,
                    isBusy = isBusy,
                    onConvertSingle = { onConvertSingle(disc) },
                    onInspectDisc = { onInspectDisc(disc) },
                    onRemoveDisc = { onRemoveDisc(disc) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscLibraryRowCard(
    disc: WiiDiscItem,
    isWideLayout: Boolean,
    isBusy: Boolean,
    onConvertSingle: () -> Unit,
    onInspectDisc: () -> Unit,
    onRemoveDisc: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val animatedProgress by animateFloatAsState(targetValue = disc.progress, label = "disc_progress")

    val borderColor = when (disc.status) {
        DiscConversionStatus.COMPLETED -> StatusSuccess.copy(alpha = 0.55f)
        DiscConversionStatus.CONVERTING, DiscConversionStatus.VERIFYING ->
            DolphinBluePrimary.copy(alpha = 0.7f)
        DiscConversionStatus.FAILED -> StatusError.copy(alpha = 0.6f)
        else -> DolphinBorder
    }

    Surface(
        color = DolphinSurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = { onInspectDisc() },
                onLongClick = { menuExpanded = true },
            )
            .testTag("disc_item_card_${disc.gameId}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isWideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(2.6f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DiscFormatBadge(disc = disc)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = disc.gameTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = disc.fileName,
                                style = MaterialTheme.typography.bodySmall,
                                color = DolphinTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(0.9f)) {
                        GameIdBadge(gameId = disc.gameId)
                    }
                    Box(modifier = Modifier.weight(0.9f)) {
                        RegionBadge(region = disc.region)
                    }
                    Column(modifier = Modifier.weight(0.9f)) {
                        Text(
                            text = formatByteSize(disc.sourceSizeBytes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Box(
                        modifier = Modifier.width(64.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        DiscContextMenuButton(
                            disc = disc,
                            expanded = menuExpanded,
                            isBusy = isBusy,
                            onExpandChange = { menuExpanded = it },
                            onConvertSingle = onConvertSingle,
                            onInspectDisc = onInspectDisc,
                            onRemoveDisc = onRemoveDisc,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DiscFormatBadge(disc = disc)

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = disc.gameTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = disc.fileName,
                            style = MaterialTheme.typography.bodySmall,
                            color = DolphinTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Spacer(Modifier.height(2.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GameIdBadge(gameId = disc.gameId)
                            RegionBadge(region = disc.region)
                            SizeBadge(
                                sizeText = formatByteSize(disc.sourceSizeBytes),
                            )
                        }
                    }

                    DiscContextMenuButton(
                        disc = disc,
                        expanded = menuExpanded,
                        isBusy = isBusy,
                        onExpandChange = { menuExpanded = it },
                        onConvertSingle = onConvertSingle,
                        onInspectDisc = onInspectDisc,
                        onRemoveDisc = onRemoveDisc,
                    )
                }
            }

            if (disc.status != DiscConversionStatus.IDLE) {
                DiscStatusFooter(disc = disc, animatedProgress = animatedProgress)
            }
        }
    }
}

@Composable
private fun DiscContextMenuButton(
    disc: WiiDiscItem,
    expanded: Boolean,
    isBusy: Boolean,
    onExpandChange: (Boolean) -> Unit,
    onConvertSingle: () -> Unit,
    onInspectDisc: () -> Unit,
    onRemoveDisc: () -> Unit,
) {
    Box {
        IconButton(
            onClick = { onExpandChange(true) },
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("disc_menu_button_${disc.gameId}"),
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "Optionen für ${disc.gameTitle}",
                tint = DolphinTextSecondary,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandChange(false) },
            containerColor = DolphinSurfaceHighest,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_convert_file)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Transform,
                        contentDescription = null,
                        tint = DolphinBluePrimary,
                    )
                },
                enabled = !isBusy,
                onClick = {
                    onExpandChange(false)
                    onConvertSingle()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_inspect_header)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = null,
                        tint = DolphinTextSecondary,
                    )
                },
                onClick = {
                    onExpandChange(false)
                    onInspectDisc()
                },
            )
            HorizontalDivider(color = DolphinBorder)
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_remove_file)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        tint = StatusError,
                    )
                },
                enabled = !isBusy,
                onClick = {
                    onExpandChange(false)
                    onRemoveDisc()
                },
            )
        }
    }
}

@Composable
private fun DiscStatusFooter(
    disc: WiiDiscItem,
    animatedProgress: Float,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val (icon, tint) = when (disc.status) {
                    DiscConversionStatus.COMPLETED -> Icons.Filled.CheckCircle to StatusSuccess
                    DiscConversionStatus.FAILED -> Icons.Filled.ErrorOutline to StatusError
                    DiscConversionStatus.CANCELLED -> Icons.Filled.Close to StatusWarning
                    else -> Icons.Filled.Sync to DolphinBluePrimary
                }
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                Text(
                    text = disc.outputSummary ?: disc.status.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (disc.status == DiscConversionStatus.CONVERTING ||
                disc.status == DiscConversionStatus.VERIFYING
            ) {
                Text(
                    text = "${(animatedProgress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = DolphinBluePrimary,
                )
            }
        }

        if (disc.status == DiscConversionStatus.CONVERTING ||
            disc.status == DiscConversionStatus.VERIFYING
        ) {
            LinearProgressIndicator(
                progress = { animatedProgress },
                color = DolphinBluePrimary,
                trackColor = DolphinObsidian,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
        }
    }
}

@Composable
private fun DiscFormatBadge(disc: WiiDiscItem) {
    val ext = disc.fileName.substringAfterLast('.', "RVZ").uppercase().take(4)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(DolphinObsidian)
                .border(1.5.dp, DolphinBluePrimary.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(DolphinSurfaceElevated)
                    .border(1.dp, DolphinBluePrimary.copy(alpha = 0.7f), CircleShape),
            )
        }
        Surface(
            color = DolphinBluePrimary.copy(alpha = 0.14f),
            shape = RoundedCornerShape(4.dp),
        ) {
            Text(
                text = if (disc.isDualLayer) "$ext·DL" else ext,
                style = MaterialTheme.typography.labelSmall,
                color = DolphinBluePrimary,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
fun GameIdBadge(gameId: String) {
    Surface(
        color = DolphinObsidian,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, DolphinBorder),
    ) {
        Text(
            text = gameId,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun RegionBadge(region: DiscRegion) {
    val dotColor = when (region) {
        DiscRegion.PAL -> RegionPalColor
        DiscRegion.NTSC_U -> RegionNtscUColor
        DiscRegion.NTSC_J -> RegionNtscJColor
        DiscRegion.NTSC_K -> RegionNtscKColor
        DiscRegion.REGION_FREE -> DolphinTextSecondary
    }
    Surface(
        color = dotColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = region.code,
                style = MaterialTheme.typography.labelMedium,
                color = dotColor,
            )
        }
    }
}

@Composable
private fun SizeBadge(sizeText: String) {
    Surface(
        color = DolphinSurface,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, DolphinBorder),
    ) {
        Text(
            text = sizeText,
            style = MaterialTheme.typography.labelMedium,
            color = DolphinTextSecondary,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun EmptyDiscLibraryState(
    targetFolderLabel: String,
    onChangeTargetFolder: () -> Unit,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onLoadPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = DolphinSurface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, DolphinBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    DolphinBluePrimary.copy(alpha = 0.25f),
                                    DolphinObsidian,
                                )
                            )
                        )
                        .border(1.5.dp, DolphinBluePrimary.copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Album,
                        contentDescription = null,
                        tint = DolphinBluePrimary,
                        modifier = Modifier.size(36.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.empty_state_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = stringResource(R.string.empty_state_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DolphinTextSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onAddFiles,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DolphinBluePrimary,
                            contentColor = Color(0xFF031522),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("empty_add_files_button"),
                    ) {
                        Icon(Icons.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_add_files), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    OutlinedButton(
                        onClick = onAddFolder,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DolphinBorder),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("empty_add_folder_button"),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_add_folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                OutlinedButton(
                    onClick = onLoadPreview,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, DolphinBluePrimary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("load_preview_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Transform,
                        contentDescription = null,
                        tint = DolphinBluePrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_load_preview),
                        color = DolphinBluePrimary,
                    )
                }

                Surface(
                    onClick = onChangeTargetFolder,
                    shape = RoundedCornerShape(10.dp),
                    color = DolphinObsidian,
                    border = BorderStroke(1.dp, DolphinBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("home_target_folder_chip"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FolderOpen,
                                contentDescription = null,
                                tint = DolphinBluePrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Zielordner: $targetFolderLabel",
                                style = MaterialTheme.typography.labelMedium,
                                color = DolphinTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Ändern",
                            style = MaterialTheme.typography.labelMedium,
                            color = DolphinBluePrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DolphinBottomStatusBar(
    discCount: Int,
    totalBytes: Long,
    targetFormat: TargetFormat,
    targetFolderLabel: String,
    statusMessage: String,
    isRunning: Boolean,
    onOpenLicense: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = DolphinSurface,
        border = BorderStroke(1.dp, DolphinBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) DolphinBluePrimary else StatusSuccess),
                )
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (discCount > 0) {
                        "$discCount Datei(en) · ${formatByteSize(totalBytes)} · ${targetFormat.name}"
                    } else {
                        "Ziel: ${targetFormat.name} ($targetFolderLabel)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = DolphinTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Surface(
                    onClick = onOpenLicense,
                    shape = RoundedCornerShape(6.dp),
                    color = DolphinBluePrimary.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, DolphinBluePrimary.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("bottom_license_badge"),
                ) {
                    Text(
                        text = stringResource(R.string.license_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = DolphinBluePrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
