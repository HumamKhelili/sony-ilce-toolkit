package com.example.myapplication.camera

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.util.Base64
import android.util.Log

class UsbConnectionManager(private val context: Context) {
    private val TAG = "UsbConnectionManager"
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    @Volatile
    var activeConnection: UsbDeviceConnection? = null
        private set

    @Volatile
    var activeDevice: UsbDevice? = null
        private set

    @Volatile
    var activeFileDescriptor: Int? = null
        private set

    @Synchronized
    fun openDevice(device: UsbDevice): Map<String, Any?> {
        val mgr = usbManager ?: throw IllegalStateException("UsbManager unavailable")

        if (!mgr.hasPermission(device)) {
            Log.e(TAG, "Cannot open device ${device.deviceId}: permission not granted")
            throw SecurityException("USB permission not granted for device ${device.deviceId}")
        }

        // Close any existing connection first
        closeDevice()

        val connection = mgr.openDevice(device)
            ?: throw IllegalStateException("Failed to open UsbDeviceConnection for device ${device.deviceId}")

        val fd = connection.fileDescriptor
        if (fd == -1) {
            connection.close()
            throw IllegalStateException("Invalid file descriptor (-1) for device ${device.deviceId}")
        }

        activeConnection = connection
        activeDevice = device
        activeFileDescriptor = fd

        Log.d(TAG, "Successfully opened device ${device.deviceId}, fileDescriptor=$fd")

        val rawDescriptors = try {
            connection.rawDescriptors?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        } catch (e: Exception) {
            null
        }

        return mapOf(
            "success" to true,
            "deviceId" to device.deviceId,
            "deviceName" to device.deviceName,
            "fileDescriptor" to fd,
            "vendorId" to device.vendorId,
            "productId" to device.productId,
            "rawDescriptors" to rawDescriptors,
            "status" to "connected"
        )
    }

    @Synchronized
    fun closeDevice(): Map<String, Any?> {
        val deviceId = activeDevice?.deviceId
        val fd = activeFileDescriptor
        val conn = activeConnection

        if (conn == null && activeDevice == null && fd == null) {
            return mapOf(
                "success" to true,
                "deviceId" to null,
                "previousFd" to null,
                "status" to "disconnected"
            )
        }

        try {
            conn?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing connection: ${e.message}")
        } finally {
            activeConnection = null
            activeDevice = null
            activeFileDescriptor = null
        }

        Log.d(TAG, "Closed USB device connection for deviceId=$deviceId")

        return mapOf(
            "success" to true,
            "deviceId" to deviceId,
            "previousFd" to fd,
            "status" to "disconnected"
        )
    }

    @Synchronized
    fun getConnectionStatus(): Map<String, Any?> {
        val connection = activeConnection
        val device = activeDevice

        if (connection != null && device != null) {
            val stillAttached = usbManager?.deviceList?.values?.any { it.deviceId == device.deviceId } ?: true
            if (!stillAttached) {
                Log.w(TAG, "Active device ${device.deviceId} no longer present in UsbManager.deviceList; clearing stale connection")
                closeDevice()
            }
        }

        val currentConnection = activeConnection
        val currentDevice = activeDevice
        val isConnected = currentConnection != null && currentDevice != null

        return mapOf(
            "isConnected" to isConnected,
            "deviceId" to currentDevice?.deviceId,
            "deviceName" to currentDevice?.deviceName,
            "fileDescriptor" to activeFileDescriptor,
            "vendorId" to currentDevice?.vendorId,
            "productId" to currentDevice?.productId,
            "status" to if (isConnected) "connected" else "disconnected"
        )
    }

    fun dispose() {
        closeDevice()
    }
}
