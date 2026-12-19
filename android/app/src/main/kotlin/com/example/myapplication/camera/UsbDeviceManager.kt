package com.example.myapplication.camera

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build

class UsbDeviceManager(private val context: Context) {
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    /**
     * Enumerates all connected USB devices and returns detailed information.
     */
    fun listDevices(): List<Map<String, Any?>> {
        val deviceList = usbManager?.deviceList ?: return emptyList()
        return deviceList.values.map { device ->
            parseDeviceToMap(device)
        }
    }

    /**
     * Finds a UsbDevice by its system deviceId.
     */
    fun getDeviceById(deviceId: Int): UsbDevice? {
        val deviceList = usbManager?.deviceList ?: return null
        return deviceList.values.find { it.deviceId == deviceId }
    }

    /**
     * Checks whether a device is a Sony camera based on Vendor ID (0x054C / 1356) or Manufacturer Name.
     */
    fun isSonyDevice(device: UsbDevice): Boolean {
        val isSonyVid = device.vendorId == SONY_VENDOR_ID
        val manufacturer = try {
            device.manufacturerName
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        }
        val isSonyName = manufacturer?.contains("Sony", ignoreCase = true) == true
        return isSonyVid || isSonyName
    }

    /**
     * Converts a UsbDevice object into a rich map structure for channels.
     */
    fun parseDeviceToMap(device: UsbDevice): Map<String, Any?> {
        val interfaces = mutableListOf<Map<String, Any?>>()
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            interfaces.add(parseInterfaceToMap(iface))
        }

        val manufacturerName = try {
            device.manufacturerName
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        }

        val productName = try {
            device.productName
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        }

        val serialNumber = try {
            device.serialNumber
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        }

        val isSony = isSonyDevice(device)
        val hasPermission = usbManager?.hasPermission(device) ?: false

        return mapOf(
            "deviceId" to device.deviceId,
            "deviceName" to device.deviceName,
            "vendorId" to device.vendorId,
            "vendorIdHex" to "0x%04X".format(device.vendorId),
            "productId" to device.productId,
            "productIdHex" to "0x%04X".format(device.productId),
            "deviceClass" to device.deviceClass,
            "deviceSubclass" to device.deviceSubclass,
            "deviceProtocol" to device.deviceProtocol,
            "manufacturerName" to manufacturerName,
            "productName" to productName,
            "serialNumber" to serialNumber,
            "interfaceCount" to device.interfaceCount,
            "isSonyCamera" to isSony,
            "hasPermission" to hasPermission,
            "interfaces" to interfaces,
            "descriptors" to getDeviceDescriptorSummary(device)
        )
    }

    private fun parseInterfaceToMap(iface: UsbInterface): Map<String, Any?> {
        val endpoints = mutableListOf<Map<String, Any?>>()
        for (j in 0 until iface.endpointCount) {
            val endpoint = iface.getEndpoint(j)
            endpoints.add(parseEndpointToMap(endpoint))
        }

        val interfaceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try { iface.name } catch (e: Exception) { null }
        } else {
            null
        }

        return mapOf(
            "id" to iface.id,
            "alternateSetting" to iface.alternateSetting,
            "interfaceClass" to iface.interfaceClass,
            "interfaceSubclass" to iface.interfaceSubclass,
            "interfaceProtocol" to iface.interfaceProtocol,
            "name" to interfaceName,
            "endpointCount" to iface.endpointCount,
            "endpoints" to endpoints
        )
    }

    private fun parseEndpointToMap(endpoint: UsbEndpoint): Map<String, Any?> {
        val directionString = if (endpoint.direction == 128) "IN" else "OUT"
        val typeString = when (endpoint.type) {
            0 -> "CONTROL"
            1 -> "ISOCHRONOUS"
            2 -> "BULK"
            3 -> "INTERRUPT"
            else -> "UNKNOWN"
        }

        return mapOf(
            "endpointNumber" to endpoint.endpointNumber,
            "direction" to endpoint.direction,
            "directionString" to directionString,
            "type" to endpoint.type,
            "typeString" to typeString,
            "maxPacketSize" to endpoint.maxPacketSize,
            "interval" to endpoint.interval,
            "attributes" to endpoint.attributes
        )
    }

    private fun getDeviceDescriptorSummary(device: UsbDevice): Map<String, Any?> {
        return mapOf(
            "vendorId" to "0x%04X".format(device.vendorId),
            "productId" to "0x%04X".format(device.productId),
            "class" to device.deviceClass,
            "subclass" to device.deviceSubclass,
            "protocol" to device.deviceProtocol
        )
    }

    companion object {
        const val SONY_VENDOR_ID = 0x054C // 1356 decimal
    }
}
