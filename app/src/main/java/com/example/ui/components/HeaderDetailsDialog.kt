package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.model.WiiDiscItem
import com.example.model.formatByteSize
import com.example.ui.theme.DolphinBluePrimary
import com.example.ui.theme.DolphinBorder
import com.example.ui.theme.DolphinObsidian
import com.example.ui.theme.DolphinSurface
import com.example.ui.theme.DolphinSurfaceElevated
import com.example.ui.theme.DolphinTextSecondary
import com.example.ui.theme.StatusWarning

@Composable
fun HeaderDetailsDialog(
    disc: WiiDiscItem,
    isBusy: Boolean,
    onConvertThisDisc: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DolphinSurface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, DolphinBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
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
                            imageVector = Icons.Filled.Album,
                            contentDescription = null,
                            tint = DolphinBluePrimary,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = "Disc-Header & Metadaten",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize(),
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
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetadataRow("Spieltitel", disc.gameTitle)
                    MetadataRow("Dateiname", disc.fileName)
                    MetadataRow("Game-ID", disc.gameId, monospace = true)
                    MetadataRow("Region", disc.region.displayName)
                    MetadataRow("Format & Kompression", disc.compressionInfo, monospace = true)
                    MetadataRow("Aktuelle Größe", formatByteSize(disc.sourceSizeBytes), monospace = true)
                    MetadataRow("Geschätzte ISO (1:1)", formatByteSize(disc.estimatedIsoBytes), monospace = true)
                    MetadataRow("Geschätzte WBFS", formatByteSize(disc.estimatedWbfsBytes), monospace = true)
                    MetadataRow(
                        label = "Disc-Typ / FAT32",
                        value = buildString {
                            append(if (disc.isDualLayer) "Wii Dual-Layer (DVD9)" else "Wii Single-Layer (DVD5)")
                            if (disc.requiresFat32SplitForWbfs) append(" · FAT32-Split erforderlich")
                        },
                        highlightWarning = disc.requiresFat32SplitForWbfs,
                    )
                    MetadataRow(
                        label = "Quelle",
                        value = if (disc.isPreviewSample) "Vorschau-Katalog (Simulation)" else "Lokaler Speicher (SAF)",
                    )
                }

                HorizontalDivider(color = DolphinBorder)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DolphinSurfaceElevated)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DolphinBorder),
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            onDismiss()
                            onConvertThisDisc()
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DolphinBluePrimary,
                            contentColor = Color(0xFF031522),
                        ),
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Icon(Icons.Filled.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Konvertieren…", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    highlightWarning: Boolean = false,
) {
    Surface(
        color = DolphinObsidian,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, DolphinBorder.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = DolphinTextSecondary,
            )
            Text(
                text = value,
                style = if (monospace) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                color = if (highlightWarning) StatusWarning else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
