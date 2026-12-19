package com.example.myapplication.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.myapplication.platform.PlatformInfo
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class UsbCameraPlugin(private val context: Context) :
    MethodChannel.MethodCallHandler, EventChannel.StreamHandler {

    private val TAG = "UsbCameraPlugin"

    val usbDeviceManager = UsbDeviceManager(context)
    val usbPermissionHandler = UsbPermissionHandler(context)
    val usbConnectionManager = UsbConnectionManager(context)

    private val mainHandler: Handler? = try {
        Looper.getMainLooper()?.let { Handler(it) }
    } catch (_: Exception) {
        null
    }

    private val m1Executor: ExecutorService = Executors.newSingleThreadExecutor()

    val m1Orchestrator: M1Orchestrator by lazy {
        M1Orchestrator(
            usbGateway = AndroidM1UsbGateway(usbDeviceManager, usbPermissionHandler, usbConnectionManager),
            authExecutor = AndroidM1AuthExecutor(SenserAuthManager(), usbConnectionManager),
            onStateChanged = { snapshot ->
                sendEvent("m1StateChanged", snapshot.toEventMap())
            }
        )
    }

    private var methodChannel: MethodChannel? = null
    private var eventChannel: EventChannel? = null
    private var eventSink: EventChannel.EventSink? = null

    private var usbStateReceiver: BroadcastReceiver? = null

    /**
     * Set up method and event channels with a BinaryMessenger.
     */
    fun setupChannels(messenger: BinaryMessenger) {
        methodChannel = MethodChannel(messenger, METHOD_CHANNEL_NAME).apply {
            setMethodCallHandler(this@UsbCameraPlugin)
        }
        eventChannel = EventChannel(messenger, EVENT_CHANNEL_NAME).apply {
            setStreamHandler(this@UsbCameraPlugin)
        }
        registerUsbStateReceiver()
    }

    /**
     * Direct method call dispatcher for testing or native calls.
     */
    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "getPlatformInfo" -> {
                    val info = PlatformInfo.getPlatformInfo()
                    result.success(info)
                }

                "listUsbDevices" -> {
                    val devices = usbDeviceManager.listDevices()
                    result.success(devices)
                }

                "requestUsbPermission" -> {
                    val deviceId = extractDeviceId(call)
                    if (deviceId == null) {
                        sendEvent("usbError", mapOf("code" to "INVALID_ARGUMENT", "message" to "deviceId is required"))
                        result.error("INVALID_ARGUMENT", "deviceId is required", null)
                        return
                    }

                    val device = usbDeviceManager.getDeviceById(deviceId)
                    if (device == null) {
                        val errMsg = "USB device with ID $deviceId not found"
                        sendEvent("usbError", mapOf("code" to "DEVICE_NOT_FOUND", "message" to errMsg))
                        result.error("DEVICE_NOT_FOUND", errMsg, null)
                        return
                    }

                    usbPermissionHandler.requestPermission(device) { granted ->
                        if (granted) {
                            sendEvent("usbPermissionGranted", mapOf("deviceId" to deviceId))
                            result.success(mapOf("granted" to true, "deviceId" to deviceId))
                        } else {
                            sendEvent("usbPermissionDenied", mapOf("deviceId" to deviceId))
                            result.success(mapOf("granted" to false, "deviceId" to deviceId))
                        }
                    }
                }

                "openUsbDevice" -> {
                    val deviceId = extractDeviceId(call)
                    if (deviceId == null) {
                        sendEvent("usbError", mapOf("code" to "INVALID_ARGUMENT", "message" to "deviceId is required"))
                        result.error("INVALID_ARGUMENT", "deviceId is required", null)
                        return
                    }

                    val device = usbDeviceManager.getDeviceById(deviceId)
                    if (device == null) {
                        val errMsg = "USB device with ID $deviceId not found"
                        sendEvent("usbError", mapOf("code" to "DEVICE_NOT_FOUND", "message" to errMsg))
                        result.error("DEVICE_NOT_FOUND", errMsg, null)
                        return
                    }

                    if (!usbPermissionHandler.hasPermission(device)) {
                        val errMsg = "USB permission not granted for device $deviceId"
                        sendEvent("usbError", mapOf("code" to "PERMISSION_DENIED", "message" to errMsg))
                        result.error("PERMISSION_DENIED", errMsg, null)
                        return
                    }

                    try {
                        val openResult = usbConnectionManager.openDevice(device)
                        val fd = openResult["fileDescriptor"] as? Int ?: -1
                        sendEvent("usbConnectionOpened", mapOf("deviceId" to deviceId, "fileDescriptor" to fd))
                        result.success(openResult)
                    } catch (e: Exception) {
                        val errMsg = e.message ?: "Failed to open USB device"
                        sendEvent("usbError", mapOf("code" to "OPEN_FAILED", "message" to errMsg))
                        result.error("OPEN_FAILED", errMsg, null)
                    }
                }

                "closeUsbDevice" -> {
                    val activeDeviceId = usbConnectionManager.activeDevice?.deviceId
                    val closeResult = usbConnectionManager.closeDevice()
                    if (activeDeviceId != null) {
                        sendEvent("usbConnectionClosed", mapOf("deviceId" to activeDeviceId))
                    }
                    result.success(closeResult)
                }

                "getConnectionStatus" -> {
                    val status = usbConnectionManager.getConnectionStatus()
                    result.success(status)
                }

                "startM1Switch" -> {
                    if (m1Orchestrator.isOperationRunning()) {
                        result.error("M1_ALREADY_IN_PROGRESS", "An M1 operation is already in progress.", null)
                        return
                    }
                    m1Executor.execute {
                        try {
                            m1Orchestrator.startM1Switch()
                        } catch (e: Exception) {
                            Log.e(TAG, "M1 switch execution error: ${e.message}", e)
                        }
                    }
                    result.success(
                        mapOf(
                            "accepted" to true,
                            "state" to m1Orchestrator.getCurrentSnapshot().state.name
                        )
                    )
                }

                "startReturnToNormalUsbMode" -> {
                    if (m1Orchestrator.isOperationRunning()) {
                        result.error("M1_ALREADY_IN_PROGRESS", "An M1 operation is already in progress.", null)
                        return
                    }
                    m1Executor.execute {
                        try {
                            m1Orchestrator.startReturnToNormalUsbMode()
                        } catch (e: Exception) {
                            Log.e(TAG, "Return to Normal USB Mode execution error: ${e.message}", e)
                        }
                    }
                    result.success(
                        mapOf(
                            "accepted" to true,
                            "state" to m1Orchestrator.getCurrentSnapshot().state.name
                        )
                    )
                }

                "cancelM1Switch" -> {
                    val snapshot = m1Orchestrator.cancelM1Switch()
                    result.success(snapshot.toEventMap())
                }

                "getM1Status" -> {
                    result.success(m1Orchestrator.getCurrentSnapshot().toEventMap())
                }

                else -> {
                    result.notImplemented()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unhandled exception during method call ${call.method}: ${e.message}", e)
            sendEvent("usbError", mapOf("code" to "INTERNAL_ERROR", "message" to (e.message ?: "Internal error")))
            result.error("INTERNAL_ERROR", e.message, null)
        }
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
        this.eventSink = events
        Log.d(TAG, "EventChannel listening started")
    }

    override fun onCancel(arguments: Any?) {
        Log.d(TAG, "EventChannel listening cancelled")
        this.eventSink = null
    }

    /**
     * BroadcastReceiver for USB Attach/Detach system events.
     */
    private fun registerUsbStateReceiver() {
        if (usbStateReceiver != null) return

        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        usbStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }

                device?.let { usbDevice ->
                    val deviceMap = usbDeviceManager.parseDeviceToMap(usbDevice)
                    when (action) {
                        UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                            Log.d(TAG, "USB Device Attached: ${usbDevice.deviceName}")
                            m1Orchestrator.onUsbDeviceAttached(
                                M1UsbDeviceInfo(
                                    deviceId = usbDevice.deviceId,
                                    deviceName = usbDevice.deviceName,
                                    vendorId = usbDevice.vendorId,
                                    productId = usbDevice.productId
                                )
                            )
                            sendEvent("usbDeviceAttached", mapOf("device" to deviceMap))
                        }

                        UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                            Log.d(TAG, "USB Device Detached: ${usbDevice.deviceName}")
                            m1Orchestrator.onUsbDeviceDetached(
                                vendorId = usbDevice.vendorId,
                                productId = usbDevice.productId,
                                deviceId = usbDevice.deviceId
                            )
                            if (usbConnectionManager.activeDevice?.deviceId == usbDevice.deviceId) {
                                usbConnectionManager.closeDevice()
                                sendEvent("usbConnectionClosed", mapOf("deviceId" to usbDevice.deviceId))
                            }
                            sendEvent("usbDeviceDetached", mapOf("device" to deviceMap))
                        }
                    }
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(usbStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(usbStateReceiver, filter)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register USB state receiver: ${e.message}", e)
        }
    }

    fun sendEvent(eventType: String, data: Map<String, Any?>) {
        val eventPayload = mutableMapOf<String, Any?>("event" to eventType)
        eventPayload.putAll(data)
        val emit = Runnable {
            try {
                eventSink?.success(eventPayload)
            } catch (e: Exception) {
                Log.e(TAG, "Error sending event $eventType: ${e.message}")
            }
        }
        val handler = mainHandler
        if (handler != null && Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(emit)
        } else {
            emit.run()
        }
    }

    private fun extractDeviceId(call: MethodCall): Int? {
        val args = call.arguments
        return when (args) {
            is Map<*, *> -> (args["deviceId"] as? Number)?.toInt()
            is Number -> args.toInt()
            else -> call.argument<Int>("deviceId")
        }
    }

    fun handleIntent(intent: Intent) {
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            device?.let {
                val deviceMap = usbDeviceManager.parseDeviceToMap(it)
                sendEvent("usbDeviceAttached", mapOf("device" to deviceMap))
            }
        }
    }

    fun dispose() {
        m1Orchestrator.cancelM1Switch()
        m1Executor.shutdownNow()
        usbPermissionHandler.dispose()
        usbConnectionManager.dispose()
        usbStateReceiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (e: Exception) {
                Log.e(TAG, "Error unregistering USB state receiver: ${e.message}")
            }
            usbStateReceiver = null
        }
        methodChannel?.setMethodCallHandler(null)
        eventChannel?.setStreamHandler(null)
        eventSink = null
    }

    companion object {
        const val METHOD_CHANNEL_NAME = "com.sony_ilcetoolkit/camera_bridge"
        const val EVENT_CHANNEL_NAME = "com.sony_ilcetoolkit/camera_events"
    }
}
