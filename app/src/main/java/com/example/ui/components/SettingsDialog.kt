package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.ConversionOptions
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinBorder
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface
import com.example.ui.theme.DolphinSurfaceElevated
import com.example.ui.theme.DolphinSurfaceHighest
import com.example.ui.theme.DolphinTextMuted
import com.example.ui.theme.DolphinTextSecondary

@Composable
fun SettingsDialog(
    options: ConversionOptions,
    isBusy: Boolean,
    onPickTargetFolder: () -> Unit,
    onUseDefaultFolder: () -> Unit,
    onToggleAppSubfolder: (Boolean) -> Unit,
    onToggleIntegrity: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val displayPath = options.targetFolderPath.ifBlank { options.targetFolderLabel }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = DolphinSurface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, DolphinBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .testTag("settings_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp),
            ) {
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
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            tint = DolphinBluePrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.settings_dialog_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Speicherort, Pfad & Standardwerte",
                                style = MaterialTheme.typography.bodySmall,
                                color = DolphinTextSecondary,
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_settings_header_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = DolphinTextSecondary,
                        )
                    }
                }

                HorizontalDivider(color = DolphinBorder)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_folder_section),
                        style = MaterialTheme.typography.titleSmall,
                        color = DolphinTextSecondary,
                    )

                    Surface(
                        color = DolphinObsidian,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, DolphinBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FolderOpen,
                                    contentDescription = null,
                                    tint = DolphinBluePrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = options.targetFolderLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Text(
                                text = "Pfad (dauerhaft gespeichert):",
                                style = MaterialTheme.typography.labelSmall,
                                color = DolphinTextMuted,
                            )

                            Surface(
                                color = DolphinSurfaceElevated,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, DolphinBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = displayPath,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DolphinBluePrimary,
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .testTag("settings_folder_path_text"),
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = onPickTargetFolder,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = DolphinBluePrimary,
                                        contentColor = Color(0xFF031522),
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_change_folder_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CreateNewFolder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.settings_change_folder),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (options.targetFolderUri != null) {
                                    OutlinedButton(
                                        onClick = onUseDefaultFolder,
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, DolphinBorder),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_default_folder_button"),
                                    ) {
                                        Text(
                                            text = "App-Ordner",
                                            color = DolphinTextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }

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
                            if (options.targetFolderUri != null) {
                                SettingsSwitchRow(
                                    title = stringResource(R.string.settings_subfolder_title),
                                    subtitle = stringResource(R.string.settings_subfolder_subtitle),
                                    checked = options.useAppSubfolder,
                                    enabled = !isBusy,
                                    onCheckedChange = onToggleAppSubfolder,
                                    testTag = "settings_subfolder_switch",
                                )
                                HorizontalDivider(color = DolphinBorder.copy(alpha = 0.5f))
                            }

                            SettingsSwitchRow(
                                title = stringResource(R.string.label_integrity_check),
                                subtitle = "Prüft SHA-1 & CRC32 standardmäßig bei jeder Konvertierung",
                                checked = options.verifyIntegrity,
                                enabled = !isBusy,
                                onCheckedChange = onToggleIntegrity,
                                testTag = "settings_integrity_switch",
                            )
                        }
                    }
                }

                HorizontalDivider(color = DolphinBorder)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DolphinSurfaceElevated)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DolphinBluePrimary,
                            contentColor = Color(0xFF031522),
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_settings_dialog_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_close),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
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
