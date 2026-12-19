package com.example.myapplication.camera

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class M1State {
    IDLE,
    VALIDATING_CAMERA,
    M1_AUTHENTICATING,
    WAITING_FOR_MSC_DETACH,
    WAITING_FOR_SERVICE_MODE,
    SERVICE_MODE_PERMISSION_PENDING,
    CONNECTING_SERVICE_MODE,
    SERVICE_MODE_READY,
    STOPPING_SERVICE_MODE,
    WAITING_FOR_SERVICE_MODE_DETACH,
    WAITING_FOR_MSC_RETURN,
    MSC_PERMISSION_PENDING,
    CONNECTING_MSC,
    NORMAL_USB_MODE_READY,
    FAILED,
    CANCELLED
}

data class M1UsbDeviceInfo(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int
)

enum class PermissionOutcome {
    GRANTED,
    DENIED,
    TIMEOUT,
    DETACHED,
    CANCELLED
}

data class ServiceModeOpenResult(
    val success: Boolean,
    val device: M1UsbDeviceInfo? = null,
    val fileDescriptor: Int? = null,
    val errorMessage: String? = null
)

data class M1StateSnapshot(
    val state: M1State,
    val message: String,
    val errorCode: String? = null,
    val device: M1UsbDeviceInfo? = null,
    val fileDescriptor: Int? = null
) {
    fun toEventMap(): Map<String, Any?> = mapOf(
        "state" to state.name,
        "message" to message,
        "errorCode" to errorCode,
        "deviceId" to device?.deviceId,
        "deviceName" to device?.deviceName,
        "vendorId" to device?.vendorId,
        "productId" to device?.productId,
        "fileDescriptor" to fileDescriptor
    )
}

interface M1AuthExecutor {
    fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?>
    fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> = emptyMap()
}

interface M1UsbGateway {
    fun getActiveDevice(): M1UsbDeviceInfo?
    fun getActiveConnectionHandle(): Any?
    fun hasPermission(deviceId: Int): Boolean
    fun validateMscEndpoints(deviceId: Int): Boolean
    fun findAttachedDevice(vendorId: Int, productId: Int): M1UsbDeviceInfo?
    fun isDeviceAttached(deviceId: Int): Boolean
    fun closeActiveConnection()
    fun requestPermission(deviceId: Int, timeoutMs: Long): PermissionOutcome
    fun cancelPendingPermission()
    fun openAndVerifyServiceModeConnection(deviceId: Int): ServiceModeOpenResult
    fun openAndVerifyMscConnection(deviceId: Int): ServiceModeOpenResult = openAndVerifyServiceModeConnection(deviceId)
}

data class M1Timeouts(
    val mscDetachTimeoutMs: Long = 10_000L,
    val serviceModeAttachTimeoutMs: Long = 25_000L,
    val permissionTimeoutMs: Long = 30_000L,
    val connectTimeoutMs: Long = 5_000L
)

