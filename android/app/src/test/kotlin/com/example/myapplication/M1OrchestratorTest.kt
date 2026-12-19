package com.example.myapplication

import com.example.myapplication.camera.M1AuthExecutor
import com.example.myapplication.camera.M1Orchestrator
import com.example.myapplication.camera.M1State
import com.example.myapplication.camera.M1StateSnapshot
import com.example.myapplication.camera.M1Timeouts
import com.example.myapplication.camera.M1UsbDeviceInfo
import com.example.myapplication.camera.M1UsbGateway
import com.example.myapplication.camera.PermissionOutcome
import com.example.myapplication.camera.ServiceModeOpenResult
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class M1OrchestratorTest {

    private val mscDevice = M1UsbDeviceInfo(101, "/dev/bus/usb/001/002", 0x054C, 0x0BFF)
    private val senserDevice = M1UsbDeviceInfo(102, "/dev/bus/usb/001/003", 0x054C, 0x0336)

    private class FakeM1UsbGateway(
        var activeDeviceInfo: M1UsbDeviceInfo? = null,
        var activeConn: Any? = Any(),
        var hasPerm: Boolean = true,
        var validMscEndpoints: Boolean = true,
        var preAttachedServiceDevice: M1UsbDeviceInfo? = null,
        var serviceDeviceStillAttached: Boolean = true,
        var onRequestPermission: (Int, Long) -> PermissionOutcome = { _, _ -> PermissionOutcome.GRANTED },
        var onOpenServiceMode: (Int) -> ServiceModeOpenResult = { id ->
            ServiceModeOpenResult(true, M1UsbDeviceInfo(id, "/dev/bus/usb/001/003", 0x054C, 0x0336), fileDescriptor = 42)
        },
        var onOpenMsc: (Int) -> ServiceModeOpenResult = { id ->
            ServiceModeOpenResult(true, M1UsbDeviceInfo(id, "/dev/bus/usb/001/011", 0x054C, 0x0BFF), fileDescriptor = 99)
        }
    ) : M1UsbGateway {
        var closeActiveCount = 0
        var cancelPermCount = 0
        val requestedPermDeviceIds = mutableListOf<Int>()
        val openedServiceDeviceIds = mutableListOf<Int>()

        override fun getActiveDevice(): M1UsbDeviceInfo? = activeDeviceInfo
        override fun getActiveConnectionHandle(): Any? = activeConn
        override fun hasPermission(deviceId: Int): Boolean = hasPerm
        override fun validateMscEndpoints(deviceId: Int): Boolean = validMscEndpoints
        override fun findAttachedDevice(vendorId: Int, productId: Int): M1UsbDeviceInfo? =
            preAttachedServiceDevice?.takeIf { it.vendorId == vendorId && it.productId == productId }

        override fun isDeviceAttached(deviceId: Int): Boolean = serviceDeviceStillAttached

        override fun closeActiveConnection() {
            closeActiveCount++
            activeDeviceInfo = null
            activeConn = null
        }

        override fun requestPermission(deviceId: Int, timeoutMs: Long): PermissionOutcome {
            requestedPermDeviceIds.add(deviceId)
            return onRequestPermission(deviceId, timeoutMs)
        }

        override fun cancelPendingPermission() {
            cancelPermCount++
        }

        override fun openAndVerifyServiceModeConnection(deviceId: Int): ServiceModeOpenResult {
            openedServiceDeviceIds.add(deviceId)
            return onOpenServiceMode(deviceId)
        }

        override fun openAndVerifyMscConnection(deviceId: Int): ServiceModeOpenResult {
            openedServiceDeviceIds.add(deviceId)
            return onOpenMsc(deviceId)
        }
    }

    private fun shortTimeouts() = M1Timeouts(
        mscDetachTimeoutMs = 200,
        serviceModeAttachTimeoutMs = 200,
        permissionTimeoutMs = 200,
        connectTimeoutMs = 500
    )

    @Test
    fun `1 correct MSC device accepted and 18 SERVICE_MODE_READY only after verified reconnection`() {
        val states = mutableListOf<M1State>()
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    assertEquals(0x0BFF, device.productId)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                states.add(snap.state)
                if (snap.state == M1State.WAITING_FOR_MSC_DETACH) {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                } else if (snap.state == M1State.WAITING_FOR_SERVICE_MODE) {
                    orch.onUsbDeviceAttached(senserDevice)
                }
            }
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.SERVICE_MODE_READY, result.state)
        assertEquals(102, result.device?.deviceId)
        assertEquals(42, result.fileDescriptor)
        assertEquals(1, gw.closeActiveCount)
        assertEquals(listOf(102), gw.requestedPermDeviceIds)
        assertEquals(listOf(102), gw.openedServiceDeviceIds)
        assertTrue(states.indexOf(M1State.CONNECTING_SERVICE_MODE) < states.indexOf(M1State.SERVICE_MODE_READY))
    }

    @Test
    fun `2 incorrect PID rejected`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = M1UsbDeviceInfo(101, "/dev/usb", 0x054C, 0x0336))
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
        }, shortTimeouts())

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("INVALID_CAMERA_MODE", result.errorCode)
    }

    @Test
    fun `3 permission missing before M1 rejected`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice, hasPerm = false)
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
        }, shortTimeouts())

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("PERMISSION_DENIED", result.errorCode)
    }

    @Test
    fun `4 duplicate M1 calls rejected`() {
        val authStarted = CountDownLatch(1)
        val allowAuthFinish = CountDownLatch(1)
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        val orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    authStarted.countDown()
                    allowAuthFinish.await(2, TimeUnit.SECONDS)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val exec = Executors.newSingleThreadExecutor()
        val future = exec.submit<M1StateSnapshot> { orch.startM1Switch() }
        assertTrue(authStarted.await(1, TimeUnit.SECONDS))
        assertThrows(IllegalStateException::class.java) {
            orch.startM1Switch()
        }
        allowAuthFinish.countDown()
        future.get(2, TimeUnit.SECONDS)
        exec.shutdownNow()
    }

    @Test
    fun `5 authentication failure transitions to FAILED and releases old connection once`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                throw RuntimeException("Auth rejected R3")
            }
        }, shortTimeouts())

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("M1_AUTH_FAILED", result.errorCode)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `6 detach before authentication returns and 8 service mode attach before auth completion`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    orch.onUsbDeviceAttached(senserDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.SERVICE_MODE_READY, result.state)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `7 detach after authentication returns and 9 service mode attach after auth completion`() {
        val states = mutableListOf<M1State>()
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = mapOf("success" to true)
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                states.add(snap.state)
                if (snap.state == M1State.WAITING_FOR_MSC_DETACH) {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                } else if (snap.state == M1State.WAITING_FOR_SERVICE_MODE) {
                    orch.onUsbDeviceAttached(senserDevice)
                }
            }
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.SERVICE_MODE_READY, result.state)
        assertTrue(states.contains(M1State.WAITING_FOR_MSC_DETACH))
        assertTrue(states.contains(M1State.WAITING_FOR_SERVICE_MODE))
    }

    @Test
    fun `10 missing detach timeout fails with MSC_DETACH_TIMEOUT`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = mapOf("success" to true)
        }, shortTimeouts())

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("MSC_DETACH_TIMEOUT", result.errorCode)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `11 missing service mode attach timeout fails with SERVICE_MODE_ATTACH_TIMEOUT`() {
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = mapOf("success" to true)
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                if (snap.state == M1State.WAITING_FOR_MSC_DETACH) {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                }
            }
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_ATTACH_TIMEOUT", result.errorCode)
    }

    @Test
    fun `12 permission denial fails with SERVICE_MODE_PERMISSION_DENIED`() {
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = mscDevice,
            onRequestPermission = { _, _ -> PermissionOutcome.DENIED }
        )
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    orch.onUsbDeviceAttached(senserDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_PERMISSION_DENIED", result.errorCode)
    }

    @Test
    fun `13 device detach while permission is pending cancels permission and fails`() {
        lateinit var orch: M1Orchestrator
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = mscDevice,
            onRequestPermission = { _, _ ->
                orch.onUsbDeviceDetached(0x054C, 0x0336, 102)
                PermissionOutcome.CANCELLED
            }
        )
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    orch.onUsbDeviceAttached(senserDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_DETACHED_DURING_PERMISSION", result.errorCode)
        assertTrue(gw.cancelPermCount >= 1)
    }

    @Test
    fun `14 new connection failure fails with SERVICE_MODE_CONNECT_FAILED`() {
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = mscDevice,
            onOpenServiceMode = { _ -> ServiceModeOpenResult(false, errorMessage = "Endpoint missing") }
        )
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    orch.onUsbDeviceAttached(senserDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_CONNECT_FAILED", result.errorCode)
    }

    @Test
    fun `15 incorrect service mode PID does not satisfy attach wait`() {
        val wrongSony = M1UsbDeviceInfo(105, "/dev/bus/usb/001/009", 0x054C, 0x0999)
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                if (snap.state == M1State.WAITING_FOR_SERVICE_MODE) {
                    orch.onUsbDeviceAttached(wrongSony)
                }
            }
        )

        val result = orch.startM1Switch()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_ATTACH_TIMEOUT", result.errorCode)
        assertTrue(gw.requestedPermDeviceIds.isEmpty())
    }

    @Test
    fun `16 cancellation during wait reports truthful observed state and 17 releases old connection once`() {
        val waitingLatch = CountDownLatch(1)
        val gw = FakeM1UsbGateway(activeDeviceInfo = mscDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0BFF, 101)
                    return mapOf("success" to true)
                }
            },
            timeouts = M1Timeouts(mscDetachTimeoutMs = 200, serviceModeAttachTimeoutMs = 2000),
            onStateChanged = { snap ->
                if (snap.state == M1State.WAITING_FOR_SERVICE_MODE) {
                    waitingLatch.countDown()
                }
            }
        )

        val exec = Executors.newSingleThreadExecutor()
        val future = exec.submit<M1StateSnapshot> { orch.startM1Switch() }
        assertTrue(waitingLatch.await(1, TimeUnit.SECONDS))

        val cancelledSnap = orch.cancelM1Switch()
        assertEquals(M1State.CANCELLED, cancelledSnap.state)
        assertTrue(cancelledSnap.message.contains("Mass Storage"))
        val finalResult = future.get(2, TimeUnit.SECONDS)
        assertEquals(M1State.CANCELLED, finalResult.state)
        assertEquals(1, gw.closeActiveCount)
        exec.shutdownNow()
    }

    @Test
    fun `reverse transition 1 successful StopSenser to Service Mode detach to Mass Storage attach and NORMAL_USB_MODE_READY`() {
        val states = mutableListOf<M1State>()
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)

        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            onOpenMsc = { id -> ServiceModeOpenResult(true, returnedMscDevice, fileDescriptor = 99) }
        )

        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    assertEquals(0x0336, device.productId)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                states.add(snap.state)
                if (snap.state == M1State.WAITING_FOR_SERVICE_MODE_DETACH) {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                } else if (snap.state == M1State.WAITING_FOR_MSC_RETURN) {
                    orch.onUsbDeviceAttached(returnedMscDevice)
                }
            }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.NORMAL_USB_MODE_READY, result.state)
        assertEquals(202, result.device?.deviceId)
        assertEquals(99, result.fileDescriptor)
        assertEquals(1, gw.closeActiveCount)
        assertEquals(listOf(202), gw.requestedPermDeviceIds)
        assertEquals(listOf(202), gw.openedServiceDeviceIds)
        assertTrue(states.contains(M1State.STOPPING_SERVICE_MODE))
        assertTrue(states.contains(M1State.WAITING_FOR_SERVICE_MODE_DETACH))
        assertTrue(states.contains(M1State.WAITING_FOR_MSC_RETURN))
    }

    @Test
    fun `reverse transition 2 stop senser failure transitions to FAILED`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val gw = FakeM1UsbGateway(activeDeviceInfo = serviceModeDevice)
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
            override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                throw RuntimeException("StopSenser error")
            }
        }, shortTimeouts())

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("STOP_SENSER_FAILED", result.errorCode)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `reverse transition 3 service mode detach timeout fails with SERVICE_MODE_DETACH_TIMEOUT`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val gw = FakeM1UsbGateway(activeDeviceInfo = serviceModeDevice)
        val orch = M1Orchestrator(gw, object : M1AuthExecutor {
            override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
            override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any) = mapOf("success" to true)
        }, shortTimeouts())

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("SERVICE_MODE_DETACH_TIMEOUT", result.errorCode)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `reverse transition 4 mass storage attach timeout fails with MSC_RETURN_TIMEOUT`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val gw = FakeM1UsbGateway(activeDeviceInfo = serviceModeDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any) = mapOf("success" to true)
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap ->
                if (snap.state == M1State.WAITING_FOR_SERVICE_MODE_DETACH) {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                }
            }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("MSC_RETURN_TIMEOUT", result.errorCode)
    }

    @Test
    fun `reverse transition 5 duplicate reverse calls rejected`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val gw = FakeM1UsbGateway(activeDeviceInfo = serviceModeDevice)
        val stopStarted = CountDownLatch(1)
        val allowStopFinish = CountDownLatch(1)
        val orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    stopStarted.countDown()
                    allowStopFinish.await(2, TimeUnit.SECONDS)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val exec = Executors.newSingleThreadExecutor()
        val future = exec.submit<M1StateSnapshot> { orch.startReturnToNormalUsbMode() }
        assertTrue(stopStarted.await(1, TimeUnit.SECONDS))
        assertThrows(IllegalStateException::class.java) {
            orch.startReturnToNormalUsbMode()
        }
        allowStopFinish.countDown()
        future.get(2, TimeUnit.SECONDS)
        exec.shutdownNow()
    }

    @Test
    fun `reverse transition 6 mass storage permission denied fails with MSC_PERMISSION_DENIED`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)
        val states = mutableListOf<M1State>()
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            onRequestPermission = { _, _ -> PermissionOutcome.DENIED }
        )
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    orch.onUsbDeviceAttached(returnedMscDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap -> states.add(snap.state) }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("MSC_PERMISSION_DENIED", result.errorCode)
        assertFalse(states.contains(M1State.NORMAL_USB_MODE_READY))
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `reverse transition 7 device detach while permission pending cancels permission and fails with MSC_DETACHED_DURING_PERMISSION`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)
        val states = mutableListOf<M1State>()
        lateinit var orch: M1Orchestrator
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            onRequestPermission = { _, _ ->
                orch.onUsbDeviceDetached(0x054C, 0x0BFF, 202)
                PermissionOutcome.CANCELLED
            }
        )
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    orch.onUsbDeviceAttached(returnedMscDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap -> states.add(snap.state) }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("MSC_DETACHED_DURING_PERMISSION", result.errorCode)
        assertFalse(states.contains(M1State.NORMAL_USB_MODE_READY))
        assertTrue(gw.cancelPermCount >= 1)
        assertEquals(1, gw.closeActiveCount)
    }

    @Test
    fun `reverse transition 8 mass storage connection failure fails with MSC_CONNECT_FAILED`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)
        val states = mutableListOf<M1State>()
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            onOpenMsc = { _ -> ServiceModeOpenResult(false, errorMessage = "Connection failed") }
        )
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    orch.onUsbDeviceAttached(returnedMscDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap -> states.add(snap.state) }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("MSC_CONNECT_FAILED", result.errorCode)
        assertFalse(states.contains(M1State.NORMAL_USB_MODE_READY))
    }

    @Test
    fun `reverse transition 9 incorrect msc device rejection fails with INVALID_MSC_DEVICE`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)
        val wrongDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0999)
        val states = mutableListOf<M1State>()
        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            onOpenMsc = { _ -> ServiceModeOpenResult(true, wrongDevice, fileDescriptor = 12) }
        )
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    orch.onUsbDeviceAttached(returnedMscDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts(),
            onStateChanged = { snap -> states.add(snap.state) }
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.FAILED, result.state)
        assertEquals("INVALID_MSC_DEVICE", result.errorCode)
        assertFalse(states.contains(M1State.NORMAL_USB_MODE_READY))
    }

    @Test
    fun `reverse transition 10 cancellation during reverse transition while waiting for mass storage re-enumeration`() {
        val waitingLatch = CountDownLatch(1)
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        var stopSenserCount = 0
        val gw = FakeM1UsbGateway(activeDeviceInfo = serviceModeDevice)
        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    stopSenserCount++
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    return mapOf("success" to true)
                }
            },
            timeouts = M1Timeouts(mscDetachTimeoutMs = 2000, serviceModeAttachTimeoutMs = 2000),
            onStateChanged = { snap ->
                if (snap.state == M1State.WAITING_FOR_MSC_RETURN) {
                    waitingLatch.countDown()
                }
            }
        )

        val exec = Executors.newSingleThreadExecutor()
        val future = exec.submit<M1StateSnapshot> { orch.startReturnToNormalUsbMode() }
        assertTrue(waitingLatch.await(2, TimeUnit.SECONDS))

        val cancelledSnap = orch.cancelM1Switch()
        assertEquals(M1State.CANCELLED, cancelledSnap.state)
        assertFalse(cancelledSnap.state == M1State.NORMAL_USB_MODE_READY)
        assertTrue(cancelledSnap.message.contains("Service Mode"))

        val finalResult = future.get(2, TimeUnit.SECONDS)
        assertEquals(M1State.CANCELLED, finalResult.state)
        assertEquals(1, gw.closeActiveCount)
        assertEquals(1, stopSenserCount)
        exec.shutdownNow()
    }

    @Test
    fun `reverse transition 11 old service mode connection lifecycle and separation from new msc connection`() {
        val serviceModeDevice = M1UsbDeviceInfo(201, "/dev/bus/usb/001/010", 0x054C, 0x0336)
        val returnedMscDevice = M1UsbDeviceInfo(202, "/dev/bus/usb/001/011", 0x054C, 0x0BFF)
        val oldConn = Any()

        val gw = FakeM1UsbGateway(
            activeDeviceInfo = serviceModeDevice,
            activeConn = oldConn,
            onOpenMsc = { id ->
                ServiceModeOpenResult(true, returnedMscDevice, fileDescriptor = 101)
            }
        )

        lateinit var orch: M1Orchestrator
        orch = M1Orchestrator(
            usbGateway = gw,
            authExecutor = object : M1AuthExecutor {
                override fun executeM1Auth(device: M1UsbDeviceInfo, connectionHandle: Any) = emptyMap<String, Any?>()
                override fun executeStopSenser(device: M1UsbDeviceInfo, connectionHandle: Any): Map<String, Any?> {
                    assertEquals(oldConn, connectionHandle)
                    orch.onUsbDeviceDetached(0x054C, 0x0336, 201)
                    orch.onUsbDeviceAttached(returnedMscDevice)
                    return mapOf("success" to true)
                }
            },
            timeouts = shortTimeouts()
        )

        val result = orch.startReturnToNormalUsbMode()
        assertEquals(M1State.NORMAL_USB_MODE_READY, result.state)
        assertEquals(1, gw.closeActiveCount)

        gw.closeActiveConnection()
        assertEquals(2, gw.closeActiveCount)

        assertNotEquals(oldConn, gw.activeConn)
    }
}



