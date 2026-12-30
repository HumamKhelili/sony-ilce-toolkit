/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Pure-Kotlin M3 validation and parser helpers ported from
 * HumamKhelili/a7r3-ram-extension-menu (tools/deploy_ram.py, upstream
 * Kevin2651486613/a7r3-ram-extension-menu @ 14108e6af05f4d2362d2b538cb6fdc114e3b24c3).
 */
package com.example.myapplication.camera

import java.security.MessageDigest
import java.util.Locale

enum class M3State {
    IDLE,
    AWAITING_CONFIRMATION,
    VALIDATING_LOCAL_SO,
    PREPARING_TMPBT,
    LOADING_KERNEL_MODULE,
    VERIFYING_TARGET_PROCESS,
    UPLOADING_HELPERS,
    UPLOADING_PAYLOAD,
    ALLOCATING_STUB_PAGE,
    WRITING_STUB,
    FLUSHING_ICACHE,
    CALLING_DLOPEN,
    VERIFYING_HANDLE,
    CLEANING_STUB_PAGE,
    READING_LOG,
    M3_LOADED,
    FAILED,
    POISONED_REBOOT_REQUIRED,
    CANCELLED,
}

enum class TmpbtMountAction {
    REMOUNT_16M,
    MOUNT_TMPFS_16M_IF_DIR_EXISTS,
}

data class VerifiedPid(
    val pid: Int,
    val isDefaultPid: Boolean,
)

data class DlopenResult(
    val handle: Long,
    val dlerrorPtr: Long,
)

class M3ValidationException(
    val code: String,
    override val message: String,
) : IllegalArgumentException(message)

object M3Validation {
    const val MIN_SO_BYTES = 4096
    const val MAX_SO_BYTES = 4 * 1024 * 1024
    const val MAX_TMPBT_UPLOAD_BYTES = 8 * 1024 * 1024
    /** Per-chunk Senser wire frame payload limit (0x100000 = 1 MiB). */
    const val MAX_SENSER_FRAME_BYTES = 0x100000
    /** Bounded logical upload cap for multi-chunk FileControl transfers (separate from MAX_SENSER_FRAME_BYTES and MAX_MMAP_ALLOC_SIZE_BYTES). */
    const val MAX_LOGICAL_UPLOAD_BYTES = MAX_SO_BYTES
    /** Bounded logical FileControl payload cap including 4 B header + padded /tmp_bt filename overhead. */
    const val MAX_LOGICAL_FILE_CONTROL_BYTES = MAX_LOGICAL_UPLOAD_BYTES + 4096

    // Legacy M3 v1 payload baseline constants (prefer M3PayloadRegistry for flavor resolution).
    const val EXPECTED_PAYLOAD_SIZE_BYTES = 469500
    const val EXPECTED_PAYLOAD_SHA256 =
        "5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A"

    // Pinned upstream v3.6.3 kernel module (a7r3_fl4.ko, commit 0579468).
    const val EXPECTED_KMOD_SIZE_BYTES = 51_088
    const val EXPECTED_KMOD_SHA256 = "9338EA669D66CE34132180009C6F2B6CC752115624C1BB97AEBC70BC01565513"
    const val EXPECTED_KMOD_VERMAGIC = "3.0.27_nl-rt106+ SMP preempt mod_unload ARMv7"

    const val EXPECTED_LOOKS_SIZE_BYTES = 38_832
    const val EXPECTED_LOOKS_SHA256 = "10324993F97FBACF9772739EB8AFB8AC84BBD7F244BB5510AC8B588D3D13484F"

    const val EXPECTED_DUAL_HUD_SIZE_BYTES = 2392
    const val EXPECTED_DUAL_HUD_SHA256 = "9F3218D5231A5B78FA5CFB8976DB480B2527E5E919CF2D6AE4AE13B064EC4BC1"

