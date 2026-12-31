/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * M3.6 Phase 2 JVM tests: native release-set registry, v3.6.3 asset integrity,
 * cross-version pairing rejection, and >1 MiB multi-chunk Senser framing.
 */
package com.example.myapplication

import com.example.myapplication.camera.M1UsbDeviceInfo
import com.example.myapplication.camera.M2Gateway
import com.example.myapplication.camera.M3DeployConfig
import com.example.myapplication.camera.M3DeployResult
import com.example.myapplication.camera.M3ElfTemplateProvider
import com.example.myapplication.camera.M3Orchestrator
import com.example.myapplication.camera.M3PayloadRegistry
import com.example.myapplication.camera.M3State
import com.example.myapplication.camera.M3Transport
import com.example.myapplication.camera.M3TransportFactory
import com.example.myapplication.camera.M3Validation
import com.example.myapplication.camera.M3ValidationException
import com.example.myapplication.camera.PayloadTransportMode
import com.example.myapplication.camera.PayloadValidationStatus
import com.example.myapplication.camera.SenserEndpointInfo
import com.example.myapplication.camera.SenserEndpointSelection
import com.example.myapplication.camera.SenserFileTransfer
import com.example.myapplication.camera.SenserModeTransport
import com.example.myapplication.camera.SenserPacketHeader
import com.example.myapplication.camera.SenserSequenceStore
import com.example.myapplication.camera.SenserServiceModeProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class M3PayloadRegistryAndMultiChunkTest {

    private fun resolveRepoRoot(): File {
        val candidates = listOf(
            File("."),
            File(".."),
            File("../.."),
        )
        return candidates.firstOrNull { File(it, "assets/payloads").isDirectory }
            ?: throw AssertionError("Could not locate repo root with assets/payloads/")
    }

    private fun readAsset(relativePath: String): ByteArray =
        File(resolveRepoRoot(), relativePath).readBytes()

    private class ChunkRecordingSenserTransport : SenserModeTransport {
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

        val recordedFrames = mutableListOf<ByteArray>()
        private val inQueue = ArrayDeque<Byte>()
        private var currentPacketTotal = 0
        private var currentPacketReceived = 0
        private var currentHeader: SenserPacketHeader? = null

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
            recordedFrames.add(frame)
            val hdr = SenserServiceModeProtocol.unpackSenserHeader(frame)
            val chunkLen = frame.size - SenserServiceModeProtocol.SENSER_HEADER_SIZE
            if (currentHeader == null) {
                currentHeader = hdr
                currentPacketTotal = hdr.size.toInt()
                currentPacketReceived = 0
            }
            currentPacketReceived += chunkLen
            if (currentPacketReceived >= currentPacketTotal) {
                val replyHdr = ByteBuffer.allocate(SenserServiceModeProtocol.SENSER_HEADER_SIZE)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(0)
                    .putShort(hdr.pFunc.toShort())
                    .putShort(hdr.sequence.toShort())
                    .put(0)
                    .put(0)
                    .put(0)
                    .put(1)
                    .array()
                replyHdr.forEach { inQueue.addLast(it) }
                currentHeader = null
                currentPacketTotal = 0
                currentPacketReceived = 0
            }
            return length
        }

        override fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            val n = minOf(length, inQueue.size)
            for (i in 0 until n) buffer[i] = inQueue.removeFirst()
            return n
        }

        override fun clearHaltCommandOut(timeoutMs: Int) {}
        override fun clearHaltCommandIn(timeoutMs: Int) {}
        override fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int = length
        override fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int = 0
        override fun clearHaltTerminalOut(timeoutMs: Int) {}
        override fun isConnected(): Boolean = true
        override fun release() {}
    }

    private class NoopM3Transport : M3Transport {
        var anyCallMade = false
        override fun currentSequence(): Int = 1
        override fun setSequence(nextSequence: Int) { anyCallMade = true }
        override fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int {
            anyCallMade = true
            return 1
        }
        override fun shellCommand(cmd: String, timeoutMs: Long): String {
            anyCallMade = true
            return ""
        }
        override fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray {
            anyCallMade = true
            return ByteArray(length)
        }
        override fun release() {}
    }

    @Test
    fun registryContainsOnlyPhysicallyValidatedV363FullAndRejectsLegacyIds() {
        val catalogue = M3PayloadRegistry.listCatalogue()
        assertEquals(1, catalogue.size)

        val full = M3PayloadRegistry.resolve(M3PayloadRegistry.PAYLOAD_ID_V363_FULL)
        assertEquals(setOf(M3PayloadRegistry.PAYLOAD_ID_V363_FULL), catalogue.map { it.flavor.id }.toSet())
        assertEquals(M3PayloadRegistry.DEFAULT_PAYLOAD_ID, full.flavor.id)
        assertEquals(M3PayloadRegistry.RELEASE_V363, full.releaseSet.releaseVersion)
        assertEquals(PayloadTransportMode.MULTI_CHUNK, full.flavor.transportMode)
        assertEquals(PayloadValidationStatus.PHYSICALLY_VALIDATED, full.flavor.validationStatus)
        assertEquals(M3PayloadRegistry.V363_FULL_SIZE_BYTES, full.flavor.sizeBytes)
        assertEquals(M3PayloadRegistry.V363_FULL_SHA256, full.flavor.sha256Hex)
        assertEquals(33, full.flavor.features.size)
        assertTrue(full.flavor.features.any { it.startsWith("Dual HUD:") })
        assertTrue(full.flavor.features.any { it.contains("Full deployment includes the required kernel module") })
        assertFalse(full.flavor.features.any { it.contains("requires optional kernel module") })
        assertTrue(full.flavor.requiresKernelModule)
        assertTrue(full.flavor.features.any { it.contains("off by default") })
        assertNotNull(M3PayloadRegistry.requireKernelModuleSpec(full))
        assertNotNull(full.releaseSet.lutBundle)
        assertNull(full.releaseSet.dualHudPayload)

        // Config defaults must stay synchronized with the exact selected registry entry.
        val defaultConfig = M3DeployConfig()
        assertEquals(full.flavor.id, defaultConfig.payloadId)
        assertEquals(full.releaseSet.releaseVersion, defaultConfig.releaseVersion)
        assertEquals(full.flavor.sizeBytes, defaultConfig.expectedSizeBytes)
        assertEquals(full.flavor.sha256Hex, defaultConfig.expectedSha256Hex)

        assertEquals(full.flavor.id, M3PayloadRegistry.resolve(null).flavor.id)
        assertEquals(full.flavor.id, M3PayloadRegistry.resolve("  ").flavor.id)

        for (unknownId in listOf("legacy_en", "../etc/passwd")) {
            try {
                M3PayloadRegistry.resolve(unknownId)
                fail("Expected UNKNOWN_PAYLOAD_ID for '$unknownId'")
            } catch (e: M3ValidationException) {
                assertEquals("UNKNOWN_PAYLOAD_ID", e.code)
            }
        }
    }

    @Test
    fun allBundledRegistryAssetsMatchPinnedSizesHashesAndVermagic() {
        for (bundle in M3PayloadRegistry.listCatalogue()) {
            val soBytes = readAsset(bundle.flavor.assetPath)
            M3Validation.validateArm32SharedElf(
                data = soBytes,
                expectedSizeBytes = bundle.flavor.sizeBytes,
                expectedSha256Hex = bundle.flavor.sha256Hex,
            )

            bundle.releaseSet.kernelModule?.let { kmod ->
                val kmodBytes = readAsset(kmod.assetPath)
                M3Validation.validateArm32KmodElf(
                    bytes = kmodBytes,
                    expectedSizeBytes = kmod.sizeBytes,
                    expectedSha256Hex = kmod.sha256Hex,
                    requiredVermagic = kmod.vermagic,
                )
            }

            bundle.releaseSet.lutBundle?.let { lut ->
                val lutBytes = readAsset(lut.assetPath)
                M3Validation.validateLutBundle(
                    bytes = lutBytes,
                    expectedSizeBytes = lut.sizeBytes,
                    expectedSha256Hex = lut.sha256Hex,
                )
            }

            bundle.releaseSet.dualHudPayload?.let { hud ->
                val hudBytes = readAsset(hud.assetPath)
                M3Validation.validateDualHudPayload(
                    bytes = hudBytes,
                    expectedSizeBytes = hud.sizeBytes,
                    expectedSha256Hex = hud.sha256Hex,
                )
            }
        }

        // Verify default M3Validation kmod constants match v3.6.3 a7r3_fl4.ko
        val v363Kmod = readAsset(M3PayloadRegistry.V363_KMOD_SPEC.assetPath)
        M3Validation.validateArm32KmodElf(v363Kmod)
        val corrupted = v363Kmod.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        try {
            M3Validation.validateArm32KmodElf(corrupted)
            fail("Expected KMOD_HASH_MISMATCH for corrupted a7r3_fl4.ko")
        } catch (e: M3ValidationException) {
            assertEquals("KMOD_HASH_MISMATCH", e.code)
        }
    }

    @Test
    fun v363FullPayloadUsesExactTwoChunkSenserFramingWithSequenceContinuity() {
        val fullBundle = M3PayloadRegistry.resolve(M3PayloadRegistry.PAYLOAD_ID_V363_FULL)
        val fullSoBytes = readAsset(fullBundle.flavor.assetPath)
        assertEquals(1_113_712, fullSoBytes.size)

        val remotePath = "/tmp_bt/demo_native_tab7_ram.so"
        val startSeq = 7
        val frame = SenserFileTransfer.buildWriteFrame(
            remotePath = remotePath,
            data = fullSoBytes,
            sequence = startSeq,
        )
        // 4 B FileControl header + 32 B padded filename + 1,113,712 B .so = 1,113,748 B
        assertEquals(1_113_748, frame.payload.size)
        assertEquals(startSeq + 1, frame.nextSequence)

        val fakeRaw = ChunkRecordingSenserTransport()
        val store = SenserSequenceStore()
        val connHandle = Any()
        store.save(connHandle, startSeq)
        val gateway = object : M2Gateway {
            override fun getActiveDevice() = M1UsbDeviceInfo(
                deviceId = 1,
                deviceName = "/dev/bus/usb/001/001",
                vendorId = SenserServiceModeProtocol.SONY_VID,
                productId = SenserServiceModeProtocol.SENSER_PID,
            )
            override fun getActiveConnectionHandle(): Any = connHandle
            override fun hasPermission(deviceId: Int): Boolean = true
            override fun openTransport(deviceId: Int): SenserModeTransport = fakeRaw
        }
        val m3Transport = M3TransportFactory(gateway, store, sleeper = {}).open()
        assertEquals(startSeq, m3Transport.currentSequence())

        val rc = m3Transport.sendSenserPacket(
            SenserFileTransfer.SONY_PFUNC_FILE_CONTROL,
            frame.payload,
        )
        assertEquals(1, rc)
        assertEquals(startSeq + 1, m3Transport.currentSequence())
        assertEquals(startSeq + 1, store.get(connHandle))

        assertEquals(2, fakeRaw.recordedFrames.size)
        val f1 = fakeRaw.recordedFrames[0]
        val f2 = fakeRaw.recordedFrames[1]
        val h1 = SenserServiceModeProtocol.unpackSenserHeader(f1)
        val h2 = SenserServiceModeProtocol.unpackSenserHeader(f2)

        assertEquals(1_113_748L, h1.size)
        assertEquals(SenserFileTransfer.SONY_PFUNC_FILE_CONTROL, h1.pFunc)
        assertEquals(startSeq, h1.sequence)
        assertEquals(1_048_588, f1.size)

        assertEquals(65_172L, h2.size)
        assertEquals(SenserFileTransfer.SONY_PFUNC_FILE_CONTROL, h2.pFunc)
        assertEquals(startSeq, h2.sequence)
        assertEquals(65_184, f2.size)

        val reassembled = ByteArray(frame.payload.size)
        f1.copyInto(reassembled, 0, SenserServiceModeProtocol.SENSER_HEADER_SIZE, f1.size)
        f2.copyInto(reassembled, SenserServiceModeProtocol.SENSER_MAX_SIZE, SenserServiceModeProtocol.SENSER_HEADER_SIZE, f2.size)
        assertArrayEquals(frame.payload, reassembled)
    }

    @Test
    fun upperLayerGuardsRejectOversizedLogicalUploadsBeforeCameraMutation() {
        val oversized = ByteArray(M3Validation.MAX_LOGICAL_UPLOAD_BYTES + 1)
        try {
            SenserFileTransfer.buildWriteFrame("/tmp_bt/addon_ram.so", oversized, sequence = 1)
            fail("Expected WRITE_SIZE_EXCEEDS_MAX")
        } catch (e: M3ValidationException) {
            assertEquals("WRITE_SIZE_EXCEEDS_MAX", e.code)
        }

        val fakeRaw = ChunkRecordingSenserTransport()
        val store = SenserSequenceStore()
        val gateway = object : M2Gateway {
            override fun getActiveDevice() = M1UsbDeviceInfo(
                deviceId = 1,
                deviceName = "/dev/bus/usb/001/001",
                vendorId = SenserServiceModeProtocol.SONY_VID,
                productId = SenserServiceModeProtocol.SENSER_PID,
            )
            override fun getActiveConnectionHandle(): Any = Any()
            override fun hasPermission(deviceId: Int): Boolean = true
            override fun openTransport(deviceId: Int): SenserModeTransport = fakeRaw
        }
        val m3Transport = M3TransportFactory(gateway, store, sleeper = {}).open()
        try {
            m3Transport.sendSenserPacket(
                SenserFileTransfer.SONY_PFUNC_FILE_CONTROL,
                ByteArray(M3Validation.MAX_LOGICAL_FILE_CONTROL_BYTES + 1),
            )
            fail("Expected IllegalArgumentException for oversized logical FileControl payload")
        } catch (_: IllegalArgumentException) {
            assertTrue(fakeRaw.recordedFrames.isEmpty())
        }

        // Orchestrator must fail closed on hash mismatch before any transport call
        val stages = mutableListOf<M3State>()
        val orchestrator = M3Orchestrator(
            templates = object : M3ElfTemplateProvider {
                override fun template(name: String): ByteArray = ByteArray(0)
            },
            onStateChanged = { stages.add(it) },
        )
        val noop = NoopM3Transport()
        val fullBundle = M3PayloadRegistry.resolve(M3PayloadRegistry.PAYLOAD_ID_V363_FULL)
        val badSo = readAsset(fullBundle.flavor.assetPath).also {
            it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte()
        }
        val res = orchestrator.deploy(
            transport = noop,
            payloadProvider = { badSo },
            config = M3DeployConfig(
                payloadId = fullBundle.flavor.id,
                releaseVersion = fullBundle.releaseSet.releaseVersion,
                expectedSizeBytes = fullBundle.flavor.sizeBytes,
                expectedSha256Hex = fullBundle.flavor.sha256Hex,
                userConfirmedMutations = true,
            ),
        )
        assertTrue(res is M3DeployResult.Failure)
        assertEquals("PAYLOAD_SHA256_MISMATCH", (res as M3DeployResult.Failure).code)
        assertTrue(!noop.anyCallMade)
        assertTrue(M3State.PREPARING_TMPBT !in stages)
    }
}
