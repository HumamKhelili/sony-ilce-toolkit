package com.example.myapplication.camera

import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

data class M3SessionSnapshot(
    val state: M3State,
    val message: String,
    val errorCode: String? = null,
    val deviceId: Int? = null,
    val slotPath: String? = null,
    val pid: Int? = null,
    val dlopenHandleHex: String? = null,
    val dlerrorPtrHex: String? = null,
    val dlerrorText: String? = null,
    val addonLogTail: String? = null,
    val warnings: List<String> = emptyList(),
    val poisonedRebootRequired: Boolean = false,
    val munmapSkipped: Boolean = false,
    val cancelAllowed: Boolean = false,
    val openAfterDeploy: Boolean = false,
    val isRunning: Boolean = false,
    val payloadId: String? = null,
    val releaseVersion: String? = null,
) {
    fun toEventMap(): Map<String, Any?> = mapOf(
        "state" to state.name,
        "message" to message,
        "errorCode" to errorCode,
        "deviceId" to deviceId,
        "slotPath" to slotPath,
        "pid" to pid,
        "dlopenHandleHex" to dlopenHandleHex,
        "dlerrorPtrHex" to dlerrorPtrHex,
        "dlerrorText" to dlerrorText,
        "addonLogTail" to addonLogTail,
        "warnings" to warnings,
        "poisonedRebootRequired" to poisonedRebootRequired,
        "munmapSkipped" to munmapSkipped,
        "cancelAllowed" to cancelAllowed,
        "openAfterDeploy" to openAfterDeploy,
        "isRunning" to isRunning,
        "payloadId" to payloadId,
        "releaseVersion" to releaseVersion,
    )
}

/**
 * Pure-Kotlin lifecycle manager around M3Orchestrator.
 * Enforces:
 * - Fresh explicit confirmation per run (never cached).
 * - Verified M2 READY + PING OK + ILCE-7RM3 compatible firmware on the active device.
 * - Pre-ptrace-only cancellation (locked atomically at ALLOCATING_STUB_PAGE).
 * - Sticky POISONED_REBOOT_REQUIRED across disconnect/0x0BFF/reset for the process lifetime.
 * - Honest M3_LOADED retention across disconnect/0x0BFF (no dlclose until power-cycle).
 */