    const val DEFAULT_IM_PID = 158
    const val MIN_IM_PID = 10
    const val MAX_IM_PID = 2000
    const val MAX_ADDON_SLOTS = 31

    const val LIBC_SVC_OFF = 0x00024F78L
    const val LIBDL_DLOPEN_OFF = 0x00000BC9L
    const val LIBDL_DLERROR_OFF = 0x00000E05L

    const val MIN_MMAP_ALLOC_SIZE_BYTES = 0x1000L
    const val MAX_MMAP_ALLOC_SIZE_BYTES = 0x100000L
    const val DEFAULT_MMAP_ALLOC_SIZE_BYTES = 0x10000L
    const val MMAP_ALLOC_UPPER_BOUND = 0xBF000000L
    const val USER_SPACE_MAX_ADDR = 0xBFFFFFFFL
    const val ERRNO_THRESHOLD = 0xFFFFF001L

    val REQUIRED_IM_LIBS: List<String> = listOf(
        "/libc-2.11.2.so",
        "/libdl-2.11.2.so",
        "/libObj.so",
        "/viewUnified2.so",
        "/libBizFw.so",
        "/libInfraFsys.so",
    )

    private val TMPBT_PATH_REGEX = Regex("^/tmp_bt/[A-Za-z0-9._-]+$")
    private val TMPFS_MOUNT_LINE_REGEX =
        Regex("^\\S+\\s+/tmp_bt\\s+tmpfs\\s", setOf(RegexOption.MULTILINE))
    private val SVC_RC_REGEX = Regex("(?:^|\\s)SVC_RC_(\\d+)\\s*$")
    private val SVC_SCALAR_REGEX = Regex("(?:^|\\s)([a-f0-9]{8})\\s+SVC_RC_0\\s*$")
    private val DL_RC_ZERO_REGEX = Regex("(?:^|\\s)DL_RC_0\\s*$")
    private val DL_RC_ANY_REGEX = Regex("(?:^|\\s)DL_RC_(\\d+)\\s*$")
    private val CHMOD_RC_ZERO_REGEX = Regex("(?:^|\\s)RC_0\\s*$")
    private val MEM_WRITER_RC_ZERO_REGEX = Regex("(?:^|\\s)WR_0\\s*$")
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DIGITS_REGEX = Regex("^\\d+$")
    private val LINE_SPLIT_REGEX = Regex("\\r?\\n")

