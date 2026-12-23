package com.example.myapplication.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

class M2SessionManagerTest {

    companion object {
        private const val TOKEN_HEX = "abcdef012345"
        private const val FW310_BUILD = "37113_08.2019110603"

        private val DEFAULT_DEVICE = M1UsbDeviceInfo(
            deviceId = 7,
            deviceName = "/dev/bus/usb/001/002",
            vendorId = SenserServiceModeProtocol.SONY_VID,
            productId = SenserServiceModeProtocol.SENSER_PID
        )

        private val DEFAULT_MAPS = """
            40020000-40120000 r-xp 00000000 b3:01 1 /lib/libc-2.11.2.so
            40130000-40135000 r-xp 00000000 b3:01 2 /lib/libdl-2.11.2.so
            40200000-40240000 r-xp 00000000 b3:01 3 /usr/lib/libObj.so
            40300000-40340000 r-xp 00000000 b3:01 4 /usr/lib/viewUnified2.so
            40400000-40440000 r-xp 00000000 b3:01 5 /usr/lib/libBizFw.so
            40500000-40540000 r-xp 00000000 b3:01 6 /usr/lib/libInfraFsys.so
        """.trimIndent() + "\n"

        private val READ_ONLY_ALLOWLIST = setOf(
            "echo PING",
            "/bin/busybox cat /version.txt",
            "/bin/busybox pidof im.elf",
            "/bin/busybox grep ' /tmp_bt ' /proc/mounts || true",
            "if [ -d /tmp_bt ]; then echo DIR_OK; fi",
            "/bin/busybox df -k /tmp_bt 2>/dev/null || true"
        )

        private fun isAllowedReadOnlyCommand(cmd: String): Boolean =
            cmd in READ_ONLY_ALLOWLIST ||
                Regex("^/bin/busybox cat /proc/\\d+/comm 2>/dev/null \\|\\| true$").matches(cmd) ||
                Regex("^/bin/busybox readlink /proc/\\d+/exe 2>/dev/null \\|\\| true$").matches(cmd) ||
                Regex("^cat /proc/\\d+/maps$").matches(cmd)

        private fun makeAuthResponse(ret: Int, payload: ByteArray = ByteArray(512)): ByteArray {
            val out = ByteArray(SenserServiceModeProtocol.AUTH_PACKET_SIZE)
            val hdr = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
                .putShort((ret.inv() and 0xFFFF).toShort())
                .putShort(0.toShort())
                .array()
            System.arraycopy(hdr, 0, out, 0, 4)
            System.arraycopy(payload, 0, out, 4, payload.size.coerceAtMost(512))
            return out
        }

        private fun makeSenserResponse(pFunc: Int, sequence: Int, response: Int, payload: ByteArray): ByteArray {
            val hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(payload.size)
                .putShort(pFunc.toShort())
                .putShort(sequence.toShort())
                .put(0.toByte()).put(0.toByte()).put(0.toByte()).put(response.toByte())
                .array()
            return hdr + payload
        }

        private fun buildProductInfoModelPayload(modelName: String): ByteArray {
            val plist = "<plist/>".toByteArray(Charsets.ISO_8859_1)
            val model = modelName.toByteArray(Charsets.ISO_8859_1)
            return ByteBuffer.allocate(4 + plist.size + 4 + 1 + model.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(plist.size).put(plist).putInt(0).put(model.size.toByte()).put(model)
                .array()
        }

        private fun challengeForRound(round: Int): ByteArray =
            ByteArray(512) { j -> ((j + round * 17) and 0xFF).toByte() }
    }

    private class FakeSessionTransport(
        override val vendorId: Int = SenserServiceModeProtocol.SONY_VID,
        override val productId: Int = SenserServiceModeProtocol.SENSER_PID
    ) : SenserModeTransport {
        override val endpoints = SenserEndpointSelection(
            1, 0, 0,
            SenserEndpointInfo(0x81, "IN", 512),
            SenserEndpointInfo(0x02, "OUT", 512),
            SenserEndpointInfo(0x83, "IN", 64),
            SenserEndpointInfo(0x04, "OUT", 64)
        )

        var terminalAlreadyOpen = false
        var authFinalRet = 6
        var authFinalStatus = 1
        var productInfoResponseCode = 1
        var productInfoModel = "ILCE-7RM3"
        var versionTxt = "$FW310_BUILD\n"
        var pidofOut = "158\n"
        var commOut = "im.elf\n"
        var exeOut = "/usr/bin/im.elf\n"
        var mapsOut = DEFAULT_MAPS
        var mountsOut = "tmpfs /tmp_bt tmpfs rw,relatime,size=51200k 0 0\n"
        var dirOkOut = "DIR_OK\n"
        var dfOut = "Filesystem 1K-blocks Used Available Use% Mounted on\ntmpfs 51200 0 51200 0% /tmp_bt\n"

        var authPacketCount = 0
        val termEnableCalls = mutableListOf<Boolean>()
        val executedCommands = mutableListOf<String>()
        var releaseCount = 0
        private var released = false
        private var terminalEnabled = false
        private var authRound = 0
        private var expectedDigest = ByteArray(0)

        private val cmdReadQueue = ArrayDeque<Byte>()
        private val termReadQueue = ArrayDeque<Byte>()
        private val wireBuffer = StringBuilder()

        private val startTagRe = Regex("echo \"__A7B_\"\"([0-9a-f]{12})__\"")
        private val endTagRe = Regex("echo \"__A7E_\"\"([0-9a-f]{12})__\"")

        private fun enqueueCmd(bytes: ByteArray) { for (b in bytes) cmdReadQueue.addLast(b) }
        private fun enqueueTerm(bytes: ByteArray) { for (b in bytes) termReadQueue.addLast(b) }

        override fun controlTransfer(requestType: Int, request: Int, value: Int, index: Int, buffer: ByteArray?, length: Int, timeoutMs: Int): Int = 0

        override fun bulkWriteCommand(data: ByteArray, length: Int, timeoutMs: Int): Int {
            val frame = data.copyOf(length)
            if (frame.size == SenserServiceModeProtocol.AUTH_PACKET_SIZE) {
                authPacketCount++
                val (cmd, payload) = SenserServiceModeProtocol.unpackAuthPacket(frame)
                when (cmd) {
                    1 -> {
                        val ch = challengeForRound(authRound)
                        expectedDigest = SenserServiceModeProtocol.computeAuthDigest(authRound, ch, 2)
                        enqueueCmd(makeAuthResponse(2, ch))
                    }
                    3 -> {
                        val ok = (payload[0].toInt() and 0xFF) == 1 &&
                            payload.copyOfRange(1, 1 + expectedDigest.size).contentEquals(expectedDigest)
                        authRound++
                        enqueueCmd(makeAuthResponse(if (ok) 4 else 99))
                    }
                    5 -> enqueueCmd(makeAuthResponse(authFinalRet, byteArrayOf(authFinalStatus.toByte())))
                }
                return length
            }

            val hdr = SenserServiceModeProtocol.unpackSenserHeader(frame)
            val body = ByteBuffer.wrap(frame, 12, 4).order(ByteOrder.LITTLE_ENDIAN)
            val cat = body.short.toInt() and 0xFFFF
            val cmd = body.short.toInt() and 0xFFFF
            when {
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_PRODUCT_INFO && cat == 0 && cmd == 0x00F1 -> {
                    val enable = (frame[16].toInt() and 0xFF) == 1
                    termEnableCalls.add(enable)
                    terminalEnabled = enable
                    enqueueCmd(makeSenserResponse(0x10, hdr.sequence, 1, ByteArray(0)))
                }
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_ADJUST_CONTROL && cat == 0x0601 && cmd == 0x001F -> {
                    enqueueCmd(makeSenserResponse(0x40, hdr.sequence, 0, ByteArray(0)))
                }
                hdr.pFunc == SenserServiceModeProtocol.PFUNC_PRODUCT_INFO && cat == 1 && cmd == 1 -> {
                    val payload = if (productInfoResponseCode == 1) buildProductInfoModelPayload(productInfoModel) else ByteArray(0)
                    enqueueCmd(makeSenserResponse(0x10, hdr.sequence, productInfoResponseCode, payload))
                }
            }
            return length
        }

        override fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (cmdReadQueue.isEmpty()) return -1
            val n = minOf(length, cmdReadQueue.size)
            for (i in 0 until n) buffer[i] = cmdReadQueue.removeFirst()
            return n
        }

        override fun clearHaltCommandOut(timeoutMs: Int) {}
        override fun clearHaltCommandIn(timeoutMs: Int) {}

        override fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int {
            wireBuffer.append(String(data, 0, length, Charsets.UTF_8))
            val text = wireBuffer.toString()
            val mEnd = endTagRe.find(text) ?: return length
            if (!text.substring(mEnd.range.last + 1).contains('\n')) return length
            val mStart = startTagRe.find(text) ?: return length
            val tok = mStart.groupValues[1]
            val cmdClean = text.substring(mStart.range.last + 1, mEnd.range.first)
                .removePrefix("; ").removePrefix("\n")
                .removeSuffix("; ").removeSuffix("\n")
            wireBuffer.clear()
            if (!terminalAlreadyOpen && !terminalEnabled) return length

            executedCommands.add(cmdClean)
            val reply = when {
                cmdClean == "echo PING" -> "PING\n"
                cmdClean == "/bin/busybox cat /version.txt" -> versionTxt
                cmdClean == "/bin/busybox pidof im.elf" -> pidofOut
                cmdClean.contains("/comm ") -> commOut
                cmdClean.contains("/exe ") -> exeOut
                cmdClean.startsWith("cat /proc/") && cmdClean.endsWith("/maps") -> mapsOut
                cmdClean.contains("/proc/mounts") -> mountsOut
                cmdClean.contains("DIR_OK") -> dirOkOut
                cmdClean.contains("/bin/busybox df -k /tmp_bt") -> dfOut
                else -> ""
            }
            enqueueTerm("__A7B_${tok}__\n${reply}__A7E_${tok}__\n".toByteArray(Charsets.UTF_8))
            return length
        }

        override fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (termReadQueue.isEmpty()) return -1
            val n = minOf(length, termReadQueue.size)
            for (i in 0 until n) buffer[i] = termReadQueue.removeFirst()
            return n
        }

