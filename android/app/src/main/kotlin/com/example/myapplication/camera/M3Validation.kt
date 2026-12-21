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

    const val EXPECTED_PAYLOAD_SIZE_BYTES = 469500
    const val EXPECTED_PAYLOAD_SHA256 =
        "5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A"

    const val DEFAULT_IM_PID = 158
    const val MIN_IM_PID = 10
    const val MAX_IM_PID = 2000
    const val MAX_ADDON_SLOTS = 31

    const val LIBC_SVC_OFF = 0x00024F78L
    const val LIBDL_DLOPEN_OFF = 0x00000BC9L
    const val LIBDL_DLERROR_OFF = 0x00000E05L

    const val MMAP_ALLOC_UPPER_BOUND = 0xBF000000L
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
    private val CHMOD_RC_ZERO_REGEX = Regex("(?:^|\\s)RC_0\\s*$")
    private val MEM_WRITER_RC_ZERO_REGEX = Regex("(?:^|\\s)WR_0\\s*$")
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
        if (remotePath.contains("..")) {
            throw M3ValidationException(
                "INVALID_TMPBT_PATH",
                "Rejected remote path containing '..': '$remotePath'",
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
            val actual = sha256HexUpper(data)
            if (!actual.equals(expectedSha256Hex.trim(), ignoreCase = true)) {
                throw M3ValidationException(
                    "PAYLOAD_SHA256_MISMATCH",
                    "Payload SHA-256 mismatch: expected=${expectedSha256Hex.trim().uppercase(Locale.ROOT)}, actual=$actual",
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

    fun parseMapRxBase(mapsText: String, suffix: String): Long? {
        for (rawLine in LINE_SPLIT_REGEX.split(mapsText)) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split(WHITESPACE_REGEX)
            if (parts.size >= 6 && parts.last().endsWith(suffix) && parts[1] == "r-xp") {
                val dash = parts[0].indexOf('-')
                if (dash > 0) {
                    return parts[0].substring(0, dash).toLongOrNull(16)
                }
            }
        }
        return null
    }

    fun findMissingImLibs(mapsText: String): List<String> =
        REQUIRED_IM_LIBS.filter { parseMapRxBase(mapsText, it) == null }

    fun verifyImPid(
        pidofOutput: String,
        commOutput: String,
        exeReadlinkOutput: String,
    ): VerifiedPid {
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

    fun parseSyscallResult(text: String): Long {
        val rcMatch = SVC_RC_REGEX.find(text)
        val scalarMatch = SVC_SCALAR_REGEX.find(text)
        val rc = rcMatch?.groupValues?.get(1)?.toIntOrNull()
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

    fun validateMmap2AllocBase(addr: Long): Long {
        if (addr == 0L || (addr and 0xFFFL) != 0L || addr >= MMAP_ALLOC_UPPER_BOUND) {
            throw M3ValidationException(
                "INVALID_MMAP2_ADDR",
                "Remote mmap2 returned invalid address: 0x${addr.toString(16)}",
            )
        }
        return addr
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

    fun readUint16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    fun readUint32Le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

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
}