class M3SessionManager(
    private val gateway: M2Gateway,
    private val transportOpener: (isCancelled: () -> Boolean) -> M3Transport,
    private val templates: M3ElfTemplateProvider,
    private val payloadProvider: () -> ByteArray,
    private val m2StatusProvider: () -> M2SessionSnapshot,
    private val exclusiveRunner: M3ExclusiveRunner = object : M3ExclusiveRunner {
        override fun <T> run(action: () -> T): T = action()
    },
    private val onStateChanged: (M3SessionSnapshot) -> Unit = {},
    private val payloadProviderForConfig: ((M3DeployConfig) -> ByteArray)? = null,
) {
    companion object {
        private val PRE_PTRACE_STATES = setOf(
            M3State.VALIDATING_LOCAL_SO,
            M3State.PREPARING_TMPBT,
            M3State.LOADING_KERNEL_MODULE,
            M3State.VERIFYING_TARGET_PROCESS,
            M3State.UPLOADING_HELPERS,
            M3State.UPLOADING_PAYLOAD,
        )

        private val RUNNING_STATES = PRE_PTRACE_STATES + setOf(
            M3State.ALLOCATING_STUB_PAGE,
            M3State.WRITING_STUB,
            M3State.FLUSHING_ICACHE,
            M3State.CALLING_DLOPEN,
            M3State.VERIFYING_HANDLE,
            M3State.CLEANING_STUB_PAGE,
            M3State.READING_LOG,
        )
    }

    private val lock = Object()
    private val cancelRequested = AtomicBoolean(false)
    private var operationActive = false
    private var ptraceLocked = false
    private var activeDeviceId: Int? = null
    private var activeOpenAfterDeploy = false
    private var activePayloadId: String? = null
    private var activeReleaseVersion: String? = null

    @Volatile
    private var currentSnapshot = M3SessionSnapshot(M3State.IDLE, "Idle")

    private val orchestrator = M3Orchestrator(
        templates = templates,
        exclusiveRunner = exclusiveRunner,
        onStateChanged = ::handleOrchestratorStage,
        beforeStage = ::handleBeforeStage,
    )

    fun getCurrentSnapshot(): M3SessionSnapshot = currentSnapshot

    fun isOperationRunning(): Boolean = synchronized(lock) { operationActive }

    val isPoisonedRebootRequired: Boolean
        get() = orchestrator.isPoisonedRebootRequired || currentSnapshot.poisonedRebootRequired

    fun isPrePtraceCancelled(): Boolean = synchronized(lock) {
        !ptraceLocked && cancelRequested.get()
    }

    fun cancelM3Deploy(): Map<String, Any?> = synchronized(lock) {
        if (!operationActive) {
            return@synchronized mapOf(
                "cancelAccepted" to false,
                "cancelMessage" to "No M3 deploy is running.",
            )
        }
        if (ptraceLocked) {
            return@synchronized mapOf(
                "cancelAccepted" to false,
                "cancelMessage" to "Cancellation is locked once ptrace begins (ALLOCATING_STUB_PAGE) to avoid poisoning im.elf.",
            )
        }
        cancelRequested.set(true)
        mapOf(
            "cancelAccepted" to true,
            "cancelMessage" to "Cancellation requested before ptrace; stopping at next safe boundary.",
        )
    }

    fun onUsbDisconnectedOrNormalMode(reason: String) {
        val next = synchronized(lock) {
            if (operationActive) {
                return@synchronized null
            }
            if (isPoisonedRebootRequired) {
                val sticky = currentSnapshot.copy(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    errorCode = currentSnapshot.errorCode ?: "POISONED_REBOOT_REQUIRED",
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                    cancelAllowed = false,
                    isRunning = false,
                    message = "$reason Camera/process state remains poisoned; power-cycle before retrying.",
                )
                currentSnapshot = sticky
                return@synchronized sticky
            }
            if (currentSnapshot.state == M3State.M3_LOADED) {
                val note = "USB disconnected or returned to 0x0BFF; RAM addon remains loaded in im.elf until power-cycle (no dlclose)."
                val warnings = if (currentSnapshot.warnings.contains(note)) {
                    currentSnapshot.warnings
                } else {
                    currentSnapshot.warnings + note
                }
                val retained = currentSnapshot.copy(
                    message = "$reason RAM addon remains loaded until power-cycle.",
                    warnings = warnings,
                    cancelAllowed = false,
                    isRunning = false,
                )
                currentSnapshot = retained
                return@synchronized retained
            }
            val idle = M3SessionSnapshot(M3State.IDLE, reason)
            currentSnapshot = idle
            idle
        }
        if (next != null) {
            onStateChanged(next)
        }
    }

    fun runM3Deploy(config: M3DeployConfig): M3SessionSnapshot {
        val preflightFailure = synchronized(lock) {
            if (isPoisonedRebootRequired) {
                val poisoned = M3SessionSnapshot(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    message = orchestrator.poisonReason
                        ?: "Camera/process state poisoned by prior ptrace failure; power-cycle required.",
                    errorCode = "POISONED_REBOOT_REQUIRED",
                    deviceId = activeDeviceId ?: currentSnapshot.deviceId,
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                    cancelAllowed = false,
                    isRunning = false,
                )
                currentSnapshot = poisoned
                return@synchronized poisoned
            }

            if (operationActive) {
                return@synchronized null
            }

            if (!config.userConfirmedMutations) {
                val await = M3SessionSnapshot(
                    state = M3State.AWAITING_CONFIRMATION,
                    message = "Explicit user confirmation required before /tmp_bt remount, wake lock, and RAM load.",
                    errorCode = "CONFIRMATION_REQUIRED",
                    isRunning = false,
                )
                currentSnapshot = await
                return@synchronized await
            }

            val device = gateway.getActiveDevice()
            if (device == null) {
                return@synchronized failSnapshot("NO_ACTIVE_DEVICE", "No active USB device connected.")
            }
            if (device.vendorId != SenserServiceModeProtocol.SONY_VID ||
                device.productId != SenserServiceModeProtocol.SENSER_PID
            ) {
                return@synchronized failSnapshot(
                    "NOT_SERVICE_MODE",
                    "Connected device is not Sony Service Mode (0x054C:0x0336).",
                    deviceId = device.deviceId,
                )
            }
            if (!gateway.hasPermission(device.deviceId)) {
                return@synchronized failSnapshot(
                    "USB_PERMISSION_REQUIRED",
                    "USB permission is required for device ${device.deviceId}.",
                    deviceId = device.deviceId,
                )
            }

            val m2 = m2StatusProvider()
            if (m2.state != M2State.READY || !m2.pingOk) {
                return@synchronized failSnapshot(
                    "M2_NOT_READY",
                    "Run a successful M2 read-only probe (READY + PING OK) first.",
                    deviceId = device.deviceId,
                )
            }
            if (m2.device?.deviceId != device.deviceId) {
                return@synchronized failSnapshot(
                    "M2_STALE_DEVICE",
                    "M2 probe result belongs to a different USB device; re-run M2 probe.",
                    deviceId = device.deviceId,
                )
            }
            val report = m2.report
            val model = report?.modelName?.trim()?.uppercase(Locale.US) ?: ""
            val compat = report?.compatibilityStatus?.trim()?.lowercase(Locale.US) ?: ""
            if (model != "ILCE-7RM3" || compat != "compatible" || report?.firmwareVerified != true) {
                return@synchronized failSnapshot(
                    "MODEL_OR_FIRMWARE_UNVERIFIED",
                    "M3 requires verified compatible ILCE-7RM3 firmware (got model='$model', compat='$compat', verified=${report?.firmwareVerified}).",
                    deviceId = device.deviceId,
                )
            }

            operationActive = true
            ptraceLocked = false
            cancelRequested.set(false)
            activeDeviceId = device.deviceId
            activeOpenAfterDeploy = config.openAfterDeploy
            activePayloadId = config.payloadId
            activeReleaseVersion = config.releaseVersion
            null
        }

        if (preflightFailure != null) {
            onStateChanged(preflightFailure)
            return preflightFailure
        }

        if (!isOperationRunning()) {
            return currentSnapshot
        }

        val devId = activeDeviceId
        val openAfter = activeOpenAfterDeploy
        val runPayloadId = activePayloadId
        val runReleaseVersion = activeReleaseVersion
        var finalSnapshot: M3SessionSnapshot? = null
        try {
            val transport = transportOpener(::isPrePtraceCancelled)
            val resolvedPayloadProvider: () -> ByteArray = {
                payloadProviderForConfig?.invoke(config) ?: payloadProvider()
            }
            finalSnapshot = when (val res = orchestrator.deploy(transport, resolvedPayloadProvider, config)) {
                is M3DeployResult.Loaded -> M3SessionSnapshot(
                    state = M3State.M3_LOADED,
                    message = "M3 RAM addon loaded in im.elf (PID ${res.pid}). No dlclose until power-cycle.",
                    deviceId = devId,
                    slotPath = res.slotPath,
                    pid = res.pid,
                    dlopenHandleHex = "0x" + res.handle.toString(16),
                    dlerrorPtrHex = "0x" + res.dlerrorPtr.toString(16),
                    addonLogTail = res.addonLogTail.ifBlank { null },
                    warnings = res.warnings,
                    poisonedRebootRequired = false,
                    munmapSkipped = false,
                    cancelAllowed = false,
                    openAfterDeploy = openAfter,
                    isRunning = false,
                    payloadId = runPayloadId,
                    releaseVersion = runReleaseVersion,
                )
                is M3DeployResult.Failure -> M3SessionSnapshot(
                    state = res.state,
                    message = res.message,
                    errorCode = res.code,
                    deviceId = devId,
                    dlerrorText = res.dlerrorText,
                    poisonedRebootRequired = res.poisonedRebootRequired,
                    munmapSkipped = res.munmapSkipped,
                    cancelAllowed = false,
                    openAfterDeploy = openAfter,
                    isRunning = false,
                    payloadId = runPayloadId,
                    releaseVersion = runReleaseVersion,
                )
            }
        } catch (t: Throwable) {
            val poisoned = isPoisonedRebootRequired
            finalSnapshot = M3SessionSnapshot(
                state = if (poisoned) M3State.POISONED_REBOOT_REQUIRED else M3State.FAILED,
                message = t.message ?: t::class.java.simpleName,
                errorCode = if (poisoned) "POISONED_REBOOT_REQUIRED" else "M3_UNEXPECTED_ERROR",
                deviceId = devId,
                poisonedRebootRequired = poisoned,
                munmapSkipped = poisoned,
                cancelAllowed = false,
                openAfterDeploy = openAfter,
                isRunning = false,
                payloadId = runPayloadId,
                releaseVersion = runReleaseVersion,
            )
        } finally {
            synchronized(lock) {
                operationActive = false
                ptraceLocked = false
                cancelRequested.set(false)
                if (finalSnapshot != null) {
                    currentSnapshot = finalSnapshot!!
                }
            }
        }

        val snapshot = finalSnapshot!!
        onStateChanged(snapshot)
        return snapshot
    }

    private fun failSnapshot(code: String, message: String, deviceId: Int? = null): M3SessionSnapshot {
        val snap = M3SessionSnapshot(
            state = M3State.FAILED,
            message = message,
            errorCode = code,
            deviceId = deviceId,
            isRunning = false,
        )
        currentSnapshot = snap
        return snap
    }

    private fun handleBeforeStage(stage: M3State) {
        synchronized(lock) {
            if (stage == M3State.ALLOCATING_STUB_PAGE) {
                if (cancelRequested.get()) {
                    throw CancellationException("Cancelled by user before ptrace step")
                }
                ptraceLocked = true
            } else if (stage in PRE_PTRACE_STATES && cancelRequested.get()) {
                throw CancellationException("Cancelled by user before ptrace step")
            }
        }
    }

    private fun handleOrchestratorStage(stage: M3State) {
        // Terminal snapshots are emitted once with full metadata in runM3Deploy().
        if (stage !in RUNNING_STATES) {
            return
        }
        val snap = synchronized(lock) {
            val cancelOk = !ptraceLocked && stage in PRE_PTRACE_STATES
            val next = M3SessionSnapshot(
                state = stage,
                message = stageMessage(stage),
                deviceId = activeDeviceId,
                poisonedRebootRequired = orchestrator.isPoisonedRebootRequired,
                cancelAllowed = cancelOk,
                openAfterDeploy = activeOpenAfterDeploy,
                isRunning = true,
                payloadId = activePayloadId,
                releaseVersion = activeReleaseVersion,
            )
            currentSnapshot = next
            next
        }
        onStateChanged(snap)
    }

    private fun stageMessage(stage: M3State): String = when (stage) {
        M3State.VALIDATING_LOCAL_SO -> "Validating bundled ARM32 RAM payload..."
        M3State.PREPARING_TMPBT -> "Applying wake lock and preparing /tmp_bt tmpfs (16M)..."
        M3State.LOADING_KERNEL_MODULE -> "Uploading LUT bundle and loading kernel module (a7r3_fl4.ko)..."
        M3State.VERIFYING_TARGET_PROCESS -> "Verifying im.elf PID, libs, and addon slot..."
        M3State.UPLOADING_HELPERS -> "Uploading patched ARM32 helper ELFs..."
        M3State.UPLOADING_PAYLOAD -> "Uploading RAM addon payload to /tmp_bt..."
        M3State.ALLOCATING_STUB_PAGE -> "Allocating RWX stub page in im.elf (cancel locked)..."
        M3State.WRITING_STUB -> "Writing dlopen stub into im.elf (cancel locked)..."
        M3State.FLUSHING_ICACHE -> "Flushing instruction cache (cancel locked)..."
        M3State.CALLING_DLOPEN -> "Calling remote dlopen() in im.elf (cancel locked)..."
        M3State.VERIFYING_HANDLE -> "Verifying dlopen handle (cancel locked)..."
        M3State.CLEANING_STUB_PAGE -> "Cleaning up temporary stub page (cancel locked)..."
        M3State.READING_LOG -> "Reading /tmp_bt/addon.log tail..."
        else -> stage.name
    }
}
