package com.example.worker

import com.example.model.ConversionOptions
import com.example.model.WiiDiscItem

/**
 * Generates exact CLI-equivalent commands for Dolphin's dolphin-tool (ISO export).
 * Keeps UI cleanly decoupled from backend CLI / worker execution semantics.
 */
object CliCommandBuilder {

    fun buildCommandPreview(item: WiiDiscItem, options: ConversionOptions): String {
        val baseName = item.fileName.substringBeforeLast('.')
        val rawFolder = options.targetFolderPath.ifBlank { options.targetFolderLabel }
        val targetFolder = rawFolder.replace("\"", "").trimEnd('/')
        val flags = buildList {
            add("dolphin-tool convert")
            add("-i \"${item.fileName}\"")
            add("-o \"$targetFolder/$baseName.iso\"")
            add("-f iso")
            if (options.verifyIntegrity) add("--verify")
        }
        return flags.joinToString(" ")
    }

    fun buildOutputFileNames(item: WiiDiscItem, options: ConversionOptions): List<String> {
        val stem = item.fileName.substringBeforeLast('.')
        return listOf("$stem.${options.targetFormat.extension}")
    }
}
