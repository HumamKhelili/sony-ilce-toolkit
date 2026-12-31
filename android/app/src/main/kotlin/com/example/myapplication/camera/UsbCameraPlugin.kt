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
import io.flutter.FlutterInjector
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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

    // Single-thread executor shared strictly by M1, StopSenser, and M2 I/O.
    private val m1Executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val usbOpBusy = AtomicBoolean(false)

    val senserSequenceStore = SenserSequenceStore()

    @Volatile
    private var m2Initialized = false

    @Volatile
    private var m3Initialized = false

    val m3SessionManager: M3SessionManager by lazy {
        m3Initialized = true
        val gateway = AndroidM2Gateway(usbDeviceManager, usbPermissionHandler, usbConnectionManager)
        val transportFactory = M3TransportFactory(gateway, senserSequenceStore)
        M3SessionManager(
            gateway = gateway,
            transportOpener = { isCancelled -> transportFactory.open(isCancelled = isCancelled) },
            templates = AndroidM3ElfTemplateProvider(context.assets),
            payloadProvider = ::loadBundledM3PayloadBytes,
            m2StatusProvider = {
                if (m2Initialized) {
                    m2SessionManager.getCurrentSnapshot()
                } else {
                    M2SessionSnapshot(state = M2State.IDLE, message = "Idle")
                }
            },
            onStateChanged = { snapshot ->
                sendEvent("m3StateChanged", snapshot.toEventMap())
            },
            payloadProviderForConfig = { config ->
                val resolved = M3PayloadRegistry.resolve(config.payloadId)
                loadBundledAssetBytes(resolved.flavor.assetPath)
            },
        )
    }

    val m1Orchestrator: M1Orchestrator by lazy {
        M1Orchestrator(
            usbGateway = AndroidM1UsbGateway(usbDeviceManager, usbPermissionHandler, usbConnectionManager),
            authExecutor = AndroidM1AuthExecutor(SenserAuthManager(), usbConnectionManager),
            onStateChanged = { snapshot ->
                if (snapshot.state == M1State.NORMAL_USB_MODE_READY) {
                    senserSequenceStore.reset()
                    if (m2Initialized) {
                        m2SessionManager.resetIfIdle()
                    }
                    if (m3Initialized) {
                        m3SessionManager.onUsbDisconnectedOrNormalMode("Camera returned to Normal USB Mode (0x0BFF).")
                    }
                }
                sendEvent("m1StateChanged", snapshot.toEventMap())
            }
        )
    }

    val m2SessionManager: M2SessionManager by lazy {
        m2Initialized = true
        M2SessionManager(
            gateway = AndroidM2Gateway(usbDeviceManager, usbPermissionHandler, usbConnectionManager),
            sequenceStore = senserSequenceStore,
            onStateChanged = { snapshot ->
                sendEvent("m2StateChanged", snapshot.toEventMap())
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
            Log.i("M2TRACE", "method=${call.method}")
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
                    if (m2Initialized) {
                        if (m2SessionManager.isOperationRunning()) {
                            m2SessionManager.cancelM2Probe()
                        } else {
                            m2SessionManager.resetIfIdle()
                        }
                    }
                    if (m3Initialized) {
                        m3SessionManager.onUsbDisconnectedOrNormalMode("USB device closed.")
                    }
                    senserSequenceStore.reset()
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

                "getUsbOperationStatus" -> {
                    result.success(mapOf("busy" to usbOpBusy.get()))
                }

                "startM1Switch" -> {
                    if (!acquireUsbOperationSlot(result)) return
                    submitUsbTask(
                        result = result,
                        acceptedState = { m1Orchestrator.getCurrentSnapshot().state.name },
                        opLabel = "M1 switch"
                    ) {
                        m1Orchestrator.startM1Switch()
                    }
                }

                "startReturnToNormalUsbMode" -> {
                    if (!acquireUsbOperationSlot(result)) return
                    submitUsbTask(
                        result = result,
                        acceptedState = { m1Orchestrator.getCurrentSnapshot().state.name },
                        opLabel = "Return to Normal USB Mode"
                    ) {
                        m1Orchestrator.startReturnToNormalUsbMode()
                    }
                }

                "cancelM1Switch" -> {
                    val snapshot = m1Orchestrator.cancelM1Switch()
                    result.success(snapshot.toEventMap())
                }

                "getM1Status" -> {
                    result.success(m1Orchestrator.getCurrentSnapshot().toEventMap())
                }

                "startM2Probe" -> {
                    if (!acquireUsbOperationSlot(result)) return
                    submitUsbTask(
                        result = result,
                        acceptedState = { m2SessionManager.getCurrentSnapshot().state.name },
                        opLabel = "M2 read-only probe"
                    ) {
                        m2SessionManager.runM2Probe()
                    }
                }

                "cancelM2Probe" -> {
                    val snapshot = m2SessionManager.cancelM2Probe()
                    result.success(snapshot.toEventMap())
                }

                "getM2Status" -> {
                    result.success(m2SessionManager.getCurrentSnapshot().toEventMap())
                }

                "startM3Deploy" -> {
                    val args = call.arguments as? Map<*, *>
                    val confirmed = args?.get("userConfirmedMutations") == true
                    val openAfterDeploy = args?.get("openAfterDeploy") == true
                    val includeKernelModule = (call.argument<Boolean>("includeKernelModule")) ?: false
                    val payloadId = args?.get("payloadId") as? String
                    if (!confirmed) {
                        result.error(
                            "CONFIRMATION_REQUIRED",
                            "Explicit user confirmation is required before /tmp_bt remount, wake lock, and RAM load.",
                            null,
                        )
                        return
                    }
                    if (m3Initialized && m3SessionManager.isPoisonedRebootRequired) {
                        result.error(
                            "POISONED_REBOOT_REQUIRED",
                            m3SessionManager.getCurrentSnapshot().message,
                            null,
                        )
                        return
                    }
                    val resolvedBundle = try {
                        M3PayloadRegistry.resolve(payloadId)
                    } catch (e: M3ValidationException) {
                        result.error(e.code, e.message, null)
                        return
                    }
                    val kmodSpec = if (includeKernelModule) {
                        try {
                            M3PayloadRegistry.requireKernelModuleSpec(resolvedBundle)
                        } catch (e: M3ValidationException) {
                            result.error(e.code, e.message, null)
                            return
                        }
                    } else null
                    val lutSpec = if (includeKernelModule) resolvedBundle.releaseSet.lutBundle else null
                    val dualHudSpec = if (includeKernelModule) resolvedBundle.releaseSet.dualHudPayload else null
                    // Resolve and read all local assets before reserving the shared USB slot.
                    // Asset I/O can fail; it must never leave usbOpBusy stuck at true.
                    val kmodBytes = kmodSpec?.let { loadBundledAssetBytes(it.assetPath) }
                    val looksBytes = lutSpec?.let { loadBundledAssetBytes(it.assetPath) }
                    val dualHudBytes = dualHudSpec?.let { loadBundledAssetBytes(it.assetPath) }
                    val config = M3DeployConfig(
                        payloadId = resolvedBundle.flavor.id,
                        releaseVersion = resolvedBundle.releaseSet.releaseVersion,
                        expectedSizeBytes = resolvedBundle.flavor.sizeBytes,
                        expectedSha256Hex = resolvedBundle.flavor.sha256Hex,
                        userConfirmedMutations = true,
                        openAfterDeploy = openAfterDeploy,
                        includeKernelModule = includeKernelModule,
                        kmodBytes = kmodBytes,
                        kmodExpectedSizeBytes = kmodSpec?.sizeBytes,
                        kmodExpectedSha256Hex = kmodSpec?.sha256Hex,
                        kmodExpectedVermagic = kmodSpec?.vermagic,
                        looksBytes = looksBytes,
                        looksExpectedSizeBytes = lutSpec?.sizeBytes,
                        looksExpectedSha256Hex = lutSpec?.sha256Hex,
                        dualHudBytes = dualHudBytes,
                    )
                    // From this point onward submitUsbTask owns releasing the slot:
                    // it clears usbOpBusy on task completion or executor rejection.
                    if (!acquireUsbOperationSlot(result)) return
                    submitUsbTask(
                        result = result,
                        acceptedState = { m3SessionManager.getCurrentSnapshot().state.name },
                        opLabel = "M3 pure-RAM deploy (${resolvedBundle.flavor.id})",
                    ) {
                        m3SessionManager.runM3Deploy(config)
                    }
                }

                "cancelM3Deploy" -> {
                    result.success(m3SessionManager.cancelM3Deploy())
                }

                "getM3Status" -> {
                    result.success(m3SessionManager.getCurrentSnapshot().toEventMap())
                }

                "listM3Payloads" -> {
                    result.success(M3PayloadRegistry.listCatalogue().map { it.toCatalogueMap() })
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

    private fun acquireUsbOperationSlot(result: MethodChannel.Result): Boolean {
        Log.i("M2TRACE", "acquireSlot busy=${usbOpBusy.get()} m1=${m1Orchestrator.isOperationRunning()} m2=${m2Initialized && m2SessionManager.isOperationRunning()} m3=${m3Initialized && m3SessionManager.isOperationRunning()}")
        if (m1Orchestrator.isOperationRunning()) {
            result.error("M1_ALREADY_IN_PROGRESS", "An M1 operation is already in progress.", null)
            return false
        }
        if (m2Initialized && m2SessionManager.isOperationRunning()) {
            result.error("M2_ALREADY_IN_PROGRESS", "An M2 read-only probe is already in progress.", null)
            return false
        }
        if (m3Initialized && m3SessionManager.isOperationRunning()) {
            result.error("M3_ALREADY_IN_PROGRESS", "An M3 deploy operation is already in progress.", null)
            return false
        }
        if (!usbOpBusy.compareAndSet(false, true)) {
            result.error("USB_OPERATION_IN_PROGRESS", "Another USB operation is already queued.", null)
            return false
        }
        return true
    }

    private fun submitUsbTask(
        result: MethodChannel.Result,
        acceptedState: () -> String,
        opLabel: String,
        task: () -> Unit
    ) {
        try {
            Log.i("M2TRACE", "submitUsbTask QUEUE op=$opLabel")
            m1Executor.execute {
                Log.i("M2TRACE", "submitUsbTask START op=$opLabel thread=${Thread.currentThread().name}")
                try {
                    task()
                } catch (e: Exception) {
                    Log.e(TAG, "$opLabel execution error: ${e.message}", e)
                    Log.i("M2TRACE", "submitUsbTask ERROR op=$opLabel err=${e.message}")
                } finally {
                    usbOpBusy.set(false)
                    Log.i("M2TRACE", "submitUsbTask END   op=$opLabel usbOpBusy=false")
                }
            }
            result.success(
                mapOf(
                    "accepted" to true,
                    "state" to acceptedState()
                )
            )
        } catch (e: Exception) {
            usbOpBusy.set(false)
            result.error("EXECUTOR_UNAVAILABLE", e.message ?: "USB executor unavailable", null)
        }
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
        this.eventSink = events
        Log.d(TAG, "EventChannel listening started")
        Log.i("M2TRACE", "EventChannel onListen")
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
                            Log.i("M2TRACE", "USB_ATTACHED ${usbDevice.deviceName} vid=${usbDevice.vendorId} pid=${usbDevice.productId}")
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
                            Log.i("M2TRACE", "USB_DETACHED ${usbDevice.deviceName} vid=${usbDevice.vendorId} pid=${usbDevice.productId}")
                            m1Orchestrator.onUsbDeviceDetached(
                                vendorId = usbDevice.vendorId,
                                productId = usbDevice.productId,
                                deviceId = usbDevice.deviceId
                            )
                            if (usbConnectionManager.activeDevice?.deviceId == usbDevice.deviceId) {
                                if (m2Initialized) {
                                    if (m2SessionManager.isOperationRunning()) {
                                        m2SessionManager.cancelM2Probe()
                                    } else {
                                        m2SessionManager.resetIfIdle()
                                    }
                                }
                                if (m3Initialized) {
                                    m3SessionManager.onUsbDisconnectedOrNormalMode("USB device detached.")
                                }
                                senserSequenceStore.reset()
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

    private fun loadBundledM3PayloadBytes(): ByteArray {
        val assetKey = FlutterInjector.instance().flutterLoader()
            .getLookupKeyForAsset("assets/payloads/demo_native_tab7_ram.so")
        return context.assets.open(assetKey).use { it.readBytes() }
    }

    private fun loadBundledAssetBytes(relativePath: String): ByteArray {
        val assetKey = FlutterInjector.instance().flutterLoader()
            .getLookupKeyForAsset(relativePath)
        return context.assets.open(assetKey).use { it.readBytes() }
    }

    fun sendEvent(eventType: String, data: Map<String, Any?>) {
        val eventPayload = mutableMapOf<String, Any?>("event" to eventType)
        eventPayload.putAll(data)
        val errMsgSuffix = if (eventPayload["errorCode"] != null) " msg=${eventPayload["message"]}" else ""
        Log.i("M2TRACE", "sendEvent event=$eventType sinkNull=${eventSink == null} state=${eventPayload["state"]} err=${eventPayload["errorCode"]}$errMsgSuffix")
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
        if (m2Initialized) {
            m2SessionManager.cancelM2Probe()
        }
        if (m3Initialized) {
            m3SessionManager.cancelM3Deploy()
        }
        m1Executor.shutdownNow()
        senserSequenceStore.reset()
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
