package com.example.myapplication.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeoutException

class SenserServiceModeProtocolTest {

    companion object {
        private const val TOKEN_HEX = "0123456789ab"

        private val EXPECTED_SHA1_KEY_SHA256 = listOf(
            "91a02111b8734848782a5b344c64c48a38ff4e9bbff0f1a1a86f09019e3e9eae",
            "736909cecc41ce0d5079603de3aa400e009666fcc91b7c0062fb2df8e5c741bb",
            "a32e826a50b69f7040722418881fca44a795b4ddb67aadb3dc38458de7057569"
        )
        private val EXPECTED_SHA256_KEY_SHA256 = listOf(
            "8f2320bd115f0515a2a962ae3e68018b1531d74f3675ee0bf602f359a8903f78",
            "255e23be43f0e29abb1efd531ad946c25cba48c1ac8b81e350449e1172adbd82",
            "5ad14fec28814175188194b89aa254363fd7fe08abf6a6393267c8587c106de3"
        )

        // Computed verbatim from upstream pmca constants.py + crypto.py by the generator script.
        private const val VEC_SYNTH_SHA1_FAULTY = "9cb4387105321ff31bf01e2eafa911208e1ffa82"
        private val VEC_ROUND_SHA1_FAULTY = listOf(
            "51a0e204b4ef83536e323fd0fc3abfa94db41b86",
            "3fdca4ea4285a6617342c344627ab331d6b1428e",
            "68c7e23400bf9589d2c9b2962ff86192795d02cf"
        )
        private val VEC_ROUND_SHA256 = listOf(
            "de3a9fe3811f4b70288c064b748eabd0f690ab80a2aca1cd87ad38bc61629c70",
            "76a443ae98345977d06ff01f521b50e9ac8ee1e89204364a50e12ca0e80e9e72",
            "4bbe0be1f3b65a626f6b19e3c497232c9406cd18bcba0d78406ce3055b7c6c46"
        )

        private fun ByteArray.toHex(): String =
            joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xFF) }

        private fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data).toHex()

        private fun challengeForRound(round: Int): ByteArray =
            ByteArray(SenserServiceModeProtocol.AUTH_DATA_SIZE) { j ->
                ((j + round * 17) and 0xFF).toByte()
            }

        private fun makeAuthResponse(ret: Int, payload: ByteArray = ByteArray(512), salt: Int = 0): ByteArray {
            val out = ByteArray(SenserServiceModeProtocol.AUTH_PACKET_SIZE)
            val wireCmd = ((ret + salt).inv()) and 0xFFFF
            val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            hdr.putShort(wireCmd.toShort())
            hdr.putShort((salt and 0xFFFF).toShort())
            System.arraycopy(hdr.array(), 0, out, 0, 4)
            System.arraycopy(payload, 0, out, 4, payload.size.coerceAtMost(512))
            return out
        }

        private fun makeSenserResponse(pFunc: Int, sequence: Int, response: Int, payload: ByteArray, declaredSize: Int = payload.size): ByteArray {
            val hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(declaredSize)
                .putShort(pFunc.toShort())
                .putShort(sequence.toShort())
                .put(0.toByte())
                .put(0.toByte())
                .put(0.toByte())
                .put(response.toByte())
                .array()
            return hdr + payload
        }

        private fun buildProductInfoModelPayload(modelName: String, plist: ByteArray = "<plist/>".toByteArray(Charsets.ISO_8859_1)): ByteArray {
            val modelBytes = modelName.toByteArray(Charsets.ISO_8859_1)
            val buf = ByteBuffer.allocate(4 + plist.size + 4 + 1 + modelBytes.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(plist.size)
            buf.put(plist)
            buf.putInt(0)
            buf.put(modelBytes.size.toByte())
            buf.put(modelBytes)
            return buf.array()
        }

        private fun defaultEndpoints() = SenserEndpointSelection(
            configurationId = 1,
            interfaceId = 0,
            alternateSetting = 0,
            ep0In = SenserEndpointInfo(0x81, "IN", 512),
            ep0Out = SenserEndpointInfo(0x02, "OUT", 512),
            ep1In = SenserEndpointInfo(0x83, "IN", 64),
            ep1Out = SenserEndpointInfo(0x04, "OUT", 64)
        )
    }

    private class FakeProtocolTransport(
        override val vendorId: Int = SenserServiceModeProtocol.SONY_VID,
        override val productId: Int = SenserServiceModeProtocol.SENSER_PID
    ) : SenserModeTransport {
        override val endpoints: SenserEndpointSelection = defaultEndpoints()
        val cmdReadQueue = ArrayDeque<Byte>()
        val cmdReadLengths = mutableListOf<Int>()
        val cmdWrites = mutableListOf<ByteArray>()
        var cmdWriteFailuresRemaining = 0
        var clearHaltCmdOutCount = 0
        var clearHaltCmdInCount = 0
        var clearHaltTermOutCount = 0
        var connected = true

        val termReadQueue = ArrayDeque<Byte>()
        val termWrites = mutableListOf<ByteArray>()
        var onTerminalWrite: ((ByteArray) -> Unit)? = null
        var onCommandWrite: ((ByteArray) -> Unit)? = null
        var returnTermReadError = false

        fun enqueueCmdRead(bytes: ByteArray) {
            for (b in bytes) cmdReadQueue.addLast(b)
        }

        fun enqueueTermRead(bytes: ByteArray) {
            for (b in bytes) termReadQueue.addLast(b)
        }

        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeoutMs: Int
        ): Int = 0

        override fun bulkWriteCommand(data: ByteArray, length: Int, timeoutMs: Int): Int {
            if (cmdWriteFailuresRemaining > 0) {
                cmdWriteFailuresRemaining--
                return -1
            }
            val copy = data.copyOf(length)
            cmdWrites.add(copy)
            onCommandWrite?.invoke(copy)
            return length
        }

        override fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            cmdReadLengths.add(length)
            if (cmdReadQueue.isEmpty()) return -1
            val count = minOf(length, cmdReadQueue.size)
            for (i in 0 until count) buffer[i] = cmdReadQueue.removeFirst()
            return count
        }

        override fun clearHaltCommandOut(timeoutMs: Int) { clearHaltCmdOutCount++ }
        override fun clearHaltCommandIn(timeoutMs: Int) { clearHaltCmdInCount++ }

        override fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int {
            val copy = data.copyOf(length)
            termWrites.add(copy)
            onTerminalWrite?.invoke(copy)
            return length
        }

        override fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (returnTermReadError || termReadQueue.isEmpty()) return -1
            val count = minOf(length, termReadQueue.size)
            for (i in 0 until count) buffer[i] = termReadQueue.removeFirst()
            return count
        }

        override fun clearHaltTerminalOut(timeoutMs: Int) { clearHaltTermOutCount++ }
        override fun isConnected(): Boolean = connected
        override fun release() {}
    }

    @Test
    fun senserKeys_matchExpectedSha256Digests_andReturnDefensiveCopies() {
        for (i in 0 until SenserKeys.ROUND_COUNT) {
            val k1 = SenserKeys.sha1Key(i)
            assertEquals(512, k1.size)
            assertEquals(EXPECTED_SHA1_KEY_SHA256[i], sha256Hex(k1))
            k1[0] = (k1[0].toInt() xor 0xFF).toByte()
            assertEquals(EXPECTED_SHA1_KEY_SHA256[i], sha256Hex(SenserKeys.sha1Key(i)))

            val k256 = SenserKeys.sha256Key(i)
            assertEquals(512, k256.size)
            assertEquals(EXPECTED_SHA256_KEY_SHA256[i], sha256Hex(k256))
            k256[0] = (k256[0].toInt() xor 0xFF).toByte()
            assertEquals(EXPECTED_SHA256_KEY_SHA256[i], sha256Hex(SenserKeys.sha256Key(i)))
        }
    }

    @Test
    fun sha1Faulty_matchesPythonVector_1024Bytes() {
        val synth = ByteArray(1024) { i -> (i and 0xFF).toByte() }
        assertEquals(VEC_SYNTH_SHA1_FAULTY, SenserAuthManager.sha1Faulty(synth).toHex())
    }

    @Test
    fun computeAuthDigest_matchesPythonVectors_allThreeRounds() {
        for (round in 0 until SenserKeys.ROUND_COUNT) {
            val challenge = challengeForRound(round)
            assertEquals(
                VEC_ROUND_SHA1_FAULTY[round],
                SenserServiceModeProtocol.computeAuthDigest(round, challenge, 2).toHex()
            )
            assertEquals(
                VEC_ROUND_SHA256[round],
                SenserServiceModeProtocol.computeAuthDigest(round, challenge, 8).toHex()
            )
        }
    }

    @Test
    fun authPacket_packUnpackRoundTrip_andSaltArithmetic() {
        val payload = byteArrayOf(0x01, 0x02, 0x03)
        val packed = SenserServiceModeProtocol.packAuthPacket(cmd = 3, payload = payload)
        assertEquals(516, packed.size)
        val (ret, data) = SenserServiceModeProtocol.unpackAuthPacket(packed)
        assertEquals(3, ret)
        assertArrayEquals(payload, data.copyOf(3))

        val withSalt = makeAuthResponse(ret = 4, salt = 0x1234)
        assertEquals(4, SenserServiceModeProtocol.unpackAuthPacket(withSalt).first)

        try {
            SenserServiceModeProtocol.unpackAuthPacket(ByteArray(10))
            fail("Expected M2ProtocolException for short packet")
        } catch (_: M2ProtocolException) {}
    }

    @Test
    fun authenticate_mixedSha256AndSha1Rounds_andStatusOne_succeeds() {
        val transport = FakeProtocolTransport()
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        val codes = listOf(8, 2, 8)
        var step = 0
        transport.onCommandWrite = { frame ->
            val (cmd, data) = SenserServiceModeProtocol.unpackAuthPacket(frame)
            when (cmd) {
                1 -> {
                    val round = step / 2
                    transport.enqueueCmdRead(makeAuthResponse(codes[round], challengeForRound(round), salt = round + 1))
                }
                3 -> {
                    val round = step / 2
                    assertEquals(1, data[0].toInt() and 0xFF)
                    val expectedHex = if (codes[round] == 2) VEC_ROUND_SHA1_FAULTY[round] else VEC_ROUND_SHA256[round]
                    val digestLen = if (codes[round] == 2) 20 else 32
                    assertEquals(expectedHex, data.copyOfRange(1, 1 + digestLen).toHex())
                    transport.enqueueCmdRead(makeAuthResponse(4))
                }
                5 -> transport.enqueueCmdRead(makeAuthResponse(6, byteArrayOf(1)))
                else -> fail("Unexpected auth cmd: $cmd")
            }
            step++
        }
        proto.authenticate()
        assertEquals(7, transport.cmdWrites.size)
    }

    @Test
    fun authenticate_rejectsBadFinalStatusByte_evenWhenRetIs6() {
        val transport = FakeProtocolTransport()
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        transport.onCommandWrite = { frame ->
            when (SenserServiceModeProtocol.unpackAuthPacket(frame).first) {
                1 -> transport.enqueueCmdRead(makeAuthResponse(2, challengeForRound(0)))
                3 -> transport.enqueueCmdRead(makeAuthResponse(4))
                5 -> transport.enqueueCmdRead(makeAuthResponse(6, byteArrayOf(0)))
            }
        }
        try {
            proto.authenticate()
            fail("Expected M2ProtocolException for R5 data[0]=0")
        } catch (e: M2ProtocolException) {
            assertTrue(e.message!!.contains("status byte 0"))
        }
    }

    @Test
    fun authenticate_rejectsUnexpectedChallengeCode_andWrongPid() {
        val badTransport = FakeProtocolTransport()
        badTransport.onCommandWrite = { badTransport.enqueueCmdRead(makeAuthResponse(99)) }
        try {
            SenserServiceModeProtocol(badTransport, sleeper = {}).authenticate()
            fail("Expected M2ProtocolException for code 99")
        } catch (_: M2ProtocolException) {}

        val wrongPid = FakeProtocolTransport(productId = 0x0BFF)
        try {
            SenserServiceModeProtocol(wrongPid, sleeper = {}).authenticate()
            fail("Expected IllegalArgumentException for wrong PID")
        } catch (_: IllegalArgumentException) {}
    }

    @Test
    fun senserPacket_littleEndianHeader_multiChunkRead_andSequenceMismatch() {
        val transport = FakeProtocolTransport()
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        val largePayload = ByteArray(0x12000) { i -> (i and 0x7F).toByte() }
        transport.enqueueCmdRead(makeSenserResponse(pFunc = 0x10, sequence = 1, response = 1, payload = largePayload))

        val resp = proto.sendSenserPacket(0x10, byteArrayOf(1, 0, 1, 0))
        assertEquals(1, resp.responseCode)
        assertArrayEquals(largePayload, resp.data)
        assertEquals(listOf(12, 32768, 32768, 8192), transport.cmdReadLengths)

        val sentHdr = SenserServiceModeProtocol.unpackSenserHeader(transport.cmdWrites[0])
        assertEquals(4L, sentHdr.size)
        assertEquals(0x10, sentHdr.pFunc)
        assertEquals(1, sentHdr.sequence)

        // Next packet must use sequence 2; returning sequence 1 must fail.
        transport.enqueueCmdRead(makeSenserResponse(pFunc = 0x10, sequence = 1, response = 1, payload = ByteArray(0)))
        try {
            proto.sendSenserPacket(0x10, byteArrayOf(1, 0, 1, 0))
            fail("Expected sequence mismatch")
        } catch (e: M2ProtocolException) {
            assertTrue(e.message!!.contains("sequence"))
        }
    }

    @Test
    fun senserPacket_rejectsResponseExceedingSafetyCap() {
        val transport = FakeProtocolTransport()
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        transport.enqueueCmdRead(
            makeSenserResponse(0x10, 1, 0, ByteArray(0x100000), declaredSize = 0x100001) +
                makeSenserResponse(0x10, 1, 0, byteArrayOf(0x42), declaredSize = 1)
        )
        try {
            proto.sendSenserPacket(0x10, byteArrayOf(1, 0, 1, 0))
            fail("Expected safety cap exception")
        } catch (e: M2ProtocolException) {
            assertTrue(e.message!!.contains("safety cap"))
        }
    }

    @Test
    fun senserPacket_retriesWriteAfterTransientFailure_andClearsHalt() {
        val transport = FakeProtocolTransport()
        transport.cmdWriteFailuresRemaining = 1
        transport.enqueueCmdRead(makeSenserResponse(0x10, 1, 1, byteArrayOf(0x55)))
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        val resp = proto.sendSenserPacket(0x10, byteArrayOf(1, 0, 1, 0))
        assertEquals(1, transport.clearHaltCmdOutCount)
        assertEquals(1, resp.responseCode)
        assertArrayEquals(byteArrayOf(0x55), resp.data)
    }

    @Test
    fun setTerminalEnable_toleratesAdjustControlError_requiresProductInfoOk() {
        val transport = FakeProtocolTransport()
        transport.onCommandWrite = { frame ->
            val hdr = SenserServiceModeProtocol.unpackSenserHeader(frame)
            if (hdr.pFunc == SenserServiceModeProtocol.PFUNC_PRODUCT_INFO) {
                transport.enqueueCmdRead(makeSenserResponse(0x10, hdr.sequence, 1, ByteArray(0)))
            } else {
                transport.enqueueCmdRead(makeSenserResponse(0x40, hdr.sequence, 2, ByteArray(0)))
            }
        }
        SenserServiceModeProtocol(transport, sleeper = {}).setTerminalEnable(true)
        assertEquals(2, transport.cmdWrites.size)

        val failingTransport = FakeProtocolTransport()
        failingTransport.onCommandWrite = { frame ->
            val hdr = SenserServiceModeProtocol.unpackSenserHeader(frame)
            failingTransport.enqueueCmdRead(makeSenserResponse(0x10, hdr.sequence, 0, ByteArray(0)))
        }
        try {
            SenserServiceModeProtocol(failingTransport, sleeper = {}).setTerminalEnable(true)
            fail("Expected M2ProtocolException when ProductInfo fails")
        } catch (_: M2ProtocolException) {}
    }

    @Test
    fun readTerminal_idleTimeoutReturnsEmpty_andNeverClearsHalt() {
        val transport = FakeProtocolTransport()
        transport.returnTermReadError = true
        val proto = SenserServiceModeProtocol(transport, sleeper = {})
        assertEquals(0, proto.readTerminal().size)
        assertEquals(0, transport.clearHaltTermOutCount)
        assertEquals(0, transport.clearHaltCmdInCount)
        assertEquals(0, transport.clearHaltCmdOutCount)
    }

    @Test
    fun shellCommand_chunksWrites_suppressesEcho_andParsesMultiLine() {
        val transport = FakeProtocolTransport()
        val wireBuf = StringBuilder()
        transport.onTerminalWrite = { chunk ->
            wireBuf.append(String(chunk, Charsets.UTF_8))
            if (wireBuf.contains('\n')) {
                val wire = wireBuf.toString()
                wireBuf.clear()
                // Echo full command line first (split quotes must not trigger markers).
                val reply = wire.replace("\n", "\r\n") +
                    "__A7B_${TOKEN_HEX}__\r\n" +
                    "PING\r\n" +
                    "__A7E_${TOKEN_HEX}__\r\n"
                transport.enqueueTermRead(reply.toByteArray(Charsets.UTF_8))
            }
        }
        val proto = SenserServiceModeProtocol(transport, sleeper = {}, tokenHexGenerator = { TOKEN_HEX })
        val out = proto.shellCommand("echo PING", timeoutMs = 1000L)
        assertEquals("PING\n", out)
        assertTrue(transport.termWrites.size >= 2)
        assertTrue(transport.termWrites.all { it.size <= SenserServiceModeProtocol.TERMINAL_WRITE_CHUNK_SIZE })

        val multiWire = StringBuilder()
        transport.onTerminalWrite = { chunk ->
            multiWire.append(String(chunk, Charsets.UTF_8))
            if (multiWire.toString().endsWith("echo \"__A7E_\"\"${TOKEN_HEX}__\"\n")) {
                assertTrue(multiWire.toString().contains("\necho A\necho B\n"))
                val reply = "__A7B_${TOKEN_HEX}__\nA\nB\n__A7E_${TOKEN_HEX}__\n"
                transport.enqueueTermRead(reply.toByteArray(Charsets.UTF_8))
            }
        }
        assertEquals("A\nB\n", proto.shellCommand("echo A\necho B", timeoutMs = 1000L))
    }

    @Test
    fun shellCommand_rejectsNul_timesOutDeterministically_andEnforcesCap() {
        val transport = FakeProtocolTransport()
        var now = 0L
        val proto = SenserServiceModeProtocol(
            transport = transport,
            sleeper = { ms -> now += ms },
            clockMs = { now },
            tokenHexGenerator = { TOKEN_HEX }
        )
        try {
            proto.shellCommand("echo hi\u0000")
            fail("Expected IllegalArgumentException for NUL")
        } catch (_: IllegalArgumentException) {}

        transport.enqueueTermRead("PARTIAL_TAIL".toByteArray(Charsets.UTF_8))
        try {
            proto.shellCommand("echo PING", timeoutMs = 500L)
            fail("Expected TimeoutException")
        } catch (e: TimeoutException) {
            assertTrue(e.message!!.contains("PARTIAL_TAIL"))
        }

        val bigTransport = FakeProtocolTransport()
        bigTransport.enqueueTermRead(ByteArray(SenserServiceModeProtocol.TERMINAL_MAX_BUFFER_BYTES + 128) { 'A'.code.toByte() })
        var bigNow = 0L
        val bigProto = SenserServiceModeProtocol(
            transport = bigTransport,
            sleeper = { ms -> bigNow += ms },
            clockMs = { bigNow },
            tokenHexGenerator = { TOKEN_HEX }
        )
        try {
            bigProto.shellCommand("cat /big", timeoutMs = 5000L)
            fail("Expected buffer cap exception")
        } catch (e: M2ProtocolException) {
            assertTrue(e.message!!.contains("safety cap"))
        }
    }

    @Test
    fun parsers_coverModel_build_pid_maps_andTmpBt() {
        assertEquals("ILCE-7RM3", SenserServiceModeProtocol.parseProductInfoModel(buildProductInfoModelPayload("ILCE-7RM3")))
        try {
            SenserServiceModeProtocol.parseProductInfoModel(ByteArray(4))
            fail("Expected exception on short ProductInfo")
        } catch (_: M2ProtocolException) {}

        val build = SenserServiceModeProtocol.parseBuildNumberFromVersionTxt("37113_08.2019110603 extra\n")
        assertEquals("37113_08.2019110603", build)
        assertEquals("ILCE-7RM3", SenserServiceModeProtocol.modelFromBuildNumber(build))
        assertNull(SenserServiceModeProtocol.modelFromBuildNumber("99999_01.0000000000"))

        val p158 = SenserServiceModeProtocol.parseImElfPid("158\n")
        assertEquals(158, p158.pid)
        assertTrue(p158.matchesDefault158)
        val p412 = SenserServiceModeProtocol.parseImElfPid("412\n")
        assertEquals(412, p412.pid)
        assertFalse(p412.matchesDefault158)
        for (bad in listOf("", "0", "158 159", "abc")) {
            try {
                SenserServiceModeProtocol.parseImElfPid(bad)
                fail("Expected exception for bad pid '$bad'")
            } catch (_: M2ProtocolException) {}
        }

        val maps = """
            40000000-40001000 rw-p 00000000 00:00 0          /lib/libc-2.11.2.so
            40020000-40120000 r-xp 00000000 b3:01 1234       /lib/libc-2.11.2.so
        """.trimIndent()
        assertEquals(0x40020000L, SenserServiceModeProtocol.parseMapRxBase(maps, "/libc-2.11.2.so"))
        assertNull(SenserServiceModeProtocol.parseMapRxBase(maps, "/missing.so"))

        val tmpfs = SenserServiceModeProtocol.parseTmpBtMounts("tmpfs /tmp_bt tmpfs rw,relatime,size=51200k 0 0\n")
        assertTrue(tmpfs.isMounted && tmpfs.isTmpfs)
        val vfat = SenserServiceModeProtocol.parseTmpBtMounts("/dev/mmcblk0p1 /tmp_bt vfat rw 0 0\n")
        assertTrue(vfat.isMounted && !vfat.isTmpfs)
        val empty = SenserServiceModeProtocol.parseTmpBtMounts("")
        assertFalse(empty.isMounted || empty.isTmpfs)

        val df = "Filesystem 1K-blocks Used Available Use% Mounted on\ntmpfs 51200 0 51200 0% /tmp_bt\n"
        assertEquals(51200L, SenserServiceModeProtocol.parseTmpBtAvailKb(df))
    }
}