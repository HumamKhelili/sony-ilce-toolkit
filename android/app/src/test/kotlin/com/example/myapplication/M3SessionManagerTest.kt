package com.example.myapplication

import com.example.myapplication.camera.M1UsbDeviceInfo
import com.example.myapplication.camera.M2Gateway
import com.example.myapplication.camera.M2RuntimeReport
import com.example.myapplication.camera.M2SessionSnapshot
import com.example.myapplication.camera.M2State
import com.example.myapplication.camera.M3DeployConfig
import com.example.myapplication.camera.M3ElfTemplateProvider
import com.example.myapplication.camera.M3SessionManager
import com.example.myapplication.camera.M3SessionSnapshot
import com.example.myapplication.camera.M3State
import com.example.myapplication.camera.M3Transport
import com.example.myapplication.camera.SenserModeTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeoutException

class M3SessionManagerTest {
    private val serviceDevice = M1UsbDeviceInfo(
        deviceId = 2001,
        deviceName = "Sony Service Mode (0x0336)",
        vendorId = 0x054C,
        productId = 0x0336,
    )

    private fun resolveFixture(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() }
            ?: error("Fixture not found from ${File(".").absolutePath}; tried ${candidates.toList()}")

    private val templateProvider = object : M3ElfTemplateProvider {
        private val dir = resolveFixture(
            "src/main/assets/m3_templates",
            "android/app/src/main/assets/m3_templates",
        )

        override fun template(name: String): ByteArray = File(dir, "$name.bin").readBytes()
    }

    private fun payloadBytes(): ByteArray = resolveFixture(
        "../../assets/payloads/demo_native_tab7_ram_en.so",
        "assets/payloads/demo_native_tab7_ram_en.so",
    ).readBytes()

    private fun readyM2(
        device: M1UsbDeviceInfo? = serviceDevice,
        pingOk: Boolean = true,
        modelName: String? = "ILCE-7RM3",
        compatibilityStatus: String = "compatible",
        firmwareVerified: Boolean = true,
        state: M2State = M2State.READY,
    ): M2SessionSnapshot = M2SessionSnapshot(
        state = state,
        message = "M2 ready",
        device = device,
        pingOk = pingOk,
        pingResponse = if (pingOk) "M2_PING_OK" else null,
        report = M2RuntimeReport(
            modelName = modelName,
            compatibilityStatus = compatibilityStatus,
            firmwareVerified = firmwareVerified,
            imElfPid = 158,
            imElfMatchesDefault158 = true,
        ),
    )

    private class FakeGateway(var device: M1UsbDeviceInfo? = null, var permitted: Boolean = true) : M2Gateway {
        override fun getActiveDevice(): M1UsbDeviceInfo? = device
        override fun getActiveConnectionHandle(): Any? = device
        override fun hasPermission(deviceId: Int): Boolean = permitted
        override fun openTransport(deviceId: Int): SenserModeTransport =
            error("Unexpected openTransport in M3SessionManagerTest")
    }

