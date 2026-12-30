/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PR 4: M3Transport adapter over SenserServiceModeProtocol + runtime ARM32 template loader.
 * Does NOT expose MethodChannel triggers (deferred to PR 5 alongside the UI confirmation modal).
 */
package com.example.myapplication.camera

import android.content.res.AssetManager
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ProtocolM3Transport(
    private val protocol: SenserServiceModeProtocol,
    private val underlyingTransport: SenserModeTransport,
    private val onSequenceChanged: (Int) -> Unit = {},
    private val readTimeoutMs: Long = 15_000L,
) : M3Transport {
    private val released = AtomicBoolean(false)

    override fun currentSequence(): Int = protocol.currentSequence()

    override fun setSequence(nextSequence: Int) {
        val masked = nextSequence and 0xFFFF
        check(masked == protocol.currentSequence()) {
            "Senser sequence drift: expected $masked, protocol is at ${protocol.currentSequence()}"
        }
        onSequenceChanged(masked)
    }

    override fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int {
        require(payload.size <= M3Validation.MAX_LOGICAL_FILE_CONTROL_BYTES) {
            "Senser payload ${payload.size} exceeds logical upload limit ${M3Validation.MAX_LOGICAL_FILE_CONTROL_BYTES}"
        }
        val response = protocol.sendSenserPacket(pFunc, payload)
        // Camera received and replied to currentSeq even when responseCode != 1, so persist now.
        onSequenceChanged(protocol.currentSequence())
        return response.responseCode
    }

    override fun shellCommand(cmd: String, timeoutMs: Long): String =
        protocol.shellCommand(cmd, timeoutMs)

    override fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray {
        require(isSafeTmpBtBinaryPath(readerPath)) {
            "Invalid sdk_show_hex path: $readerPath"
        }
        require(addr in 0L..0xFFFFFFFFL) {
            "Address out of 32-bit range: 0x${addr.toString(16)}"
        }
        require(length in 1..MAX_SHOW_HEX_BYTES) {
            "Invalid readMemory length: $length (expected 1..$MAX_SHOW_HEX_BYTES)"
        }
        val cmd = "$readerPath 0x${addr.toString(16)} $length"
        val raw = shellCommand(cmd, readTimeoutMs)
        return parseShowHexOutput(raw, addr, length)
    }

    /**
     * Releases Interface 0 ONLY via underlyingTransport.release().
     * NEVER calls UsbDeviceConnection.close(), preserving StopSenser recovery.
     */
    override fun release() {
        if (released.compareAndSet(false, true)) {
            onSequenceChanged(protocol.currentSequence())
            try {
                underlyingTransport.release()
            } catch (_: Exception) {
                // Never propagate release errors or close the USB connection.
            }
        }
    }

    companion object {
        const val MAX_SHOW_HEX_BYTES = 256

        fun isSafeTmpBtBinaryPath(path: String): Boolean {
            if (!path.startsWith("/tmp_bt/") || path.length <= "/tmp_bt/".length) return false
            if (path.endsWith("/") || path.contains("//") || path.contains("..")) return false
            return path.all { ch ->
                ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                    ch == '/' || ch == '_' || ch == '.' || ch == '-'
            }
        }

        fun parseShowHexOutput(raw: String, addr: Long, expectedLength: Int): ByteArray {
            require(expectedLength in 1..MAX_SHOW_HEX_BYTES) {
                "Invalid readMemory length: $expectedLength (expected 1..$MAX_SHOW_HEX_BYTES)"
            }
            val cleaned = raw
                .replace(" ", "")
                .replace("\n", "")
                .replace("\r", "")
                .replace("\t", "")
            val expectedChars = expectedLength * 2
            if (cleaned.length != expectedChars) {
                throw M3ValidationException(
                    "SHORT_MEMORY_READ",
                    "Short/unexpected memory read at 0x${addr.toString(16)}: got ${cleaned.length} hex chars, expected $expectedChars",
                )
            }
            val out = ByteArray(expectedLength)
            for (i in 0 until expectedLength) {
                val hi = hexDigit(cleaned[i * 2], addr)
                val lo = hexDigit(cleaned[i * 2 + 1], addr)
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        private fun hexDigit(ch: Char, addr: Long): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> throw M3ValidationException(
                "INVALID_MEMORY_HEX",
                "Invalid hex character '$ch' in sdk_show_hex output at 0x${addr.toString(16)}",
            )
        }
    }
}

class M3TransportFactory(
    private val gateway: M2Gateway,
    private val sequenceStore: SenserSequenceStore,
    private val sleeper: (Long) -> Unit = { ms -> if (ms > 0L) Thread.sleep(ms) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val tokenHexGenerator: () -> String = { SenserServiceModeProtocol.defaultTokenHex() },
    private val readTimeoutMs: Long = 15_000L,
) {
    fun open(isCancelled: () -> Boolean = { false }): ProtocolM3Transport {
        val device = gateway.getActiveDevice()
            ?: throw M2ProtocolException("No active USB device connected")
        if (device.vendorId != SenserServiceModeProtocol.SONY_VID ||
            device.productId != SenserServiceModeProtocol.SENSER_PID
        ) {
            throw M2ProtocolException(
                "M3 requires Service Mode 0x054C:0x0336, got 0x%04X:0x%04X".format(
                    Locale.US,
                    device.vendorId,
                    device.productId,
                )
            )
        }
        if (!gateway.hasPermission(device.deviceId)) {
            throw M2ProtocolException("USB permission not granted for device ${device.deviceId}")
        }
        val connHandle = gateway.getActiveConnectionHandle()
            ?: throw M2ProtocolException("No active UsbDeviceConnection")
        val rawTransport = gateway.openTransport(device.deviceId)
        try {
            val protocol = SenserServiceModeProtocol(
                transport = rawTransport,
                sleeper = sleeper,
                clockMs = clockMs,
                tokenHexGenerator = tokenHexGenerator,
                isCancelled = isCancelled,
            )
            protocol.setSequence(sequenceStore.get(connHandle))
            return ProtocolM3Transport(
                protocol = protocol,
                underlyingTransport = rawTransport,
                onSequenceChanged = { seq -> sequenceStore.save(connHandle, seq) },
                readTimeoutMs = readTimeoutMs,
            )
        } catch (t: Throwable) {
            try {
                rawTransport.release()
            } catch (_: Exception) {
                // Best-effort Interface 0 release only; never call conn.close().
            }
            throw t
        }
    }
}

class AndroidM3ElfTemplateProvider(
    private val openAsset: (String) -> InputStream,
) : M3ElfTemplateProvider {
    constructor(assets: AssetManager) : this({ path -> assets.open(path) })

    private val cache = ConcurrentHashMap<String, ByteArray>()

    override fun template(name: String): ByteArray {
        if (name !in ALLOWED_TEMPLATE_NAMES) {
            throw IllegalArgumentException("Unknown or disallowed M3 template: $name")
        }
        val cached = cache.getOrPut(name) {
            openAsset("$ASSET_DIR/$name.bin").use { it.readBytes() }
        }
        return cached.copyOf()
    }

    companion object {
        const val ASSET_DIR = "m3_templates"
        val ALLOWED_TEMPLATE_NAMES: Set<String> = setOf(
            "show_hex_pid158",
            "mem_writer_pid158",
            "remote_svc_mmap2_pid158",
            "remote_svc_cacheflush_pid158",
            "remote_svc_munmap_pid158",
            "dlopen_stub_slot1",
            "remote_dlopen_pid158",
        )
    }
}