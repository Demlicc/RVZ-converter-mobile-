package com.example

import com.example.model.ConversionOptions
import com.example.model.DiscRegion
import com.example.model.TargetFormat
import com.example.model.WiiDiscItem
import com.example.worker.CliCommandBuilder
import com.example.worker.PreviewDiscCatalog
import com.example.worker.WiiDiscHeaderParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscParserAndCliTest {

    @Test
    fun `parse simulated RVZ binary header extracts game id title and region`() {
        val bytes = ByteArray(256)
        // RVZ\x01 magic
        bytes[0] = 'R'.code.toByte()
        bytes[1] = 'V'.code.toByte()
        bytes[2] = 'Z'.code.toByte()
        bytes[3] = 0x01
        // Compression type = 5 (Zstandard) at 0x4C
        bytes[0x4F] = 5
        // Game ID at 0x60 ("SMNP01")
        "SMNP01".toByteArray().copyInto(bytes, 0x60)
        // Game Title at 0x80 ("New Super Mario Bros. Wii")
        "New Super Mario Bros. Wii".toByteArray().copyInto(bytes, 0x80)

        val item = WiiDiscHeaderParser.inspectHeaderBytes(
            bytes = bytes,
            bytesRead = bytes.size,
            fileName = "nsmbw.rvz",
            fileSize = 1_500_000_000L,
        )

        assertEquals("SMNP01", item.gameId)
        assertEquals("New Super Mario Bros. Wii", item.gameTitle)
        assertEquals(DiscRegion.PAL, item.region)
        assertTrue(item.compressionInfo.contains("Zstandard"))
    }

    @Test
    fun `cli builder generates wit split command for dual layer wbfs`() {
        val brawl = PreviewDiscCatalog.loadSampleBatch().first { it.gameId == "RSBP01" }
        val options = ConversionOptions(
            targetFormat = TargetFormat.WBFS,
            targetFolderLabel = "WiiUSB",
            enableFat32Split = true,
            verifyIntegrity = true,
            scrubUpdatePartition = true,
        )

        val cmd = CliCommandBuilder.buildCommandPreview(brawl, options)
        val outFiles = CliCommandBuilder.buildOutputFileNames(brawl, options)

        assertTrue(cmd.contains("dolphin-tool convert"))
        assertTrue(cmd.contains("wit copy"))
        assertTrue(cmd.contains("--split --split-size 4G"))
        assertTrue(cmd.contains("--psel data"))
        assertEquals(listOf("Super Smash Bros. Brawl [RSBP01].wbfs", "Super Smash Bros. Brawl [RSBP01].wbf1"), outFiles)
    }

    @Test
    fun `cli builder generates dolphin-tool iso command`() {
        val mkw = PreviewDiscCatalog.loadSampleBatch().first { it.gameId == "RMCP01" }
        val options = ConversionOptions(
            targetFormat = TargetFormat.ISO,
            targetFolderLabel = "Exports",
            verifyIntegrity = true,
        )

        val cmd = CliCommandBuilder.buildCommandPreview(mkw, options)
        val outFiles = CliCommandBuilder.buildOutputFileNames(mkw, options)

        assertTrue(cmd.contains("dolphin-tool convert"))
        assertTrue(cmd.contains("-f iso"))
        assertTrue(cmd.contains("--verify"))
        assertEquals(listOf("Mario Kart Wii (Europe) [RMCP01].iso"), outFiles)
    }
}
