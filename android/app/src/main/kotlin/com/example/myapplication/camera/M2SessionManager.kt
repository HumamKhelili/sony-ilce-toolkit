package com.example.myapplication.camera

import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

enum class M2State {
    IDLE,
    VALIDATING,
    PROBING_EXISTING_TERMINAL,
    AUTHENTICATING,
    ENABLING_TERMINAL,
    VERIFYING_PING,
    INSPECTING_CAMERA,
    READY,
    FAILED,
    CANCELLED
}

data class M2RuntimeReport(
    val modelName: String? = null,
    val modelSource: String? = null,
    val buildNumber: String? = null,
    val compatibilityStatus: String = "unknown",
    val firmwareVerified: Boolean = false,
    val imElfPid: Int? = null,
    val imElfMatchesDefault158: Boolean? = null,
    val imElfComm: String? = null,
    val imElfExe: String? = null,
    val libcBaseHex: String? = null,
    val libdlBaseHex: String? = null,
    val requiredLibsFound: Map<String, String> = emptyMap(),
    val requiredLibsMissing: List<String> = emptyList(),
    val tmpBtMounted: Boolean = false,
    val tmpBtIsTmpfs: Boolean = false,
    val tmpBtDirExists: Boolean = false,
    val tmpBtAvailKb: Long? = null,
    val tmpBtRawMounts: String = "",
    val endpoints: SenserEndpointSelection? = null,
    val warnings: List<String> = emptyList()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "modelName" to modelName,
        "modelSource" to modelSource,
        "buildNumber" to buildNumber,
        "compatibilityStatus" to compatibilityStatus,
        "firmwareVerified" to firmwareVerified,
        "imElfPid" to imElfPid,
        "imElfMatchesDefault158" to imElfMatchesDefault158,
        "imElfComm" to imElfComm,
        "imElfExe" to imElfExe,
        "libcBaseHex" to libcBaseHex,
        "libdlBaseHex" to libdlBaseHex,
        "requiredLibsFound" to requiredLibsFound,
        "requiredLibsMissing" to requiredLibsMissing,
        "tmpBtMounted" to tmpBtMounted,
        "tmpBtIsTmpfs" to tmpBtIsTmpfs,
        "tmpBtDirExists" to tmpBtDirExists,
        "tmpBtAvailKb" to tmpBtAvailKb,
        "tmpBtRawMounts" to tmpBtRawMounts,
        "endpoints" to endpoints?.toSummaryMap(),
        "warnings" to warnings
    )
}

data class M2SessionSnapshot(
    val state: M2State,
    val message: String,
    val errorCode: String? = null,
    val device: M1UsbDeviceInfo? = null,
    val terminalAlreadyOpen: Boolean = false,
    val pingOk: Boolean = false,
    val pingResponse: String? = null,
    val report: M2RuntimeReport? = null
) {
    fun toEventMap(): Map<String, Any?> = mapOf(
        "state" to state.name,
        "message" to message,
        "errorCode" to errorCode,
        "deviceId" to device?.deviceId,
        "deviceName" to device?.deviceName,
        "vendorId" to device?.vendorId,
        "productId" to device?.productId,
        "terminalAlreadyOpen" to terminalAlreadyOpen,
        "pingOk" to pingOk,
        "pingResponse" to pingResponse,
        "report" to report?.toMap()
    )
}

interface M2Gateway {
    fun getActiveDevice(): M1UsbDeviceInfo?
    fun getActiveConnectionHandle(): Any?
    fun hasPermission(deviceId: Int): Boolean
    fun openTransport(deviceId: Int): SenserModeTransport
}

/**
 * Orchestrates M2 (strictly read-only Service Mode terminal authentication,
 * PING verification, model/firmware inspection, im.elf check, and /tmp_bt readiness).
 *
 * Does NOT call UsbDeviceConnection.close(), preserving StopSenser recovery.
 */
