package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.ConversionJobState
import com.example.model.ConversionOptions
import com.example.model.LogLevel
import com.example.model.TargetFormat
import com.example.model.WiiDiscItem
import com.example.model.formatByteSize
import com.example.model.formatDurationSeconds
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinBorder
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface
import com.example.ui.theme.DolphinSurfaceElevated
import com.example.ui.theme.DolphinSurfaceHighest
import com.example.ui.theme.DolphinTextMuted
import com.example.ui.theme.DolphinTextSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.worker.CliCommandBuilder
import java.util.Locale

@Composable
fun ConversionDialog(
    targetItems: List<WiiDiscItem>,
    options: ConversionOptions,
    jobState: ConversionJobState,
    onSelectFormat: (TargetFormat) -> Unit,
    onPickTargetFolder: () -> Unit,
    onToggleFat32Split: (Boolean) -> Unit,
    onToggleIntegrity: (Boolean) -> Unit,
    onToggleScrub: (Boolean) -> Unit,
    onStartConversion: () -> Unit,
    onCancelConversion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isBatch = targetItems.size > 1
    val anyNeedsFat32Split = targetItems.any { it.requiresFat32SplitForWbfs }
    val estimatedOutputTotal = targetItems.sumOf { item ->
        when (options.targetFormat) {
            TargetFormat.ISO -> item.estimatedIsoBytes
            TargetFormat.WBFS -> if (options.scrubUpdatePartition) {
                (item.estimatedWbfsBytes * 0.94).toLong()
            } else {
                item.estimatedWbfsBytes
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!jobState.isRunning) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !jobState.isRunning,
            dismissOnClickOutside = !jobState.isRunning,
        ),
    ) {
        Surface(
            color = DolphinSurface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, DolphinBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 720.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DolphinSurfaceElevated)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Transform,
                            contentDescription = null,
                            tint = DolphinBluePrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                text = if (isBatch) {
                                    stringResource(R.string.dialog_convert_batch_title, targetItems.size)
                                } else {
                                    stringResource(R.string.dialog_convert_single_title)
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitle = if (isBatch) {
                                "Geschätzte Ausgabegröße: ${formatByteSize(estimatedOutputTotal)}"
                            } else {
                                val single = targetItems.firstOrNull()
                                "${single?.gameTitle ?: ""} [${single?.gameId ?: ""}]"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = DolphinTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (!jobState.isRunning) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("close_conversion_dialog_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = DolphinTextSecondary,
                            )
                        }
                    }
                }

                HorizontalDivider(color = DolphinBorder)

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Configuration controls (locked during active conversion)
                    val controlsEnabled = !jobState.isRunning

                    // 1. Target format selection
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.label_target_format),
                            style = MaterialTheme.typography.titleSmall,
                            color = DolphinTextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TargetFormatCard(
                                format = TargetFormat.WBFS,
                                selected = options.targetFormat == TargetFormat.WBFS,
                                enabled = controlsEnabled,
                                onClick = { onSelectFormat(TargetFormat.WBFS) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("format_wbfs_option"),
                            )
                            TargetFormatCard(
                                format = TargetFormat.ISO,
                                selected = options.targetFormat == TargetFormat.ISO,
                                enabled = controlsEnabled,
                                onClick = { onSelectFormat(TargetFormat.ISO) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("format_iso_option"),
                            )
                        }
                    }

                    // 2. Target folder picker
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.label_target_folder),
                            style = MaterialTheme.typography.titleSmall,
                            color = DolphinTextSecondary,
                        )
                        Surface(
                            color = DolphinObsidian,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DolphinBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = options.targetFolderLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = onPickTargetFolder,
                                    enabled = controlsEnabled,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, DolphinBorder),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("select_target_folder_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Ändern")
                                }
                            }
                        }
                    }

                    // 3. Dolphin / WIT options
                    Surface(
                        color = DolphinSurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DolphinBorder),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OptionSwitchRow(
                                title = stringResource(R.string.label_integrity_check),
                                subtitle = "Prüft Header-Signatur & Block-Checksummen vor/während Export",
                                checked = options.verifyIntegrity,
                                enabled = controlsEnabled,
                                onCheckedChange = onToggleIntegrity,
                                testTag = "integrity_switch",
                            )

                            HorizontalDivider(color = DolphinBorder.copy(alpha = 0.5f))

                            AnimatedVisibility(visible = options.targetFormat == TargetFormat.WBFS) {
                                Column {
                                    OptionSwitchRow(
                                        title = stringResource(R.string.label_scrub_partitions),
                                        subtitle = "Spart Speicher durch Entfernen von System-Update-Partitionen",
                                        checked = options.scrubUpdatePartition,
                                        enabled = controlsEnabled,
                                        onCheckedChange = onToggleScrub,
                                        testTag = "scrub_switch",
                                    )
                                    HorizontalDivider(color = DolphinBorder.copy(alpha = 0.5f))
                                    OptionSwitchRow(
                                        title = stringResource(R.string.label_fat32_split),
                                        subtitle = if (anyNeedsFat32Split) {
                                            "Erkannt: Mind. 1 Dual-Layer/4GB+ Image wird automatisch gesplittet"
                                        } else {
                                            "Aktiviert automatische 4-GiB-Segmente für SD/USB-FAT32-Laufwerke"
                                        },
                                        checked = options.enableFat32Split,
                                        enabled = controlsEnabled,
                                        onCheckedChange = onToggleFat32Split,
                                        testTag = "fat32_split_switch",
                                    )
                                }
                            }
                        }
                    }

                    // 4. Backend CLI Command Preview
                    targetItems.firstOrNull()?.let { sampleItem ->
                        val cliCommand = CliCommandBuilder.buildCommandPreview(sampleItem, options)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = null,
                                    tint = DolphinBluePrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.label_cli_preview),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = DolphinTextSecondary,
                                )
                            }
                            Surface(
                                color = DolphinObsidian,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, DolphinBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = cliCommand,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DolphinBluePrimary,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }

                    // 5. Live Progress & Status Log (shown once started or finished)
                    AnimatedVisibility(visible = jobState.isRunning || jobState.isFinished) {
                        LiveConversionProgressPanel(jobState = jobState)
                    }
                }

                HorizontalDivider(color = DolphinBorder)

                // Footer Actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DolphinSurfaceElevated)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (jobState.isRunning) {
                        OutlinedButton(
                            onClick = onCancelConversion,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StatusError.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_conversion_button"),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_cancel))
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DolphinBorder),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("dismiss_conversion_button"),
                        ) {
                            Text(stringResource(R.string.action_close))
                        }

                        Spacer(Modifier.width(10.dp))

                        Button(
                            onClick = onStartConversion,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DolphinBluePrimary,
                                contentColor = Color(0xFF031522),
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("start_conversion_button"),
                        ) {
                            Icon(
                                imageVector = if (jobState.isFinished) Icons.Filled.CheckCircle else Icons.Filled.Transform,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (jobState.isFinished) "Erneut starten" else stringResource(R.string.action_start_conversion),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetFormatCard(
    format: TargetFormat,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) DolphinBluePrimary.copy(alpha = 0.14f) else DolphinSurfaceElevated,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) DolphinBluePrimary else DolphinBorder,
        ),
        modifier = modifier.minimumInteractiveComponentSize(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = ".${format.extension.uppercase()}",
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) DolphinBluePrimary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = format.label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = format.technicalSubtitle,
                style = MaterialTheme.typography.labelSmall,
                color = DolphinTextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = DolphinTextSecondary,
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF031522),
                checkedTrackColor = DolphinBluePrimary,
                uncheckedThumbColor = DolphinTextSecondary,
                uncheckedTrackColor = DolphinSurfaceHighest,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun LiveConversionProgressPanel(jobState: ConversionJobState) {
    val animatedOverall by animateFloatAsState(
        targetValue = jobState.overallProgress,
        label = "overall_progress",
    )
    val logListState = rememberLazyListState()

    LaunchedEffect(jobState.logs.size) {
        if (jobState.logs.isNotEmpty()) {
            logListState.animateScrollToItem(jobState.logs.lastIndex)
        }
    }

    Surface(
        color = DolphinSurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            when {
                jobState.isCancelled -> StatusWarning.copy(alpha = 0.6f)
                jobState.isFinished && jobState.failedCount == 0 -> StatusSuccess.copy(alpha = 0.6f)
                else -> DolphinBluePrimary.copy(alpha = 0.5f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = jobState.currentPhaseLabel.ifBlank { stringResource(R.string.label_progress) },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(animatedOverall * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = DolphinBluePrimary,
                )
            }

            LinearProgressIndicator(
                progress = { animatedOverall },
                color = when {
                    jobState.isCancelled -> StatusWarning
                    jobState.isFinished && jobState.failedCount == 0 -> StatusSuccess
                    else -> DolphinBluePrimary
                },
                trackColor = DolphinObsidian,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .testTag("conversion_progress_bar"),
            )

            // Live speed, ETA, and file index metrics
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = DolphinBluePrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f MB/s", jobState.speedMbPerSec),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Timer,
                        contentDescription = null,
                        tint = DolphinTextSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = "Rest: ${formatDurationSeconds(jobState.etaSeconds)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = DolphinTextSecondary,
                    )
                }

                Text(
                    text = "Datei ${(jobState.currentItemIndex + 1).coerceAtMost(jobState.totalItems.coerceAtLeast(1))}/${jobState.totalItems.coerceAtLeast(1)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = DolphinTextSecondary,
                )
            }

            // Status Log Console
            Text(
                text = stringResource(R.string.label_status_log),
                style = MaterialTheme.typography.labelSmall,
                color = DolphinTextMuted,
            )

            Surface(
                color = DolphinObsidian,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, DolphinBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp),
            ) {
                LazyColumn(
                    state = logListState,
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(jobState.logs, key = { it.id }) { entry ->
                        val levelColor = when (entry.level) {
                            LogLevel.INFO -> DolphinTextSecondary
                            LogLevel.SUCCESS -> StatusSuccess
                            LogLevel.WARNING -> StatusWarning
                            LogLevel.ERROR -> StatusError
                        }
                        Text(
                            text = "[${entry.timestamp}] ${entry.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = levelColor,
                        )
                    }
                }
            }
        }
    }
}
