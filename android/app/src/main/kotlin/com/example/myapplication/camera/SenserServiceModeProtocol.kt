package com.example.myapplication.camera

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

data class SenserEndpointInfo(
    val address: Int,
    val direction: String,
    val maxPacketSize: Int
)

data class SenserEndpointSelection(
    val configurationId: Int,
    val interfaceId: Int,
    val alternateSetting: Int,
    val ep0In: SenserEndpointInfo,
    val ep0Out: SenserEndpointInfo,
    val ep1In: SenserEndpointInfo,
    val ep1Out: SenserEndpointInfo
) {
    fun toSummaryMap(): Map<String, Any?> = mapOf(
        "configurationId" to configurationId,
        "interfaceId" to interfaceId,
        "alternateSetting" to alternateSetting,
        "ep0In" to "0x%02X".format(Locale.US, ep0In.address),
        "ep0InMaxPacketSize" to ep0In.maxPacketSize,
        "ep0Out" to "0x%02X".format(Locale.US, ep0Out.address),
        "ep0OutMaxPacketSize" to ep0Out.maxPacketSize,
        "ep1In" to "0x%02X".format(Locale.US, ep1In.address),
        "ep1InMaxPacketSize" to ep1In.maxPacketSize,
        "ep1Out" to "0x%02X".format(Locale.US, ep1Out.address),
        "ep1OutMaxPacketSize" to ep1Out.maxPacketSize
    )
}

data class SenserPacketHeader(
    val size: Long,
    val pFunc: Int,
    val sequence: Int,
    val version: Int,
    val miconType: Int,
    val offsetType: Int,
    val response: Int
)

data class SenserPacketResponse(
    val responseCode: Int,
    val data: ByteArray
)

data class ImElfPidResult(
    val pid: Int,
    val matchesDefault158: Boolean
)

data class TmpBtMountStatus(
    val rawMountsOutput: String,
    val isTmpfs: Boolean,
    val isMounted: Boolean
)

class M2ProtocolException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

interface SenserModeTransport {
    val vendorId: Int
    val productId: Int
    val endpoints: SenserEndpointSelection

    fun controlTransfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        buffer: ByteArray?,
        length: Int,
        timeoutMs: Int
    ): Int

    /** Bulk transfers on ep=0 (Service Mode auth & sendSenserPacket). */
    fun bulkWriteCommand(data: ByteArray, length: Int, timeoutMs: Int): Int
    fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int
    fun clearHaltCommandOut(timeoutMs: Int)
    fun clearHaltCommandIn(timeoutMs: Int)

    /** Bulk transfers on ep=1 (Service Mode terminal shell). */
    fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int
    fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int
    fun clearHaltTerminalOut(timeoutMs: Int)

    fun isConnected(): Boolean

    /**
     * Releases Interface 0 ONLY.
     * Implementations MUST NOT call UsbDeviceConnection.close(), so StopSenser remains reachable.
     */
    fun release()
}

/**
 * Pure-Kotlin port of Sony Service Mode (0x054C:0x0336) Senser framing, keyed auth,
 * terminal shell RPC, and read-only inspection parsers.
 *
 * Wire sources:
 *  - tools/vendor/pmca/usb/sony.py & util/__init__.py (MIT, ma1co/Sony-PMCA-RE)
 *  - tools/ram_loader/terminal_shell.py & tools/deploy_ram.py (GPL-3.0)
 *  - mobile/termux/m2_deploy.py (GPL-3.0)
 */