    private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())

    fun validateTmpbtPath(remotePath: String) {
        if (!TMPBT_PATH_REGEX.matches(remotePath)) {
            throw M3ValidationException(
                "INVALID_TMPBT_PATH",
                "Rejected unsafe remote path '$remotePath' (only /tmp_bt/<filename> allowed)",
            )
        }
        if (remotePath.contains("..") || remotePath == "/tmp_bt/.") {
            throw M3ValidationException(
                "INVALID_TMPBT_PATH",
                "Rejected remote path containing '.'/'..': '$remotePath'",
            )
        }
    }

    fun validateTmpbtData(data: ByteArray) {
        if (data.isEmpty()) {
            throw M3ValidationException("EMPTY_TMPBT_DATA", "Refusing to upload 0 bytes to /tmp_bt")
        }
        if (data.size > MAX_TMPBT_UPLOAD_BYTES) {
            throw M3ValidationException(
                "TMPBT_DATA_TOO_LARGE",
                "Upload size ${data.size} exceeds max $MAX_TMPBT_UPLOAD_BYTES bytes",
            )
        }
    }

    fun validateArm32SharedElf(
        data: ByteArray,
        expectedSizeBytes: Int? = null,
        expectedSha256Hex: String? = null,
    ) {
        if (data.size < MIN_SO_BYTES || data.size > MAX_SO_BYTES) {
            throw M3ValidationException(
                "SO_SIZE_OUT_OF_RANGE",
                "Shared library size ${data.size} outside [$MIN_SO_BYTES, $MAX_SO_BYTES]",
            )
        }
        if (data.size < 52 ||
            data[0] != ELF_MAGIC[0] ||
            data[1] != ELF_MAGIC[1] ||
            data[2] != ELF_MAGIC[2] ||
            data[3] != ELF_MAGIC[3]
        ) {
            throw M3ValidationException("INVALID_ELF_MAGIC", "Payload is not a valid ELF binary")
        }
        val eiClass = data[4].toInt() and 0xFF
        val eiData = data[5].toInt() and 0xFF
        if (eiClass != 1 || eiData != 1) {
            throw M3ValidationException(
                "INVALID_ELF_CLASS_OR_ENDIAN",
                "Expected ELF32 little-endian, got EI_CLASS=$eiClass EI_DATA=$eiData",
            )
        }
        val eType = readUint16Le(data, 16)
        val eMachine = readUint16Le(data, 18)
        if (eType != 3 || eMachine != 40) {
            throw M3ValidationException(
                "INVALID_ELF_TYPE_OR_MACHINE",
                "Expected ARM32 ET_DYN (3/40), got e_type=$eType e_machine=$eMachine",
            )
        }
        if (expectedSizeBytes != null && data.size != expectedSizeBytes) {
            throw M3ValidationException(
                "PAYLOAD_SIZE_MISMATCH",
                "Expected $expectedSizeBytes bytes, got ${data.size}",
            )
        }
        if (expectedSha256Hex != null) {
            val expectedTrimmed = expectedSha256Hex.trim()
            if (!SHA256_HEX_REGEX.matches(expectedTrimmed)) {
                throw M3ValidationException(
                    "INVALID_EXPECTED_SHA256",
                    "Expected SHA-256 must be 64 hex characters, got length ${expectedTrimmed.length}",
                )
            }
            val actual = sha256HexUpper(data)
            if (!actual.equals(expectedTrimmed, ignoreCase = true)) {
                throw M3ValidationException(
                    "PAYLOAD_SHA256_MISMATCH",
                    "Payload SHA-256 mismatch: expected=${expectedTrimmed.uppercase(Locale.ROOT)}, actual=$actual",
                )
            }
        }
    }

    fun tmpbtNeedKb(payloadBytes: Int): Int {
        if (payloadBytes <= 0) {
            throw M3ValidationException("INVALID_NEED_BYTES", "payloadBytes must be > 0, got $payloadBytes")
        }
        val needBytes = payloadBytes.toLong() + 4096L
        return ((needBytes / 1024L) + 1024L).toInt()
    }

    fun classifyTmpbtMount(mountsOutput: String): TmpbtMountAction {
        val trimmed = mountsOutput.trim()
        if (TMPFS_MOUNT_LINE_REGEX.containsMatchIn(trimmed)) {
            return TmpbtMountAction.REMOUNT_16M
        }
        if (trimmed.isEmpty()) {
            return TmpbtMountAction.MOUNT_TMPFS_16M_IF_DIR_EXISTS
        }
        throw M3ValidationException(
            "TMPBT_NOT_TMPFS",
            "Refusing to touch non-tmpfs /tmp_bt mount: '$trimmed'",
        )
    }

    fun verifyTmpbtReady(mountsAfter: String, dfOutput: String, payloadBytes: Int): Int {
        if (!TMPFS_MOUNT_LINE_REGEX.containsMatchIn(mountsAfter.trim())) {
            throw M3ValidationException(
                "TMPBT_NOT_TMPFS",
                "/tmp_bt is not mounted as tmpfs after setup: '${mountsAfter.trim()}'",
            )
        }
        val lines = LINE_SPLIT_REGEX.split(dfOutput.trim()).filter { it.isNotEmpty() }
        var availKb: Int? = null
        for (line in lines.drop(1)) {
            val cols = line.trim().split(WHITESPACE_REGEX)
            if (cols.size >= 6 && cols.last() != "/tmp_bt") continue
            if (cols.size >= 4 && DIGITS_REGEX.matches(cols[3])) {
                availKb = cols[3].toIntOrNull()
                break
            }
        }
        if (availKb == null) {
            throw M3ValidationException(
                "TMPBT_DF_UNPARSEABLE",
                "Could not parse available KB from df -k /tmp_bt output: '${dfOutput.trim()}'",
            )
        }
        val needKb = tmpbtNeedKb(payloadBytes)
        if (availKb < needKb) {
            throw M3ValidationException(
                "TMPBT_INSUFFICIENT_SPACE",
                "/tmp_bt free space ${availKb} KB < required ${needKb} KB",
            )
        }
        return availKb
    }

    fun isDfUnavailable(dfOutput: String): Boolean {
        val lines = LINE_SPLIT_REGEX.split(dfOutput.trim()).filter { it.isNotEmpty() }
        if (lines.isEmpty()) return false
        val unavailablePattern = Regex(
            "(applet not found|\\bdf\\s*:\\s*not found\\b|No such file or directory)",
            RegexOption.IGNORE_CASE,
        )
        return lines.all { unavailablePattern.containsMatchIn(it) }
    }

    /**
     * Fallback when the camera BusyBox lacks `df` (observed on ILCE-7RM3 fw 3.10:
     * "df: applet not found"). Keeps the tmpfs guard (flash safety) and verifies
     * `/proc/mounts` `size=` against tmpbtNeedKb when present so a failed 16M
     * remount still fails closed. Returns total tmpfs size in KB, or null if absent.
     */
    fun verifyTmpfsMountAndCapacity(mountsAfter: String, payloadBytes: Int): Int? {
        val trimmed = mountsAfter.trim()
        if (!TMPFS_MOUNT_LINE_REGEX.containsMatchIn(trimmed)) {
            throw M3ValidationException(
                "TMPBT_NOT_TMPFS",
                "/tmp_bt is not mounted as tmpfs after setup: '$trimmed'",
            )
        }
        val tmpbtLine = LINE_SPLIT_REGEX.split(trimmed)
            .map { it.trim() }
            .firstOrNull { TMPFS_MOUNT_LINE_REGEX.containsMatchIn(it) }
            ?: return null
        val cols = tmpbtLine.split(WHITESPACE_REGEX)
        if (cols.size < 4) return null
        val sizeMatch = Regex("(?:^|,)size=(\\d+)([kKmMgG]?)(?:,|$)").find(cols[3]) ?: return null
        val raw = sizeMatch.groupValues[1].toLongOrNull() ?: return null
        val unit = sizeMatch.groupValues[2].lowercase(Locale.US)
        val totalKbLong: Long = when (unit) {
            "k" -> raw
            "m" -> if (raw > Long.MAX_VALUE / 1024L) Long.MAX_VALUE else raw * 1024L
            "g" -> if (raw > Long.MAX_VALUE / (1024L * 1024L)) Long.MAX_VALUE else raw * 1024L * 1024L
            "" -> raw / 1024L
            else -> return null
        }
        val needKb = tmpbtNeedKb(payloadBytes).toLong()
        if (totalKbLong < needKb) {
            throw M3ValidationException(
                "TMPBT_INSUFFICIENT_SPACE",
                "/tmp_bt tmpfs total size ${totalKbLong} KB < required ${needKb} KB",
            )
        }
        return totalKbLong.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun parseMapRxBase(mapsText: String, suffix: String): Long? {
        for (rawLine in LINE_SPLIT_REGEX.split(mapsText)) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split(WHITESPACE_REGEX)
            if (parts.size >= 6 && parts.last().endsWith(suffix) && parts[1] == "r-xp") {
                val dash = parts[0].indexOf('-')
                if (dash > 0) {
                    val base = parts[0].substring(0, dash).toLongOrNull(16)
                    if (base != null && base > 0L) {
                        return base
                    }
                }
            }
        }
        return null
    }

    fun findMissingImLibs(mapsText: String): List<String> =
        REQUIRED_IM_LIBS.filter { parseMapRxBase(mapsText, it) == null }

    fun extractSinglePidCandidate(pidofOutput: String): Int {
        val tokens = pidofOutput.trim()
            .split(WHITESPACE_REGEX)
            .filter { it.isNotEmpty() && DIGITS_REGEX.matches(it) }
        if (tokens.size != 1) {
            throw M3ValidationException(
                "INVALID_IM_PID_COUNT",
                "Expected exactly 1 im.elf PID, got '${pidofOutput.trim()}'",
            )
        }
        val pid = tokens[0].toIntOrNull()
            ?: throw M3ValidationException("INVALID_IM_PID", "PID out of Int range: '${tokens[0]}'")
        if (pid <= 0) {
            throw M3ValidationException("INVALID_IM_PID", "Illegal PID: $pid")
        }
        return pid
    }

    fun verifyImPid(
        pidofOutput: String,
        commOutput: String,
        exeReadlinkOutput: String,
    ): VerifiedPid {
        val pid = extractSinglePidCandidate(pidofOutput)
        val comm = commOutput.trim()
        if (comm != "im.elf") {
            throw M3ValidationException(
                "INVALID_IM_COMM",
                "/proc/$pid/comm mismatch: expected 'im.elf', got '$comm'",
            )
        }
        if (pid !in MIN_IM_PID..MAX_IM_PID) {
            throw M3ValidationException(
                "IM_PID_OUT_OF_RANGE",
                "im.elf PID $pid outside expected [$MIN_IM_PID, $MAX_IM_PID]",
            )
        }
        val exe = exeReadlinkOutput.trim()
        if (exe.isNotEmpty() && !exe.endsWith("/im.elf")) {
            throw M3ValidationException(
                "INVALID_IM_EXE",
                "/proc/$pid/exe mismatch: expected '*/im.elf', got '$exe'",
            )
        }
        return VerifiedPid(pid = pid, isDefaultPid = pid == DEFAULT_IM_PID)
    }

    fun selectAddonSlot(mapsText: String): String {
        for (idx in 1..MAX_ADDON_SLOTS) {
            val cand = if (idx == 1) "/tmp_bt/addon_ram.so" else "/tmp_bt/addon_ram_${idx}.so"
            val tokenRegex = Regex("(?:^|\\s)" + Regex.escape(cand) + "(?:\\s|$)")
            if (!tokenRegex.containsMatchIn(mapsText)) {
                return cand
            }
        }
        throw M3ValidationException(
            "ADDON_SLOTS_EXHAUSTED",
            "All $MAX_ADDON_SLOTS hot-load slots (addon_ram.so .. addon_ram_$MAX_ADDON_SLOTS.so) are mapped; power-cycle required",
        )
    }

    fun parseSvcExitCode(text: String): Int? =
        SVC_RC_REGEX.find(text)?.groupValues?.get(1)?.toIntOrNull()

    fun parseDlopenExitCode(text: String): Int? =
        DL_RC_ANY_REGEX.find(text)?.groupValues?.get(1)?.toIntOrNull()

    fun hasCleanSvcExitMarker(text: String): Boolean = parseSvcExitCode(text) != null

    fun hasCleanDlopenExitMarker(text: String): Boolean = parseDlopenExitCode(text) != null

    fun parseSyscallResult(text: String): Long {
        val rc = parseSvcExitCode(text)
        val scalarMatch = SVC_SCALAR_REGEX.find(text)
        if (rc == null || rc != 0 || scalarMatch == null) {
            throw M3ValidationException("REMOTE_SYSCALL_FAILED", "Remote syscall failed: '$text'")
        }
        val value = scalarMatch.groupValues[1].toLong(16)
        if (value >= ERRNO_THRESHOLD) {
            val errno = (1L shl 32) - value
            throw M3ValidationException("REMOTE_SYSCALL_ERRNO", "Remote syscall returned errno $errno")
        }
        return value
    }

    fun validateMmapAllocRequest(sizeBytes: Long, stackOffset: Long) {
        if (sizeBytes < MIN_MMAP_ALLOC_SIZE_BYTES ||
            sizeBytes > MAX_MMAP_ALLOC_SIZE_BYTES ||
            (sizeBytes and 0xFFFL) != 0L
        ) {
            throw M3ValidationException(
                "INVALID_MMAP_ALLOC_SIZE",
                "mmap alloc size must be page-aligned in [$MIN_MMAP_ALLOC_SIZE_BYTES, $MAX_MMAP_ALLOC_SIZE_BYTES], got $sizeBytes",
            )
        }
        if (stackOffset < 0x400L || stackOffset >= sizeBytes || (stackOffset and 0x7L) != 0L) {
            throw M3ValidationException(
                "INVALID_STUB_STACK_OFFSET",
                "stub stack offset must be 8-byte aligned in [0x400, $sizeBytes), got 0x${stackOffset.toString(16)}",
            )
        }
    }

    fun validateMmap2AllocBase(addr: Long): Long {
        if (addr == 0L || (addr and 0xFFFL) != 0L || addr >= MMAP_ALLOC_UPPER_BOUND) {
            throw M3ValidationException(
                "INVALID_MMAP2_ADDR",
                "Remote mmap2 returned invalid address: 0x${addr.toString(16)}",
            )
        }
        return addr
    }

    fun validateMmap2AllocRange(addr: Long, sizeBytes: Long): Long {
        validateMmap2AllocBase(addr)
        if (sizeBytes <= 0L || addr + sizeBytes > MMAP_ALLOC_UPPER_BOUND) {
            throw M3ValidationException(
                "INVALID_MMAP2_RANGE",
                "Remote mmap2 range [0x${addr.toString(16)}, +0x${sizeBytes.toString(16)}) exceeds 0x${MMAP_ALLOC_UPPER_BOUND.toString(16)}",
            )
        }
        return addr
    }

    fun validateUserAddr(addr: Long, label: String) {
        if (addr < 0x10000L || addr > USER_SPACE_MAX_ADDR) {
            throw M3ValidationException(
                "INVALID_USER_ADDR",
                "$label out of valid ARM32 user-space range: 0x${addr.toString(16)}",
            )
        }
    }

    fun parseDlopenResult(dlopenStdout: String, resBytes: ByteArray): DlopenResult {
        if (!DL_RC_ZERO_REGEX.containsMatchIn(dlopenStdout)) {
            throw M3ValidationException(
                "REMOTE_DLOPEN_FAILED",
                "remote_dlopen did not return DL_RC_0: '$dlopenStdout'",
            )
        }
        if (resBytes.size != 8) {
            throw M3ValidationException(
                "INVALID_DLOPEN_RESULT_SIZE",
                "Expected 8 result bytes, got ${resBytes.size}",
            )
        }
        val handle = readUint32Le(resBytes, 0)
        val dlerrorPtr = readUint32Le(resBytes, 4)
        if (handle == 0L) {
            throw M3ValidationException(
                "DLOPEN_RETURNED_NULL",
                "dlopen returned NULL (dlerrorPtr=0x${dlerrorPtr.toString(16)})",
            )
        }
        return DlopenResult(handle = handle, dlerrorPtr = dlerrorPtr)
    }

    fun extractCStringAscii(bytes: ByteArray, maxLen: Int = 128): String {
        val limit = minOf(bytes.size, maxLen.coerceAtLeast(0))
        val sb = StringBuilder(limit)
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) break
            sb.append(if (b in 0x20..0x7E) b.toChar() else '.')
        }
        return sb.toString()
    }

    fun parseMd5SumMatches(output: String, wantMd5LowerHex: String, remotePath: String): Boolean {
        val normalizedMd5 = wantMd5LowerHex.trim().lowercase(Locale.ROOT)
        val re = Regex("^" + Regex.escape(normalizedMd5) + "\\s+" + Regex.escape(remotePath) + "$")
        return re.matches(output.trim())
    }

    fun verifyChmodSuccess(output: String): Boolean = CHMOD_RC_ZERO_REGEX.containsMatchIn(output)

    fun verifyMemWriterSuccess(output: String): Boolean = MEM_WRITER_RC_ZERO_REGEX.containsMatchIn(output)

    fun sha256HexUpper(data: ByteArray): String =
        digestHex(MessageDigest.getInstance("SHA-256").digest(data), upper = true)

    fun md5HexLower(data: ByteArray): String =
        digestHex(MessageDigest.getInstance("MD5").digest(data), upper = false)

    fun readUint16Le(bytes: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 2 <= bytes.size) {
            "readUint16Le out of bounds: offset=$offset size=${bytes.size}"
        }
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    fun readUint32Le(bytes: ByteArray, offset: Int): Long {
        require(offset >= 0 && offset + 4 <= bytes.size) {
            "readUint32Le out of bounds: offset=$offset size=${bytes.size}"
        }
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun digestHex(bytes: ByteArray, upper: Boolean): String {
        val hex = if (upper) "0123456789ABCDEF" else "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    fun sha256Hex(bytes: ByteArray): String = sha256HexUpper(bytes)

    fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        if (needle.size > haystack.size) return false
        for (i in 0..haystack.size - needle.size) {
            var found = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    found = false
                    break
                }
            }
            if (found) return true
        }
        return false
    }

    fun validateArm32KmodElf(
        bytes: ByteArray,
        expectedSizeBytes: Int? = EXPECTED_KMOD_SIZE_BYTES,
        expectedSha256Hex: String? = EXPECTED_KMOD_SHA256,
        requiredVermagic: String? = EXPECTED_KMOD_VERMAGIC,
    ) {
        if (bytes.size < 52) {
            throw M3ValidationException("INVALID_KMOD_ELF", "Kernel module too short (${bytes.size} bytes)")
        }
        if (bytes[0] != 0x7F.toByte() || bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) {
            throw M3ValidationException("INVALID_KMOD_ELF", "Kernel module missing ELF magic")
        }
        if (bytes[4] != 1.toByte() || bytes[5] != 1.toByte()) {
            throw M3ValidationException("INVALID_KMOD_ELF", "Expected ELF32 little-endian kernel module")
        }
        val eType = readUint16Le(bytes, 16)
        val eMachine = readUint16Le(bytes, 18)
        if (eType != 1 || eMachine != 40) {
            throw M3ValidationException(
                "INVALID_KMOD_ELF",
                "Expected ARM32 ET_REL (.ko), got e_type=$eType, e_machine=$eMachine",
            )
        }
        if (expectedSizeBytes != null && bytes.size != expectedSizeBytes) {
            throw M3ValidationException(
                "KMOD_SIZE_MISMATCH",
                "Expected $expectedSizeBytes bytes, got ${bytes.size}",
            )
        }
        if (expectedSha256Hex != null) {
            val actual = sha256Hex(bytes)
            if (!actual.equals(expectedSha256Hex, ignoreCase = true)) {
                throw M3ValidationException("KMOD_HASH_MISMATCH", "SHA-256 mismatch: $actual")
            }
        }
        if (requiredVermagic != null) {
            val needle = requiredVermagic.toByteArray(Charsets.US_ASCII)
            if (!containsBytes(bytes, needle)) {
                throw M3ValidationException("KMOD_VERMAGIC_MISMATCH", "Missing expected vermagic: $requiredVermagic")
            }
        }
    }

    fun validateLutBundle(
        bytes: ByteArray,
        expectedSizeBytes: Int? = EXPECTED_LOOKS_SIZE_BYTES,
        expectedSha256Hex: String? = EXPECTED_LOOKS_SHA256,
    ): Pair<String, String> { // (remotePath, stalePath)
        if (bytes.size < 8) {
            throw M3ValidationException("INVALID_LUT_BUNDLE", "LUT bundle too short (${bytes.size} bytes)")
        }
        val magic = String(bytes, 0, 8, Charsets.US_ASCII)
        val paths = when {
            magic == "ZVLOOK01" && bytes.size in 24..52_000 ->
                "/tmp_bt/a7r3_looks.bin" to "/tmp_bt/a7r3_looks.zplook"
            magic == "ZPLOOK01" && bytes.size in 28..172_032 ->
                "/tmp_bt/a7r3_looks.zplook" to "/tmp_bt/a7r3_looks.bin"
            else -> throw M3ValidationException("INVALID_LUT_BUNDLE", "Invalid LUT bundle magic/size: $magic (${bytes.size} B)")
        }
        if (expectedSizeBytes != null && bytes.size != expectedSizeBytes) {
            throw M3ValidationException("LUT_SIZE_MISMATCH", "Expected $expectedSizeBytes bytes, got ${bytes.size}")
        }
        if (expectedSha256Hex != null) {
            val actual = sha256Hex(bytes)
            if (!actual.equals(expectedSha256Hex, ignoreCase = true)) {
                throw M3ValidationException("LUT_HASH_MISMATCH", "SHA-256 mismatch: $actual")
            }
        }
        return paths
    }

    fun isModuleLoaded(procModules: String, moduleName: String): Boolean =
        procModules.lineSequence().any { it.startsWith("$moduleName ") }

    fun validateDualHudPayload(
        bytes: ByteArray,
        expectedSizeBytes: Int? = EXPECTED_DUAL_HUD_SIZE_BYTES,
        expectedSha256Hex: String? = EXPECTED_DUAL_HUD_SHA256,
    ) {
        if (expectedSizeBytes != null && bytes.size != expectedSizeBytes) {
            throw M3ValidationException(
                "DUAL_HUD_SIZE_MISMATCH",
                "Expected $expectedSizeBytes bytes, got ${bytes.size}",
            )
        }
        if (bytes.size < 12) {
            throw M3ValidationException("INVALID_DUAL_HUD", "Dual HUD payload too short (${bytes.size} bytes)")
        }
        val magic = readUint32Le(bytes, 0)
        val plen = readUint32Le(bytes, 4)
        val csum = readUint32Le(bytes, 8)
        if (magic != 0x44554844L) {
            throw M3ValidationException(
                "INVALID_DUAL_HUD_MAGIC",
                "Expected DHUD magic (0x44554844), got 0x${magic.toString(16)}",
            )
        }
        val expectedPlen = (bytes.size - 12).toLong()
        if (plen != expectedPlen) {
            throw M3ValidationException(
                "INVALID_DUAL_HUD_PLEN",
                "Expected plen $expectedPlen, got $plen",
            )
        }
        var hash: Long = 2166136261L
        val prime: Long = 16777619L
        for (i in 12 until bytes.size) {
            hash = hash xor (bytes[i].toLong() and 0xFFL)
            hash = (hash * prime) and 0xFFFFFFFFL
        }
        if (hash != csum) {
            throw M3ValidationException(
                "DUAL_HUD_CSUM_MISMATCH",
                "FNV-1a checksum mismatch: expected 0x${csum.toString(16)}, got 0x${hash.toString(16)}",
            )
        }
        if (expectedSha256Hex != null) {
            val actual = sha256Hex(bytes)
            if (!actual.equals(expectedSha256Hex, ignoreCase = true)) {
                throw M3ValidationException("DUAL_HUD_HASH_MISMATCH", "SHA-256 mismatch: $actual")
            }
        }
    }
}