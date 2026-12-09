package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinBorder
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface
import com.example.ui.theme.DolphinSurfaceElevated
import com.example.ui.theme.DolphinTextSecondary

@Composable
fun LicenseInfoDialog(
    onDismiss: () -> Unit,
) {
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
                .testTag("license_info_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp),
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
                            imageVector = Icons.Filled.Gavel,
                            contentDescription = null,
                            tint = DolphinBluePrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.license_dialog_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "SPDX: GPL-3.0-or-later",
                                style = MaterialTheme.typography.bodySmall,
                                color = DolphinBluePrimary,
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_license_header_button"),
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
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LicenseSectionCard(
                        title = "GNU General Public License v3.0 (GPL-3.0)",
                        body = "Diese Anwendung steht unter der GNU General Public License Version 3.0 (oder neuer). " +
                            "Sie darf frei genutzt, analysiert, angepasst und weitergegeben werden, sofern abgeleitete Versionen " +
                            "ebenfalls unter der GPL-3.0 stehen und der Quellcode zugänglich bleibt. " +
                            "Die Bereitstellung erfolgt ohne Gewährleistung.",
                        monospaceCaption = "https://www.gnu.org/licenses/gpl-3.0.html",
                    )

                    LicenseSectionCard(
                        title = "Übernahme & Inspiration durch Dolphin Emulator",
                        body = "Die Dekodierung der Containerformate RVZ/WIA (inklusive Blockgruppen, " +
                            "Partitions-Hash-Verifizierung und LFG-Entpackung), die Syntax-Vorschau für dolphin-tool " +
                            "sowie das dunkle, technisch geprägte Oberflächen-Design wurden vom Open-Source-Projekt " +
                            "Dolphin Emulator (dolphin-emu/dolphin, GPL-2.0-or-later) übernommen bzw. daran angelehnt.",
                        monospaceCaption = "Upstream: https://github.com/dolphin-emu/dolphin",
                    )

                    Surface(
                        color = DolphinBluePrimary.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DolphinBluePrimary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = DolphinBluePrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Reines Konvertierungs-Utility: RVZ Converter dient ausschließlich der Umwandlung " +
                                    "von .rvz/.wia-Images in unkomprimierte .iso-Dateien und enthält keinerlei Emulator-, " +
                                    "Controller- oder Spiele-Startfunktionen.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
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
                            .testTag("close_license_dialog_button"),
                    ) {
                        Spacer(Modifier.width(4.dp))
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
private fun LicenseSectionCard(
    title: String,
    body: String,
    monospaceCaption: String,
) {
    Surface(
        color = DolphinObsidian,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, DolphinBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = DolphinBluePrimary,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = monospaceCaption,
                style = MaterialTheme.typography.labelSmall,
                color = DolphinTextSecondary,
            )
        }
    }
}
