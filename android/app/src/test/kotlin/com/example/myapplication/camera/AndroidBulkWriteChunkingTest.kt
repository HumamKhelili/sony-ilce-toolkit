package com.example.myapplication.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBulkWriteChunkingTest {

    @Test
    fun splits469540BytesInto16KiBChunks() {
        val total = 469_540
        val src = ByteArray(total) { (it * 31 + 7).toByte() }
        val dst = ByteArray(total)
        val chunkSizes = mutableListOf<Int>()

        val sent = AndroidSenserModeTransport.writeBulkChunked(
            length = total,
            transfer = { offset, chunkLen ->
                chunkSizes.add(chunkLen)
                System.arraycopy(src, offset, dst, offset, chunkLen)
                chunkLen
            }
        )

        assertEquals(total, sent)
        assertEquals(29, chunkSizes.size)
        assertEquals(List(28) { 16_384 } + listOf(10_788), chunkSizes)
        assertTrue(src.contentEquals(dst))
    }

    @Test
    fun advancesByPartialPositiveTransferCount() {
        val calls = mutableListOf<Pair<Int, Int>>()
        val sent = AndroidSenserModeTransport.writeBulkChunked(
            length = 40_000,
            maxChunkBytes = 16_384,
            transfer = { offset, chunkLen ->
                calls.add(offset to chunkLen)
                when (calls.size) {
                    1 -> 10_000
                    2 -> 16_384
                    else -> chunkLen
                }
            }
        )

        assertEquals(40_000, sent)
        assertEquals(
            listOf(0 to 16_384, 10_000 to 16_384, 26_384 to 13_616),
            calls
        )
    }

    @Test
    fun returnsMinusOneOnChunkZeroFailure() {
        val errors = mutableListOf<Triple<Int, Int, Int>>()
        val sent = AndroidSenserModeTransport.writeBulkChunked(
            length = 469_540,
            transfer = { _, _ -> -1 },
            onChunkError = { off, len, ret -> errors.add(Triple(off, len, ret)) }
        )

        assertEquals(-1, sent)
        assertEquals(listOf(Triple(0, 16_384, -1)), errors)
    }

    @Test
    fun returnsBytesAlreadySentOnMidStreamFailure() {
        var callCount = 0
        val errors = mutableListOf<Triple<Int, Int, Int>>()
        val sent = AndroidSenserModeTransport.writeBulkChunked(
            length = 469_540,
            transfer = { _, chunkLen ->
                callCount++
                if (callCount == 3) -1 else chunkLen
            },
            onChunkError = { off, len, ret -> errors.add(Triple(off, len, ret)) }
        )

        assertEquals(32_768, sent)
        assertEquals(listOf(Triple(32_768, 16_384, -1)), errors)
    }

    @Test
    fun stopsSafelyOnZeroByteReturnAndHandlesZeroLength() {
        var calls = 0
        val zeroRet = AndroidSenserModeTransport.writeBulkChunked(
            length = 100,
            transfer = { _, _ ->
                calls++
                0
            }
        )
        assertEquals(0, zeroRet)
        assertEquals(1, calls)

        var emptyCalls = 0
        val emptySent = AndroidSenserModeTransport.writeBulkChunked(
            length = 0,
            transfer = { _, _ ->
                emptyCalls++
                0
            }
        )
        assertEquals(0, emptySent)
        assertEquals(0, emptyCalls)
    }
}