class M2SessionManager(
    private val gateway: M2Gateway,
    private val sleeper: (Long) -> Unit = { ms -> if (ms > 0L) Thread.sleep(ms) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val tokenHexGenerator: () -> String = { SenserServiceModeProtocol.defaultTokenHex() },
    private val closeTerminalOnExit: Boolean = false,
    private val sequenceStore: SenserSequenceStore? = null,
    private val onStateChanged: (M2SessionSnapshot) -> Unit = {}
) {
    companion object {
        const val VERIFIED_A7R3_FW310_BUILD = "37113_08.2019110603"
        const val PING_TIMEOUT_MS = 4_000L
        const val PROBE_CMD_TIMEOUT_MS = 5_000L
        const val MAPS_CMD_TIMEOUT_MS = 10_000L
    }

    private val lock = Object()

    @Volatile
    private var currentSnapshot = M2SessionSnapshot(M2State.IDLE, "Idle")

    private var operationActive = false
    private var cancelRequested = false

    fun getCurrentSnapshot(): M2SessionSnapshot = currentSnapshot

    fun isOperationRunning(): Boolean = synchronized(lock) { operationActive }

    fun cancelM2Probe(): M2SessionSnapshot {
        val snap: M2SessionSnapshot
        synchronized(lock) {
            if (!operationActive) {
                return currentSnapshot
            }
            cancelRequested = true
            snap = currentSnapshot
        }
        return snap
    }

    fun resetIfIdle() {
        val shouldEmit = synchronized(lock) {
            if (operationActive) false else true
        }
        if (shouldEmit) {
            emitState(M2SessionSnapshot(M2State.IDLE, "Idle"))
        }
    }

    fun runM2Probe(): M2SessionSnapshot {
        synchronized(lock) {
            if (operationActive) {
                throw IllegalStateException("M2 probe is already in progress (${currentSnapshot.state.name})")
            }
            operationActive = true
            cancelRequested = false
        }

        var transport: SenserModeTransport? = null
        var protocol: SenserServiceModeProtocol? = null
        var activeConnHandle: Any? = null
        var activeDevice: M1UsbDeviceInfo? = null
        var terminalOpenedByUs = false
        var terminalAlreadyOpen = false
        var pingOk = false
        var pingResponse: String? = null
        var partialReport: M2RuntimeReport? = null

        try {
            emitState(M2SessionSnapshot(M2State.VALIDATING, "Validating Service Mode (0x054C:0x0336) preconditions..."))

            val device = gateway.getActiveDevice()
                ?: return fail("NO_ACTIVE_DEVICE", "No active USB device connection. Enter Service Mode first.")
            activeDevice = device

            if (gateway.getActiveConnectionHandle() == null) {
                return fail("NO_ACTIVE_CONNECTION", "No active UsbDeviceConnection available.", device)
            }

            if (device.vendorId != SenserServiceModeProtocol.SONY_VID ||
                device.productId != SenserServiceModeProtocol.SENSER_PID
            ) {
                return fail(
                    "INVALID_CAMERA_MODE",
                    "Expected Sony Service Mode (0x054C:0x0336), got 0x%04X:0x%04X.".format(
                        Locale.US,
                        device.vendorId,
                        device.productId
                    ),
                    device
                )
            }

            if (!gateway.hasPermission(device.deviceId)) {
                return fail("PERMISSION_DENIED", "USB permission missing for Service Mode device ${device.deviceId}.", device)
            }

            if (isCancelled()) return finishCancelled(device)

            transport = try {
                m2TraceStep("openTransport") { gateway.openTransport(device.deviceId) }
            } catch (e: Exception) {
                return fail(
                    "ENDPOINT_OPEN_FAILED",
                    "Failed to open Service Mode endpoints: ${e.message ?: "Unknown error"}",
                    device
                )
            }

            partialReport = M2RuntimeReport(endpoints = transport.endpoints)

            val seqHandle = gateway.getActiveConnectionHandle()
            activeConnHandle = seqHandle
            val proto = SenserServiceModeProtocol(
                transport = transport,
                sleeper = sleeper,
                clockMs = clockMs,
                tokenHexGenerator = tokenHexGenerator,
                isCancelled = { isCancelled() }
            )
            if (sequenceStore != null && seqHandle != null) {
                proto.setSequence(sequenceStore.get(seqHandle))
            }
            protocol = proto

            // 1. Probe-first idempotency (mirrors mobile/termux/m2_deploy.py).
            emitState(
                M2SessionSnapshot(
                    state = M2State.PROBING_EXISTING_TERMINAL,
                    message = "Probing if Service Mode terminal is already active...",
                    device = device,
                    report = partialReport
                )
            )
            try {
                m2TraceStep("probeDrain") { protocol.drainTerminal(count = 2, pauseMs = SenserServiceModeProtocol.TERMINAL_DRAIN_SLEEP_MS) }
                val probeOut = m2TraceStep("probeEchoPing") { m2TraceStep("verifyEchoPing") { protocol.shellCommand("echo PING", timeoutMs = PING_TIMEOUT_MS).trim() } }
                if (probeOut.contains("PING")) {
                    terminalAlreadyOpen = true
                    pingOk = true
                    pingResponse = probeOut
                }
            } catch (e: CancellationException) {
                return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)
            } catch (_: Exception) {
                // Expected on a fresh 0x0BFF -> 0x0336 transition; fall through to STG4 auth.
            }

            if (isCancelled()) return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)

            // 2. Fresh Service Mode auth + terminal enable if probe did not answer PING.
            if (!terminalAlreadyOpen) {
                emitState(
                    M2SessionSnapshot(
                        state = M2State.AUTHENTICATING,
                        message = "Running Service Mode (0x0336) 3-round keyed authentication...",
                        device = device,
                        report = partialReport
                    )
                )
                try {
                    m2TraceStep("startAuth") { protocol.startAuth() }
                    m2TraceStep("authenticate") { protocol.authenticate() }
                } catch (e: CancellationException) {
                    return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)
                } catch (e: Exception) {
                    return fail(
                        "M2_AUTH_FAILED",
                        "Service Mode authentication failed: ${e.message ?: "Unknown error"}",
                        device,
                        terminalAlreadyOpen,
                        pingOk,
                        pingResponse,
                        partialReport
                    )
                }

                if (isCancelled()) return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)

                emitState(
                    M2SessionSnapshot(
                        state = M2State.ENABLING_TERMINAL,
                        message = "Enabling Service Mode USB terminal (ep=1)...",
                        device = device,
                        report = partialReport
                    )
                )
                try {
                    m2TraceStep("setTerminalEnable(true)") { protocol.setTerminalEnable(true) }
                    terminalOpenedByUs = true
                    sleeper(SenserServiceModeProtocol.TERMINAL_ENABLE_WAIT_MS)
                    m2TraceStep("postEnableDrain") { protocol.drainTerminal(count = 2, pauseMs = 0L) }
                } catch (e: CancellationException) {
                    return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)
                } catch (e: Exception) {
                    return fail(
                        "TERMINAL_ENABLE_FAILED",
                        "Failed to enable Service Mode terminal: ${e.message ?: "Unknown error"}",
                        device,
                        terminalAlreadyOpen,
                        pingOk,
                        pingResponse,
                        partialReport
                    )
                }

                if (isCancelled()) return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)

                emitState(
                    M2SessionSnapshot(
                        state = M2State.VERIFYING_PING,
                        message = "Verifying shell channel with echo PING...",
                        device = device,
                        report = partialReport
                    )
                )
                val out = try {
                    protocol.shellCommand("echo PING", timeoutMs = PING_TIMEOUT_MS).trim()
                } catch (e: CancellationException) {
                    return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)
                } catch (e: Exception) {
                    return fail(
                        "PING_FAILED",
                        "Service Mode PING failed: ${e.message ?: "Unknown error"}",
                        device,
                        terminalAlreadyOpen,
                        pingOk,
                        pingResponse,
                        partialReport
                    )
                }
                if (!out.contains("PING")) {
                    return fail(
                        "PING_MISMATCH",
                        "Unexpected PING response: '$out'",
                        device,
                        terminalAlreadyOpen,
                        false,
                        out,
                        partialReport
                    )
                }
                pingOk = true
                pingResponse = out
            }

            if (isCancelled()) return finishCancelled(device, terminalAlreadyOpen, pingOk, pingResponse, partialReport)

            // 3. Strictly read-only camera model/firmware, im.elf, maps, and /tmp_bt inspection.
            emitState(
                M2SessionSnapshot(
                    state = M2State.INSPECTING_CAMERA,
                    message = "Running read-only model, firmware, im.elf, and /tmp_bt checks...",
                    device = device,
                    terminalAlreadyOpen = terminalAlreadyOpen,
                    pingOk = true,
                    pingResponse = pingResponse,
                    report = partialReport
                )
            )

            val warnings = mutableListOf<String>()

            // 3a. Camera model (ProductInfo(1,1)) + /version.txt build number
            var productInfoModel: String? = null
            var productInfoError: String? = null
            try {
                val m = m2TraceStep("queryProductInfoModel") { protocol.queryProductInfoModel().trim() }
                if (m.isNotEmpty()) productInfoModel = m
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                productInfoError = e.message ?: "ProductInfo error"
            }

            var buildNumber: String? = null
            var versionError: String? = null
            try {
                val rawVersion = m2TraceStep("catVersionTxt") { protocol.shellCommand("/bin/busybox cat /version.txt", timeoutMs = PROBE_CMD_TIMEOUT_MS) }
                buildNumber = SenserServiceModeProtocol.parseBuildNumberFromVersionTxt(rawVersion)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                versionError = e.message ?: "/version.txt error"
            }

            val modelFromBuild = SenserServiceModeProtocol.modelFromBuildNumber(buildNumber)
            val resolvedModel: String?
            val resolvedSource: String?
            when {
                productInfoModel != null -> {
                    resolvedModel = productInfoModel
                    resolvedSource = "ProductInfo(1,1)"
                }
                modelFromBuild != null -> {
                    resolvedModel = modelFromBuild
                    resolvedSource = "/version.txt build map"
                }
                else -> {
                    resolvedModel = null
                    resolvedSource = null
                }
            }

            if (productInfoError != null) warnings.add("ProductInfo(1,1): $productInfoError")
            if (versionError != null) warnings.add("/version.txt: $versionError")

            if (resolvedModel == null) {
                val errDetail = listOfNotNull(
                    productInfoError?.let { "ProductInfo(1,1): $it" },
                    versionError?.let { "/version.txt: $it" }
                ).joinToString("; ").ifEmpty { "no model source available" }
                partialReport = partialReport.copy(
                    buildNumber = buildNumber,
                    compatibilityStatus = "unknown",
                    firmwareVerified = false,
                    warnings = warnings.toList()
                )
                return fail(
                    "MODEL_CHECK_FAILED",
                    "Failed to verify camera model ($errDetail).",
                    device,
                    terminalAlreadyOpen,
                    pingOk,
                    pingResponse,
                    partialReport
                )
            }

            val isTargetModel = resolvedModel.uppercase(Locale.US).contains("ILCE-7RM3")
            val compatibilityStatus = when {
                !isTargetModel -> "incompatible"
                buildNumber == VERIFIED_A7R3_FW310_BUILD -> "compatible"
                else -> "unverified"
            }
            val firmwareVerified = (buildNumber != null)

            partialReport = partialReport.copy(
                modelName = resolvedModel,
                modelSource = resolvedSource,
                buildNumber = buildNumber,
                compatibilityStatus = compatibilityStatus,
                firmwareVerified = firmwareVerified,
                warnings = warnings.toList()
            )

            if (!isTargetModel) {
                return fail(
                    "UNSUPPORTED_CAMERA_MODEL",
                    "Model check rejected '$resolvedModel' (expected ILCE-7RM3).",
                    device,
                    terminalAlreadyOpen,
                    pingOk,
                    pingResponse,
                    partialReport
                )
            }

            // 3b. Dynamic im.elf PID & identity verification (never hardcoded to 158)
            val rawPidof = m2TraceStep("pidofImElf") { protocol.shellCommand("/bin/busybox pidof im.elf", timeoutMs = PROBE_CMD_TIMEOUT_MS) }
            val imPid = SenserServiceModeProtocol.parseImElfPid(rawPidof)
            val imComm = protocol.shellCommand(
                "/bin/busybox cat /proc/${imPid.pid}/comm 2>/dev/null || true",
                timeoutMs = PROBE_CMD_TIMEOUT_MS
            ).trim()
            if (imComm != "im.elf") {
                partialReport = partialReport.copy(
                    imElfPid = imPid.pid,
                    imElfMatchesDefault158 = imPid.matchesDefault158,
                    imElfComm = imComm,
                    warnings = warnings.toList()
                )
                return fail(
                    "IM_ELF_COMM_MISMATCH",
                    "/proc/${imPid.pid}/comm returned '$imComm' (expected 'im.elf').",
                    device,
                    terminalAlreadyOpen,
                    pingOk,
                    pingResponse,
                    partialReport
                )
            }
            val imExe = protocol.shellCommand(
                "/bin/busybox readlink /proc/${imPid.pid}/exe 2>/dev/null || true",
                timeoutMs = PROBE_CMD_TIMEOUT_MS
            ).trim()
            if (imExe.isNotEmpty() && !imExe.endsWith("/im.elf")) {
                warnings.add("Unexpected /proc/${imPid.pid}/exe: $imExe")
            }
            if (imPid.pid !in 10..2000) {
                warnings.add("im.elf PID ${imPid.pid} outside typical range 10..2000")
            }
            if (!imPid.matchesDefault158) {
                warnings.add("im.elf PID is ${imPid.pid} (differs from common boot PID 158)")
            }

            // 3c. Read-only /proc/<pid>/maps required firmware libraries check
            val maps = m2TraceStep("catImMaps") { protocol.shellCommand("cat /proc/${imPid.pid}/maps", timeoutMs = MAPS_CMD_TIMEOUT_MS) }
            val libsFound = linkedMapOf<String, String>()
            val libsMissing = mutableListOf<String>()
            for (lib in SenserServiceModeProtocol.REQUIRED_IM_LIBS) {
                val base = SenserServiceModeProtocol.parseMapRxBase(maps, lib)
                if (base != null) {
                    libsFound[lib] = "0x%08x".format(Locale.US, base)
                } else {
                    libsMissing.add(lib)
                }
            }
            if (libsMissing.isNotEmpty()) {
                warnings.add("Missing required r-xp libraries: ${libsMissing.joinToString(", ")}")
            }

            // 3d. Read-only /tmp_bt mount & free-space check (NO mount, NO remount, NO writes)
            val rawMounts = protocol.shellCommand(
                "/bin/busybox grep ' /tmp_bt ' /proc/mounts || true",
                timeoutMs = PROBE_CMD_TIMEOUT_MS
            )
            val mountStatus = SenserServiceModeProtocol.parseTmpBtMounts(rawMounts)
            var tmpBtDirExists = mountStatus.isMounted
            var tmpBtAvailKb: Long? = null
            if (!mountStatus.isMounted) {
                val dirOut = protocol.shellCommand(
                    "if [ -d /tmp_bt ]; then echo DIR_OK; fi",
                    timeoutMs = PROBE_CMD_TIMEOUT_MS
                )
                tmpBtDirExists = dirOut.contains("DIR_OK")
                warnings.add(
                    if (tmpBtDirExists) {
                        "/tmp_bt exists but is not mounted (expected if Bluetooth is off / Airplane Mode is on)"
                    } else {
                        "/tmp_bt directory does not exist"
                    }
                )
            } else if (mountStatus.isTmpfs) {
                val dfOut = protocol.shellCommand(
                    "/bin/busybox df -k /tmp_bt 2>/dev/null || true",
                    timeoutMs = PROBE_CMD_TIMEOUT_MS
                )
                tmpBtAvailKb = SenserServiceModeProtocol.parseTmpBtAvailKb(dfOut)
            } else {
                warnings.add("/tmp_bt is mounted as non-tmpfs: ${mountStatus.rawMountsOutput}")
            }

            val finalReport = M2RuntimeReport(
                modelName = resolvedModel,
                modelSource = resolvedSource,
                buildNumber = buildNumber,
                compatibilityStatus = compatibilityStatus,
                firmwareVerified = firmwareVerified,
                imElfPid = imPid.pid,
                imElfMatchesDefault158 = imPid.matchesDefault158,
                imElfComm = imComm,
                imElfExe = imExe.ifEmpty { null },
                libcBaseHex = libsFound["/libc-2.11.2.so"],
                libdlBaseHex = libsFound["/libdl-2.11.2.so"],
                requiredLibsFound = libsFound,
                requiredLibsMissing = libsMissing,
                tmpBtMounted = mountStatus.isMounted,
                tmpBtIsTmpfs = mountStatus.isTmpfs,
                tmpBtDirExists = tmpBtDirExists,
                tmpBtAvailKb = tmpBtAvailKb,
                tmpBtRawMounts = mountStatus.rawMountsOutput,
                endpoints = transport.endpoints,
                warnings = warnings.toList()
            )

            val readySnap = M2SessionSnapshot(
                state = M2State.READY,
                message = "M2 read-only probe passed ($resolvedModel, im.elf PID ${imPid.pid}).",
                device = device,
                terminalAlreadyOpen = terminalAlreadyOpen,
                pingOk = true,
                pingResponse = pingResponse,
                report = finalReport
            )
            emitState(readySnap)
            return readySnap
        } catch (_: CancellationException) {
            return finishCancelled(activeDevice, terminalAlreadyOpen, pingOk, pingResponse, partialReport)
        } catch (e: Exception) {
            return fail(
                "M2_PROBE_FAILED",
                e.message ?: "M2 probe failed with unexpected error.",
                activeDevice,
                terminalAlreadyOpen,
                pingOk,
                pingResponse,
                partialReport
            )
        } finally {
            if (closeTerminalOnExit && terminalOpenedByUs && protocol != null && transport != null &&
                transport.isConnected() && !isCancelled()
            ) {
                try {
                    protocol.setTerminalEnable(false)
                } catch (_: Exception) {
                    // Best-effort only; never block Interface 0 release or StopSenser.
                }
            }
            val savedProto = protocol
            if (sequenceStore != null && savedProto != null && activeConnHandle != null) {
                sequenceStore.save(activeConnHandle, savedProto.currentSequence())
            }
            try {
                m2TraceStep("transport.release") { transport?.release() }
            } catch (_: Exception) {
                // Never propagate release errors or call conn.close().
            }
            synchronized(lock) {
                operationActive = false
                lock.notifyAll()
            }
        }
    }

    private fun isCancelled(): Boolean = synchronized(lock) { cancelRequested }

    private fun finishCancelled(
        device: M1UsbDeviceInfo?,
        terminalAlreadyOpen: Boolean = false,
        pingOk: Boolean = false,
        pingResponse: String? = null,
        report: M2RuntimeReport? = null
    ): M2SessionSnapshot {
        val snap = M2SessionSnapshot(
            state = M2State.CANCELLED,
            message = "M2 read-only probe cancelled; USB connection kept open for StopSenser.",
            errorCode = "M2_CANCELLED",
            device = device,
            terminalAlreadyOpen = terminalAlreadyOpen,
            pingOk = pingOk,
            pingResponse = pingResponse,
            report = report
        )
        emitState(snap)
        return snap
    }

    private fun fail(
        code: String,
        message: String,
        device: M1UsbDeviceInfo? = null,
        terminalAlreadyOpen: Boolean = false,
        pingOk: Boolean = false,
        pingResponse: String? = null,
        report: M2RuntimeReport? = null
    ): M2SessionSnapshot {
        val snap = M2SessionSnapshot(
            state = M2State.FAILED,
            message = message,
            errorCode = code,
            device = device,
            terminalAlreadyOpen = terminalAlreadyOpen,
            pingOk = pingOk,
            pingResponse = pingResponse,
            report = report
        )
        emitState(snap)
        return snap
    }

    private fun emitState(snapshot: M2SessionSnapshot) {
        m2Trace("emitState state=${snapshot.state} err=${snapshot.errorCode} msg=${snapshot.message}")
        currentSnapshot = snapshot
        onStateChanged(snapshot)
    }
}

