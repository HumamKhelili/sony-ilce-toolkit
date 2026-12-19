package com.example.myapplication.camera

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SenserAuthManager {

    companion object {
        const val TAG = "SenserAuthManager"
        const val MSC_PID = 0x0BFF
        const val SENSER_PID = 0x0336
        const val AUTH_PACKET_SIZE = 516

        fun leftRotate(n: Int, b: Int): Int {
            return (n shl b) or (n ushr (32 - b))
        }

        fun sha1(message: ByteArray, length: Int = -1): ByteArray {
            val msgLen = message.size
            val trailerLen = if (length < 0) msgLen else length
            var h0 = 0x67452301
            var h1 = 0xEFCDAB89.toInt()
            var h2 = 0x98BADCFE.toInt()
            var h3 = 0x10325476
            var h4 = 0xC3D2E1F0.toInt()

            val zeroPadLen = ((56 - (msgLen + 1) % 64) + 64) % 64
            val paddedLen = msgLen + 1 + zeroPadLen + 8
            val padded = ByteArray(paddedLen)
            System.arraycopy(message, 0, padded, 0, msgLen)
            padded[msgLen] = 0x80.toByte()

            val bitLen = trailerLen.toLong() * 8
            val bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            bb.putLong(bitLen)
            val bitLenBytes = bb.array()
            System.arraycopy(bitLenBytes, 0, padded, paddedLen - 8, 8)

            val w = IntArray(80)
            for (i in 0 until paddedLen step 64) {
                for (j in 0 until 16) {
                    val idx = i + j * 4
                    w[j] = ((padded[idx].toInt() and 0xFF) shl 24) or
                            ((padded[idx + 1].toInt() and 0xFF) shl 16) or
                            ((padded[idx + 2].toInt() and 0xFF) shl 8) or
                            (padded[idx + 3].toInt() and 0xFF)
                }
                for (j in 16 until 80) {
                    w[j] = leftRotate(w[j - 3] xor w[j - 8] xor w[j - 14] xor w[j - 16], 1)
                }

                var a = h0
                var b = h1
                var c = h2
                var d = h3
                var e = h4

                for (j in 0 until 80) {
                    val f: Int
                    val k: Int
                    if (j in 0..19) {
                        f = d xor (b and (c xor d))
                        k = 0x5A827999
                    } else if (j in 20..39) {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    } else if (j in 40..59) {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDC.toInt()
                    } else {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                    val temp = leftRotate(a, 5) + f + e + k + w[j]
                    e = d
                    d = c
                    c = leftRotate(b, 30)
                    b = a
                    a = temp
                }

                h0 += a
                h1 += b
                h2 += c
                h3 += d
                h4 += e
            }

            val result = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
            result.putInt(h0)
            result.putInt(h1)
            result.putInt(h2)
            result.putInt(h3)
            result.putInt(h4)
            return result.array()
        }

        fun sha1Faulty(message: ByteArray): ByteArray {
            return sha1(message, message.size and 0x1F)
        }

        fun validateReadResult(readLen: Int, expectedSize: Int = AUTH_PACKET_SIZE) {
            if (readLen < 0) {
                throw RuntimeException("Bulk read failed with error code $readLen")
            }
            if (readLen == 0) {
                throw RuntimeException("Bulk read returned 0 bytes")
            }
            if (readLen < expectedSize) {
                throw RuntimeException("Short read: expected $expectedSize bytes, got $readLen bytes. Incomplete packet rejected.")
            }
        }

        fun validateWriteResult(sent: Int, expectedSize: Int = AUTH_PACKET_SIZE) {
            if (sent < 0) {
                throw RuntimeException("Bulk write failed with error code $sent")
            }
            if (sent == 0) {
                throw RuntimeException("Bulk write returned 0 bytes")
            }
            if (sent < expectedSize) {
                throw RuntimeException("Short write: expected $expectedSize bytes, sent $sent bytes. Incomplete transfer rejected.")
            }
        }
    }

    internal interface SenserUsbTransport {
        fun controlTransfer(
            requestType: Int,
            request: Int,
            value: Int,
            index: Int,
            buffer: ByteArray?,
            length: Int,
            timeout: Int
        ): Int

        fun bulkWrite(data: ByteArray, length: Int, timeout: Int): Int
        fun bulkRead(buffer: ByteArray, length: Int, timeout: Int): Int
        fun clearHaltOut(timeout: Int)
        fun clearHaltIn(timeout: Int)
        fun release()
    }

    /**
     * Executes the M1 Mass Storage -> Service Mode handshake using the active connection
     * managed by the canonical [UsbConnectionManager].
     */
    fun executeM1Switch(connectionManager: UsbConnectionManager): Map<String, Any?> {
        val device = connectionManager.activeDevice
            ?: throw IllegalStateException("No active USB device in UsbConnectionManager")
        val connection = connectionManager.activeConnection
            ?: throw IllegalStateException("No active UsbDeviceConnection in UsbConnectionManager")
        return executeM1Switch(device, connection)
    }

    /**
     * Sends the upstream StopSenser vendor control request (0x43, 1, 0xC800, 0x2855, empty payload)
     * using the active Service Mode connection managed by [UsbConnectionManager].
     * Never retries automatically.
     */
    fun executeStopSenser(connectionManager: UsbConnectionManager): Map<String, Any?> {
        val device = connectionManager.activeDevice
            ?: throw IllegalStateException("No active USB device in UsbConnectionManager")
        val connection = connectionManager.activeConnection
            ?: throw IllegalStateException("No active UsbDeviceConnection in UsbConnectionManager")
        return executeStopSenser(device, connection)
    }

    fun executeStopSenser(device: UsbDevice, connection: UsbDeviceConnection): Map<String, Any?> {
        return executeStopSenserWithTransport(device.productId) {
            val intf: UsbInterface? = if (device.interfaceCount > 0) device.getInterface(0) else null
            if (intf != null) {
                connection.claimInterface(intf, true)
            }
            object : SenserUsbTransport {
                override fun controlTransfer(
                    requestType: Int,
                    request: Int,
                    value: Int,
                    index: Int,
                    buffer: ByteArray?,
                    length: Int,
                    timeout: Int
                ): Int = connection.controlTransfer(requestType, request, value, index, buffer, length, timeout)

                override fun bulkWrite(data: ByteArray, length: Int, timeout: Int): Int = -1
                override fun bulkRead(buffer: ByteArray, length: Int, timeout: Int): Int = -1
                override fun clearHaltOut(timeout: Int) {}
                override fun clearHaltIn(timeout: Int) {}
                override fun release() {
                    if (intf != null) {
                        try {
                            connection.releaseInterface(intf)
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    internal fun executeStopSenserWithTransport(
        pid: Int,
        openTransport: () -> SenserUsbTransport
    ): Map<String, Any?> {
        if (pid == MSC_PID) {
            return mapOf(
                "success" to true,
                "status" to "already_normal",
                "message" to "Camera is already in Mass Storage Mode (0x0BFF)."
            )
        }
        if (pid != SENSER_PID) {
            throw IllegalArgumentException("Unexpected PID 0x%04X: expected Service Mode (0x0336)".format(pid))
        }

        val transport = openTransport()
        try {
            // Upstream SonySenserAuthDevice.SONY_VendorRequest_StopSenser = (1, 0xC800, 0x2855)
            // bmRequestType = 0x43, bRequest = 1, wValue = 0xC800, wIndex = 0x2855, empty payload.
            // Do NOT retry automatically; STALL or disconnect during mode switch is expected.
            try {
                val ctrlResult = transport.controlTransfer(0x43, 1, 0xC800, 0x2855, ByteArray(0), 0, 5000)
                if (ctrlResult < 0) {
                    Log.w(TAG, "StopSenser control transfer returned $ctrlResult (expected STALL or disconnect during transition)")
                }
            } catch (e: Exception) {
                Log.w(TAG, "StopSenser control transfer threw exception: ${e.message} (expected during transition)")
            }
            return mapOf(
                "success" to true,
                "status" to "stop_senser_sent",
                "message" to "StopSenser vendor request sent. Awaiting Mass Storage re-enumeration."
            )
        } finally {
            try {
                transport.release()
            } catch (_: Exception) {}
        }
    }

    /**
     * Executes the M1 Mass Storage -> Service Mode handshake over UsbDeviceConnection.
     */
    fun executeM1Switch(device: UsbDevice, connection: UsbDeviceConnection): Map<String, Any?> {
        return executeM1SwitchWithTransport(device.productId) {
            val intf: UsbInterface = device.getInterface(0)
            val claimed = connection.claimInterface(intf, true)
            if (!claimed) {
                throw IllegalStateException("Failed to claim USB interface 0")
            }

            var epOut: UsbEndpoint? = null
            var epIn: UsbEndpoint? = null

            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) {
                        epIn = ep
                    } else if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) {
                        epOut = ep
                    }
                }
            }

            if (epOut == null || epIn == null) {
                connection.releaseInterface(intf)
                throw IllegalStateException("Bulk endpoints (IN/OUT) not found on interface 0")
            }

            object : SenserUsbTransport {
                override fun controlTransfer(
                    requestType: Int,
                    request: Int,
                    value: Int,
                    index: Int,
                    buffer: ByteArray?,
                    length: Int,
                    timeout: Int
                ): Int = connection.controlTransfer(requestType, request, value, index, buffer, length, timeout)

                override fun bulkWrite(data: ByteArray, length: Int, timeout: Int): Int =
                    connection.bulkTransfer(epOut, data, length, timeout)

                override fun bulkRead(buffer: ByteArray, length: Int, timeout: Int): Int =
                    connection.bulkTransfer(epIn, buffer, length, timeout)

                override fun clearHaltOut(timeout: Int) {
                    connection.controlTransfer(0x02, 0x01, 0, epOut.address, null, 0, timeout)
                }

                override fun clearHaltIn(timeout: Int) {
                    connection.controlTransfer(0x02, 0x01, 0, epIn.address, null, 0, timeout)
                }

                override fun release() {
                    connection.releaseInterface(intf)
                }
            }
        }
    }

    internal fun executeM1SwitchWithTransport(
        pid: Int,
        openTransport: () -> SenserUsbTransport
    ): Map<String, Any?> {
        if (pid == SENSER_PID) {
            return mapOf("success" to true, "status" to "already_service", "message" to "Camera is already in Service Mode.")
        }
        if (pid != MSC_PID) {
            throw IllegalArgumentException("Unexpected PID 0x%04X: expected Mass Storage (0x0BFF)".format(pid))
        }

        val transport = openTransport()

        fun write(data: ByteArray): Int {
            var sent = -1
            for (attempt in 0 until 3) {
                sent = transport.bulkWrite(data, data.size, 5000)
                if (sent >= 0) break
                try {
                    transport.clearHaltOut(1000)
                } catch (_: Exception) {}
                Thread.sleep(50)
            }
            validateWriteResult(sent, data.size)
            return sent
        }

        fun read(size: Int): ByteArray {
            val buffer = ByteArray(size)
            var readLen = -1
            for (attempt in 0 until 3) {
                readLen = transport.bulkRead(buffer, size, 5000)
                if (readLen >= 0) break
                try {
                    transport.clearHaltIn(1000)
                } catch (_: Exception) {}
                Thread.sleep(50)
            }
            validateReadResult(readLen, size)
            return buffer
        }

        fun packet(cmd: Int, payload: ByteArray = ByteArray(0)): Pair<Int, ByteArray> {
            val header = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            header.putShort((cmd.inv() and 0xFFFF).toShort())
            header.putShort(0.toShort())

            val packetData = ByteArray(AUTH_PACKET_SIZE)
            System.arraycopy(header.array(), 0, packetData, 0, 4)
            System.arraycopy(payload, 0, packetData, 4, payload.size.coerceAtMost(AUTH_PACKET_SIZE - 4))

            write(packetData)
            val resp = read(AUTH_PACKET_SIZE)
            if (resp.size < 4) throw RuntimeException("Invalid response packet size: ${resp.size}")

            val respBb = ByteBuffer.wrap(resp).order(ByteOrder.BIG_ENDIAN)
            val got = respBb.short.toInt() and 0xFFFF
            val salt = respBb.short.toInt() and 0xFFFF
            val ret = (got.inv() and 0xFFFF) - salt

            val dataPayload = if (resp.size > 4) resp.copyOfRange(4, resp.size) else ByteArray(0)
            return Pair(ret, dataPayload)
        }

        try {
            // StartSenser vendor control write (expected STALL ignored)
            try {
                val ctrlResult = transport.controlTransfer(0x43, 1, 0x37FF, 0xD7AA, ByteArray(0), 0, 5000)
                if (ctrlResult < 0) {
                    Log.w(TAG, "StartSenser control transfer returned $ctrlResult (possible STALL or failure, continuing with handshake)")
                }
            } catch (e: Exception) {
                Log.w(TAG, "StartSenser control transfer threw exception: ${e.message}, continuing with handshake")
            }

            // 3-round authentication handshake
            for (i in 0 until 3) {
                val (ret1, data1) = packet(1)
                if (ret1 != 2 && ret1 != 8) {
                    throw RuntimeException("Auth handshake round $i R1 rejected with code $ret1")
                }
                val hashInput = if (data1.size >= 4) data1.copyOf(4) else data1
                val digest = if (ret1 == 2) sha1Faulty(hashInput) else {
                    val md = java.security.MessageDigest.getInstance("SHA-256")
                    md.digest(hashInput)
                }
                val payload3 = ByteArray(512)
                payload3[0] = 0x01.toByte()
                System.arraycopy(digest, 0, payload3, 1, digest.size.coerceAtMost(511))

                val (ret3, _) = packet(3, payload3)
                if (ret3 != 4) {
                    throw RuntimeException("Auth handshake round $i R3 rejected with code $ret3")
                }
            }

            // Final packet(5)
            val (ret5, _) = packet(5)
            if (ret5 != 6) {
                throw RuntimeException("Auth handshake final R5 rejected with code $ret5")
            }

            transport.release()
            return mapOf(
                "success" to true,
                "status" to "service_mode_triggered",
                "message" to "M1 Service Mode switch handshake completed successfully. Awaiting re-enumeration."
            )
        } catch (e: Exception) {
            try {
                transport.release()
            } catch (_: Exception) {}
            throw e
        }
    }
}
