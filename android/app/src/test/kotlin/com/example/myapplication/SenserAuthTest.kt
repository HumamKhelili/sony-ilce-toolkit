package com.example.myapplication

import com.example.myapplication.camera.SenserAuthManager
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class SenserAuthTest {

    private class FakeSenserTransport(
        private val onControlTransfer: (Int, Int, Int, Int, ByteArray?, Int, Int) -> Int = { _, _, _, _, _, _, _ -> 0 },
        private val onBulkWrite: (ByteArray, Int, Int) -> Int = { _, len, _ -> len },
        private val onBulkRead: (ByteArray, Int, Int) -> Int
    ) : SenserAuthManager.SenserUsbTransport {
        val controlTransfers = mutableListOf<List<Any?>>()
        val writtenPackets = mutableListOf<ByteArray>()
        var clearHaltOutCount = 0
        var clearHaltInCount = 0
        var releaseCount = 0

        override fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeout: Int
        ): Int {
            controlTransfers.add(listOf(requestType, request, value, index, length, timeout))
            return onControlTransfer(requestType, request, value, index, buffer, length, timeout)
        }

        override fun bulkWrite(data: ByteArray, length: Int, timeout: Int): Int {
            writtenPackets.add(data.copyOf(length))
            return onBulkWrite(data, length, timeout)
        }

        override fun bulkRead(buffer: ByteArray, length: Int, timeout: Int): Int {
            return onBulkRead(buffer, length, timeout)
        }

        override fun clearHaltOut(timeout: Int) {
            clearHaltOutCount++
        }

        override fun clearHaltIn(timeout: Int) {
            clearHaltInCount++
        }

        override fun release() {
            releaseCount++
        }
    }

    private fun buildResponsePacket(retCode: Int, salt: Int = 0, payload: ByteArray = ByteArray(0)): ByteArray {
        val packet = ByteArray(SenserAuthManager.AUTH_PACKET_SIZE)
        val got = ((retCode + salt).inv()) and 0xFFFF
        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        bb.putShort(got.toShort())
        bb.putShort(salt.toShort())
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, packet, 4, payload.size.coerceAtMost(512))
        }
        return packet
    }

    @Test
    fun testSha1FaultyBasic() {
        val input = byteArrayOf(1, 2, 3, 4)
        val digest = SenserAuthManager.sha1Faulty(input)
        assertEquals(20, digest.size)
        assertEquals("12DADA1FFF4D4787ADE3333147202C3B443E376F", digest.joinToString("") { "%02X".format(it) })
    }

    @Test
    fun testSha1FaultyKnownVectorsUnder32Bytes() {
        // Vectors generated directly from upstream tools/vendor/pmca/usb/crypto.py:sha1_faulty
        val cases = listOf(
            byteArrayOf() to "DA39A3EE5E6B4B0D3255BFEF95601890AFD80709",
            byteArrayOf(0x61) to "86F7E437FAA5A7FCE15D1DDCB9EAEAEA377667B8",
            "test".toByteArray(Charsets.UTF_8) to "A94A8FE5CCB19BA61C4C0873D391E987982FBBD3",
            ByteArray(31) { it.toByte() } to "43BBACB5F62A0482CBDB564171B04365CA6E27C0"
        )
        for ((input, expectedHex) in cases) {
            val hex = SenserAuthManager.sha1Faulty(input).joinToString("") { "%02X".format(it) }
            assertEquals("Mismatch for length ${input.size}", expectedHex, hex)
        }
    }

    @Test
    fun testSha1FaultyUpstreamBoundaryVectors32BytesAndAbove() {
        // Vectors generated directly from upstream tools/vendor/pmca/usb/crypto.py:sha1_faulty
        val cases = listOf(
            ByteArray(32) { it.toByte() } to "887D80813C2879086B858915725A8AD62674C1A5",
            ByteArray(33) { it.toByte() } to "C67C306FEBB2511D84B987C3969AC42D25527661",
            ByteArray(55) { it.toByte() } to "ECEB2DAFD36155FDB2E69EE8F4D317384F342AC4",
            ByteArray(56) { it.toByte() } to "85A527DE70B0A27CE17778B543C4E6564C7F26C2",
            ByteArray(64) { it.toByte() } to "1EF957A1D106E31AB036BD512A172489256391F2",
            ByteArray(65) { it.toByte() } to "7B6D8E48D286B051C0E92F9B2A2356DFB58E0A7C"
        )
        for ((input, expectedHex) in cases) {
            val hex = SenserAuthManager.sha1Faulty(input).joinToString("") { "%02X".format(it) }
            assertEquals("Mismatch for length ${input.size}", expectedHex, hex)
        }
    }

    @Test
    fun testPacketHeaderAndReturnCodeCalculation() {
        val cmd = 1
        val salt = 10
        val got = (cmd.inv() and 0xFFFF)
        val expectedRet = (got.inv() and 0xFFFF) - salt
        assertEquals(-9, expectedRet)
    }

    @Test
    fun testSenserAuthManagerConstants() {
        assertEquals(0x0BFF, SenserAuthManager.MSC_PID)
        assertEquals(0x0336, SenserAuthManager.SENSER_PID)
        assertEquals(516, SenserAuthManager.AUTH_PACKET_SIZE)
    }

    @Test
    fun testValidateReadResultAcceptsExactSize() {
        SenserAuthManager.validateReadResult(516, 516)
    }

    @Test
    fun testValidateReadResultRejectsShortRead() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateReadResult(500, 516)
        }
    }

    @Test
    fun testValidateReadResultRejectsZeroRead() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateReadResult(0, 516)
        }
    }

    @Test
    fun testValidateReadResultRejectsNegativeRead() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateReadResult(-1, 516)
        }
    }

    @Test
    fun testValidateWriteResultAcceptsExactSize() {
        SenserAuthManager.validateWriteResult(516, 516)
    }

    @Test
    fun testValidateWriteResultRejectsShortWrite() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateWriteResult(200, 516)
        }
    }

    @Test
    fun testValidateWriteResultRejectsZeroWrite() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateWriteResult(0, 516)
        }
    }

    @Test
    fun testValidateWriteResultRejectsNegativeWrite() {
        assertThrows(RuntimeException::class.java) {
            SenserAuthManager.validateWriteResult(-3, 516)
        }
    }

    @Test
    fun testExecuteM1AlreadyInServiceModeDoesNotOpenTransport() {
        val mgr = SenserAuthManager()
        var opened = false
        val result = mgr.executeM1SwitchWithTransport(SenserAuthManager.SENSER_PID) {
            opened = true
            throw AssertionError("Transport should not be opened for 0x0336")
        }
        assertFalse(opened)
        assertEquals(true, result["success"])
        assertEquals("already_service", result["status"])
    }

    @Test
    fun testExecuteM1RejectsUnexpectedPid() {
        val mgr = SenserAuthManager()
        assertThrows(IllegalArgumentException::class.java) {
            mgr.executeM1SwitchWithTransport(0x1234) {
                throw AssertionError("Transport should not be opened for unexpected PID")
            }
        }
    }

    @Test
    fun testExecuteM1FullThreeRoundHandshakeMixedSha1AndSha256WithSalt() {
        val mgr = SenserAuthManager()
        val challenge1 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0xAA.toByte(), 0xBB.toByte())
        val challenge2 = "test".toByteArray(Charsets.UTF_8) + byteArrayOf(0xCC.toByte(), 0xDD.toByte())
        val challenge3 = byteArrayOf(0x10, 0x20, 0x30, 0x40)

        val responses = ArrayDeque(
            listOf(
                buildResponsePacket(retCode = 2, salt = 0x1234, payload = challenge1),
                buildResponsePacket(retCode = 4, salt = 0x0007),
                buildResponsePacket(retCode = 8, salt = 0x00FF, payload = challenge2),
                buildResponsePacket(retCode = 4, salt = 0x0001),
                buildResponsePacket(retCode = 2, salt = 0x0000, payload = challenge3),
                buildResponsePacket(retCode = 4, salt = 0x0042),
                buildResponsePacket(retCode = 6, salt = 0x0010, payload = byteArrayOf(0x01))
            )
        )

        val transport = FakeSenserTransport(
            onControlTransfer = { _, _, _, _, _, _, _ -> -1 }
        ) { buffer, length, _ ->
            assertEquals(516, length)
            val next = responses.removeFirst()
            System.arraycopy(next, 0, buffer, 0, next.size)
            next.size
        }

        val result = mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { transport }

        assertEquals(true, result["success"])
        assertEquals("service_mode_triggered", result["status"])
        assertEquals(1, transport.releaseCount)
        assertEquals(1, transport.controlTransfers.size)
        assertEquals(listOf(0x43, 1, 0x37FF, 0xD7AA, 0, 5000), transport.controlTransfers[0])
        assertEquals(7, transport.writtenPackets.size)

        val expectedCmds = listOf(1, 3, 1, 3, 1, 3, 5)
        for ((idx, pkt) in transport.writtenPackets.withIndex()) {
            assertEquals(516, pkt.size)
            val bb = ByteBuffer.wrap(pkt).order(ByteOrder.BIG_ENDIAN)
            val encodedCmd = bb.short.toInt() and 0xFFFF
            val salt = bb.short.toInt() and 0xFFFF
            assertEquals((expectedCmds[idx].inv() and 0xFFFF), encodedCmd)
            assertEquals(0, salt)
        }

        val pkt3Round0 = transport.writtenPackets[1]
        assertEquals(0x01.toByte(), pkt3Round0[4])
        val expectedSha1 = SenserAuthManager.sha1Faulty(challenge1.copyOf(4))
        assertArrayEquals(expectedSha1, pkt3Round0.copyOfRange(5, 25))
        assertTrue(pkt3Round0.copyOfRange(25, 516).all { it == 0.toByte() })

        val pkt3Round1 = transport.writtenPackets[3]
        assertEquals(0x01.toByte(), pkt3Round1[4])
        val expectedSha256 = MessageDigest.getInstance("SHA-256").digest("test".toByteArray(Charsets.UTF_8))
        assertArrayEquals(expectedSha256, pkt3Round1.copyOfRange(5, 37))
        assertTrue(pkt3Round1.copyOfRange(37, 516).all { it == 0.toByte() })
    }

    @Test
    fun testExecuteM1ContinuesWhenStartSenserThrows() {
        val mgr = SenserAuthManager()
        val responses = ArrayDeque(
            listOf(
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)),
                buildResponsePacket(4),
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)),
                buildResponsePacket(4),
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)),
                buildResponsePacket(4),
                buildResponsePacket(6, payload = byteArrayOf(1))
            )
        )
        val transport = FakeSenserTransport(
            onControlTransfer = { _, _, _, _, _, _, _ -> throw RuntimeException("STALL") }
        ) { buffer, _, _ ->
            val next = responses.removeFirst()
            System.arraycopy(next, 0, buffer, 0, next.size)
            next.size
        }

        val result = mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { transport }
        assertEquals(true, result["success"])
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun testExecuteM1RejectsInvalidR1R3R5AndReleasesInterface() {
        val mgr = SenserAuthManager()

        val t1 = FakeSenserTransport { buffer, _, _ ->
            val p = buildResponsePacket(99)
            System.arraycopy(p, 0, buffer, 0, p.size)
            p.size
        }
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { t1 }
        }
        assertEquals(1, t1.releaseCount)

        val q3 = ArrayDeque(listOf(buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)), buildResponsePacket(99)))
        val t3 = FakeSenserTransport { buffer, _, _ ->
            val p = q3.removeFirst()
            System.arraycopy(p, 0, buffer, 0, p.size)
            p.size
        }
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { t3 }
        }
        assertEquals(1, t3.releaseCount)

        val q5 = ArrayDeque(
            listOf(
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)), buildResponsePacket(4),
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)), buildResponsePacket(4),
                buildResponsePacket(2, payload = byteArrayOf(1, 2, 3, 4)), buildResponsePacket(4),
                buildResponsePacket(99)
            )
        )
        val t5 = FakeSenserTransport { buffer, _, _ ->
            val p = q5.removeFirst()
            System.arraycopy(p, 0, buffer, 0, p.size)
            p.size
        }
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { t5 }
        }
        assertEquals(1, t5.releaseCount)
    }

    @Test
    fun testExecuteM1RejectsShortReadAndShortWriteAndRetriesNegativeTransfers() {
        val mgr = SenserAuthManager()

        val shortReadTransport = FakeSenserTransport { _, _, _ -> 256 }
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { shortReadTransport }
        }
        assertEquals(1, shortReadTransport.releaseCount)

        val shortWriteTransport = FakeSenserTransport(
            onBulkWrite = { _, _, _ -> 100 },
            onBulkRead = { _, _, _ -> 516 }
        )
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { shortWriteTransport }
        }
        assertEquals(1, shortWriteTransport.releaseCount)

        val negReadTransport = FakeSenserTransport { _, _, _ -> -1 }
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { negReadTransport }
        }
        assertEquals(3, negReadTransport.clearHaltInCount)
        assertEquals(1, negReadTransport.releaseCount)

        val negWriteTransport = FakeSenserTransport(
            onBulkWrite = { _, _, _ -> -1 },
            onBulkRead = { _, _, _ -> 516 }
        )
        assertThrows(RuntimeException::class.java) {
            mgr.executeM1SwitchWithTransport(SenserAuthManager.MSC_PID) { negWriteTransport }
        }
        assertEquals(3, negWriteTransport.clearHaltOutCount)
        assertEquals(1, negWriteTransport.releaseCount)
    }

    @Test
    fun testExecuteStopSenserParametersAndBehavior() {
        val mgr = SenserAuthManager()
        val transport = FakeSenserTransport(
            onControlTransfer = { reqType, req, value, index, _, length, _ ->
                assertEquals(0x43, reqType)
                assertEquals(1, req)
                assertEquals(0xC800, value)
                assertEquals(0x2855, index)
                assertEquals(0, length)
                0
            },
            onBulkRead = { _, _, _ -> 0 }
        )

        val result = mgr.executeStopSenserWithTransport(SenserAuthManager.SENSER_PID) { transport }
        assertEquals(true, result["success"])
        assertEquals("stop_senser_sent", result["status"])
        assertEquals(1, transport.controlTransfers.size)
        assertEquals(1, transport.releaseCount)
    }

    @Test
    fun testExecuteStopSenserAlreadyNormal() {
        val mgr = SenserAuthManager()
        val result = mgr.executeStopSenserWithTransport(SenserAuthManager.MSC_PID) {
            fail("Should not open transport for MSC_PID")
            throw IllegalStateException()
        }
        assertEquals(true, result["success"])
        assertEquals("already_normal", result["status"])
    }

    @Test
    fun testExecuteStopSenserInvalidPidRejects() {
        val mgr = SenserAuthManager()
        assertThrows(IllegalArgumentException::class.java) {
            mgr.executeStopSenserWithTransport(0x9999) {
                FakeSenserTransport(onBulkRead = { _, _, _ -> 0 })
            }
        }
    }
}