class AndroidSenserModeTransport private constructor(
    private val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val ep0In: UsbEndpoint,
    private val ep0Out: UsbEndpoint,
    private val ep1In: UsbEndpoint,
    private val ep1Out: UsbEndpoint,
    override val endpoints: SenserEndpointSelection,
    private val connectionStillAlive: () -> Boolean
) : SenserModeTransport {

    private val released = AtomicBoolean(false)

    override val vendorId: Int get() = device.vendorId
    override val productId: Int get() = device.productId

    override fun controlTransfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        buffer: ByteArray?,
        length: Int,
        timeoutMs: Int
    ): Int = connection.controlTransfer(requestType, request, value, index, buffer, length, timeoutMs)

    override fun bulkWriteCommand(data: ByteArray, length: Int, timeoutMs: Int): Int {
        require(length in 0..data.size) { "Invalid bulkWriteCommand length=$length for size=${data.size}" }
        var chunks = 0
        val sent = writeBulkChunked(
            length = length,
            maxChunkBytes = MAX_USBFS_BULK_BYTES,
            transfer = { offset, chunkLen ->
                chunks++
                connection.bulkTransfer(ep0Out, data, offset, chunkLen, timeoutMs)
            },
            onChunkError = { offset, chunkLen, ret ->
                try {
                    android.util.Log.w(
                        "M2TRACE",
                        "bulkWriteCommand failed offset=$offset/$length chunkLen=$chunkLen ret=$ret ep=0x%02X".format(
                            Locale.US,
                            ep0Out.address
                        )
                    )
                } catch (_: Throwable) {
                }
            }
        )
        if (length > MAX_USBFS_BULK_BYTES && sent == length) {
            try {
                android.util.Log.i(
                    "M2TRACE",
                    "bulkWriteCommand ok bytes=$sent/$length chunks=$chunks ep=0x%02X".format(
                        Locale.US,
                        ep0Out.address
                    )
                )
            } catch (_: Throwable) {
            }
        }
        return sent
    }

    override fun bulkReadCommand(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
        if (length <= 0) 0 else connection.bulkTransfer(ep0In, buffer, minOf(length, MAX_USBFS_BULK_BYTES), timeoutMs)

    override fun clearHaltCommandOut(timeoutMs: Int) {
        connection.controlTransfer(0x02, 0x01, 0, ep0Out.address, null, 0, timeoutMs)
    }

    override fun clearHaltCommandIn(timeoutMs: Int) {
        connection.controlTransfer(0x02, 0x01, 0, ep0In.address, null, 0, timeoutMs)
    }

    override fun bulkWriteTerminal(data: ByteArray, length: Int, timeoutMs: Int): Int =
        connection.bulkTransfer(ep1Out, data, length, timeoutMs)

    override fun bulkReadTerminal(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
        connection.bulkTransfer(ep1In, buffer, length, timeoutMs)

    override fun clearHaltTerminalOut(timeoutMs: Int) {
        connection.controlTransfer(0x02, 0x01, 0, ep1Out.address, null, 0, timeoutMs)
    }

    override fun isConnected(): Boolean = !released.get() && connectionStillAlive()

    /** Releases Interface 0 ONLY. MUST NOT call connection.close(). */
    override fun release() {
        if (released.compareAndSet(false, true)) {
            try {
                connection.releaseInterface(intf)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        // Linux/Android usbfs USBDEVFS_BULK limit is 16 KiB; aligned with both 512 B HS and 64 B FS MPS.
        internal const val MAX_USBFS_BULK_BYTES = 16_384

        internal fun writeBulkChunked(
            length: Int,
            maxChunkBytes: Int = MAX_USBFS_BULK_BYTES,
            transfer: (offset: Int, chunkLen: Int) -> Int,
            onChunkError: (offset: Int, chunkLen: Int, ret: Int) -> Unit = { _, _, _ -> }
        ): Int {
            require(length >= 0) { "length must be >= 0, got $length" }
            require(maxChunkBytes > 0) { "maxChunkBytes must be > 0, got $maxChunkBytes" }
            var offset = 0
            while (offset < length) {
                val chunkLen = minOf(maxChunkBytes, length - offset)
                val ret = transfer(offset, chunkLen)
                if (ret <= 0) {
                    onChunkError(offset, chunkLen, ret)
                    return if (offset > 0) offset else ret
                }
                if (ret > chunkLen) {
                    onChunkError(offset, chunkLen, ret)
                    return if (offset > 0) offset else -1
                }
                offset += ret
            }
            return offset
        }

        private fun readActiveConfigurationId(connection: UsbDeviceConnection): Int? {
            val buf = ByteArray(1)
            val got = connection.controlTransfer(0x80, 0x08, 0, 0, buf, 1, 1000)
            return if (got == 1) (buf[0].toInt() and 0xFF) else null
        }

        fun open(
            device: UsbDevice,
            connection: UsbDeviceConnection,
            connectionStillAlive: () -> Boolean
        ): AndroidSenserModeTransport {
            if (device.vendorId != SenserServiceModeProtocol.SONY_VID ||
                device.productId != SenserServiceModeProtocol.SENSER_PID
            ) {
                throw M2ProtocolException(
                    "Unexpected device 0x%04X:0x%04X (expected 0x054C:0x0336)".format(
                        Locale.US,
                        device.vendorId,
                        device.productId
                    )
                )
            }

            val currentCfgId = try {
                readActiveConfigurationId(connection)
            } catch (_: Exception) {
                null
            }

            var selectedCfg: UsbConfiguration? = null
            if (device.configurationCount > 0) {
                for (i in 0 until device.configurationCount) {
                    val cfg = device.getConfiguration(i)
                    if (cfg.id == 1) {
                        selectedCfg = cfg
                        break
                    }
                }
                if (selectedCfg == null) {
                    selectedCfg = device.getConfiguration(0)
                }
                if (currentCfgId != null && currentCfgId != selectedCfg.id) {
                    if (!connection.setConfiguration(selectedCfg)) {
                        throw M2ProtocolException("Failed to set USB configuration ${selectedCfg.id}")
                    }
                }
            }

            // Select Interface 0, alternate setting 0 ONLY.
            var intf: UsbInterface? = null
            if (selectedCfg != null) {
                for (i in 0 until selectedCfg.interfaceCount) {
                    val candidate = selectedCfg.getInterface(i)
                    if (candidate.id == 0 && candidate.alternateSetting == 0) {
                        intf = candidate
                        break
                    }
                }
            } else {
                for (i in 0 until device.interfaceCount) {
                    val candidate = device.getInterface(i)
                    if (candidate.id == 0 && candidate.alternateSetting == 0) {
                        intf = candidate
                        break
                    }
                }
            }
            if (intf == null) {
                throw M2ProtocolException("Interface 0 (alt setting 0) not found on 0x054C:0x0336")
            }

            if (!connection.claimInterface(intf, true)) {
                throw M2ProtocolException("Failed to claim Interface 0 (alt setting 0)")
            }

            // Preserve USB descriptor order strictly; NEVER sort by endpoint address.
            val bulkIn = mutableListOf<UsbEndpoint>()
            val bulkOut = mutableListOf<UsbEndpoint>()
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) {
                        bulkIn.add(ep)
                    } else if (ep.direction == UsbConstants.USB_DIR_OUT) {
                        bulkOut.add(ep)
                    }
                }
            }

            if (bulkIn.size < 2 || bulkOut.size < 2) {
                try {
                    connection.releaseInterface(intf)
                } catch (_: Exception) {
                }
                throw M2ProtocolException(
                    "Service Mode 0x0336 requires >=2 bulk IN and >=2 bulk OUT endpoints on Interface 0/alt 0 " +
                        "(found IN=${bulkIn.size}, OUT=${bulkOut.size})"
                )
            }

            val ep0In = bulkIn[0]
            val ep0Out = bulkOut[0]
            val ep1In = bulkIn[1]
            val ep1Out = bulkOut[1]

            val selection = SenserEndpointSelection(
                configurationId = selectedCfg?.id ?: (currentCfgId ?: -1),
                interfaceId = intf.id,
                alternateSetting = intf.alternateSetting,
                ep0In = SenserEndpointInfo(ep0In.address, "IN", ep0In.maxPacketSize),
                ep0Out = SenserEndpointInfo(ep0Out.address, "OUT", ep0Out.maxPacketSize),
                ep1In = SenserEndpointInfo(ep1In.address, "IN", ep1In.maxPacketSize),
                ep1Out = SenserEndpointInfo(ep1Out.address, "OUT", ep1Out.maxPacketSize)
            )

            return AndroidSenserModeTransport(
                device = device,
                connection = connection,
                intf = intf,
                ep0In = ep0In,
                ep0Out = ep0Out,
                ep1In = ep1In,
                ep1Out = ep1Out,
                endpoints = selection,
                connectionStillAlive = connectionStillAlive
            )
        }
    }
}