    private class FakeM3Transport(
        var onShellCommand: ((String) -> String?)? = null,
    ) : M3Transport {
        var seq = 0
        var remounted = false
        var releaseCalls = 0
        val commands = mutableListOf<String>()
        val uploadedMd5s = mutableMapOf<String, String>()

        override fun currentSequence(): Int = seq
        override fun setSequence(nextSequence: Int) {
            seq = nextSequence and 0xFFFF
        }

        override fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int {
            if (pFunc == 0xFF01) {
                require(payload.size >= 4) { "FileControl payload too short: ${payload.size}" }
                val fnSize = (payload[2].toInt() and 0xFF) or ((payload[3].toInt() and 0xFF) shl 8)
                require(fnSize > 0 && 4 + fnSize <= payload.size) { "Invalid FileControl fnSize: $fnSize" }
                val pathBytes = payload.copyOfRange(4, 4 + fnSize)
                val remotePath = pathBytes.toString(Charsets.UTF_8).trimEnd('\u0000')
                require(remotePath.isNotEmpty()) { "Empty remote path in FileControl payload" }
                val pad = (4 - (fnSize % 4)) % 4
                val dataOffset = 4 + fnSize + pad
                require(dataOffset <= payload.size) { "Invalid FileControl dataOffset: $dataOffset > ${payload.size}" }
                val data = payload.copyOfRange(dataOffset, payload.size)
                uploadedMd5s[remotePath] = com.example.myapplication.camera.M3Validation.md5HexLower(data)
            }
            return 1
        }

        override fun shellCommand(cmd: String, timeoutMs: Long): String {
            commands.add(cmd)
            onShellCommand?.invoke(cmd)?.let { return it }
            return when {
                cmd.contains("wake_lock") -> ""
                cmd.contains("remount,size=16M") -> {
                    remounted = true
                    ""
                }
                cmd.contains("-d /tmp_bt") -> "DIR_OK"
                cmd.contains("chmod") -> "RC_0"
                cmd.contains("/proc/mounts") -> if (remounted) {
                    "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=16384k 0 0"
                } else {
                    "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0"
                }
                cmd.contains("df -k") -> """
                    Filesystem     1K-blocks    Used Available Use% Mounted on
                    none               16384      12     16372   1% /tmp_bt
                """.trimIndent()
                cmd.contains("pidof im.elf") -> "158"
                cmd.contains("/comm") -> "im.elf"
                cmd.contains("readlink") -> "/usr/bin/im.elf"
                cmd.contains("/maps") -> """
                    40100000-401f0000 r-xp 00000000 00:01 1 /lib/libc-2.11.2.so
                    40200000-40204000 r-xp 00000000 00:01 2 /lib/libdl-2.11.2.so
                    40300000-40310000 r-xp 00000000 00:01 3 /lib/libObj.so
                    40400000-40410000 r-xp 00000000 00:01 4 /lib/viewUnified2.so
                    40500000-40510000 r-xp 00000000 00:01 5 /lib/libBizFw.so
                    40600000-40610000 r-xp 00000000 00:01 6 /lib/libInfraFsys.so
                """.trimIndent()
                cmd.contains("md5sum") -> {
                    val path = cmd.substringAfter("md5sum ").trim().substringBefore(' ').trim('\'', '"')
                    val md5 = uploadedMd5s[path] ?: ""
                    if (md5.isEmpty()) "" else "$md5  $path"
                }
                cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_") -> "15b00000\nSVC_RC_0"
                cmd.contains("/tmp_bt/sdk_cflush; echo SVC_RC_") -> "00000000\nSVC_RC_0"
                cmd.contains("/tmp_bt/sdk_munmap; echo SVC_RC_") -> "00000000\nSVC_RC_0"
                cmd.contains("sdk_mem_writer") -> "WR_0"
                cmd.contains("/tmp_bt/sdk_dlopen; echo DL_RC_") -> "DL_RC_0"
                cmd.contains("addon.log") -> "addon init ok"
                else -> ""
            }
        }

        override fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray =
            byteArrayOf(0x78, 0x56, 0x34, 0x12, 0x00, 0x00, 0x00, 0x00)

        override fun release() {
            releaseCalls++
        }
    }

