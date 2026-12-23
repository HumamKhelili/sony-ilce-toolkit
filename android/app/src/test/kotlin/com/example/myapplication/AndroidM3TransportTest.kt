/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Offline JVM tests for PR 4: runtime template assets, show_hex parser,
 * wire-level FileControl identity, and M2->M3 Senser sequence continuity.
 */
package com.example.myapplication

import com.example.myapplication.camera.AndroidM3ElfTemplateProvider
import com.example.myapplication.camera.M1UsbDeviceInfo
import com.example.myapplication.camera.M2Gateway
import com.example.myapplication.camera.M2SessionManager
import com.example.myapplication.camera.M3TransportFactory
import com.example.myapplication.camera.M3Validation
import com.example.myapplication.camera.M3ValidationException
import com.example.myapplication.camera.ProtocolM3Transport
import com.example.myapplication.camera.SenserEndpointInfo
import com.example.myapplication.camera.SenserEndpointSelection
import com.example.myapplication.camera.SenserFileTransfer
import com.example.myapplication.camera.SenserModeTransport
import com.example.myapplication.camera.SenserSequenceStore
import com.example.myapplication.camera.SenserServiceModeProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class AndroidM3TransportTest {

    private data class VectorEntry(val size: Int, val sha256: String, val hex: String)

    private fun loadGoldenVectors(): Map<String, VectorEntry> {
        val text = javaClass.classLoader
            ?.getResourceAsStream("m3_golden_vectors.json")
            ?.bufferedReader(StandardCharsets.UTF_8)
            ?.use { it.readText() }
            ?: throw AssertionError("m3_golden_vectors.json not found on test classpath")
        val names = listOf(
            "show_hex_pid158",
            "mem_writer_pid158",
            "remote_svc_mmap2_pid158",
            "remote_svc_cacheflush_pid158",
            "remote_svc_munmap_pid158",
            "dlopen_stub_slot1",
            "remote_dlopen_pid158",
            "senser_write_mod0_len20",
            "senser_write_mod2_len22",
        )
        val out = mutableMapOf<String, VectorEntry>()
        for (name in names) {
            val blockMatch = Regex("\"$name\"\\s*:\\s*\\{(.*?)\\n\\s{4}\\}", RegexOption.DOT_MATCHES_ALL)
                .find(text)
                ?: throw AssertionError("Vector block not found for $name")
            val body = blockMatch.groupValues[1]
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(body)!!.groupValues[1].toInt()
            val sha = Regex("\"sha256\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1].uppercase()
            val hex = Regex("\"hex\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1].replace("\\s+".toRegex(), "")
            out[name] = VectorEntry(size, sha, hex)
        }
        return out
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02X".format(it) }

    private fun resolveAssetsRoot(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("android/app/src/main/assets"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("Could not locate assets dir in ${candidates.map { it.absolutePath }}")
    }

    private class FakeSenserTransport(
        private val fileControlResponse: () -> Int = { 1 },
        private val onShell: (String) -> String = { cmd ->
            if (cmd == "echo PING") "PING" else ""
        },
    ) : SenserModeTransport {
        override val vendorId: Int = SenserServiceModeProtocol.SONY_VID
        override val productId: Int = SenserServiceModeProtocol.SENSER_PID
        override val endpoints = SenserEndpointSelection(
            configurationId = 1,
            interfaceId = 0,
            alternateSetting = 0,
            ep0In = SenserEndpointInfo(0x81, "IN", 512),
            ep0Out = SenserEndpointInfo(0x02, "OUT", 512),
            ep1In = SenserEndpointInfo(0x83, "IN", 512),
            ep1Out = SenserEndpointInfo(0x04, "OUT", 512),
        )

        val capturedCommandWrites = mutableListOf<ByteArray>()
        val capturedShellCommands = mutableListOf<String>()
        var releaseCount = 0

        private val cmdInQueue = ArrayDeque<Byte>()
        private val termOutBuf = StringBuilder()
        private val termInQueue = ArrayDeque<Byte>()
        private var authRound = 0
        private var expectedDigest = ByteArray(0)

        private fun enqueueAuthResponse(ret: Int, payload: ByteArray = ByteArray(512)) {
            val out = ByteArray(SenserServiceModeProtocol.AUTH_PACKET_SIZE)
            val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                .putShort((ret.inv() and 0xFFFF).toShort())
                .putShort(0.toShort())
                .array()
            System.arraycopy(hdr, 0, out, 0, 4)
            System.arraycopy(payload, 0, out, 4, payload.size.coerceAtMost(512))
            enqueueCmdBytes(out)
        }

        private fun enqueueCmdBytes(bytes: ByteArray) {
            bytes.forEach { cmdInQueue.addLast(it) }
        }

        private fun enqueueTermBytes(text: String) {
            text.toByteArray(StandardCharsets.UTF_8).forEach { termInQueue.addLast(it) }
        }

        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeoutMs: Int,
        ): Int = 0

        override fun bulkWriteCommand(data: ByteArray, length: Int, timeoutMs: Int): Int {
            val frame = data.copyOf(length)
            if (frame.size == SenserServiceModeProtocol.AUTH_PACKET_SIZE) {
                val (cmd, payload) = SenserServiceModeProtocol.unpackAuthPacket(frame)
                when (cmd) {
                    1 -> {
                        val ch = ByteArray(512) { j -> ((j + authRound * 17) and 0xFF).toByte() }
                        expectedDigest = SenserServiceModeProtocol.computeAuthDigest(authRound, ch, 2)
                        enqueueAuthResponse(2, ch)
                    }
                    3 -> {
                        val ok = (payload[0].toInt() and 0xFF) == 1 &&
                            payload.copyOfRange(1, 1 + expectedDigest.size).contentEquals(expectedDigest)
                        authRound++
                        enqueueAuthResponse(if (ok) 4 else 99)
                    }
                    5 -> enqueueAuthResponse(6, byteArrayOf(1))
                    else -> throw AssertionError("Unexpected AuthPacket cmd=$cmd")
                }
                return length
            }

            capturedCommandWrites.add(frame)
            val hdr = SenserServiceModeProtocol.unpackSenserHeader(frame)
            val cat = if (frame.size >= 16) {
                ByteBuffer.wrap(frame, 12, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            } else {
                -1
            }
            val cmd = if (frame.size >= 16) {
                ByteBuffer.wrap(frame, 14, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            } else {
                -1
            }
            val replyPayload: ByteArray
            val replyCode: Int
            when {
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_PRODUCT_INFO && cat == 0 && cmd == 0x00F1 -> {
                    replyPayload = ByteArray(0)
                    replyCode = 1
                }
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_ADJUST_CONTROL && cat == 0x0601 && cmd == 0x001F -> {
                    replyPayload = ByteArray(0)
                    replyCode = 0
                }
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_PRODUCT_INFO && cat == 1 && cmd == 1 -> {
                    val model = "ILCE-7RM3".toByteArray(StandardCharsets.US_ASCII)
                    val bb = ByteBuffer.allocate(9 + model.size).order(ByteOrder.LITTLE_ENDIAN)
                    bb.putInt(0) // plistSize
                    bb.putInt(0)
                    bb.put(model.size.toByte())
                    bb.put(model)
                    replyPayload = bb.array()
                    replyCode = 1
                }
                else -> {
                    replyPayload = ByteArray(0)
                    replyCode = fileControlResponse()
                }
            }
            val replyHdr = ByteBuffer.allocate(SenserServiceModeProtocol.SENSER_HEADER_SIZE)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(replyPayload.size)
                .putShort(hdr.pFunc.toShort())
                .putShort(hdr.sequence.toShort())
                .put(0)
                .put(0)
                .put(0)
                .put(replyCode.toByte())
                .array()
            enqueueCmdBytes(replyHdr)
            enqueueCmdBytes(replyPayload)
            return length
        }

        override fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            val n = minOf(length, cmdInQueue.size)
            for (i in 0 until n) buffer[i] = cmdInQueue.removeFirst()
            return n
        }

        override fun clearHaltCommandOut(timeoutMs: Int) {}
        override fun clearHaltCommandIn(timeoutMs: Int) {}

        override fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int {
            termOutBuf.append(String(data, 0, length, StandardCharsets.UTF_8))
            while (true) {
                val nl = termOutBuf.indexOf('\n')
                if (nl < 0) break
                val line = termOutBuf.substring(0, nl)
                termOutBuf.delete(0, nl + 1)
                val m = Regex("""echo "__A7B_""([0-9a-f]{12})__";\s*(.*?);\s*echo "__A7E_""\1__"""").find(line)
                    ?: throw AssertionError("Unexpected terminal wire line: $line")
                val tok = m.groupValues[1]
                val cmd = m.groupValues[2]
                capturedShellCommands.add(cmd)
                val body = onShell(cmd)
                enqueueTermBytes("__A7B_${tok}__\n$body\n__A7E_${tok}__\n")
            }
            return length
        }

        override fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            val n = minOf(length, termInQueue.size)
            for (i in 0 until n) buffer[i] = termInQueue.removeFirst()
            return n
        }

        override fun clearHaltTerminalOut(timeoutMs: Int) {}
        override fun isConnected(): Boolean = true
        override fun release() {
            releaseCount++
        }
    }

    private class FakeM2Gateway(
        var connHandle: Any?,
        private val transportProvider: () -> FakeSenserTransport,
    ) : M2Gateway {
        override fun getActiveDevice() = M1UsbDeviceInfo(
            deviceId = 7,
            deviceName = "/dev/bus/usb/001/007",
            vendorId = SenserServiceModeProtocol.SONY_VID,
            productId = SenserServiceModeProtocol.SENSER_PID,
        )

        override fun getActiveConnectionHandle(): Any? = connHandle
        override fun hasPermission(deviceId: Int): Boolean = true
        override fun openTransport(deviceId: Int): SenserModeTransport = transportProvider()
    }

    @Test
    fun all7RuntimeTemplateAssetsMatchGoldenVectorsByteForByte() {
        val vectors = loadGoldenVectors()
        val assetsRoot = resolveAssetsRoot()
        val provider = AndroidM3ElfTemplateProvider { path -> File(assetsRoot, path).inputStream() }

        assertEquals(7, AndroidM3ElfTemplateProvider.ALLOWED_TEMPLATE_NAMES.size)
        for (name in AndroidM3ElfTemplateProvider.ALLOWED_TEMPLATE_NAMES) {
            val entry = vectors.getValue(name)
            val bytes = provider.template(name)
            assertEquals("size mismatch for $name", entry.size, bytes.size)
            assertEquals("sha256 mismatch for $name", entry.sha256, sha256Hex(bytes))
            assertArrayEquals("bytes mismatch for $name", hexToBytes(entry.hex), bytes)

            // Defensive copy check
            val origFirst = bytes[0]
            bytes[0] = (origFirst.toInt() xor 0xFF).toByte()
            assertEquals(origFirst, provider.template(name)[0])
        }

        for (bad in listOf("../secret", "dlopen_stub_slot2", "show_hex_pid158.bin")) {
            try {
                provider.template(bad)
                fail("Expected IllegalArgumentException for disallowed template '$bad'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun parseShowHexOutputValidatesStrictly() {
        assertArrayEquals(
            byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            ProtocolM3Transport.parseShowHexOutput("de ad\nBEef\r\t", 0x15B00200L, 4),
        )

        try {
            ProtocolM3Transport.parseShowHexOutput("deadbe", 0x15B00200L, 4)
            fail("Expected SHORT_MEMORY_READ")
        } catch (e: M3ValidationException) {
            assertEquals("SHORT_MEMORY_READ", e.code)
        }

        try {
            ProtocolM3Transport.parseShowHexOutput("deadbeef00", 0x15B00200L, 4)
            fail("Expected SHORT_MEMORY_READ for extra bytes")
        } catch (e: M3ValidationException) {
            assertEquals("SHORT_MEMORY_READ", e.code)
        }

        try {
            ProtocolM3Transport.parseShowHexOutput("deadbeez", 0x15B00200L, 4)
            fail("Expected INVALID_MEMORY_HEX")
        } catch (e: M3ValidationException) {
            assertEquals("INVALID_MEMORY_HEX", e.code)
        }
    }

    @Test
    fun readMemoryFormatsCommandAndRejectsUnsafeInputs() {
        val fakeRaw = FakeSenserTransport(
            onShell = { cmd ->
                if (cmd == "/tmp_bt/sdk_show_hex 0x15b00200 8") "0102030405060708" else ""
            },
        )
        val store = SenserSequenceStore()
        val gateway = FakeM2Gateway(Any()) { fakeRaw }
        var now = 1_000L
        val factory = M3TransportFactory(
            gateway = gateway,
            sequenceStore = store,
            sleeper = {},
            clockMs = { now++ },
            tokenHexGenerator = { "001122334455" },
        )
        val m3 = factory.open()
        val out = m3.readMemory("/tmp_bt/sdk_show_hex", 0x15B00200L, 8)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), out)
        assertEquals(listOf("/tmp_bt/sdk_show_hex 0x15b00200 8"), fakeRaw.capturedShellCommands)

        for (badPath in listOf("/data/show_hex", "/tmp_bt/bad;id", "/tmp_bt/../x", "/tmp_bt/")) {
            try {
                m3.readMemory(badPath, 0x15B00200L, 8)
                fail("Expected IllegalArgumentException for path '$badPath'")
            } catch (_: IllegalArgumentException) {
            }
        }
        for (badLen in listOf(0, 257)) {
            try {
                m3.readMemory("/tmp_bt/sdk_show_hex", 0x15B00200L, badLen)
                fail("Expected IllegalArgumentException for length $badLen")
            } catch (_: IllegalArgumentException) {
            }
        }
        for (badAddr in listOf(-1L, 0x1_0000_0000L)) {
            try {
                m3.readMemory("/tmp_bt/sdk_show_hex", badAddr, 4)
                fail("Expected IllegalArgumentException for addr $badAddr")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun wireLevelFileControlMatchesGoldenVectorsWithoutDoubleHeader() {
        val vectors = loadGoldenVectors()
        val golden0 = hexToBytes(vectors.getValue("senser_write_mod0_len20").hex)
        val golden2 = hexToBytes(vectors.getValue("senser_write_mod2_len22").hex)

        val fakeRaw = FakeSenserTransport()
        val store = SenserSequenceStore()
        val gateway = FakeM2Gateway(Any()) { fakeRaw }
        val m3 = M3TransportFactory(gateway, store, sleeper = {}).open()

        // Reconstruct (path, data) from each golden vector and send frame.payload through ProtocolM3Transport.
        for ((expectedWire, expectedSeq) in listOf(golden0 to 1, golden2 to 2)) {
            val fnSize = M3Validation.readUint16Le(expectedWire, 14)
            val path = String(expectedWire.copyOfRange(16, 16 + fnSize), StandardCharsets.ISO_8859_1)
                .trimEnd('\u0000')
            val data = expectedWire.copyOfRange(16 + fnSize, expectedWire.size)
            val frame = SenserFileTransfer.buildWriteFrame(path, data, sequence = m3.currentSequence())
            assertEquals(expectedSeq, frame.header.sequence)

            val rc = m3.sendSenserPacket(SenserFileTransfer.SONY_PFUNC_FILE_CONTROL, frame.payload)
            assertEquals(1, rc)
            m3.setSequence(frame.nextSequence)
            assertArrayEquals(expectedWire, fakeRaw.capturedCommandWrites.last())
        }
        assertEquals(3, m3.currentSequence())
    }

    @Test
    fun sequenceContinuityAcrossM2ToM3NonOneReplyNewHandleAndWrap() {
        val store = SenserSequenceStore()
        val conn1 = Any()
        var nextReplyCode = 1
        val rawInstances = mutableListOf<FakeSenserTransport>()
        val gateway = FakeM2Gateway(conn1) {
            FakeSenserTransport(fileControlResponse = { nextReplyCode }).also { rawInstances.add(it) }
        }
        var now = 1_000L

        // 1. Run M2SessionManager (always fresh auth): auth keeps seq=1;
        //    setTerminalEnable(true) sends ProductInfo(0,0x00F1) (1->2) + AdjustControl(0x601,0x001F) (2->3);
        //    verifyEchoPing runs on ep=1; ProductInfo(1,1) bumps ep=0 seq 3 -> 4.
        val m2 = M2SessionManager(
            gateway = gateway,
            sleeper = {},
            clockMs = { now++ },
            tokenHexGenerator = { "001122334455" },
            sequenceStore = store,
        )
        val m2Snap = m2.runM2Probe()
        assertNotEquals("M2_AUTH_FAILED", m2Snap.errorCode)
        assertNotEquals("TERMINAL_ENABLE_FAILED", m2Snap.errorCode)
        assertEquals(4, store.get(conn1))
        assertEquals(1, rawInstances.last().releaseCount)

        // 2. Open M3 on the same connection handle -> resumes at seq 4.
        val factory = M3TransportFactory(gateway, store, sleeper = {}, clockMs = { now++ })
        val m3a = factory.open()
        assertEquals(4, m3a.currentSequence())

        // 3. Camera returns responseCode=0; seq MUST still persist as 5.
        nextReplyCode = 0
        val rc = m3a.sendSenserPacket(SenserFileTransfer.SONY_PFUNC_FILE_CONTROL, byteArrayOf(1, 0, 4, 0, 0x2F, 0, 0, 0))
        assertEquals(0, rc)
        assertEquals(5, m3a.currentSequence())
        assertEquals(5, store.get(conn1))
        m3a.release()
        assertEquals(1, rawInstances.last().releaseCount)

        // 4. Subsequent M3 open on conn1 resumes at seq 5.
        val m3b = factory.open()
        assertEquals(5, m3b.currentSequence())
        m3b.release()

        // 5. Wraparound 0xFFFF -> 0 on conn1.
        store.save(conn1, 0xFFFF)
        val m3Wrap = factory.open()
        assertEquals(0xFFFF, m3Wrap.currentSequence())
        nextReplyCode = 1
        assertEquals(1, m3Wrap.sendSenserPacket(SenserFileTransfer.SONY_PFUNC_FILE_CONTROL, byteArrayOf(1, 0, 4, 0, 0x2F, 0, 0, 0)))
        assertEquals(0, m3Wrap.currentSequence())
        assertEquals(0, store.get(conn1))
        m3Wrap.release()

        // 6. New connection handle resets to 1; explicit reset() resets conn1 to 1.
        val conn2 = Any()
        assertNotEquals(conn1, conn2)
        gateway.connHandle = conn2
        val m3New = factory.open()
        assertEquals(1, m3New.currentSequence())
        m3New.release()

        store.reset()
        assertEquals(1, store.get(conn1))
        assertTrue(rawInstances.all { it.releaseCount == 1 })
    }
}