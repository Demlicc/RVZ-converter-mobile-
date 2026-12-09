package com.example.worker.codec

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

interface SeekableByteSource : Closeable {
    val size: Long
    fun readAt(offset: Long, destination: ByteArray, destOffset: Int = 0, length: Int = destination.size - destOffset): Int
    fun readExactAt(offset: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        var total = 0
        while (total < length) {
            val n = readAt(offset + total, buf, total, length - total)
            if (n <= 0) break
            total += n
        }
        return if (total == length) buf else buf.copyOf(total)
    }
}

class FileChannelSeekableSource private constructor(
    private val channel: FileChannel,
    private val closeables: List<Closeable>,
    override val size: Long,
    private val tempFileToDelete: File? = null,
) : SeekableByteSource {

    override fun readAt(offset: Long, destination: ByteArray, destOffset: Int, length: Int): Int {
        if (offset < 0 || offset >= size || length <= 0) return -1
        val toRead = minOf(length.toLong(), size - offset).toInt()
        val buffer = ByteBuffer.wrap(destination, destOffset, toRead)
        var totalRead = 0
        var pos = offset
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, pos)
            if (read <= 0) break
            totalRead += read
            pos += read
        }
        return if (totalRead == 0) -1 else totalRead
    }

    override fun close() {
        closeables.forEach { runCatching { it.close() } }
        tempFileToDelete?.let { runCatching { it.delete() } }
    }

    companion object {
        fun openUri(context: Context, uri: Uri): SeekableByteSource {
            val resolver = context.contentResolver
            val pfd: ParcelFileDescriptor? = runCatching {
                resolver.openFileDescriptor(uri, "r")
            }.getOrNull()

            if (pfd != null) {
                val fis = FileInputStream(pfd.fileDescriptor)
                val channel = fis.channel
                val channelSize = runCatching { channel.size() }.getOrDefault(-1L)
                if (channelSize > 0L) {
                    return FileChannelSeekableSource(
                        channel = channel,
                        closeables = listOf(channel, fis, pfd),
                        size = channelSize,
                    )
                }
                runCatching { fis.close() }
                runCatching { pfd.close() }
            }

            // Fallback for non-seekable ContentProviders: copy stream to temporary cache file
            val tempFile = File.createTempFile("disc_src_", ".bin", context.cacheDir)
            resolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, 256 * 1024)
                }
            } ?: error("Eingabedatei konnte nicht geöffnet werden: $uri")

            val raf = RandomAccessFile(tempFile, "r")
            return FileChannelSeekableSource(
                channel = raf.channel,
                closeables = listOf(raf.channel, raf),
                size = tempFile.length(),
                tempFileToDelete = tempFile,
            )
        }

        fun openFile(file: File): SeekableByteSource {
            val raf = RandomAccessFile(file, "r")
            return FileChannelSeekableSource(
                channel = raf.channel,
                closeables = listOf(raf.channel, raf),
                size = file.length(),
            )
        }
    }
}

class ByteArraySeekableSource(private val data: ByteArray) : SeekableByteSource {
    override val size: Long get() = data.size.toLong()

    override fun readAt(offset: Long, destination: ByteArray, destOffset: Int, length: Int): Int {
        if (offset < 0 || offset >= data.size || length <= 0) return -1
        val available = (data.size - offset.toInt()).coerceAtMost(length)
        System.arraycopy(data, offset.toInt(), destination, destOffset, available)
        return available
    }

    override fun close() = Unit
}
