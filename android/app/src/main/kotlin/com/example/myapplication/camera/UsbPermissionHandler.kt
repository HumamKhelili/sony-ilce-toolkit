package com.example.myapplication.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class UsbPermissionHandler(private val context: Context) {
    private val TAG = "UsbPermissionHandler"
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val lock = Any()
    private val requestCodeCounter = AtomicInteger(1000)

    private data class PendingPermissionRequest(
        val deviceId: Int,
        val action: String,
        val receiver: BroadcastReceiver,
        val completed: AtomicBoolean = AtomicBoolean(false),
        val onResult: (Boolean) -> Unit
    )

    private var pendingRequest: PendingPermissionRequest? = null

    fun hasPermission(device: UsbDevice): Boolean {
        return usbManager?.hasPermission(device) ?: false
    }

    fun requestPermission(device: UsbDevice, onResult: (granted: Boolean) -> Unit) {
        if (hasPermission(device)) {
            Log.d(TAG, "Permission already granted for device ${device.deviceId}")
            onResult(true)
            return
        }

        val mgr = usbManager
        if (mgr == null) {
            Log.e(TAG, "UsbManager is null")
            onResult(false)
            return
        }

        val requestCode = requestCodeCounter.getAndIncrement()
        val actionString = "$ACTION_USB_PERMISSION_PREFIX.${device.deviceId}.$requestCode.${System.currentTimeMillis()}"
        val filter = IntentFilter(actionString)

        val requestHolder = arrayOfNulls<PendingPermissionRequest>(1)

        val permissionReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                if (intent.action != actionString) return
                val req = requestHolder[0] ?: return
                if (!req.completed.compareAndSet(false, true)) return

                val receivedDevice: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }

                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Log.d(TAG, "USB Permission result for device ${receivedDevice?.deviceId ?: device.deviceId}: granted=$granted")

                synchronized(lock) {
                    if (pendingRequest === req) {
                        pendingRequest = null
                    }
                }
                unregisterReceiverSafely(this)
                req.onResult(granted)
            }
        }

        val newReq = PendingPermissionRequest(
            deviceId = device.deviceId,
            action = actionString,
            receiver = permissionReceiver,
            onResult = onResult
        )
        requestHolder[0] = newReq

        synchronized(lock) {
            if (pendingRequest != null) {
                Log.w(TAG, "Overlapping USB permission request rejected for device ${device.deviceId}; request already pending for device ${pendingRequest?.deviceId}")
                onResult(false)
                return
            }
            pendingRequest = newReq
        }

        // Register BroadcastReceiver with Android 14+ / 13+ exported flag
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(permissionReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(permissionReceiver, filter)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error registering permission receiver: ${e.message}", e)
            synchronized(lock) {
                if (pendingRequest === newReq) pendingRequest = null
            }
            if (newReq.completed.compareAndSet(false, true)) {
                onResult(false)
            }
            return
        }

        // Prepare PendingIntent with unique requestCode and Android 12+ mutability flags
        val intent = Intent(actionString).apply {
            setPackage(context.packageName)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val permissionIntent = PendingIntent.getBroadcast(context, requestCode, intent, flags)

        Log.d(TAG, "Requesting USB permission for device ${device.deviceId} (requestCode=$requestCode)...")
        try {
            mgr.requestPermission(device, permissionIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Error invoking UsbManager.requestPermission: ${e.message}", e)
            cancelPendingRequest()
        }
    }

    /**
     * Cancels any in-flight permission request and cleans up its BroadcastReceiver.
     * Safe to call on timeout, device detach, cancellation, or dispose.
     */
    fun cancelPendingRequest() {
        val req: PendingPermissionRequest?
        synchronized(lock) {
            req = pendingRequest
            pendingRequest = null
        }
        if (req != null) {
            unregisterReceiverSafely(req.receiver)
            if (req.completed.compareAndSet(false, true)) {
                req.onResult(false)
            }
        }
    }

    fun dispose() {
        cancelPendingRequest()
    }

    private fun unregisterReceiverSafely(receiver: BroadcastReceiver) {
        try {
            context.unregisterReceiver(receiver)
        } catch (e: IllegalArgumentException) {
            // Receiver was already unregistered
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering permission receiver: ${e.message}")
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION_PREFIX = "com.sony_ilcetoolkit.camera.USB_PERMISSION"
    }
}
