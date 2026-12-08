package com.example.worker

import com.example.model.ConversionOptions
import com.example.model.TargetFormat
import com.example.model.WiiDiscItem

/**
 * Generates exact CLI-equivalent commands for dolphin-tool and Wiimms ISO Tools (wit).
 * Keeps UI cleanly decoupled from backend CLI / worker execution semantics.
 */
object CliCommandBuilder {

    fun buildCommandPreview(item: WiiDiscItem, options: ConversionOptions): String {
        val baseName = item.fileName.substringBeforeLast('.')
        val targetFolder = options.targetFolderLabel.replace("\"", "")

        return when (options.targetFormat) {
            TargetFormat.ISO -> {
                val flags = buildList {
                    add("dolphin-tool convert")
                    add("-i \"${item.fileName}\"")
                    add("-o \"$targetFolder/$baseName.iso\"")
                    add("-f iso")
                    if (options.verifyIntegrity) add("--verify")
                }
                flags.joinToString(" ")
            }

            TargetFormat.WBFS -> {
                val witParts = buildList {
                    add("wit copy")
                    add("\"${item.fileName}\"")
                    add("\"$targetFolder/${item.gameId}.wbfs\"")
                    add("--wbfs")
                    if (options.scrubUpdatePartition) {
                        add("--psel data")
                    }
                    if (options.enableFat32Split) {
                        add("--split --split-size 4G")
                    }
                    if (options.verifyIntegrity) {
                        add("--test-mode=verify")
                    }
                }
                "dolphin-tool convert -i \"${item.fileName}\" -f iso -o - | " + witParts.joinToString(" ")
            }
        }
    }

    fun buildOutputFileNames(item: WiiDiscItem, options: ConversionOptions): List<String> {
        val stem = if (options.targetFormat == TargetFormat.WBFS) {
            "${item.gameTitle.replace(Regex("""[\\/:*?"<>|]"""), "")} [${item.gameId}]"
        } else {
            item.fileName.substringBeforeLast('.')
        }

        return when (options.targetFormat) {
            TargetFormat.ISO -> listOf("$stem.iso")
            TargetFormat.WBFS -> {
                if (options.enableFat32Split && item.requiresFat32SplitForWbfs) {
                    listOf("$stem.wbfs", "$stem.wbf1")
                } else {
                    listOf("$stem.wbfs")
                }
            }
        }
    }
}