class M1Orchestrator(
    private val usbGateway: M1UsbGateway,
    private val authExecutor: M1AuthExecutor,
    private val timeouts: M1Timeouts = M1Timeouts(),
    private val onStateChanged: (M1StateSnapshot) -> Unit = {}
) {
    companion object {
        const val SONY_VID = 0x054C
        const val MSC_PID = 0x0BFF
        const val SENSER_PID = 0x0336
        private const val TAG = "M1Orchestrator"
    }

    private enum class FlowDirection { NONE, FORWARD_TO_SERVICE, RETURN_TO_MSC }

    private val lock = Object()

    @Volatile
    private var currentSnapshot = M1StateSnapshot(M1State.IDLE, "Idle")

    private var operationActive = false
    private var direction = FlowDirection.NONE
    private var cancelRequested = false

    private var sourceDeviceId: Int? = null
    private var sourceDetached = false
    private var oldConnectionReleased = false
    private var targetDevice: M1UsbDeviceInfo? = null
    private var permissionPendingDeviceId: Int? = null
    private var targetDetachedDuringPermission = false

    fun getCurrentSnapshot(): M1StateSnapshot = currentSnapshot

    fun isOperationRunning(): Boolean {
        synchronized(lock) {
            return operationActive
        }
    }

    fun onUsbDeviceDetached(vendorId: Int, productId: Int, deviceId: Int) {
        var shouldCancelPermission = false
        synchronized(lock) {
            if (!operationActive) return
            val expectedSourcePid = if (direction == FlowDirection.FORWARD_TO_SERVICE) MSC_PID else SENSER_PID
            val expectedTargetPid = if (direction == FlowDirection.FORWARD_TO_SERVICE) SENSER_PID else MSC_PID

            if (deviceId == sourceDeviceId || (vendorId == SONY_VID && productId == expectedSourcePid)) {
                sourceDetached = true
            }
            if (deviceId == permissionPendingDeviceId ||
                (targetDevice?.deviceId == deviceId) ||
                (vendorId == SONY_VID && productId == expectedTargetPid)
            ) {
                if (permissionPendingDeviceId != null) {
                    targetDetachedDuringPermission = true
                    shouldCancelPermission = true
                }
                if (targetDevice?.deviceId == deviceId) {
                    targetDevice = null
                }
            }
            lock.notifyAll()
        }
        if (shouldCancelPermission) {
            usbGateway.cancelPendingPermission()
        }
    }

    fun onUsbDeviceAttached(device: M1UsbDeviceInfo) {
        synchronized(lock) {
            if (!operationActive) return
            val expectedTargetPid = if (direction == FlowDirection.FORWARD_TO_SERVICE) SENSER_PID else MSC_PID
            if (device.vendorId == SONY_VID && device.productId == expectedTargetPid) {
                targetDevice = device
                lock.notifyAll()
            }
        }
    }

    fun cancelM1Switch(): M1StateSnapshot {
        var shouldCancelPermission = false
        val snapshot: M1StateSnapshot
        synchronized(lock) {
            if (!operationActive) {
                return currentSnapshot
            }
            cancelRequested = true
            if (permissionPendingDeviceId != null) {
                shouldCancelPermission = true
            }
            val observedMsg = when {
                currentSnapshot.state == M1State.SERVICE_MODE_READY ->
                    "Camera already entered Service Mode (0x054C:0x0336)."
                currentSnapshot.state == M1State.NORMAL_USB_MODE_READY ->
                    "Camera already returned to Mass Storage Mode (0x054C:0x0BFF)."
                direction == FlowDirection.FORWARD_TO_SERVICE && targetDevice != null ->
                    "Cancelled after camera entered Service Mode (0x054C:0x0336); Service Mode connection was not completed."
                direction == FlowDirection.FORWARD_TO_SERVICE && sourceDetached ->
                    "Cancelled after Mass Storage (0x054C:0x0BFF) detached; camera may be re-enumerating."
                direction == FlowDirection.RETURN_TO_MSC && targetDevice != null ->
                    "Cancelled after Mass Storage (0x054C:0x0BFF) attached; Mass Storage connection was not completed."
                direction == FlowDirection.RETURN_TO_MSC && sourceDetached ->
                    "Cancelled after Service Mode (0x054C:0x0336) detached; camera may be re-enumerating."
                else ->
                    "Cancelled while in state ${currentSnapshot.state.name}."
            }
            snapshot = M1StateSnapshot(
                state = M1State.CANCELLED,
                message = observedMsg,
                errorCode = "M1_CANCELLED",
                device = targetDevice
            )
            lock.notifyAll()
        }
        if (shouldCancelPermission) {
            usbGateway.cancelPendingPermission()
        }
        releaseOldConnectionOnce()
        emitState(snapshot)
        return snapshot
    }

    private fun resetOperationState(flowDirection: FlowDirection) {
        synchronized(lock) {
            if (operationActive) {
                throw IllegalStateException("M1 operation is already in progress (${currentSnapshot.state.name})")
            }
            operationActive = true
            direction = flowDirection
            cancelRequested = false
            sourceDeviceId = null
            sourceDetached = false
            oldConnectionReleased = false
            targetDevice = null
            permissionPendingDeviceId = null
            targetDetachedDuringPermission = false
        }
    }

    fun startM1Switch(): M1StateSnapshot {
        resetOperationState(FlowDirection.FORWARD_TO_SERVICE)

        try {
            emitState(M1StateSnapshot(M1State.VALIDATING_CAMERA, "Validating Sony Mass Storage (0x054C:0x0BFF) preconditions..."))

            val activeDevice = usbGateway.getActiveDevice()
                ?: return fail("NO_ACTIVE_DEVICE", "No active USB device connection. Connect the camera first.")
            val activeConnection = usbGateway.getActiveConnectionHandle()
                ?: return fail("NO_ACTIVE_CONNECTION", "No active UsbDeviceConnection available.")

            if (activeDevice.vendorId != SONY_VID || activeDevice.productId != MSC_PID) {
                return fail(
                    "INVALID_CAMERA_MODE",
                    "Expected Sony Mass Storage (0x054C:0x0BFF), got 0x%04X:0x%04X.".format(
                        activeDevice.vendorId,
                        activeDevice.productId
                    ),
                    device = activeDevice
                )
            }

            if (!usbGateway.hasPermission(activeDevice.deviceId)) {
                return fail("PERMISSION_DENIED", "USB permission missing for Mass Storage device ${activeDevice.deviceId}.", device = activeDevice)
            }

            if (!usbGateway.validateMscEndpoints(activeDevice.deviceId)) {
                return fail("INVALID_ENDPOINTS", "Interface 0 bulk IN/OUT endpoints not found on Mass Storage device.", device = activeDevice)
            }

            synchronized(lock) {
                sourceDeviceId = activeDevice.deviceId
                if (cancelRequested) return finishCancelled()
            }

            emitState(M1StateSnapshot(M1State.M1_AUTHENTICATING, "Executing Sony Senser M1 authentication handshake...", device = activeDevice))

            try {
                authExecutor.executeM1Auth(activeDevice, activeConnection)
            } catch (e: Exception) {
                releaseOldConnectionOnce()
                return fail("M1_AUTH_FAILED", "M1 authentication failed: ${e.message ?: "Unknown error"}", device = activeDevice)
            }

            if (isCancelRequested()) {
                releaseOldConnectionOnce()
                return finishCancelled()
            }

            val detached = waitForSourceDetach(
                waitingState = M1State.WAITING_FOR_MSC_DETACH,
                waitingMessage = "Waiting for Mass Storage (0x054C:0x0BFF) to detach..."
            )
            if (isCancelRequested()) {
                releaseOldConnectionOnce()
                return finishCancelled()
            }
            if (!detached) {
                releaseOldConnectionOnce()
                return fail("MSC_DETACH_TIMEOUT", "Timed out waiting for Mass Storage (0x054C:0x0BFF) to detach.", device = activeDevice)
            }

            releaseOldConnectionOnce()

            val senserDevice = waitForTargetAttach(
                targetPid = SENSER_PID,
                waitingState = M1State.WAITING_FOR_SERVICE_MODE,
                waitingMessage = "Waiting for Sony Service Mode (0x054C:0x0336) to attach..."
            )
            if (isCancelRequested()) return finishCancelled()
            if (senserDevice == null) {
                return fail("SERVICE_MODE_ATTACH_TIMEOUT", "Timed out waiting for Sony Service Mode (0x054C:0x0336) to enumerate.")
            }

            if (senserDevice.vendorId != SONY_VID || senserDevice.productId != SENSER_PID) {
                return fail(
                    "INVALID_SERVICE_MODE_DEVICE",
                    "Unexpected device 0x%04X:0x%04X instead of Service Mode 0x054C:0x0336.".format(
                        senserDevice.vendorId,
                        senserDevice.productId
                    ),
                    device = senserDevice
                )
            }

            emitState(
                M1StateSnapshot(
                    M1State.SERVICE_MODE_PERMISSION_PENDING,
                    "Requesting USB permission for Sony Service Mode (0x054C:0x0336)...",
                    device = senserDevice
                )
            )

            val permFailure = awaitFreshPermission(senserDevice, "SERVICE_MODE")
            if (permFailure != null) return permFailure

            if (!usbGateway.isDeviceAttached(senserDevice.deviceId)) {
                return fail("SERVICE_MODE_DISCONNECTED", "Service Mode device disconnected before connection could be opened.", device = senserDevice)
            }

            emitState(
                M1StateSnapshot(
                    M1State.CONNECTING_SERVICE_MODE,
                    "Opening and verifying Service Mode (0x054C:0x0336) USB connection...",
                    device = senserDevice
                )
            )

            val startConnectMs = System.currentTimeMillis()
            val openResult = usbGateway.openAndVerifyServiceModeConnection(senserDevice.deviceId)
            val elapsedConnectMs = System.currentTimeMillis() - startConnectMs

            if (isCancelRequested()) {
                if (openResult.success) usbGateway.closeActiveConnection()
                return finishCancelled()
            }

            if (!openResult.success || openResult.device == null) {
                return fail(
                    "SERVICE_MODE_CONNECT_FAILED",
                    openResult.errorMessage ?: "Failed to open and verify Service Mode connection.",
                    device = senserDevice
                )
            }

            if (elapsedConnectMs > timeouts.connectTimeoutMs) {
                usbGateway.closeActiveConnection()
                return fail("SERVICE_MODE_CONNECT_TIMEOUT", "Timed out establishing Service Mode connection.", device = openResult.device)
            }

            if (openResult.device.vendorId != SONY_VID || openResult.device.productId != SENSER_PID) {
                usbGateway.closeActiveConnection()
                return fail("INVALID_SERVICE_MODE_DEVICE", "Opened device did not match 0x054C:0x0336.", device = openResult.device)
            }

            val readySnapshot = M1StateSnapshot(
                state = M1State.SERVICE_MODE_READY,
                message = "Sony Service Mode (0x054C:0x0336) connected and verified.",
                device = openResult.device,
                fileDescriptor = openResult.fileDescriptor
            )
            emitState(readySnapshot)
            return readySnapshot
        } finally {
            synchronized(lock) {
                operationActive = false
                direction = FlowDirection.NONE
                permissionPendingDeviceId = null
                lock.notifyAll()
            }
        }
    }

    /**
     * Recovery workflow: Service Mode (0x054C:0x0336) -> Mass Storage (0x054C:0x0BFF)
     * via upstream StopSenser (0x43, 1, 0xC800, 0x2855, empty payload).
     */
    fun startReturnToNormalUsbMode(): M1StateSnapshot {
        resetOperationState(FlowDirection.RETURN_TO_MSC)

        try {
            emitState(M1StateSnapshot(M1State.VALIDATING_CAMERA, "Validating Sony Service Mode (0x054C:0x0336) preconditions..."))

            val activeDevice = usbGateway.getActiveDevice()
                ?: return fail("NO_ACTIVE_DEVICE", "No active USB device connection. Connect the Service Mode camera first.")
            val activeConnection = usbGateway.getActiveConnectionHandle()
                ?: return fail("NO_ACTIVE_CONNECTION", "No active UsbDeviceConnection available.")

            if (activeDevice.vendorId != SONY_VID || activeDevice.productId != SENSER_PID) {
                return fail(
                    "INVALID_CAMERA_MODE",
                    "Expected Sony Service Mode (0x054C:0x0336), got 0x%04X:0x%04X.".format(
                        activeDevice.vendorId,
                        activeDevice.productId
                    ),
                    device = activeDevice
                )
            }

            if (!usbGateway.hasPermission(activeDevice.deviceId)) {
                return fail("PERMISSION_DENIED", "USB permission missing for Service Mode device ${activeDevice.deviceId}.", device = activeDevice)
            }

            synchronized(lock) {
                sourceDeviceId = activeDevice.deviceId
                if (cancelRequested) return finishCancelled()
            }

            emitState(M1StateSnapshot(M1State.STOPPING_SERVICE_MODE, "Sending StopSenser (0xC800/0x2855) to exit Service Mode...", device = activeDevice))

            try {
                authExecutor.executeStopSenser(activeDevice, activeConnection)
            } catch (e: Exception) {
                releaseOldConnectionOnce()
                return fail("STOP_SENSER_FAILED", "StopSenser failed: ${e.message ?: "Unknown error"}", device = activeDevice)
            }

            if (isCancelRequested()) {
                releaseOldConnectionOnce()
                return finishCancelled()
            }

            val detached = waitForSourceDetach(
                waitingState = M1State.WAITING_FOR_SERVICE_MODE_DETACH,
                waitingMessage = "Waiting for Service Mode (0x054C:0x0336) to detach..."
            )
            if (isCancelRequested()) {
                releaseOldConnectionOnce()
                return finishCancelled()
            }
            if (!detached) {
                releaseOldConnectionOnce()
                return fail("SERVICE_MODE_DETACH_TIMEOUT", "Timed out waiting for Service Mode (0x054C:0x0336) to detach.", device = activeDevice)
            }

            // Never reuse the old Service Mode UsbDeviceConnection
            releaseOldConnectionOnce()

            val returnedMscDevice = waitForTargetAttach(
                targetPid = MSC_PID,
                waitingState = M1State.WAITING_FOR_MSC_RETURN,
                waitingMessage = "Waiting for Sony Mass Storage (0x054C:0x0BFF) to re-enumerate..."
            )
            if (isCancelRequested()) return finishCancelled()
            if (returnedMscDevice == null) {
                return fail("MSC_RETURN_TIMEOUT", "Timed out waiting for Sony Mass Storage (0x054C:0x0BFF) to re-enumerate.")
            }

            if (returnedMscDevice.vendorId != SONY_VID || returnedMscDevice.productId != MSC_PID) {
                return fail(
                    "INVALID_MSC_DEVICE",
                    "Unexpected device 0x%04X:0x%04X instead of Mass Storage 0x054C:0x0BFF.".format(
                        returnedMscDevice.vendorId,
                        returnedMscDevice.productId
                    ),
                    device = returnedMscDevice
                )
            }

            emitState(
                M1StateSnapshot(
                    M1State.MSC_PERMISSION_PENDING,
                    "Requesting USB permission for Sony Mass Storage (0x054C:0x0BFF)...",
                    device = returnedMscDevice
                )
            )

            val permFailure = awaitFreshPermission(returnedMscDevice, "MSC")
            if (permFailure != null) return permFailure

            if (!usbGateway.isDeviceAttached(returnedMscDevice.deviceId)) {
                return fail("MSC_DISCONNECTED", "Mass Storage device disconnected before connection could be opened.", device = returnedMscDevice)
            }

            emitState(
                M1StateSnapshot(
                    M1State.CONNECTING_MSC,
                    "Opening and verifying Mass Storage (0x054C:0x0BFF) USB connection...",
                    device = returnedMscDevice
                )
            )

            val startConnectMs = System.currentTimeMillis()
            val openResult = usbGateway.openAndVerifyMscConnection(returnedMscDevice.deviceId)
            val elapsedConnectMs = System.currentTimeMillis() - startConnectMs

            if (isCancelRequested()) {
                if (openResult.success) usbGateway.closeActiveConnection()
                return finishCancelled()
            }

            if (!openResult.success || openResult.device == null) {
                return fail(
                    "MSC_CONNECT_FAILED",
                    openResult.errorMessage ?: "Failed to open and verify Mass Storage connection.",
                    device = returnedMscDevice
                )
            }

            if (elapsedConnectMs > timeouts.connectTimeoutMs) {
                usbGateway.closeActiveConnection()
                return fail("MSC_CONNECT_TIMEOUT", "Timed out establishing Mass Storage connection.", device = openResult.device)
            }

            if (openResult.device.vendorId != SONY_VID || openResult.device.productId != MSC_PID) {
                usbGateway.closeActiveConnection()
                return fail("INVALID_MSC_DEVICE", "Opened device did not match 0x054C:0x0BFF.", device = openResult.device)
            }

            val readySnapshot = M1StateSnapshot(
                state = M1State.NORMAL_USB_MODE_READY,
                message = "Sony Mass Storage (0x054C:0x0BFF) connected and verified.",
                device = openResult.device,
                fileDescriptor = openResult.fileDescriptor
            )
            emitState(readySnapshot)
            return readySnapshot
        } finally {
            synchronized(lock) {
                operationActive = false
                direction = FlowDirection.NONE
                permissionPendingDeviceId = null
                lock.notifyAll()
            }
        }
    }

    private fun awaitFreshPermission(device: M1UsbDeviceInfo, codePrefix: String): M1StateSnapshot? {
        synchronized(lock) {
            permissionPendingDeviceId = device.deviceId
            targetDetachedDuringPermission = false
        }

        val permOutcome = usbGateway.requestPermission(device.deviceId, timeouts.permissionTimeoutMs)

        val detachedDuringPerm: Boolean
        synchronized(lock) {
            permissionPendingDeviceId = null
            detachedDuringPerm = targetDetachedDuringPermission
        }

        if (isCancelRequested()) {
            return finishCancelled()
        }
        if (detachedDuringPerm || permOutcome == PermissionOutcome.DETACHED) {
            return fail("${codePrefix}_DETACHED_DURING_PERMISSION", "Device detached while USB permission was pending.", device = device)
        }
        if (permOutcome == PermissionOutcome.TIMEOUT) {
            return fail("${codePrefix}_PERMISSION_TIMEOUT", "Timed out waiting for USB permission.", device = device)
        }
        if (permOutcome != PermissionOutcome.GRANTED) {
            return fail("${codePrefix}_PERMISSION_DENIED", "USB permission denied for device.", device = device)
        }
        return null
    }

    private fun waitForSourceDetach(waitingState: M1State, waitingMessage: String): Boolean {
        synchronized(lock) {
            if (sourceDetached || targetDevice != null) {
                sourceDetached = true
                return true
            }
        }
        emitState(M1StateSnapshot(waitingState, waitingMessage))
        val deadline = System.currentTimeMillis() + timeouts.mscDetachTimeoutMs
        synchronized(lock) {
            while (!sourceDetached && targetDevice == null && !cancelRequested) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return false
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    cancelRequested = true
                    return false
                }
            }
            if (targetDevice != null) sourceDetached = true
            return sourceDetached && !cancelRequested
        }
    }

    private fun waitForTargetAttach(targetPid: Int, waitingState: M1State, waitingMessage: String): M1UsbDeviceInfo? {
        synchronized(lock) {
            targetDevice?.let { return it }
        }
        usbGateway.findAttachedDevice(SONY_VID, targetPid)?.let { found ->
            synchronized(lock) {
                targetDevice = found
            }
            return found
        }

        emitState(M1StateSnapshot(waitingState, waitingMessage))
        val deadline = System.currentTimeMillis() + timeouts.serviceModeAttachTimeoutMs
        synchronized(lock) {
            while (targetDevice == null && !cancelRequested) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return null
                try {
                    lock.wait(remaining)
                } catch (_: InterruptedException) {
                    cancelRequested = true
                    return null
                }
            }
            return if (cancelRequested) null else targetDevice
        }
    }

    private fun isCancelRequested(): Boolean {
        synchronized(lock) {
            return cancelRequested
        }
    }

    private fun releaseOldConnectionOnce() {
        val shouldRelease: Boolean
        synchronized(lock) {
            shouldRelease = !oldConnectionReleased
            if (shouldRelease) {
                oldConnectionReleased = true
            }
        }
        if (shouldRelease) {
            try {
                usbGateway.closeActiveConnection()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing old USB connection: ${e.message}")
            }
        }
    }

    private fun finishCancelled(): M1StateSnapshot {
        val snap = synchronized(lock) { currentSnapshot }
        return if (snap.state == M1State.CANCELLED) {
            snap
        } else {
            val cancelled = M1StateSnapshot(
                state = M1State.CANCELLED,
                message = "Operation cancelled.",
                errorCode = "M1_CANCELLED",
                device = targetDevice
            )
            emitState(cancelled)
            cancelled
        }
    }

    private fun fail(code: String, message: String, device: M1UsbDeviceInfo? = null): M1StateSnapshot {
        val snapshot = M1StateSnapshot(
            state = M1State.FAILED,
            message = message,
            errorCode = code,
            device = device
        )
        emitState(snapshot)
        return snapshot
    }

    private fun emitState(snapshot: M1StateSnapshot) {
        currentSnapshot = snapshot
        onStateChanged(snapshot)
    }
}

