package com.example.model

import android.net.Uri
import java.util.Locale

enum class DiscRegion(
    val code: String,
    val displayName: String,
) {
    PAL("PAL", "PAL (Europa)"),
    NTSC_U("NTSC-U", "NTSC-U (USA)"),
    NTSC_J("NTSC-J", "NTSC-J (Japan)"),
    NTSC_K("NTSC-K", "NTSC-K (Korea)"),
    REGION_FREE("FREE", "Region-Free"),
}

enum class TargetFormat(
    val extension: String,
    val label: String,
    val technicalSubtitle: String,
) {
    ISO(
        extension = "iso",
        label = "ISO (Unkomprimiert)",
        technicalSubtitle = "1:1 Disc-Abbild · 4,38 GB / 7,92 GB",
    ),
    WBFS(
        extension = "wbfs",
        label = "WBFS (Wii USB Loader)",
        technicalSubtitle = "Optimiertes Format · Sparse / FAT32-Split fähig",
    ),
}

enum class DiscConversionStatus(val label: String) {
    IDLE("Bereit"),
    QUEUED("In Warteschlange"),
    VERIFYING("Integrität wird geprüft"),
    CONVERTING("Wird konvertiert"),
    SPLITTING("FAT32-Splitting"),
    COMPLETED("Konvertiert"),
    FAILED("Fehler"),
    CANCELLED("Abgebrochen"),
}

enum class SortColumn {
    TITLE,
    GAME_ID,
    REGION,
    SIZE,
}

enum class LogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

data class ConversionLogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val message: String,
)

data class WiiDiscItem(
    val id: String,
    val fileName: String,
    val gameTitle: String,
    val gameId: String,
    val region: DiscRegion,
    val sourceSizeBytes: Long,
    val estimatedIsoBytes: Long,
    val estimatedWbfsBytes: Long,
    val sourceUri: Uri? = null,
    val isPreviewSample: Boolean = false,
    val isDualLayer: Boolean = false,
    val hasUpdatePartition: Boolean = true,
    val compressionInfo: String = "RVZ · Zstandard (Lv. 5) · 128 KiB",
    val status: DiscConversionStatus = DiscConversionStatus.IDLE,
    val progress: Float = 0f,
    val outputSummary: String? = null,
) {
    val requiresFat32SplitForWbfs: Boolean
        get() = estimatedWbfsBytes > FAT32_SPLIT_THRESHOLD_BYTES

    val requiresFat32SplitForIso: Boolean
        get() = estimatedIsoBytes > FAT32_SPLIT_THRESHOLD_BYTES

    companion object {
        // 4 GiB - 32 KiB standard FAT32 WBFS split boundary (wit / Wii Backup Manager standard)
        const val FAT32_SPLIT_THRESHOLD_BYTES: Long = 4_294_934_528L
        const val WII_SINGLE_LAYER_ISO_BYTES: Long = 4_699_979_776L
        const val WII_DUAL_LAYER_ISO_BYTES: Long = 8_511_160_320L
    }
}

data class ConversionOptions(
    val targetFormat: TargetFormat = TargetFormat.WBFS,
    val targetFolderUri: Uri? = null,
    val targetFolderLabel: String = "App-Exportverzeichnis (Standard)",
    val enableFat32Split: Boolean = true,
    val verifyIntegrity: Boolean = true,
    val scrubUpdatePartition: Boolean = true,
)

data class ConversionJobState(
    val isRunning: Boolean = false,
    val isFinished: Boolean = false,
    val isCancelled: Boolean = false,
    val targetItems: List<WiiDiscItem> = emptyList(),
    val currentItemIndex: Int = 0,
    val totalItems: Int = 0,
    val currentFileName: String = "",
    val currentPhaseLabel: String = "",
    val overallProgress: Float = 0f,
    val currentFileProgress: Float = 0f,
    val speedMbPerSec: Double = 0.0,
    val etaSeconds: Long = 0L,
    val completedCount: Int = 0,
    val failedCount: Int = 0,
    val logs: List<ConversionLogEntry> = emptyList(),
)

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatDurationSeconds(seconds: Long): String {
    if (seconds <= 0L) return "00:00"
    val mins = seconds / 60L
    val secs = seconds % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
