package com.example.myapplication

import com.example.myapplication.camera.M3State
import com.example.myapplication.camera.M3Validation
import com.example.myapplication.camera.M3PayloadRegistry
import com.example.myapplication.camera.M3ValidationException
import com.example.myapplication.camera.TmpbtMountAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class M3ValidationTest {

    private fun assertValidationError(expectedCode: String, block: () -> Unit) {
        try {
            block()
            fail("Expected M3ValidationException($expectedCode)")
        } catch (e: M3ValidationException) {
            assertEquals("Unexpected error code for: ${e.message}", expectedCode, e.code)
        }
    }

    private fun makeValidArm32So(size: Int = M3Validation.MIN_SO_BYTES): ByteArray {
        val buf = ByteArray(size)
        buf[0] = 0x7F
        buf[1] = 'E'.code.toByte()
        buf[2] = 'L'.code.toByte()
        buf[3] = 'F'.code.toByte()
        buf[4] = 1 // ELF32
        buf[5] = 1 // little-endian
        buf[16] = 3 // ET_DYN
        buf[17] = 0
        buf[18] = 40 // EM_ARM
        buf[19] = 0
        return buf
    }

    private fun makeLeU32Pair(first: Long, second: Long): ByteArray {
        val b = ByteArray(8)
        for (i in 0..3) {
            b[i] = ((first ushr (i * 8)) and 0xFFL).toByte()
            b[4 + i] = ((second ushr (i * 8)) and 0xFFL).toByte()
        }
        return b
    }

    @Test
    fun m3StateContainsAll19DesignStates() {
        val expected = listOf(
            "IDLE",
            "AWAITING_CONFIRMATION",
            "VALIDATING_LOCAL_SO",
            "PREPARING_TMPBT",
            "LOADING_KERNEL_MODULE",
            "VERIFYING_TARGET_PROCESS",
            "UPLOADING_HELPERS",
            "UPLOADING_PAYLOAD",
            "ALLOCATING_STUB_PAGE",
            "WRITING_STUB",
            "FLUSHING_ICACHE",
            "CALLING_DLOPEN",
            "VERIFYING_HANDLE",
            "CLEANING_STUB_PAGE",
            "READING_LOG",
            "M3_LOADED",
            "FAILED",
            "POISONED_REBOOT_REQUIRED",
            "CANCELLED",
        )
        assertEquals(expected, M3State.entries.map { it.name })
    }

    @Test
    fun validateTmpbtPathAcceptsSafePathsAndRejectsUnsafe() {
        M3Validation.validateTmpbtPath("/tmp_bt/addon_ram.so")
        M3Validation.validateTmpbtPath("/tmp_bt/sdk_show_hex")
        M3Validation.validateTmpbtPath("/tmp_bt/addon_ram_31.so")

        val badPaths = listOf(
            "/tmp/addon_ram.so",
            "/tmp_bt/",
            "/tmp_bt/sub/file.so",
            "/tmp_bt/..passwd",
            "/tmp_bt/../etc/passwd",
            "/tmp_bt/a;rm",
            "/tmp_bt/a b",
            "/tmp_bt/file\n",
        )
        for (p in badPaths) {
            assertValidationError("INVALID_TMPBT_PATH") { M3Validation.validateTmpbtPath(p) }
        }
    }

    @Test
    fun validateTmpbtDataEnforcesBounds() {
        M3Validation.validateTmpbtData(ByteArray(1))
        M3Validation.validateTmpbtData(ByteArray(M3Validation.MAX_TMPBT_UPLOAD_BYTES))

        assertValidationError("EMPTY_TMPBT_DATA") { M3Validation.validateTmpbtData(ByteArray(0)) }
        assertValidationError("TMPBT_DATA_TOO_LARGE") {
            M3Validation.validateTmpbtData(ByteArray(M3Validation.MAX_TMPBT_UPLOAD_BYTES + 1))
        }
    }

    @Test
    fun validateArm32SharedElfValidatesHeaderSizeAndSha256() {
        val valid = makeValidArm32So()
        val goodSha = M3Validation.sha256HexUpper(valid)
        M3Validation.validateArm32SharedElf(valid, valid.size, goodSha.lowercase())

        assertValidationError("SO_SIZE_OUT_OF_RANGE") {
            M3Validation.validateArm32SharedElf(makeValidArm32So(M3Validation.MIN_SO_BYTES - 1))
        }
        assertValidationError("SO_SIZE_OUT_OF_RANGE") {
            M3Validation.validateArm32SharedElf(makeValidArm32So(M3Validation.MAX_SO_BYTES + 1))
        }

        val badMagic = makeValidArm32So().apply { this[0] = 0x00 }
        assertValidationError("INVALID_ELF_MAGIC") { M3Validation.validateArm32SharedElf(badMagic) }

        val elf64 = makeValidArm32So().apply { this[4] = 2 }
        assertValidationError("INVALID_ELF_CLASS_OR_ENDIAN") { M3Validation.validateArm32SharedElf(elf64) }

        val bigEndian = makeValidArm32So().apply { this[5] = 2 }
        assertValidationError("INVALID_ELF_CLASS_OR_ENDIAN") { M3Validation.validateArm32SharedElf(bigEndian) }

        val etExec = makeValidArm32So().apply { this[16] = 2 }
        assertValidationError("INVALID_ELF_TYPE_OR_MACHINE") { M3Validation.validateArm32SharedElf(etExec) }

        val etRelKo = makeValidArm32So().apply { this[16] = 1 }
        assertValidationError("INVALID_ELF_TYPE_OR_MACHINE") { M3Validation.validateArm32SharedElf(etRelKo) }

        val aarch64 = makeValidArm32So().apply { this[18] = 183.toByte() }
        assertValidationError("INVALID_ELF_TYPE_OR_MACHINE") { M3Validation.validateArm32SharedElf(aarch64) }

        assertValidationError("PAYLOAD_SIZE_MISMATCH") {
            M3Validation.validateArm32SharedElf(valid, expectedSizeBytes = valid.size + 1)
        }
        assertValidationError("PAYLOAD_SHA256_MISMATCH") {
            M3Validation.validateArm32SharedElf(valid, expectedSha256Hex = "0".repeat(64))
        }
    }

    @Test
    fun tmpbtNeedKbMatchesUpstreamFormula() {
        assertEquals(1486, M3Validation.tmpbtNeedKb(469500))
        assertEquals(1486, M3Validation.tmpbtNeedKb(469852))
        assertEquals(1028, M3Validation.tmpbtNeedKb(1))
        assertValidationError("INVALID_NEED_BYTES") { M3Validation.tmpbtNeedKb(0) }
        assertValidationError("INVALID_NEED_BYTES") { M3Validation.tmpbtNeedKb(-1) }
    }

    @Test
    fun classifyAndVerifyTmpbtMountProtectsFlash() {
        val tmpfsLine = "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=16384k 0 0"
        assertEquals(TmpbtMountAction.REMOUNT_16M, M3Validation.classifyTmpbtMount(tmpfsLine))
        assertEquals(TmpbtMountAction.MOUNT_TMPFS_16M_IF_DIR_EXISTS, M3Validation.classifyTmpbtMount(""))
        assertValidationError("TMPBT_NOT_TMPFS") {
            M3Validation.classifyTmpbtMount("/dev/mmcblk0p1 /tmp_bt ext4 rw 0 0")
        }

        val dfOk = """
            Filesystem           1K-blocks      Used Available Use% Mounted on
            none                     16384        12     16372   0% /tmp_bt
        """.trimIndent()
        assertEquals(16372, M3Validation.verifyTmpbtReady(tmpfsLine, dfOk, 469500))

        val dfLow = """
            Filesystem           1K-blocks      Used Available Use% Mounted on
            none                      1024         0      1024   0% /tmp_bt
        """.trimIndent()
        assertValidationError("TMPBT_INSUFFICIENT_SPACE") {
            M3Validation.verifyTmpbtReady(tmpfsLine, dfLow, 469500)
        }
        assertValidationError("TMPBT_DF_UNPARSEABLE") {
            M3Validation.verifyTmpbtReady(tmpfsLine, "bad output", 469500)
        }
        assertValidationError("TMPBT_NOT_TMPFS") {
            M3Validation.verifyTmpbtReady("", dfOk, 469500)
        }
    }

    @Test
    fun verifyImPidValidatesDefaultShiftedAndInvalidInputs() {
        val def = M3Validation.verifyImPid("158\n", "im.elf\n", "/usr/bin/im.elf\n")
        assertEquals(158, def.pid)
        assertTrue(def.isDefaultPid)

        val shifted = M3Validation.verifyImPid("164", "im.elf", "")
        assertEquals(164, shifted.pid)
        assertFalse(shifted.isDefaultPid)

        assertValidationError("INVALID_IM_PID_COUNT") { M3Validation.verifyImPid("158 159", "im.elf", "") }
        assertValidationError("INVALID_IM_PID_COUNT") { M3Validation.verifyImPid("", "im.elf", "") }
        assertValidationError("INVALID_IM_COMM") { M3Validation.verifyImPid("158", "other", "") }
        assertValidationError("IM_PID_OUT_OF_RANGE") { M3Validation.verifyImPid("9", "im.elf", "") }
        assertValidationError("IM_PID_OUT_OF_RANGE") { M3Validation.verifyImPid("2001", "im.elf", "") }
        assertValidationError("INVALID_IM_EXE") { M3Validation.verifyImPid("158", "im.elf", "/tmp/im.elf_fake") }
    }

    @Test
    fun parseMapRxBaseAndFindMissingLibsWorkCorrectly() {
        val maps = """
            042b8000-043c1000 r-xp 00000000 b3:01 1 /lib/libc-2.11.2.so
            043c1000-043d0000 rw-p 00109000 b3:01 1 /lib/libc-2.11.2.so
            040e7000-040ea000 r-xp 00000000 b3:01 2 /lib/libdl-2.11.2.so
            10000000-10100000 r-xp 00000000 b3:01 3 /usr/lib/libObj.so
            11000000-11100000 r-xp 00000000 b3:01 4 /usr/lib/viewUnified2.so
            12000000-12100000 r-xp 00000000 b3:01 5 /usr/lib/libBizFw.so
            13000000-13100000 r-xp 00000000 b3:01 6 /usr/lib/libInfraFsys.so
        """.trimIndent()

        assertEquals(0x042B8000L, M3Validation.parseMapRxBase(maps, "/libc-2.11.2.so"))
        assertEquals(0x040E7000L, M3Validation.parseMapRxBase(maps, "/libdl-2.11.2.so"))
        assertTrue(M3Validation.findMissingImLibs(maps).isEmpty())
        assertNull(M3Validation.parseMapRxBase("043c1000-043d0000 rw-p 00109000 b3:01 1 /lib/libc-2.11.2.so", "/libc-2.11.2.so"))

        val missing = M3Validation.findMissingImLibs("042b8000-043c1000 r-xp 00000000 b3:01 1 /lib/libc-2.11.2.so")
        assertEquals(5, missing.size)
        assertTrue(missing.contains("/libInfraFsys.so"))
    }

    @Test
    fun selectAddonSlotRespectsMonotonicSlotsAndExhaustion() {
        assertEquals("/tmp_bt/addon_ram.so", M3Validation.selectAddonSlot(""))

        val slot1And20 = """
            b0000000-b0073000 r-xp 00000000 00:0f 1 /tmp_bt/addon_ram.so (deleted)
            b0100000-b0173000 r-xp 00000000 00:0f 2 /tmp_bt/addon_ram_20.so
        """.trimIndent()
        assertEquals("/tmp_bt/addon_ram_2.so", M3Validation.selectAddonSlot(slot1And20))

        val all31 = (1..31).joinToString("\n") { idx ->
            val path = if (idx == 1) "/tmp_bt/addon_ram.so" else "/tmp_bt/addon_ram_$idx.so"
            "b0000000-b0073000 r-xp 00000000 00:0f $idx $path"
        }
        assertValidationError("ADDON_SLOTS_EXHAUSTED") { M3Validation.selectAddonSlot(all31) }
    }

    @Test
    fun parseSyscallResultAndValidateMmap2AddrCoverBoundaryCases() {
        val addr = M3Validation.parseSyscallResult("15b00000\nSVC_RC_0\n")
        assertEquals(0x15B00000L, addr)
        assertEquals(0x15B00000L, M3Validation.validateMmap2AllocBase(addr))
        assertEquals(0L, M3Validation.parseSyscallResult("00000000\r\nSVC_RC_0\r\n"))

        assertValidationError("INVALID_MMAP2_ADDR") { M3Validation.validateMmap2AllocBase(0L) }
        assertValidationError("INVALID_MMAP2_ADDR") { M3Validation.validateMmap2AllocBase(0x15B00004L) }
        assertValidationError("INVALID_MMAP2_ADDR") { M3Validation.validateMmap2AllocBase(0xBF000000L) }
        assertValidationError("INVALID_MMAP2_ADDR") { M3Validation.validateMmap2AllocBase(0xFFFFF000L) }

        assertValidationError("REMOTE_SYSCALL_FAILED") { M3Validation.parseSyscallResult("15b00000\nSVC_RC_21\n") }
        assertValidationError("REMOTE_SYSCALL_FAILED") { M3Validation.parseSyscallResult("15b00000\nSVC_RC_01\n") }
        assertValidationError("REMOTE_SYSCALL_FAILED") { M3Validation.parseSyscallResult("") }
        assertValidationError("REMOTE_SYSCALL_ERRNO") { M3Validation.parseSyscallResult("fffffff4\nSVC_RC_0\n") }
        assertValidationError("REMOTE_SYSCALL_ERRNO") { M3Validation.parseSyscallResult("fffff001\nSVC_RC_0\n") }
    }

    @Test
    fun parseDlopenResultChecksMarkerLengthAndNullHandle() {
        val ok = M3Validation.parseDlopenResult("DL_RC_0\n", makeLeU32Pair(0x12345678L, 0L))
        assertNotNull(ok)
        assertEquals(0x12345678L, ok.handle)
        assertEquals(0L, ok.dlerrorPtr)

        assertValidationError("REMOTE_DLOPEN_FAILED") {
            M3Validation.parseDlopenResult("DL_RC_25\n", makeLeU32Pair(0x12345678L, 0L))
        }
        assertValidationError("REMOTE_DLOPEN_FAILED") {
            M3Validation.parseDlopenResult("DL_RC_01\n", makeLeU32Pair(0x12345678L, 0L))
        }
        assertValidationError("INVALID_DLOPEN_RESULT_SIZE") {
            M3Validation.parseDlopenResult("DL_RC_0\n", ByteArray(4))
        }
        assertValidationError("DLOPEN_RETURNED_NULL") {
            M3Validation.parseDlopenResult("DL_RC_0\n", makeLeU32Pair(0L, 0x87654321L))
        }
    }

    @Test
    fun md5ChmodAndMemWriterMarkersAreStrict() {
        val md5 = M3Validation.md5HexLower("abc".toByteArray())
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5)
        assertTrue(M3Validation.parseMd5SumMatches("$md5  /tmp_bt/addon_ram.so\n", md5, "/tmp_bt/addon_ram.so"))
        assertFalse(M3Validation.parseMd5SumMatches("$md5  /tmp_bt/addon_ram_2.so\n", md5, "/tmp_bt/addon_ram.so"))

        assertTrue(M3Validation.verifyChmodSuccess("RC_0\n"))
        assertFalse(M3Validation.verifyChmodSuccess("RC_1\n"))
        assertFalse(M3Validation.verifyChmodSuccess("RC_01\n"))

        assertTrue(M3Validation.verifyMemWriterSuccess("WR_0\n"))
        assertFalse(M3Validation.verifyMemWriterSuccess("WR_7\n"))
        assertFalse(M3Validation.verifyMemWriterSuccess("WR_01\n"))
    }

    @Test
    fun dfUnavailableDetectsMissingAppletOnly() {
        org.junit.Assert.assertTrue(M3Validation.isDfUnavailable("df: applet not found"))
        org.junit.Assert.assertTrue(M3Validation.isDfUnavailable("sh: df: not found\ndf: applet not found\n"))
        org.junit.Assert.assertFalse(M3Validation.isDfUnavailable(""))
        org.junit.Assert.assertFalse(M3Validation.isDfUnavailable("Filesystem 1K-blocks Used Available\nnone 16384 ???"))
        org.junit.Assert.assertFalse(M3Validation.isDfUnavailable("sh: df: not found\nFilesystem 1K-blocks"))
    }

    @Test
    fun verifyTmpfsMountAndCapacityGuardsFlashAndSize() {
        val ok = M3Validation.verifyTmpfsMountAndCapacity(
            "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=16384k 0 0",
            M3PayloadRegistry.resolve(M3PayloadRegistry.DEFAULT_PAYLOAD_ID).flavor.sizeBytes,
        )
        org.junit.Assert.assertEquals(16384, ok)

        val noSize = M3Validation.verifyTmpfsMountAndCapacity(
            "none /tmp_bt tmpfs rw,relatime 0 0",
            M3PayloadRegistry.resolve(M3PayloadRegistry.DEFAULT_PAYLOAD_ID).flavor.sizeBytes,
        )
        org.junit.Assert.assertNull(noSize)

        var tooSmall = false
        try {
            M3Validation.verifyTmpfsMountAndCapacity(
                "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0",
                M3PayloadRegistry.resolve(M3PayloadRegistry.DEFAULT_PAYLOAD_ID).flavor.sizeBytes,
            )
        } catch (e: com.example.myapplication.camera.M3ValidationException) {
            tooSmall = e.code == "TMPBT_INSUFFICIENT_SPACE"
        }
        org.junit.Assert.assertTrue("Expected TMPBT_INSUFFICIENT_SPACE for 1024k tmpfs", tooSmall)

        var notTmpfs = false
        try {
            M3Validation.verifyTmpfsMountAndCapacity(
                "/dev/mmcblk0p1 /tmp_bt ext4 rw 0 0",
                M3PayloadRegistry.resolve(M3PayloadRegistry.DEFAULT_PAYLOAD_ID).flavor.sizeBytes,
            )
        } catch (e: com.example.myapplication.camera.M3ValidationException) {
            notTmpfs = e.code == "TMPBT_NOT_TMPFS"
        }
        org.junit.Assert.assertTrue("Expected TMPBT_NOT_TMPFS for ext4", notTmpfs)
    }
}