class AndroidM1AuthExecutor(
    private val senserAuthManager: SenserAuthManager = SenserAuthManager(),
    private val connectionManager: UsbConnectionManager
) : M1AuthExecutor {
    override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
        return senserAuthManager.executeM1Switch(connectionManager)
    }

    override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
        return senserAuthManager.executeStopSenser(connectionManager)
    }
}

class AndroidM1UsbGateway(
    private val deviceManager: UsbDeviceManager,
    private val permissionHandler: UsbPermissionHandler,
    private val connectionManager: UsbConnectionManager
) : M1UsbGateway {

    private fun UsbDevice.toInfo(): M1UsbDeviceInfo = M1UsbDeviceInfo(
        deviceId = deviceId,
        deviceName = deviceName,
        vendorId = vendorId,
        productId = productId
    )

    override fun getActiveDevice(): M1UsbDeviceInfo? = connectionManager.activeDevice?.toInfo()

    override fun getActiveConnectionHandle(): Any? = connectionManager.activeConnection

    override fun hasPermission(deviceId: Int): Boolean {
        val device = deviceManager.getDeviceById(deviceId) ?: return false
        return permissionHandler.hasPermission(device)
    }

    override fun validateMscEndpoints(deviceId: Int): Boolean {
        val device = deviceManager.getDeviceById(deviceId) ?: return false
        if (device.interfaceCount <= 0) return false
        val intf = device.getInterface(0)
        var hasIn = false
        var hasOut = false
        for (i in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true
                if (ep.direction == UsbConstants.USB_DIR_OUT) hasOut = true
            }
        }
        return hasIn && hasOut
    }

    override fun findAttachedDevice(vendorId: Int, productId: Int): M1UsbDeviceInfo? {
        val raw = deviceManager.listDevices()
        val match = raw.firstOrNull {
            (it["vendorId"] as? Int) == vendorId && (it["productId"] as? Int) == productId
        } ?: return null
        val id = match["deviceId"] as? Int ?: return null
        return deviceManager.getDeviceById(id)?.toInfo()
    }

    override fun isDeviceAttached(deviceId: Int): Boolean {
        return deviceManager.getDeviceById(deviceId) != null
    }

    override fun closeActiveConnection() {
        connectionManager.closeDevice()
    }

    override fun requestPermission(deviceId: Int, timeoutMs: Long): PermissionOutcome {
        val device = deviceManager.getDeviceById(deviceId) ?: return PermissionOutcome.DETACHED
        if (permissionHandler.hasPermission(device)) {
            return PermissionOutcome.GRANTED
        }

        val latch = CountDownLatch(1)
        val grantedFlag = AtomicBoolean(false)
        permissionHandler.requestPermission(device) { granted ->
            grantedFlag.set(granted)
            latch.countDown()
        }

        val completed = try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            permissionHandler.cancelPendingRequest()
            return PermissionOutcome.CANCELLED
        }

        if (!completed) {
            permissionHandler.cancelPendingRequest()
            return PermissionOutcome.TIMEOUT
        }

        if (!isDeviceAttached(deviceId)) {
            return PermissionOutcome.DETACHED
        }

        return if (grantedFlag.get()) PermissionOutcome.GRANTED else PermissionOutcome.DENIED
    }

    override fun cancelPendingPermission() {
        permissionHandler.cancelPendingRequest()
    }

    override fun openAndVerifyServiceModeConnection(deviceId: Int): ServiceModeOpenResult {
        return openAndVerifyBulkDeviceConnection(deviceId, "Service Mode")
    }

    override fun openAndVerifyMscConnection(deviceId: Int): ServiceModeOpenResult {
        return openAndVerifyBulkDeviceConnection(deviceId, "Mass Storage")
    }

    private fun openAndVerifyBulkDeviceConnection(deviceId: Int, label: String): ServiceModeOpenResult {
        val device = deviceManager.getDeviceById(deviceId)
            ?: return ServiceModeOpenResult(false, errorMessage = "$label device $deviceId not found.")
        return try {
            val openMap = connectionManager.openDevice(device)
            val conn = connectionManager.activeConnection
                ?: return ServiceModeOpenResult(false, errorMessage = "$label connection was null after open.")
            if (device.interfaceCount <= 0) {
                connectionManager.closeDevice()
                return ServiceModeOpenResult(false, errorMessage = "$label device has no USB interfaces.")
            }
            val intf = device.getInterface(0)
            if (!conn.claimInterface(intf, true)) {
                connectionManager.closeDevice()
                return ServiceModeOpenResult(false, errorMessage = "Failed to claim $label USB interface 0.")
            }
            var hasIn = false
            var hasOut = false
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true
                    if (ep.direction == UsbConstants.USB_DIR_OUT) hasOut = true
                }
            }
            conn.releaseInterface(intf)
            if (!hasIn || !hasOut) {
                connectionManager.closeDevice()
                return ServiceModeOpenResult(false, errorMessage = "$label bulk IN/OUT endpoints not found.")
            }
            ServiceModeOpenResult(
                success = true,
                device = device.toInfo(),
                fileDescriptor = openMap["fileDescriptor"] as? Int
            )
        } catch (e: Exception) {
            connectionManager.closeDevice()
            ServiceModeOpenResult(false, errorMessage = e.message ?: "Failed to open $label device.")
        }
    }
}
