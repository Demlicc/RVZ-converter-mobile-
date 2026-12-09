package com.example.worker.codec

/**
 * Dolphin-compatible Lagged Fibonacci Generator (LFG) used in RVZ to reconstruct
 * deterministic Wii disc junk-padding sectors from a 17-word (68-byte) seed.
 */
class LaggedFibonacciGenerator {

    private val buffer = IntArray(K)
    private var positionBytes = 0

    fun initialize(seed: IntArray) {
        require(seed.size >= SEED_SIZE) { "LFG seed must contain at least $SEED_SIZE ints" }
        for (i in 0 until SEED_SIZE) {
            buffer[i] = seed[i]
        }
        for (i in SEED_SIZE until K) {
            buffer[i] = (buffer[i - 17] shl 23) xor (buffer[i - 16] ushr 9) xor buffer[i - 1]
        }
        repeat(4) { forward() }
        positionBytes = 0
    }

    fun getBytes(count: Int, out: ByteArray, outOffset: Int = 0) {
        var written = 0
        while (written < count) {
            if (positionBytes >= K * 4) {
                forward()
                positionBytes = 0
            }
            val wordIndex = positionBytes ushr 2
            val byteInWord = positionBytes and 3
            // Dolphin stores LFG words in big-endian byte order on Wii discs
            val word = Integer.reverseBytes(buffer[wordIndex])
            val shift = byteInWord * 8
            out[outOffset + written] = ((word ushr shift) and 0xFF).toByte()
            positionBytes++
            written++
        }
    }

    private fun forward() {
        for (i in 0 until K) {
            val jIdx = if (i + J >= K) i + J - K else i + J
            buffer[i] = buffer[i] xor buffer[jIdx]
        }
    }

    companion object {
        const val K = 521
        const val J = 32
        const val SEED_SIZE = 17
    }
}