        override fun clearHaltTerminalOut(timeoutMs: Int) {}
        override fun isConnected(): Boolean = !released
        override fun release() {
            if (!released) {
                released = true
                releaseCount++
            }
        }
    }

    private class FakeM2Gateway(
        private val transport: FakeSessionTransport,
        var device: M1UsbDeviceInfo? = DEFAULT_DEVICE,
        var connectionHandle: Any? = Any(),
        var permissionGranted: Boolean = true
    ) : M2Gateway {
        var openTransportCount = 0
        override fun getActiveDevice(): M1UsbDeviceInfo? = device
        override fun getActiveConnectionHandle(): Any? = connectionHandle
        override fun hasPermission(deviceId: Int): Boolean = permissionGranted
        override fun openTransport(deviceId: Int): SenserModeTransport {
            openTransportCount++
            return transport
        }
    }

    private fun newManager(
        gw: FakeM2Gateway,
        closeTerminalOnExit: Boolean = false,
        states: MutableList<M2State> = mutableListOf(),
        onState: ((M2SessionSnapshot) -> Unit)? = null
    ): M2SessionManager {
        var now = 0L
        return M2SessionManager(
            gateway = gw,
            sleeper = { ms -> now += ms },
            clockMs = { now },
            tokenHexGenerator = { TOKEN_HEX },
            closeTerminalOnExit = closeTerminalOnExit,
            onStateChanged = { snap ->
                states.add(snap.state)
                onState?.invoke(snap)
            }
        )
    }

    @Test
    fun freshAuthPath_completesReady_readOnly_andReleasesInterface0() {
        val t = FakeSessionTransport()
        val states = mutableListOf<M2State>()
        val snap = newManager(FakeM2Gateway(t), states = states).runM2Probe()

        assertEquals(M2State.READY, snap.state)
        assertFalse(snap.terminalAlreadyOpen)
        assertTrue(snap.pingOk)
        assertEquals("PING", snap.pingResponse)
        assertEquals(
            listOf(
                M2State.VALIDATING,
                M2State.AUTHENTICATING,
                M2State.ENABLING_TERMINAL,
                M2State.VERIFYING_PING,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
            states
        )
        assertEquals(7, t.authPacketCount)
        assertEquals(listOf(true), t.termEnableCalls)
        assertEquals(1, t.releaseCount)
        assertTrue(t.executedCommands.all { isAllowedReadOnlyCommand(it) })

        val r = snap.report!!
        assertEquals("ILCE-7RM3", r.modelName)
        assertEquals("ProductInfo(1,1)", r.modelSource)
        assertEquals(FW310_BUILD, r.buildNumber)
        assertEquals("compatible", r.compatibilityStatus)
        assertTrue(r.firmwareVerified)
        assertEquals(158, r.imElfPid)
        assertEquals(true, r.imElfMatchesDefault158)
        assertEquals("0x40020000", r.libcBaseHex)
        assertEquals("0x40130000", r.libdlBaseHex)
        assertTrue(r.requiredLibsMissing.isEmpty())
        assertTrue(r.tmpBtMounted && r.tmpBtIsTmpfs && r.tmpBtDirExists)
        assertEquals(51200L, r.tmpBtAvailKb)
    }

    @Test
    fun alwaysPerformsFreshAuth_evenWhenTerminalAlreadyOpen() {
        val t = FakeSessionTransport().apply { terminalAlreadyOpen = true }
        val states = mutableListOf<M2State>()
        val snap = newManager(FakeM2Gateway(t), closeTerminalOnExit = false, states = states).runM2Probe()

        assertEquals(M2State.READY, snap.state)
        assertFalse(snap.terminalAlreadyOpen)
        assertEquals(7, t.authPacketCount)
        assertEquals(listOf(true), t.termEnableCalls)
        assertEquals(
            listOf(
                M2State.VALIDATING,
                M2State.AUTHENTICATING,
                M2State.ENABLING_TERMINAL,
                M2State.VERIFYING_PING,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
            states
        )
        assertEquals(1, t.releaseCount)
    }

    @Test
    fun warnings_nonDefaultPid_unmountedAndNonTmpfsTmpBt_andUnverifiedBuild() {
        val t1 = FakeSessionTransport().apply {
            pidofOut = "412\n"
            mountsOut = ""
            versionTxt = "37113_08.2020010101\n"
        }
        val s1 = newManager(FakeM2Gateway(t1)).runM2Probe()
        assertEquals(M2State.READY, s1.state)
        assertEquals("unverified", s1.report!!.compatibilityStatus)
        assertEquals(412, s1.report!!.imElfPid)
        assertEquals(false, s1.report!!.imElfMatchesDefault158)
        assertFalse(s1.report!!.tmpBtMounted)
        assertTrue(s1.report!!.tmpBtDirExists)
        assertTrue(s1.report!!.warnings.any { it.contains("412") })
        assertTrue(s1.report!!.warnings.any { it.contains("not mounted") })
        assertTrue(t1.executedCommands.all { isAllowedReadOnlyCommand(it) })

        val t2 = FakeSessionTransport().apply {
            mountsOut = "/dev/mmcblk0p1 /tmp_bt vfat rw 0 0\n"
        }
        val s2 = newManager(FakeM2Gateway(t2)).runM2Probe()
        assertEquals(M2State.READY, s2.state)
        assertTrue(s2.report!!.tmpBtMounted && !s2.report!!.tmpBtIsTmpfs)
        assertTrue(s2.report!!.warnings.any { it.contains("non-tmpfs") })
    }

    @Test
    fun modelChecks_fallback_unsupported_andMissingBoth() {
        val fallback = FakeSessionTransport().apply { productInfoResponseCode = 2 }
        val sf = newManager(FakeM2Gateway(fallback)).runM2Probe()
        assertEquals(M2State.READY, sf.state)
        assertEquals("ILCE-7RM3", sf.report!!.modelName)
        assertEquals("/version.txt build map", sf.report!!.modelSource)
        assertTrue(sf.report!!.warnings.any { it.contains("ProductInfo(1,1)") })

        val unsupported = FakeSessionTransport().apply { productInfoModel = "ILCE-9" }
        val su = newManager(FakeM2Gateway(unsupported)).runM2Probe()
        assertEquals(M2State.FAILED, su.state)
        assertEquals("UNSUPPORTED_CAMERA_MODEL", su.errorCode)
        assertEquals("incompatible", su.report!!.compatibilityStatus)
        assertEquals(1, unsupported.releaseCount)

        val unknown = FakeSessionTransport().apply {
            productInfoResponseCode = 2
            versionTxt = "99999_unknown\n"
        }
        val sk = newManager(FakeM2Gateway(unknown)).runM2Probe()
        assertEquals(M2State.FAILED, sk.state)
        assertEquals("MODEL_CHECK_FAILED", sk.errorCode)
        assertEquals(1, unknown.releaseCount)
    }

    @Test
    fun preconditions_failWithoutOpeningTransport() {
        val t = FakeSessionTransport()
        val cases = listOf(
            FakeM2Gateway(t, device = null) to "NO_ACTIVE_DEVICE",
            FakeM2Gateway(t, connectionHandle = null) to "NO_ACTIVE_CONNECTION",
            FakeM2Gateway(t, device = DEFAULT_DEVICE.copy(productId = 0x0BFF)) to "INVALID_CAMERA_MODE",
            FakeM2Gateway(t, permissionGranted = false) to "PERMISSION_DENIED"
        )
        for ((gw, expectedCode) in cases) {
            val snap = newManager(gw).runM2Probe()
            assertEquals(M2State.FAILED, snap.state)
            assertEquals(expectedCode, snap.errorCode)
            assertEquals(0, gw.openTransportCount)
        }
    }

    @Test
    fun authFailure_commMismatch_cancel_andCloseTerminalOnExit() {
        val authFail = FakeSessionTransport().apply { authFinalStatus = 0 }
        val sAuth = newManager(FakeM2Gateway(authFail)).runM2Probe()
        assertEquals(M2State.FAILED, sAuth.state)
        assertEquals("M2_AUTH_FAILED", sAuth.errorCode)
        assertEquals(1, authFail.releaseCount)

        val commBad = FakeSessionTransport().apply { commOut = "other_proc\n" }
        val sComm = newManager(FakeM2Gateway(commBad)).runM2Probe()
        assertEquals(M2State.FAILED, sComm.state)
        assertEquals("IM_ELF_COMM_MISMATCH", sComm.errorCode)
        assertEquals(1, commBad.releaseCount)

        val cancelT = FakeSessionTransport()
        lateinit var mgr: M2SessionManager
        mgr = newManager(FakeM2Gateway(cancelT), onState = { snap ->
            if (snap.state == M2State.INSPECTING_CAMERA) mgr.cancelM2Probe()
        })
        val sCancel = mgr.runM2Probe()
        assertEquals(M2State.CANCELLED, sCancel.state)
        assertEquals("M2_CANCELLED", sCancel.errorCode)
        assertEquals(1, cancelT.releaseCount)

        val closeT = FakeSessionTransport()
        val sClose = newManager(FakeM2Gateway(closeT), closeTerminalOnExit = true).runM2Probe()
        assertEquals(M2State.READY, sClose.state)
        assertEquals(listOf(true, false), closeT.termEnableCalls)
        assertEquals(1, closeT.releaseCount)
        assertNull(sClose.errorCode)
    }
}