class SenserServiceModeProtocol(
    private val transport: SenserModeTransport,
    private val sleeper: (Long) -> Unit = { ms -> if (ms > 0L) Thread.sleep(ms) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val tokenHexGenerator: () -> String = { defaultTokenHex() },
    private val isCancelled: () -> Boolean = { false }
) {
    companion object {
        const val SONY_VID = 0x054C
        const val SENSER_PID = 0x0336

        const val AUTH_PACKET_SIZE = 516
        const val AUTH_DATA_SIZE = 512

        const val SENSER_HEADER_SIZE = 12
        const val SENSER_CHUNK_SIZE = 0x8000
        const val SENSER_MAX_SIZE = 0x100000
        const val MAX_TOTAL_RESPONSE_BYTES = 0x100000

        const val TERMINAL_PACKET_SIZE = 0x40
        const val TERMINAL_WRITE_CHUNK_SIZE = 48
        const val TERMINAL_READ_TIMEOUT_MS = 100
        const val TERMINAL_IDLE_SLEEP_MS = 10L
        const val TERMINAL_WRITE_CHUNK_SLEEP_MS = 2L
        const val TERMINAL_ENABLE_WAIT_MS = 500L
        const val TERMINAL_DRAIN_SLEEP_MS = 50L
        const val TERMINAL_MAX_BUFFER_BYTES = 256 * 1024
        const val TERMINAL_TIMEOUT_TAIL_BYTES = 160

        const val COMMAND_TIMEOUT_MS = 5_000
        const val TRANSFER_RETRY_ATTEMPTS = 3
        const val TRANSFER_RETRY_BACKOFF_MS = 50L
        const val MAX_CONSECUTIVE_ZERO_READS = 3

        const val PFUNC_PRODUCT_INFO = 0x10
        const val PFUNC_ADJUST_CONTROL = 0x40

        const val PRODUCT_INFO_MODEL_CAT = 1
        const val PRODUCT_INFO_MODEL_CMD = 1
        const val PRODUCT_INFO_TERM_CAT = 0
        const val PRODUCT_INFO_TERM_CMD = 0x00F1

        const val ADJUST_TERM_CAT = 0x0601
        const val ADJUST_TERM_CMD = 0x001F

        private const val START_SENSER_REQUEST_TYPE = 0x43
        private const val START_SENSER_REQUEST = 1
        private const val START_SENSER_VALUE = 0x37FF
        private const val START_SENSER_INDEX = 0xD7AA

        val KNOWN_BUILD_MODELS: Map<String, String> = mapOf(
            "37113" to "ILCE-7RM3"
        )

        val REQUIRED_IM_LIBS: List<String> = listOf(
            "/libc-2.11.2.so",
            "/libdl-2.11.2.so",
            "/libObj.so",
            "/viewUnified2.so",
            "/libBizFw.so",
            "/libInfraFsys.so"
        )

        private val secureRandom = SecureRandom()

        fun defaultTokenHex(): String {
            val bytes = ByteArray(6)
            secureRandom.nextBytes(bytes)
            val sb = StringBuilder(12)
            for (b in bytes) {
                sb.append("%02x".format(Locale.US, b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        fun packAuthPacket(cmd: Int, payload: ByteArray = ByteArray(0)): ByteArray {
            val packet = ByteArray(AUTH_PACKET_SIZE)
            val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            hdr.putShort((cmd.inv() and 0xFFFF).toShort())
            hdr.putShort(0.toShort())
            System.arraycopy(hdr.array(), 0, packet, 0, 4)
            if (payload.isNotEmpty()) {
                System.arraycopy(payload, 0, packet, 4, payload.size.coerceAtMost(AUTH_DATA_SIZE))
            }
            return packet
        }

        fun unpackAuthPacket(raw: ByteArray): Pair<Int, ByteArray> {
            if (raw.size != AUTH_PACKET_SIZE) {
                throw M2ProtocolException("AuthPacket must be $AUTH_PACKET_SIZE bytes, got ${raw.size}")
            }
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val got = bb.short.toInt() and 0xFFFF
            val salt = bb.short.toInt() and 0xFFFF
            val ret = (got.inv() and 0xFFFF) - salt
            val data = raw.copyOfRange(4, AUTH_PACKET_SIZE)
            return Pair(ret, data)
        }

        /**
         * Computes the Service Mode (0x0336) keyed auth digest over 1,024 bytes:
         * challenge (512 B) + SenserKeys round key (512 B).
         */
        internal fun computeAuthDigest(round: Int, challengeData: ByteArray, retCode: Int): ByteArray {
            require(challengeData.size == AUTH_DATA_SIZE) {
                "Expected $AUTH_DATA_SIZE-byte challenge payload, got ${challengeData.size}"
            }
            val key = when (retCode) {
                2 -> SenserKeys.sha1Key(round)
                8 -> SenserKeys.sha256Key(round)
                else -> throw M2ProtocolException("Unsupported auth challenge code: $retCode")
            }
            val hashInput = ByteArray(AUTH_DATA_SIZE + SenserKeys.KEY_LENGTH_BYTES)
            System.arraycopy(challengeData, 0, hashInput, 0, AUTH_DATA_SIZE)
            System.arraycopy(key, 0, hashInput, AUTH_DATA_SIZE, SenserKeys.KEY_LENGTH_BYTES)
            return if (retCode == 2) {
                SenserAuthManager.sha1Faulty(hashInput)
            } else {
                MessageDigest.getInstance("SHA-256").digest(hashInput)
            }
        }

        fun packSenserHeader(size: Int, pFunc: Int, sequence: Int): ByteArray {
            val bb = ByteBuffer.allocate(SENSER_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(size)
            bb.putShort(pFunc.toShort())
            bb.putShort(sequence.toShort())
            bb.put(0.toByte()) // version
            bb.put(0.toByte()) // miconType
            bb.put(0.toByte()) // offsetType
            bb.put(0.toByte()) // response
            return bb.array()
        }

        fun unpackSenserHeader(raw: ByteArray): SenserPacketHeader {
            if (raw.size < SENSER_HEADER_SIZE) {
                throw M2ProtocolException("SenserPacketHeader too short: ${raw.size}")
            }
            val bb = ByteBuffer.wrap(raw, 0, SENSER_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            return SenserPacketHeader(
                size = bb.int.toLong() and 0xFFFFFFFFL,
                pFunc = bb.short.toInt() and 0xFFFF,
                sequence = bb.short.toInt() and 0xFFFF,
                version = bb.get().toInt() and 0xFF,
                miconType = bb.get().toInt() and 0xFF,
                offsetType = bb.get().toInt() and 0xFF,
                response = bb.get().toInt() and 0xFF
            )
        }

        fun packCommandHeader(category: Int, command: Int, payload: ByteArray = ByteArray(0)): ByteArray {
            val out = ByteArray(4 + payload.size)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            bb.putShort(category.toShort())
            bb.putShort(command.toShort())
            if (payload.isNotEmpty()) {
                System.arraycopy(payload, 0, out, 4, payload.size)
            }
            return out
        }

        /**
         * Parses ProductInfo(1, 1) response:
         * u32le plistSize, plistData, 4 B reserved, u8 modelSize, latin1 modelName.
         */
        fun parseProductInfoModel(data: ByteArray): String {
            if (data.size < 9) {
                throw M2ProtocolException("ProductInfo(1,1) response too short (${data.size} B)")
            }
            val plistSize = ByteBuffer.wrap(data, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val offBeforeLen = 4L + plistSize + 4L
            if (offBeforeLen + 1L > data.size.toLong()) {
                throw M2ProtocolException("ProductInfo(1,1) bad plist layout (plistSize=$plistSize, len=${data.size})")
            }
            val modelSize = data[offBeforeLen.toInt()].toInt() and 0xFF
            val modelOff = offBeforeLen + 1L
            if (modelSize == 0 || modelOff + modelSize.toLong() > data.size.toLong()) {
                throw M2ProtocolException("ProductInfo(1,1) bad model field (modelSize=$modelSize, len=${data.size})")
            }
            return String(data, modelOff.toInt(), modelSize, Charsets.ISO_8859_1).trim()
        }

        fun parseBuildNumberFromVersionTxt(rawVersionTxt: String): String? {
            val first = rawVersionTxt.trim().split(Regex("\\s+")).firstOrNull { it.isNotEmpty() }
            return first
        }

        fun modelFromBuildNumber(buildNumber: String?): String? {
            if (buildNumber.isNullOrBlank()) return null
            val prefix = buildNumber.substringBefore('_')
            return KNOWN_BUILD_MODELS[prefix]
        }

        fun parseImElfPid(rawPidof: String): ImElfPidResult {
            val tokens = rawPidof.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size != 1 || !tokens[0].all { it.isDigit() }) {
                throw M2ProtocolException("Unexpected im.elf PID output: '${rawPidof.trim()}'")
            }
            val pid = tokens[0].toIntOrNull()
                ?: throw M2ProtocolException("Invalid im.elf PID integer: '${tokens[0]}'")
            if (pid <= 0) {
                throw M2ProtocolException("Non-positive im.elf PID: $pid")
            }
            return ImElfPidResult(pid = pid, matchesDefault158 = (pid == 158))
        }

        fun parseMapRxBase(mapsText: String, suffix: String): Long? {
            val ws = Regex("\\s+")
            for (line in mapsText.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val parts = trimmed.split(ws)
                if (parts.size >= 6 && parts.last().endsWith(suffix) && parts[1] == "r-xp") {
                    val startHex = parts[0].substringBefore('-')
                    return startHex.toLongOrNull(16)
                }
            }
            return null
        }

        private val TMPFS_MOUNT_RE = Regex("^\\S+\\s+/tmp_bt\\s+tmpfs\\s", setOf(RegexOption.MULTILINE))

        fun parseTmpBtMounts(rawMountsOutput: String): TmpBtMountStatus {
            val trimmed = rawMountsOutput.trim()
            return TmpBtMountStatus(
                rawMountsOutput = trimmed,
                isTmpfs = TMPFS_MOUNT_RE.containsMatchIn(trimmed),
                isMounted = trimmed.isNotEmpty()
            )
        }

        fun parseTmpBtAvailKb(rawDfOutput: String): Long? {
            val ws = Regex("\\s+")
            val lines = rawDfOutput.lines()
            if (lines.size <= 1) return null
            for (line in lines.drop(1)) {
                val cols = line.trim().split(ws)
                if (cols.size >= 4 && cols[3].isNotEmpty() && cols[3].all { it.isDigit() }) {
                    return cols[3].toLongOrNull()
                }
            }
            return null
        }

        private fun normalizeLineEndings(s: String): String =
            s.replace("\r\n", "\n").replace("\r", "\n")

        private fun indexOfBytes(haystack: ByteArray, length: Int, needle: ByteArray, fromIndex: Int): Int {
            if (needle.isEmpty()) return fromIndex.coerceIn(0, length)
            val maxStart = length - needle.size
            if (fromIndex < 0 || fromIndex > maxStart) return -1
            val first = needle[0]
            var i = fromIndex
            while (i <= maxStart) {
                if (haystack[i] == first) {
                    var j = 1
                    while (j < needle.size && haystack[i + j] == needle[j]) {
                        j++
                    }
                    if (j == needle.size) return i
                }
                i++
            }
            return -1
        }
    }

    private var sequence: Int = 1

    fun currentSequence(): Int = sequence

    fun setSequence(nextSequence: Int) {
        sequence = nextSequence and 0xFFFF
    }
    private fun checkActive() {
        if (isCancelled()) {
            throw CancellationException("M2 operation cancelled")
        }
        if (!transport.isConnected()) {
            throw M2ProtocolException("USB Service Mode device disconnected")
        }
    }

    /** Mirrors SonySenserAuthDevice.start(); ignores expected STALL or transient errors. */
    fun startAuth() {
        checkActive()
        try {
            transport.controlTransfer(
                START_SENSER_REQUEST_TYPE,
                START_SENSER_REQUEST,
                START_SENSER_VALUE,
                START_SENSER_INDEX,
                ByteArray(0),
                0,
                COMMAND_TIMEOUT_MS
            )
        } catch (_: Exception) {
            // Expected STALL on some Sony bodies; continue to 3-round auth.
        }
    }

    /**
     * Service Mode (0x0336) 3-round keyed authentication.
     * Strict final gate: requires ret == 6 AND response.data[0] == 1.
     */
    fun authenticate() {
        require(transport.vendorId == SONY_VID && transport.productId == SENSER_PID) {
            "Expected Service Mode 0x054C:0x0336, got 0x%04X:0x%04X".format(
                Locale.US,
                transport.vendorId,
                transport.productId
            )
        }
        for (round in 0 until SenserKeys.ROUND_COUNT) {
            val (ret1, data1) = sendAuthPacket(cmd = 1)
            if (ret1 != 2 && ret1 != 8) {
                throw M2ProtocolException("Service Mode auth round $round R1 rejected with code $ret1")
            }
            val digest = computeAuthDigest(round, data1, ret1)
            val payload3 = ByteArray(AUTH_DATA_SIZE)
            payload3[0] = 0x01.toByte()
            System.arraycopy(digest, 0, payload3, 1, digest.size.coerceAtMost(AUTH_DATA_SIZE - 1))
            val (ret3, _) = sendAuthPacket(cmd = 3, payload = payload3)
            if (ret3 != 4) {
                throw M2ProtocolException("Service Mode auth round $round R3 rejected with code $ret3")
            }
        }
        val (ret5, data5) = sendAuthPacket(cmd = 5)
        if (ret5 != 6) {
            throw M2ProtocolException("Service Mode auth final R5 rejected with code $ret5")
        }
        val statusByte = data5[0].toInt() and 0xFF
        if (statusByte != 1) {
            throw M2ProtocolException("Service Mode auth final error status byte $statusByte (expected 1)")
        }
    }

    private fun sendAuthPacket(cmd: Int, payload: ByteArray = ByteArray(0)): Pair<Int, ByteArray> {
        val packet = packAuthPacket(cmd, payload)
        writeCommandChannel(packet)
        val resp = readCommandChannelExact(AUTH_PACKET_SIZE)
        return unpackAuthPacket(resp)
    }

    fun sendSenserPacket(pFunc: Int, data: ByteArray): SenserPacketResponse {
        require(transport.productId == SENSER_PID) {
            "sendSenserPacket expects Service Mode 0x0336, got 0x%04X".format(Locale.US, transport.productId)
        }
        require(data.isNotEmpty()) { "Senser packet payload must not be empty" }

        val currentSeq = sequence
        var sendOffset = 0
        while (sendOffset < data.size) {
            val remaining = data.size - sendOffset
            val chunkLen = minOf(remaining, SENSER_MAX_SIZE)
            val header = packSenserHeader(size = remaining, pFunc = pFunc, sequence = currentSeq)
            val frame = ByteArray(SENSER_HEADER_SIZE + chunkLen)
            System.arraycopy(header, 0, frame, 0, SENSER_HEADER_SIZE)
            System.arraycopy(data, sendOffset, frame, SENSER_HEADER_SIZE, chunkLen)
            writeCommandChannel(frame)
            sendOffset += chunkLen
        }

        val out = ByteArrayOutputStream()
        var lastResponseCode: Int
        while (true) {
            checkActive()
            val hdrBytes = readCommandChannelExact(SENSER_HEADER_SIZE)
            val hdr = unpackSenserHeader(hdrBytes)
            if (hdr.sequence != currentSeq) {
                throw M2ProtocolException(
                    "Wrong senser sequence: expected $currentSeq, got ${hdr.sequence}"
                )
            }
            val dataLen = minOf(hdr.size, SENSER_MAX_SIZE.toLong()).toInt()
            if (out.size().toLong() + dataLen.toLong() > MAX_TOTAL_RESPONSE_BYTES.toLong()) {
                throw M2ProtocolException(
                    "Senser response exceeded safety cap ($MAX_TOTAL_RESPONSE_BYTES B)"
                )
            }
            var done = 0
            while (done < dataLen) {
                checkActive()
                val l = minOf(dataLen - done, SENSER_CHUNK_SIZE)
                out.write(readCommandChannelExact(l))
                done += l
            }
            lastResponseCode = hdr.response
            if (hdr.size <= SENSER_MAX_SIZE.toLong()) {
                break
            }
        }
        sequence = (currentSeq + 1) and 0xFFFF
        return SenserPacketResponse(responseCode = lastResponseCode, data = out.toByteArray())
    }

    fun sendProductInfoPacket(category: Int, command: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val payload = packCommandHeader(category, command, data)
        val resp = sendSenserPacket(PFUNC_PRODUCT_INFO, payload)
        if (resp.responseCode != 1) {
            throw M2ProtocolException("Senser ProductInfo error ${resp.responseCode}")
        }
        return resp.data
    }

    fun sendAdjustControlPacket(block: Int, code: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val payload = packCommandHeader(block, code, data)
        val resp = sendSenserPacket(PFUNC_ADJUST_CONTROL, payload)
        if (resp.responseCode != 0) {
            throw M2ProtocolException("Senser AdjustControl error ${resp.responseCode}")
        }
        return resp.data
    }

    /**
     * Enables/disables the Service Mode USB terminal (ep=1).
     * AdjustControl(0x601, 0x1F) is best-effort per upstream sony.py.
     */
    fun setTerminalEnable(enable: Boolean) {
        sendProductInfoPacket(
            PRODUCT_INFO_TERM_CAT,
            PRODUCT_INFO_TERM_CMD,
            byteArrayOf(if (enable) 1 else 0)
        )
        try {
            sendAdjustControlPacket(
                ADJUST_TERM_CAT,
                ADJUST_TERM_CMD,
                byteArrayOf(if (enable) 2 else 0)
            )
        } catch (_: Exception) {
            // Upstream sony.py intentionally ignores AdjustControl failures here.
        }
    }

    fun queryProductInfoModel(): String {
        val raw = sendProductInfoPacket(PRODUCT_INFO_MODEL_CAT, PRODUCT_INFO_MODEL_CMD)
        return parseProductInfoModel(raw)
    }

    /**
     * Reads up to [maxBytes] (capped at 0x40) from ep=1 with a 100 ms timeout.
     * Returns empty ByteArray on idle timeout. NEVER sends CLEAR_FEATURE(ENDPOINT_HALT).
     */
    fun readTerminal(maxBytes: Int = TERMINAL_PACKET_SIZE, timeoutMs: Int = TERMINAL_READ_TIMEOUT_MS): ByteArray {
        val len = maxBytes.coerceIn(1, TERMINAL_PACKET_SIZE)
        val buf = ByteArray(len)
        val read = transport.bulkReadTerminal(buf, len, timeoutMs)
        return if (read > 0) buf.copyOf(read) else ByteArray(0)
    }

    fun drainTerminal(count: Int, pauseMs: Long = 0L) {
        for (i in 0 until count) {
            checkActive()
            try {
                readTerminal()
            } catch (_: Exception) {
                // Best-effort drain mirrors m2_deploy.py.
            }
            if (pauseMs > 0L) {
                sleeper(pauseMs)
            }
        }
    }

    fun writeTerminal(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            checkActive()
            val len = minOf(TERMINAL_PACKET_SIZE, data.size - offset)
            val chunk = data.copyOfRange(offset, offset + len)
            var sent = -1
            for (attempt in 0 until TRANSFER_RETRY_ATTEMPTS) {
                sent = transport.bulkWriteTerminal(chunk, chunk.size, COMMAND_TIMEOUT_MS)
                if (sent >= 0) break
                if (!transport.isConnected()) {
                    throw M2ProtocolException("USB device disconnected during terminal write")
                }
                if (attempt < TRANSFER_RETRY_ATTEMPTS - 1) {
                    try {
                        transport.clearHaltTerminalOut(1000)
                    } catch (_: Exception) {}
                    sleeper(TRANSFER_RETRY_BACKOFF_MS)
                }
            }
            if (sent != chunk.size) {
                throw M2ProtocolException("Terminal bulk write failed or short (sent=$sent, expected=${chunk.size})")
            }
            offset += len
        }
    }

    fun writeTerminalChunked(payload: ByteArray) {
        if (payload.size <= TERMINAL_WRITE_CHUNK_SIZE) {
            writeTerminal(payload)
            return
        }
        var offset = 0
        while (offset < payload.size) {
            val end = minOf(offset + TERMINAL_WRITE_CHUNK_SIZE, payload.size)
            writeTerminal(payload.copyOfRange(offset, end))
            offset = end
            if (offset < payload.size) {
                sleeper(TERMINAL_WRITE_CHUNK_SLEEP_MS)
            }
        }
    }

    /**
     * Executes a shell command on ep=1 matching tools/ram_loader/terminal_shell.py verbatim,
     * plus cancellation checks, disconnect checks, and a 256 KB buffer cap.
     */
    fun shellCommand(cmd: String, timeoutMs: Long = 15_000L): String {
        if (cmd.indexOf('\u0000') >= 0) {
            throw IllegalArgumentException("cmd must not contain NUL bytes")
        }
        val cmdClean = cmd.trim().trimEnd(';')
        if (cmdClean.isEmpty()) return ""

        val tok = tokenHexGenerator()
        require(tok.length == 12 && tok.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Token must be 12 lowercase hex characters"
        }
        val startTag = "__A7B_${tok}__"
        val endTag = "__A7E_${tok}__"

        val bCmd = "echo \"${startTag.substring(0, 6)}\"\"${startTag.substring(6)}\""
        val eCmd = "echo \"${endTag.substring(0, 6)}\"\"${endTag.substring(6)}\""
        val sep = if (cmdClean.contains('\n')) "\n" else "; "
        val wire = "$bCmd$sep$cmdClean$sep$eCmd\n"

        writeTerminalChunked(wire.toByteArray(Charsets.UTF_8))

        val startRe = Regex("(?:^|\\n)${Regex.escape(startTag)}[^\\n]*\\n")
        val endRe = Regex("${Regex.escape(endTag)}[^\\n]*\\n")

        val effectiveTimeout = maxOf(200L, timeoutMs)
        val deadline = clockMs() + effectiveTimeout
        val startTagBytes = startTag.toByteArray(Charsets.US_ASCII)
        val endTagBytes = endTag.toByteArray(Charsets.US_ASCII)
        var raw = ByteArray(1024)
        var rawLen = 0
        var startTagHit = -1
        var endTagHit = -1

        while (clockMs() < deadline) {
            checkActive()
            val chunk = readTerminal(TERMINAL_PACKET_SIZE, TERMINAL_READ_TIMEOUT_MS)
            if (chunk.isEmpty()) {
                sleeper(TERMINAL_IDLE_SLEEP_MS)
                continue
            }
            val needed = rawLen + chunk.size
            if (needed > TERMINAL_MAX_BUFFER_BYTES) {
                throw M2ProtocolException(
                    "Terminal output exceeded safety cap ($TERMINAL_MAX_BUFFER_BYTES B) for cmd='$cmdClean'"
                )
            }
            val prevLen = rawLen
            if (needed > raw.size) {
                var newCap = raw.size
                while (newCap < needed) newCap *= 2
                raw = raw.copyOf(minOf(newCap, TERMINAL_MAX_BUFFER_BYTES))
            }
            System.arraycopy(chunk, 0, raw, prevLen, chunk.size)
            rawLen = needed

            if (startTagHit < 0) {
                val from = maxOf(0, prevLen - startTagBytes.size + 1)
                startTagHit = indexOfBytes(raw, rawLen, startTagBytes, from)
            }
            if (startTagHit >= 0 && endTagHit < 0) {
                val from = maxOf(startTagHit + startTagBytes.size, prevLen - endTagBytes.size + 1)
                endTagHit = indexOfBytes(raw, rawLen, endTagBytes, from)
            }
            if (endTagHit >= 0) {
                val termFrom = maxOf(endTagHit + endTagBytes.size, prevLen)
                var hasLineEnd = false
                for (i in termFrom until rawLen) {
                    val b = raw[i]
                    if (b == 0x0A.toByte() || b == 0x0D.toByte()) {
                        hasLineEnd = true
                        break
                    }
                }
                if (hasLineEnd) {
                    val text = normalizeLineEndings(String(raw, 0, rawLen, Charsets.UTF_8))
                    val mStart = startRe.find(text)
                    if (mStart == null) {
                        startTagHit = -1
                        endTagHit = -1
                        continue
                    }
                    val bodyStart = mStart.range.last + 1
                    val mEnd = endRe.find(text, bodyStart)
                    if (mEnd == null) {
                        endTagHit = -1
                        continue
                    }
                    return text.substring(bodyStart, mEnd.range.first)
                }
            }
        }

        val tailStart = maxOf(0, rawLen - TERMINAL_TIMEOUT_TAIL_BYTES)
        val tail = String(raw, tailStart, rawLen - tailStart, Charsets.UTF_8)
        throw TimeoutException(
            "Service terminal command timed out after ${effectiveTimeout}ms (cmd='$cmdClean', tail='$tail')"
        )
    }

    private fun writeCommandChannel(data: ByteArray) {
        var sent = -1
        for (attempt in 0 until TRANSFER_RETRY_ATTEMPTS) {
            checkActive()
            sent = transport.bulkWriteCommand(data, data.size, COMMAND_TIMEOUT_MS)
            if (sent >= 0) break
            if (!transport.isConnected()) {
                throw M2ProtocolException("USB device disconnected during command write")
            }
            if (attempt < TRANSFER_RETRY_ATTEMPTS - 1) {
                try {
                    transport.clearHaltCommandOut(1000)
                } catch (_: Exception) {}
                sleeper(TRANSFER_RETRY_BACKOFF_MS)
            }
        }
        if (sent != data.size) {
            throw M2ProtocolException("Command bulk write failed or short (sent=$sent, expected=${data.size})")
        }
    }

    private fun readCommandChannelExact(size: Int): ByteArray {
        val result = ByteArray(size)
        var offset = 0
        var zeroReads = 0
        while (offset < size) {
            val want = size - offset
            val chunkBuf = ByteArray(want)
            var got = -1
            for (attempt in 0 until TRANSFER_RETRY_ATTEMPTS) {
                checkActive()
                got = transport.bulkReadCommand(chunkBuf, want, COMMAND_TIMEOUT_MS)
                if (got >= 0) break
                if (!transport.isConnected()) {
                    throw M2ProtocolException("USB device disconnected during command read")
                }
                if (attempt < TRANSFER_RETRY_ATTEMPTS - 1) {
                    try {
                        transport.clearHaltCommandIn(1000)
                    } catch (_: Exception) {}
                    sleeper(TRANSFER_RETRY_BACKOFF_MS)
                }
            }
            if (got < 0) {
                throw M2ProtocolException("Command bulk read failed (code=$got, expected=$size, offset=$offset)")
            }
            if (got == 0) {
                zeroReads++
                if (zeroReads >= MAX_CONSECUTIVE_ZERO_READS) {
                    throw M2ProtocolException("Command bulk read returned 0 bytes repeatedly (offset=$offset/$size)")
                }
                sleeper(TRANSFER_RETRY_BACKOFF_MS)
                continue
            }
            zeroReads = 0
            System.arraycopy(chunkBuf, 0, result, offset, got)
            offset += got
        }
        return result
    }
}