    @Test
    fun unconfirmedDeployRejectedBeforeOpeningTransport() {
        var opened = 0
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { opened++; FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = false))
        assertEquals(M3State.AWAITING_CONFIRMATION, snap.state)
        assertEquals("CONFIRMATION_REQUIRED", snap.errorCode)
        assertEquals(0, opened)
    }

    @Test
    fun m2PreconditionsBlockDeployBeforeOpeningTransport() {
        var opened = 0
        val cases = listOf(
            readyM2(state = M2State.IDLE) to "M2_NOT_READY",
            readyM2(pingOk = false) to "M2_NOT_READY",
            readyM2(device = serviceDevice.copy(deviceId = 9999)) to "M2_STALE_DEVICE",
            readyM2(modelName = "ILCE-7M3") to "MODEL_OR_FIRMWARE_UNVERIFIED",
            readyM2(firmwareVerified = false) to "MODEL_OR_FIRMWARE_UNVERIFIED",
            readyM2(compatibilityStatus = "unknown") to "MODEL_OR_FIRMWARE_UNVERIFIED",
        )
        for ((m2Snap, expectedCode) in cases) {
            val mgr = M3SessionManager(
                gateway = FakeGateway(serviceDevice),
                transportOpener = { opened++; FakeM3Transport() },
                templates = templateProvider,
                payloadProvider = ::payloadBytes,
                m2StatusProvider = { m2Snap },
            )
            val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
            assertEquals(M3State.FAILED, snap.state)
            assertEquals(expectedCode, snap.errorCode)
        }
        assertEquals(0, opened)
    }

    @Test
    fun successfulDeployEmitsSingleFinalLoadedSnapshotWithMetadata() {
        val transport = FakeM3Transport()
        val events = mutableListOf<M3SessionSnapshot>()
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
            onStateChanged = { events.add(it) },
        )

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true, openAfterDeploy = true))
        assertEquals(M3State.M3_LOADED, snap.state)
        assertEquals("/tmp_bt/addon_ram.so", snap.slotPath)
        assertEquals(158, snap.pid)
        assertEquals("0x12345678", snap.dlopenHandleHex)
        assertEquals("addon init ok", snap.addonLogTail)
        assertTrue(snap.openAfterDeploy)
        assertFalse(snap.poisonedRebootRequired)
        assertFalse(snap.cancelAllowed)
        assertFalse(snap.isRunning)
        assertEquals(1, transport.releaseCalls)
        assertEquals(1, events.count { it.state == M3State.M3_LOADED })
        assertTrue(events.indexOfFirst { it.state == M3State.UPLOADING_PAYLOAD } < events.indexOfFirst { it.state == M3State.ALLOCATING_STUB_PAGE })
        assertTrue(transport.commands.any { it.contains(": > /tmp_bt/addon_open") })
    }

    @Test
    fun cancelDuringUploadingPayloadStopsBeforeAllocatingStubPage() {
        val transport = FakeM3Transport()
        var cancelOutcome: Map<String, Any?>? = null
        val events = mutableListOf<M3SessionSnapshot>()
        lateinit var mgr: M3SessionManager
        mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
            onStateChanged = { events.add(it) },
        )
        transport.onShellCommand = { cmd ->
            if (cmd.contains("addon_ram")) {
                cancelOutcome = mgr.cancelM3Deploy()
            }
            null
        }

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(true, cancelOutcome?.get("cancelAccepted"))
        assertEquals(M3State.CANCELLED, snap.state)
        assertFalse(snap.poisonedRebootRequired)
        assertFalse(events.any { it.state == M3State.ALLOCATING_STUB_PAGE })
        assertFalse(transport.commands.any { it.contains("/tmp_bt/sdk_mmap; echo SVC_RC_") })
        assertEquals(1, transport.releaseCalls)
    }

    @Test
    fun cancelDuringAllocatingStubPageIsRefusedAndDeployCompletes() {
        val transport = FakeM3Transport()
        var cancelOutcome: Map<String, Any?>? = null
        lateinit var mgr: M3SessionManager
        mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )
        transport.onShellCommand = { cmd ->
            if (cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_")) {
                cancelOutcome = mgr.cancelM3Deploy()
            }
            null
        }

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(false, cancelOutcome?.get("cancelAccepted"))
        assertFalse(mgr.isPrePtraceCancelled())
        assertEquals(M3State.M3_LOADED, snap.state)
        assertEquals(1, transport.releaseCalls)
    }

    @Test
    fun poisonedStateSurvivesDisconnectAndBlocksSubsequentDeploy() {
        var openCount = 0
        val transport = FakeM3Transport()
        transport.onShellCommand = { cmd ->
            if (cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_")) {
                throw TimeoutException("simulated mmap timeout")
            }
            null
        }
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { openCount++; transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )

        val poisoned = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, poisoned.state)
        assertTrue(poisoned.poisonedRebootRequired)
        assertTrue(poisoned.munmapSkipped)
        assertFalse(transport.commands.any { it.contains("/tmp_bt/sdk_munmap") })
        assertEquals(1, transport.releaseCalls)
        assertEquals(1, openCount)

        mgr.onUsbDisconnectedOrNormalMode("USB device detached.")
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, mgr.getCurrentSnapshot().state)
        assertTrue(mgr.isPoisonedRebootRequired)

        val retry = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, retry.state)
        assertEquals("POISONED_REBOOT_REQUIRED", retry.errorCode)
        assertEquals(1, openCount)
    }

    @Test
    fun loadedStateRemainsVisibleWithWarningAfterDisconnectOrNormalMode() {
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )
        assertEquals(M3State.M3_LOADED, mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true)).state)

        mgr.onUsbDisconnectedOrNormalMode("Camera returned to Normal USB Mode (0x0BFF).")
        val after = mgr.getCurrentSnapshot()
        assertEquals(M3State.M3_LOADED, after.state)
        assertEquals(1, after.warnings.count { it.contains("RAM addon remains loaded") })

        mgr.onUsbDisconnectedOrNormalMode("USB device detached.")
        assertEquals(1, mgr.getCurrentSnapshot().warnings.count { it.contains("RAM addon remains loaded") })
    }

    @Test
    fun failedDeployResetsToIdleOnDisconnect() {
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2(pingOk = false) },
        )
        assertEquals(M3State.FAILED, mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true)).state)

        mgr.onUsbDisconnectedOrNormalMode("USB device closed.")
        assertEquals(M3State.IDLE, mgr.getCurrentSnapshot().state)
    }
}