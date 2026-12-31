package com.example.myapplication

import com.example.myapplication.camera.Arm32ElfBuilder
import com.example.myapplication.camera.M3DeployConfig
import com.example.myapplication.camera.M3DeployResult
import com.example.myapplication.camera.M3ElfTemplateProvider
import com.example.myapplication.camera.M3Orchestrator
import com.example.myapplication.camera.M3PayloadRegistry
import com.example.myapplication.camera.M3State
import com.example.myapplication.camera.M3Transport
import com.example.myapplication.camera.M3Validation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

class M3OrchestratorTest {

    private fun extractStringField(obj: String, key: String): String? {
        val m = Regex("\"$key\"\\s*:\\s*\"([^\"]+)\"").find(obj) ?: return null
        return m.groupValues[1].replace("\\s+".toRegex(), "")
    }

    private fun loadTemplateMap(): Map<String, ByteArray> {
        val stream = javaClass.classLoader?.getResourceAsStream("m3_golden_vectors.json")
            ?: throw AssertionError("m3_golden_vectors.json not found on test classpath")
        val json = stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

        val vectorsKeyIdx = json.indexOf("\"vectors\"")
        require(vectorsKeyIdx >= 0) { "Missing \"vectors\" key in m3_golden_vectors.json" }
        val objStart = json.indexOf('{', vectorsKeyIdx + "\"vectors\"".length)
        require(objStart >= 0) { "Missing '{' for \"vectors\" object in m3_golden_vectors.json" }

        var depth = 0
        var inString = false
        var escaped = false
        var objEnd = -1
        for (i in objStart until json.length) {
            val c = json[i]
            if (escaped) { escaped = false; continue }
            if (c == '\\' && inString) { escaped = true; continue }
            if (c == '"') { inString = !inString; continue }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) { objEnd = i; break }
                }
            }
        }
        require(objEnd >= 0) { "Unterminated \"vectors\" object in m3_golden_vectors.json" }

        val vectorsBody = json.substring(objStart + 1, objEnd)
        val out = LinkedHashMap<String, ByteArray>()
        val keyRegex = Regex("\"([a-z0-9_]+)\"\\s*:\\s*\\{")
        var cursor = 0
        while (cursor < vectorsBody.length) {
            val km = keyRegex.find(vectorsBody, cursor) ?: break
            val name = km.groupValues[1]
            val entryStart = km.range.last
            var d = 0
            var str = false
            var esc = false
            var entryEnd = -1
            for (i in entryStart until vectorsBody.length) {
                val c = vectorsBody[i]
                if (esc) { esc = false; continue }
                if (c == '\\' && str) { esc = true; continue }
                if (c == '"') { str = !str; continue }
                if (!str) {
                    if (c == '{') d++
                    else if (c == '}') {
                        d--
                        if (d == 0) { entryEnd = i; break }
                    }
                }
            }
            if (entryEnd < 0) break
            val hex = extractStringField(vectorsBody.substring(entryStart + 1, entryEnd), "hex")
            if (hex != null) {
                out[name] = ByteArray(hex.length / 2) { i ->
                    hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
            }
            cursor = entryEnd + 1
        }
        return out
    }

    private fun makePayload(): ByteArray {
        val buf = ByteArray(M3Validation.MIN_SO_BYTES)
        buf[0] = 0x7F; buf[1] = 'E'.code.toByte(); buf[2] = 'L'.code.toByte(); buf[3] = 'F'.code.toByte()
        buf[4] = 1; buf[5] = 1; buf[16] = 3; buf[18] = 40
        return buf
    }

    private fun confirmedConfig(): M3DeployConfig = M3DeployConfig(
        expectedSizeBytes = null,
        expectedSha256Hex = null,
        userConfirmedMutations = true,
    )

    private fun providerFromMap(map: Map<String, ByteArray>): M3ElfTemplateProvider =
        object : M3ElfTemplateProvider {
            override fun template(name: String): ByteArray = map.getValue(name)
        }

    private fun readRepoAsset(relativePath: String): ByteArray {
        val candidates = listOf(File("."), File(".."), File("../.."))
        val root = candidates.firstOrNull { File(it, "assets/payloads").isDirectory }
            ?: throw AssertionError("Could not locate repo root with assets/payloads/")
        return File(root, relativePath).readBytes()
    }

    private class FakeTransport(
        private val failOnShellPrefix: String? = null,
        private val throwOnFailPrefix: (() -> Throwable)? = null,
        private val shellOverrides: Map<String, String> = emptyMap(),
        private val dlopenHandle: Long = 0xCAFEBABEL,
        private val dlerrorPtr: Long = 0L,
        private val dlerrorString: String = "",
        private val imPid: String = "158",
        private val imComm: String = "im.elf",
        private val imExe: String = "/usr/bin/im.elf",
        private val libcBase: Long = 0x042b8000L,
        private val libdlBase: Long = 0x040e7000L,
        private val corruptMd5Path: String? = null,
        private val senserResponseCode: Int = 1,
    ) : M3Transport {
        private var seq = 1
        val files = HashMap<String, ByteArray>()
        val shellCommands = ArrayList<String>()
        var releaseCount = 0
        var packetCount = 0

        override fun currentSequence(): Int = seq
        override fun setSequence(nextSequence: Int) { seq = nextSequence and 0xFFFF }

        override fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int {
            packetCount++
            require(pFunc == com.example.myapplication.camera.SenserFileTransfer.SONY_PFUNC_FILE_CONTROL) {
                "Unexpected pFunc: 0x${pFunc.toString(16)}"
            }
            require(payload.size >= 4) { "FileControl payload too short: ${payload.size}" }
            val cmd = M3Validation.readUint16Le(payload, 0)
            val fnSize = M3Validation.readUint16Le(payload, 2)
            require(cmd == com.example.myapplication.camera.SenserFileTransfer.SONY_FILE_CONTROL_WRITE) {
                "Expected SONY_FILE_CONTROL_WRITE (1), got $cmd"
            }
            require(4 + fnSize <= payload.size) { "FileControl filename overflows payload: fnSize=$fnSize size=${payload.size}" }
            val pathBytes = payload.copyOfRange(4, 4 + fnSize)
            val path = String(pathBytes, StandardCharsets.US_ASCII).trimEnd('\u0000')
            if (senserResponseCode == 1) {
                files[path] = payload.copyOfRange(4 + fnSize, payload.size)
            }
            return senserResponseCode
        }

        override fun release() { releaseCount++ }

        override fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray {
            if (dlerrorPtr != 0L && addr == dlerrorPtr) {
                return (dlerrorString + "\u0000").toByteArray(StandardCharsets.US_ASCII)
            }
            val b = ByteArray(8)
            for (i in 0..3) b[i] = ((dlopenHandle ushr (i * 8)) and 0xFFL).toByte()
            for (i in 0..3) b[4 + i] = ((dlerrorPtr ushr (i * 8)) and 0xFFL).toByte()
            return b
        }

        override fun shellCommand(cmd: String, timeoutMs: Long): String {
            shellCommands.add(cmd)
            if (failOnShellPrefix != null && cmd.startsWith(failOnShellPrefix)) {
                throw (throwOnFailPrefix?.invoke()
                    ?: TimeoutException("Service terminal command timed out after ${timeoutMs}ms"))
            }
            for ((prefix, response) in shellOverrides) {
                if (cmd.startsWith(prefix)) return response
            }
            if (cmd.startsWith("if [ -f ")) {
                val path = Regex("^if \\[ -f (\\S+) \\];").find(cmd)?.groupValues?.get(1) ?: return ""
                val existing = files[path] ?: return ""
                return "${M3Validation.md5HexLower(existing)}  $path"
            }
            if (cmd.startsWith("/bin/busybox md5sum ")) {
                val path = cmd.removePrefix("/bin/busybox md5sum ").trim()
                val bytes = files[path] ?: return ""
                val md5 = if (path == corruptMd5Path) "00000000000000000000000000000000" else M3Validation.md5HexLower(bytes)
                return "$md5  $path"
            }
            val libcStart = libcBase.toString(16).padStart(8, '0')
            val libcEnd = (libcBase + 0x109000L).toString(16).padStart(8, '0')
            val libdlStart = libdlBase.toString(16).padStart(8, '0')
            val libdlEnd = (libdlBase + 0x3000L).toString(16).padStart(8, '0')
            return when {
                cmd.contains("/tmp_bt/a7r3_fl4.ko") && cmd.contains("INSMOD_RC_") ->
                    "INSMOD_RC_0\nMOD_OK"
                cmd.contains("chmod") -> "RC_0"
                cmd.contains("wake_lock") -> ""
                cmd.startsWith("rm -f /tmp_bt/addon_quit") -> ""
                cmd.contains("/proc/mounts") -> "none /tmp_bt tmpfs rw 0 0"
                cmd.contains("mount -o remount") -> ""
                cmd.contains("df -k") -> "Filesystem 1K-blocks Used Available Use% Mounted on\nnone 16384 12 16372 1% /tmp_bt"
                cmd.contains("pidof") -> imPid
                cmd.startsWith("cat /proc/") && cmd.endsWith("/comm") -> imComm
                cmd.contains("readlink /proc/") -> imExe
                cmd.startsWith("cat /proc/") && cmd.endsWith("/maps") -> """
                    $libcStart-$libcEnd r-xp 00000000 b3:01 1 /lib/libc-2.11.2.so
                    $libdlStart-$libdlEnd r-xp 00000000 b3:01 2 /lib/libdl-2.11.2.so
                    10000000-10100000 r-xp 00000000 b3:01 3 /usr/lib/libObj.so
                    11000000-11100000 r-xp 00000000 b3:01 4 /usr/lib/viewUnified2.so
                    12000000-12100000 r-xp 00000000 b3:01 5 /usr/lib/libBizFw.so
                    13000000-13100000 r-xp 00000000 b3:01 6 /usr/lib/libInfraFsys.so
                """.trimIndent()
                cmd.startsWith("/tmp_bt/sdk_mmap;") -> "15b00000\nSVC_RC_0"
                cmd.startsWith("/tmp_bt/sdk_cflush;") -> "00000000\nSVC_RC_0"
                cmd.startsWith("/tmp_bt/sdk_dlopen;") -> "DL_RC_0"
                cmd.startsWith("/tmp_bt/sdk_munmap;") -> "00000000\nSVC_RC_0"
                cmd.contains("WR_") -> "WR_0"
                cmd.contains("addon.log") -> "(no log)"
                else -> "OK"
            }
        }
    }

    @Test
    fun confirmationRequiredBlocksBeforeAnyTransportCall() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport()
        val cfg = M3DeployConfig(expectedSizeBytes = null, expectedSha256Hex = null, userConfirmedMutations = false)

        val result = orchestrator.deploy(transport, { makePayload() }, cfg) as M3DeployResult.Failure
        assertEquals(M3State.AWAITING_CONFIRMATION, result.state)
        assertEquals("CONFIRMATION_REQUIRED", result.code)
        assertEquals(M3State.AWAITING_CONFIRMATION, orchestrator.state)
        assertTrue(transport.shellCommands.isEmpty())
        assertEquals(0, transport.packetCount)
        assertEquals(0, transport.releaseCount)
    }

    @Test
    fun happyPathPatchesAllHelpersVerifiesMd5CleansUpAndEndsInLoaded() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val customLibc = 0x05000000L
        val expectedSvc = customLibc + M3Validation.LIBC_SVC_OFF
        val transport = FakeTransport(imPid = "234", libcBase = customLibc, libdlBase = 0x06000000L)

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Loaded
        assertEquals(234, result.pid)
        assertEquals("/tmp_bt/addon_ram.so", result.slotPath)
        assertEquals(M3State.M3_LOADED, orchestrator.state)
        assertFalse(orchestrator.isPoisonedRebootRequired)
        assertEquals(1, transport.releaseCount)
        assertEquals(8, transport.packetCount)
        assertEquals(9, transport.currentSequence())
        assertTrue(result.warnings.any { it.contains("234") })
        assertTrue(transport.shellCommands.any { it.contains("wake_lock") })
        assertTrue(transport.shellCommands.any { it.contains("addon_arm") })

        val munmapIdx = transport.shellCommands.indexOfFirst { it.startsWith("/tmp_bt/sdk_munmap;") }
        val logIdx = transport.shellCommands.indexOfFirst { it.contains("addon.log") }
        assertTrue(munmapIdx in 0 until logIdx)

        val cflushBytes = transport.files.getValue("/tmp_bt/sdk_cflush")
        assertEquals(expectedSvc, M3Validation.readUint32Le(cflushBytes, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_SVC_OFFSET))
        assertEquals(0x15b00000L, M3Validation.readUint32Le(cflushBytes, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET))
        assertEquals(0x15b01000L, M3Validation.readUint32Le(cflushBytes, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + 4))
        assertEquals(0L, M3Validation.readUint32Le(cflushBytes, Arm32ElfBuilder.REMOTE_SVC_CACHEFLUSH_ARG0_OFFSET + 8))

        val munmapBytes = transport.files.getValue("/tmp_bt/sdk_munmap")
        assertEquals(expectedSvc, M3Validation.readUint32Le(munmapBytes, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_SVC_OFFSET))
        assertEquals(0x15b00000L, M3Validation.readUint32Le(munmapBytes, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_ARG0_OFFSET))
        assertEquals(0x10000L, M3Validation.readUint32Le(munmapBytes, Arm32ElfBuilder.REMOTE_SVC_MUNMAP_ARG0_OFFSET + 4))
    }

    @Test
    fun fullWithKernelModuleStagesPinnedKmodAndDefaultLutBeforeLoadingUserspacePayload() {
        val bundle = M3PayloadRegistry.resolve(M3PayloadRegistry.PAYLOAD_ID_V363_FULL)
        val kmodSpec = bundle.releaseSet.kernelModule
            ?: throw AssertionError("v3.6.3 Full release set must pin a kernel module")
        val lutSpec = bundle.releaseSet.lutBundle
            ?: throw AssertionError("v3.6.3 Full release set must pin its default LUT bundle")
        val kmodBytes = readRepoAsset(kmodSpec.assetPath)
        val lutBytes = readRepoAsset(lutSpec.assetPath)

        val config = confirmedConfig().copy(
            includeKernelModule = true,
            kmodBytes = kmodBytes,
            kmodExpectedSizeBytes = kmodSpec.sizeBytes,
            kmodExpectedSha256Hex = kmodSpec.sha256Hex,
            kmodExpectedVermagic = kmodSpec.vermagic,
            looksBytes = lutBytes,
            looksExpectedSizeBytes = lutSpec.sizeBytes,
            looksExpectedSha256Hex = lutSpec.sha256Hex,
        )
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport()

        val result = orchestrator.deploy(transport, { makePayload() }, config) as M3DeployResult.Loaded

        assertEquals(M3State.M3_LOADED, orchestrator.state)
        assertEquals("/tmp_bt/addon_ram.so", result.slotPath)
        assertTrue(transport.files.containsKey("/tmp_bt/a7r3_fl4.ko"))
        assertArrayEquals(kmodBytes, transport.files["/tmp_bt/a7r3_fl4.ko"])
        assertArrayEquals(lutBytes, transport.files["/tmp_bt/a7r3_looks.bin"])
        assertTrue(transport.shellCommands.any {
            it.contains("/tmp_bt/a7r3_fl4.ko") && it.contains("INSMOD_RC_")
        })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun ptraceMmapTimeoutPoisonsStateAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(failOnShellPrefix = "/tmp_bt/sdk_mmap;")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertTrue(result.poisonedRebootRequired)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun ptraceCflushTimeoutPoisonsStateAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(failOnShellPrefix = "/tmp_bt/sdk_cflush;")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertTrue(result.poisonedRebootRequired)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun ptraceDlopenTimeoutPoisonsStateAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(failOnShellPrefix = "/tmp_bt/sdk_dlopen;")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertTrue(result.poisonedRebootRequired)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)

        val second = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, second.state)
        assertEquals("POISONED_REBOOT_REQUIRED", second.code)
    }

    @Test
    fun droppedSvcMarkerOnCflushPoisonsStateAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(shellOverrides = mapOf("/tmp_bt/sdk_cflush;" to "truncated"))

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertEquals("PTRACER_OUTPUT_DROPPED", result.code)
        assertTrue(result.poisonedRebootRequired)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun droppedDlopenMarkerPoisonsStateAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(shellOverrides = mapOf("/tmp_bt/sdk_dlopen;" to ""))

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertEquals("PTRACER_OUTPUT_DROPPED", result.code)
        assertTrue(result.poisonedRebootRequired)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun munmapTimeoutPoisonsEvenAfterValidDlopen() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(failOnShellPrefix = "/tmp_bt/sdk_munmap;")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertEquals("MUNMAP_PTRACER_TIMEOUT", result.code)
        assertTrue(orchestrator.isPoisonedRebootRequired)
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun cancellationDuringDlopenPoisonsAndSkipsMunmap() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(
            failOnShellPrefix = "/tmp_bt/sdk_dlopen;",
            throwOnFailPrefix = { CancellationException("user cancelled") },
        )

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, result.state)
        assertEquals("PTRACER_CANCELLED", result.code)
        assertTrue(result.munmapSkipped)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun nullHandleReadsDlerrorInvokesMunmapAndDoesNotPoison() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(
            dlopenHandle = 0L,
            dlerrorPtr = 0x16000000L,
            dlerrorString = "missing symbol",
        )

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.FAILED, result.state)
        assertEquals(M3State.FAILED, orchestrator.state)
        assertEquals("DLOPEN_RETURNED_NULL", result.code)
        assertEquals("missing symbol", result.dlerrorText)
        assertFalse(result.poisonedRebootRequired)
        assertTrue(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_munmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun md5MismatchAbortsBeforeChmodAndDoesNotPoison() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(corruptMd5Path = "/tmp_bt/addon_ram.so")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.FAILED, result.state)
        assertEquals("MD5_MISMATCH", result.code)
        assertFalse(result.poisonedRebootRequired)
        assertFalse(transport.shellCommands.any { it.startsWith("/tmp_bt/sdk_mmap;") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun badImCommFailsClosed() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(imComm = "other.elf")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.FAILED, result.state)
        assertEquals("INVALID_IM_COMM", result.code)
        assertEquals(0, transport.packetCount)
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun existingMd5MatchSkipsSenserResend() {
        val map = loadTemplateMap()
        val orchestrator = M3Orchestrator(providerFromMap(map))
        val transport = FakeTransport()
        transport.files["/tmp_bt/sdk_show_hex"] = map.getValue("show_hex_pid158")

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Loaded
        assertEquals(M3State.M3_LOADED, orchestrator.state)
        assertEquals(7, transport.packetCount)
        assertTrue(transport.shellCommands.any { it.contains("chmod 700 /tmp_bt/sdk_show_hex") })
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun fileControlNonOneResponseFailsWithoutPoisoning() {
        val orchestrator = M3Orchestrator(providerFromMap(loadTemplateMap()))
        val transport = FakeTransport(senserResponseCode = 0)

        val result = orchestrator.deploy(transport, { makePayload() }, confirmedConfig()) as M3DeployResult.Failure
        assertEquals(M3State.FAILED, result.state)
        assertEquals("FILE_CONTROL_WRITE_FAILED", result.code)
        assertFalse(result.poisonedRebootRequired)
        assertEquals(1, transport.packetCount)
        assertEquals(1, transport.currentSequence())
        assertEquals(1, transport.releaseCount)
    }
}