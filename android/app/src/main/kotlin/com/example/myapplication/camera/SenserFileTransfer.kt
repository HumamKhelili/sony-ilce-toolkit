/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Pure-Kotlin SONY_PFUNC_FileControl (0xFF01) writeFile framing ported from
 * ma1co/Sony-PMCA-RE (MIT) / Kevin2651486613/a7r3-ram-extension-menu @ 14108e6.
 */
package com.example.myapplication.camera

import java.nio.charset.StandardCharsets

object SenserFileTransfer {
    const val SONY_PFUNC_FILE_CONTROL = 0xFF01
    const val SONY_FILE_CONTROL_WRITE = 1
    const val SONY_FILE_CONTROL_READ = 2

    const val SENSER_MIN_SIZE = 0
    const val SENSER_CHUNK_SIZE = 0x8000
    const val SENSER_MAX_SIZE = 0x100000

    const val HEADER_SIZE_BYTES = 12
    const val FILE_CONTROL_HEADER_BYTES = 4

    data class PacketHeader(
        val size: Long,
        val pFunc: Int,
        val sequence: Int,
        val version: Int = 0,
        val miconType: Int = 0,
        val offsetType: Int = 0,
        val response: Int = 0,
    )

    data class WriteFrame(
        val header: PacketHeader,
        val payload: ByteArray,
        val nextSequence: Int,
    ) {
        fun toWireBytes(): ByteArray {
            val out = ByteArray(HEADER_SIZE_BYTES + payload.size)
            writeU32Le(out, 0, header.size)
            writeU16Le(out, 4, header.pFunc)
            writeU16Le(out, 6, header.sequence)
            out[8] = header.version.toByte()
            out[9] = header.miconType.toByte()
            out[10] = header.offsetType.toByte()
            out[11] = header.response.toByte()
            payload.copyInto(out, destinationOffset = HEADER_SIZE_BYTES)
            return out
        }
    }

    fun padFilenameLatin1(filename: String): ByteArray {
        val raw = filename.toByteArray(StandardCharsets.ISO_8859_1)
        val padLen = 4 - (raw.size % 4) // Always 1..4 NUL bytes (matches sony.py)
        val padded = ByteArray(raw.size + padLen)
        raw.copyInto(padded, destinationOffset = 0)
        return padded
    }

    fun buildWriteFrame(
        remotePath: String,
        data: ByteArray,
        sequence: Int,
        version: Int = 0,
        miconType: Int = 0,
        offsetType: Int = 0,
    ): WriteFrame {
        M3Validation.validateTmpbtPath(remotePath)
        M3Validation.validateTmpbtData(data)
        if (data.size > M3Validation.MAX_LOGICAL_UPLOAD_BYTES) {
            throw M3ValidationException(
                "WRITE_SIZE_EXCEEDS_MAX",
                "Payload size ${data.size} exceeds MAX_LOGICAL_UPLOAD_BYTES (${M3Validation.MAX_LOGICAL_UPLOAD_BYTES})",
            )
        }
        val paddedName = padFilenameLatin1(remotePath)
        val payloadLen = FILE_CONTROL_HEADER_BYTES + paddedName.size + data.size
        val payload = ByteArray(payloadLen)
        writeU16Le(payload, 0, SONY_FILE_CONTROL_WRITE)
        writeU16Le(payload, 2, paddedName.size)
        paddedName.copyInto(payload, destinationOffset = FILE_CONTROL_HEADER_BYTES)
        data.copyInto(payload, destinationOffset = FILE_CONTROL_HEADER_BYTES + paddedName.size)

        val seq = sequence and 0xFFFF
        val header = PacketHeader(
            size = payloadLen.toLong(),
            pFunc = SONY_PFUNC_FILE_CONTROL,
            sequence = seq,
            version = version and 0xFF,
            miconType = miconType and 0xFF,
            offsetType = offsetType and 0xFF,
            response = 0,
        )
        return WriteFrame(
            header = header,
            payload = payload,
            nextSequence = (seq + 1) and 0xFFFF,
        )
    }

    fun parseHeader(bytes: ByteArray): PacketHeader {
        require(bytes.size >= HEADER_SIZE_BYTES) { "Short Senser header: ${bytes.size}" }
        return PacketHeader(
            size = M3Validation.readUint32Le(bytes, 0),
            pFunc = M3Validation.readUint16Le(bytes, 4),
            sequence = M3Validation.readUint16Le(bytes, 6),
            version = bytes[8].toInt() and 0xFF,
            miconType = bytes[9].toInt() and 0xFF,
            offsetType = bytes[10].toInt() and 0xFF,
            response = bytes[11].toInt() and 0xFF,
        )
    }

    fun verifyWriteResponseHeader(header: PacketHeader, expectedSequence: Int) {
        val wantSeq = expectedSequence and 0xFFFF
        if (header.sequence != wantSeq) {
            throw M3ValidationException(
                "SEQUENCE_MISMATCH",
                "Expected sequence $wantSeq, got ${header.sequence}",
            )
        }
        if (header.response != 1) {
            throw M3ValidationException(
                "FILE_CONTROL_WRITE_FAILED",
                "FileControl write failed: response=${header.response}",
            )
        }
    }

    private fun writeU16Le(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeU32Le(dst: ByteArray, offset: Int, value: Long) {
        dst[offset] = (value and 0xFFL).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }
}