class AndroidM2Gateway(
    private val deviceManager: UsbDeviceManager,
    private val permissionHandler: UsbPermissionHandler,
    private val connectionManager: UsbConnectionManager
) : M2Gateway {

    override fun getActiveDevice(): M1UsbDeviceInfo? = connectionManager.activeDevice?.let {
        M1UsbDeviceInfo(
            deviceId = it.deviceId,
            deviceName = it.deviceName,
            vendorId = it.vendorId,
            productId = it.productId
        )
    }

    override fun getActiveConnectionHandle(): Any? = connectionManager.activeConnection

    override fun hasPermission(deviceId: Int): Boolean {
        val dev = deviceManager.getDeviceById(deviceId) ?: return false
        return permissionHandler.hasPermission(dev)
    }

    override fun openTransport(deviceId: Int): SenserModeTransport {
        val device = deviceManager.getDeviceById(deviceId)
            ?: throw M2ProtocolException("Service Mode device $deviceId not attached")
        val conn = connectionManager.activeConnection
            ?: throw M2ProtocolException("No active UsbDeviceConnection")
        if (connectionManager.activeDevice?.deviceId != deviceId) {
            throw M2ProtocolException("Active connection does not match deviceId $deviceId")
        }
        return AndroidSenserModeTransport.open(device, conn) {
            connectionManager.activeConnection === conn &&
                connectionManager.activeDevice?.deviceId == deviceId &&
                deviceManager.getDeviceById(deviceId) != null
        }
    }
}

private fun m2Trace(msg: String) {
    try {
        android.util.Log.i("M2TRACE", msg)
    } catch (_: RuntimeException) {
        // Safe under plain JVM unit tests.
    }
}

private inline fun <T> m2TraceStep(label: String, block: () -> T): T {
    val t0 = System.currentTimeMillis()
    m2Trace("START $label")
    return try {
        val r = block()
        m2Trace("END   $label ok (${System.currentTimeMillis() - t0}ms)")
        r
    } catch (t: Throwable) {
        m2Trace("END   $label THROW ${t::class.java.simpleName}: ${t.message} (${System.currentTimeMillis() - t0}ms)")
        throw t
    }
}
