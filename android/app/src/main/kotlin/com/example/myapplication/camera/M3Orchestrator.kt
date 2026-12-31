/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Pure-RAM M3 deployment orchestrator. Supports the userspace extension
 * and explicitly authorized release-set KMOD/LUT assets; no flash writes
 * and no UsbDeviceConnection.close().
 */
package com.example.myapplication.camera

import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

interface M3Transport {
    fun currentSequence(): Int
    fun setSequence(nextSequence: Int)
    /** Sends a headerless Senser payload (SenserServiceModeProtocol prepends the 12-byte header) and returns responseCode. */
    fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int
    fun shellCommand(cmd: String, timeoutMs: Long = 15_000L): String
    fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray
    fun release()
}

interface M3ElfTemplateProvider {
    fun template(name: String): ByteArray
}

interface M3ExclusiveRunner {
    fun <T> run(action: () -> T): T
}

data class M3DeployConfig(
    /** Validated for hygiene; actual load slot is chosen dynamically via M3Validation.selectAddonSlot. */
    val remoteSoPath: String = "/tmp_bt/addon_ram.so",
    /** Defaults are resolved from the exact selected native catalogue entry. */
    val payloadId: String = M3PayloadRegistry.DEFAULT_PAYLOAD_ID,
    val releaseVersion: String? = M3PayloadRegistry.resolve(payloadId).releaseSet.releaseVersion,
    val expectedSizeBytes: Int? = M3PayloadRegistry.resolve(payloadId).flavor.sizeBytes,
    val expectedSha256Hex: String? = M3PayloadRegistry.resolve(payloadId).flavor.sha256Hex,
    val libcSvcOffset: Long = M3Validation.LIBC_SVC_OFF,
    val libdlDlopenOffset: Long = M3Validation.LIBDL_DLOPEN_OFF,
    val libdlDlerrorOffset: Long = M3Validation.LIBDL_DLERROR_OFF,
    val mmapAllocSizeBytes: Long = M3Validation.DEFAULT_MMAP_ALLOC_SIZE_BYTES,
    val stubStackOffset: Long = 0xF800L,
    val helperTimeoutMs: Long = 15_000L,
    val dlopenTimeoutMs: Long = 20_000L,
    /** Must be true after explicit user confirmation for /tmp_bt remount + wake lock. */
    val userConfirmedMutations: Boolean = false,
    val openAfterDeploy: Boolean = false,
    val verifyMd5: Boolean = true,
    val includeKernelModule: Boolean = false,
    val kmodBytes: ByteArray? = null,
    val kmodExpectedSizeBytes: Int? = M3Validation.EXPECTED_KMOD_SIZE_BYTES,
    val kmodExpectedSha256Hex: String? = M3Validation.EXPECTED_KMOD_SHA256,
    val kmodExpectedVermagic: String? = M3Validation.EXPECTED_KMOD_VERMAGIC,
    val looksBytes: ByteArray? = null,
    val looksExpectedSizeBytes: Int? = M3Validation.EXPECTED_LOOKS_SIZE_BYTES,
    val looksExpectedSha256Hex: String? = M3Validation.EXPECTED_LOOKS_SHA256,
    val dualHudBytes: ByteArray? = null,
)

sealed class M3DeployResult {
    data class Loaded(
        val slotPath: String,
        val pid: Int,
        val handle: Long,
        val dlerrorPtr: Long,
        val addonLogTail: String = "",
        val warnings: List<String> = emptyList(),
    ) : M3DeployResult()

    data class Failure(
        val state: M3State,
        val code: String,
        val message: String,
        val poisonedRebootRequired: Boolean,
        val munmapSkipped: Boolean,
        val dlerrorText: String? = null,
    ) : M3DeployResult()
}

class M3Orchestrator(
    private val templates: M3ElfTemplateProvider,
    private val exclusiveRunner: M3ExclusiveRunner = object : M3ExclusiveRunner {
        override fun <T> run(action: () -> T): T = action()
    },
    private val onStateChanged: (M3State) -> Unit = {},
    private val beforeStage: (M3State) -> Unit = {},
) {
    private sealed class CleanupOutcome {
        object Ok : CleanupOutcome()
        data class Warn(val message: String) : CleanupOutcome()
        data class Poisoned(val code: String, val message: String) : CleanupOutcome()
    }

    private val stateRef = AtomicReference(M3State.IDLE)
    private val poisonedRef = AtomicReference(false)
    private val poisonReasonRef = AtomicReference<String?>(null)

    val state: M3State
        get() = stateRef.get()

    val isPoisonedRebootRequired: Boolean
        get() = poisonedRef.get()

    val poisonReason: String?
        get() = poisonReasonRef.get()

    private fun transition(next: M3State, checkBefore: Boolean = false) {
        if (checkBefore) {
            beforeStage(next)
        }
        stateRef.set(next)
        onStateChanged(next)
    }

    fun deploy(
        transport: M3Transport,
        payloadProvider: () -> ByteArray,
        config: M3DeployConfig = M3DeployConfig(),
    ): M3DeployResult = exclusiveRunner.run {
        if (poisonedRef.get()) {
            transition(M3State.POISONED_REBOOT_REQUIRED)
            return@run M3DeployResult.Failure(
                state = M3State.POISONED_REBOOT_REQUIRED,
                code = "POISONED_REBOOT_REQUIRED",
                message = poisonReasonRef.get()
                    ?: "Camera/process state poisoned by prior ptrace failure; power-cycle required",
                poisonedRebootRequired = true,
                munmapSkipped = true,
            )
        }

        if (!config.userConfirmedMutations) {
            transition(M3State.AWAITING_CONFIRMATION)
            return@run M3DeployResult.Failure(
                state = M3State.AWAITING_CONFIRMATION,
                code = "CONFIRMATION_REQUIRED",
                message = "Explicit user confirmation required before /tmp_bt remount, wake lock, and RAM load",
                poisonedRebootRequired = false,
                munmapSkipped = false,
            )
        }

        var allocBase: Long? = null
        var ptraceUncertain = false
        var cleanupAttempted = false
        var pid = 0
        var svcAddr = 0L
        var dlerrorText: String? = null
        val warnings = ArrayList<String>()
        var result: M3DeployResult? = null

        fun markPoisoned(reason: String) {
            ptraceUncertain = true
            poisonedRef.set(true)
            poisonReasonRef.set(reason)
        }

        try {
            transition(M3State.VALIDATING_LOCAL_SO, checkBefore = true)
            M3Validation.validateMmapAllocRequest(config.mmapAllocSizeBytes, config.stubStackOffset)
            M3Validation.validateTmpbtPath(config.remoteSoPath)
            val soBytes = payloadProvider()
            M3Validation.validateArm32SharedElf(
                data = soBytes,
                expectedSizeBytes = config.expectedSizeBytes,
                expectedSha256Hex = config.expectedSha256Hex,
            )
            if (soBytes.size > M3Validation.MAX_LOGICAL_UPLOAD_BYTES) {
                throw M3ValidationException(
                    "SENSER_FRAME_TOO_LARGE",
                    "Payload size ${soBytes.size} exceeds logical upload limit ${M3Validation.MAX_LOGICAL_UPLOAD_BYTES}",
                )
            }
            if (config.includeKernelModule) {
                val kmod = config.kmodBytes
                    ?: throw M3ValidationException("MISSING_KMOD", "Kernel module payload missing")
                M3Validation.validateArm32KmodElf(
                    bytes = kmod,
                    expectedSizeBytes = config.kmodExpectedSizeBytes,
                    expectedSha256Hex = config.kmodExpectedSha256Hex,
                    requiredVermagic = config.kmodExpectedVermagic,
                )
                if (config.looksBytes != null) {
                    M3Validation.validateLutBundle(
                        bytes = config.looksBytes,
                        expectedSizeBytes = config.looksExpectedSizeBytes,
                        expectedSha256Hex = config.looksExpectedSha256Hex,
                    )
                }
                if (config.dualHudBytes != null) {
                    M3Validation.validateDualHudPayload(config.dualHudBytes)
                }
            }

            transition(M3State.PREPARING_TMPBT, checkBefore = true)
            try {
                transport.shellCommand(
                    "echo -n 'keepalive' > /sys/power/wake_lock 2>/dev/null || true",
                    config.helperTimeoutMs,
                )
            } catch (t: TimeoutException) {
                throw t
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                warnings.add("wake_lock write failed (non-fatal): ${e.message}")
            }

            val mounts = transport.shellCommand("/bin/busybox grep ' /tmp_bt ' /proc/mounts", config.helperTimeoutMs)
            when (M3Validation.classifyTmpbtMount(mounts)) {
                TmpbtMountAction.REMOUNT_16M ->
                    transport.shellCommand("mount -o remount,size=16M /tmp_bt", config.helperTimeoutMs)
                TmpbtMountAction.MOUNT_TMPFS_16M_IF_DIR_EXISTS -> {
                    val dirCheck = transport.shellCommand(
                        "if [ -d /tmp_bt ]; then echo DIR_OK; fi",
                        config.helperTimeoutMs,
                    )
                    if (!dirCheck.contains("DIR_OK")) {
                        throw M3ValidationException("TMPBT_DIR_MISSING", "/tmp_bt directory missing")
                    }
                    transport.shellCommand("mount -t tmpfs -o size=16M none /tmp_bt", config.helperTimeoutMs)
                }
            }
            val mountsAfter = transport.shellCommand("/bin/busybox grep ' /tmp_bt ' /proc/mounts", config.helperTimeoutMs)
            val dfOut = transport.shellCommand(
                "df -k /tmp_bt 2>&1 || /bin/busybox df -k /tmp_bt 2>&1 || true",
                config.helperTimeoutMs,
            )
            val totalTmpbtPayloadBytes = soBytes.size + (if (config.includeKernelModule) {
                (config.kmodBytes?.size ?: 0) + (config.looksBytes?.size ?: 0) + (config.dualHudBytes?.size ?: 0)
            } else 0)

            if (M3Validation.isDfUnavailable(dfOut)) {
                val capKb = M3Validation.verifyTmpfsMountAndCapacity(mountsAfter, totalTmpbtPayloadBytes)
                val dfErr = dfOut.trim().replace('\n', ' ')
                warnings.add(
                    if (capKb != null) {
                        "df unavailable on camera ($dfErr); verified tmpfs mount (total ${capKb} KB; free space unverified, matching upstream deploy_ram.py)"
                    } else {
                        "df unavailable on camera ($dfErr); verified tmpfs mount only (free space unverified, matching upstream deploy_ram.py)"
                    },
                )
            } else {
                M3Validation.verifyTmpbtReady(mountsAfter, dfOut, totalTmpbtPayloadBytes)
            }

            if (config.includeKernelModule) {
                transition(M3State.LOADING_KERNEL_MODULE, checkBefore = true)
                if (config.looksBytes != null) {
                    val (remotePath, stalePath) = M3Validation.validateLutBundle(
                        bytes = config.looksBytes,
                        expectedSizeBytes = config.looksExpectedSizeBytes,
                        expectedSha256Hex = config.looksExpectedSha256Hex,
                    )
                    transport.shellCommand("rm -f $stalePath", config.helperTimeoutMs)
                    uploadViaSenser(transport, remotePath, config.looksBytes, executable = false, config = config)
                }
                if (config.dualHudBytes != null) {
                    uploadViaSenser(transport, "/tmp_bt/dual_hud_payload.bin", config.dualHudBytes, executable = false, config = config)
                }

                val mods = transport.shellCommand("/bin/busybox cat /proc/modules 2>/dev/null || true", config.helperTimeoutMs)
                if (!M3Validation.isModuleLoaded(mods, "a7r3_fl4")) {
                    val kmodBytes = config.kmodBytes
                        ?: throw M3ValidationException("MISSING_KMOD", "Kernel module payload missing")
                    uploadViaSenser(transport, "/tmp_bt/a7r3_fl4.ko", kmodBytes, executable = false, config = config)

                    val insmodCmd =
                        "INSMOD=/sbin/insmod; [ -x \"\$INSMOD\" ] || INSMOD=insmod; " +
                        "\$INSMOD /tmp_bt/a7r3_fl4.ko 2>&1; echo INSMOD_RC_\$?; " +
                        "/bin/busybox grep -q '^a7r3_fl4 ' /proc/modules && echo MOD_OK || echo MOD_NO"
                    val insmodOut = transport.shellCommand(insmodCmd, 20_000L)
                    if (!insmodOut.contains("INSMOD_RC_0") || !insmodOut.contains("MOD_OK")) {
                        throw M3ValidationException("INSMOD_FAILED", "insmod /tmp_bt/a7r3_fl4.ko failed:\n$insmodOut")
                    }
                    val dmesgOut = try {
                        transport.shellCommand(
                            "/bin/busybox dmesg | /bin/busybox grep a7r3_fl4 | /bin/busybox tail -n 10 || true",
                            config.helperTimeoutMs,
                        )
                    } catch (_: Exception) {
                        ""
                    }
                    if (dmesgOut.isNotBlank()) {
                        warnings.add("dmesg tail: ${dmesgOut.trim()}")
                    }
                }
            }

            transition(M3State.VERIFYING_TARGET_PROCESS, checkBefore = true)
            val pidofOut = transport.shellCommand("/bin/busybox pidof im.elf", config.helperTimeoutMs)
            val candidatePid = M3Validation.extractSinglePidCandidate(pidofOut)
            val commOut = transport.shellCommand("cat /proc/$candidatePid/comm", config.helperTimeoutMs)
            val exeOut = transport.shellCommand(
                "/bin/busybox readlink /proc/$candidatePid/exe 2>/dev/null || true",
                config.helperTimeoutMs,
            )
            val verifiedPid = M3Validation.verifyImPid(pidofOut, commOut, exeOut)
            pid = verifiedPid.pid
            if (!verifiedPid.isDefaultPid) {
                warnings.add("im.elf PID is $pid (template default is ${M3Validation.DEFAULT_IM_PID})")
            }

            val maps = transport.shellCommand("cat /proc/$pid/maps", config.helperTimeoutMs)
            val missingLibs = M3Validation.findMissingImLibs(maps)
            if (missingLibs.isNotEmpty()) {
                throw M3ValidationException("MISSING_IM_LIBS", "Missing required libs: $missingLibs")
            }
            val libcBase = M3Validation.parseMapRxBase(maps, "/libc-2.11.2.so")
                ?: throw M3ValidationException("MISSING_LIBC", "libc-2.11.2.so not mapped")
            val libdlBase = M3Validation.parseMapRxBase(maps, "/libdl-2.11.2.so")
                ?: throw M3ValidationException("MISSING_LIBDL", "libdl-2.11.2.so not mapped")
            svcAddr = libcBase + config.libcSvcOffset
            Arm32ElfBuilder.validateRemoteSvcGuards(pid, svcAddr)

            val dlopenAddr = libdlBase + config.libdlDlopenOffset
            val dlerrorAddr = libdlBase + config.libdlDlerrorOffset
            M3Validation.validateUserAddr(dlopenAddr, "dlopenAddr")
            M3Validation.validateUserAddr(dlerrorAddr, "dlerrorAddr")
            if ((dlopenAddr and 1L) != 1L || (dlerrorAddr and 1L) != 1L) {
                throw M3ValidationException(
                    "INVALID_THUMB_ADDR",
                    "Expected Thumb bit set for dlopen/dlerror: dlopen=0x${dlopenAddr.toString(16)}, dlerror=0x${dlerrorAddr.toString(16)}",
                )
            }

            val slotPath = M3Validation.selectAddonSlot(maps)
            M3Validation.validateTmpbtPath(slotPath)

            transition(M3State.UPLOADING_HELPERS, checkBefore = true)
            val readerPath = "/tmp_bt/sdk_show_hex"
            val writerPath = "/tmp_bt/sdk_mem_writer"
            val showHexElf = Arm32ElfBuilder.patchShowHexFromTemplate(
                templates.template("show_hex_pid158"),
                pid,
            )
            val memWriterElf = Arm32ElfBuilder.patchMemWriterFromTemplate(
                templates.template("mem_writer_pid158"),
                pid,
            )
            uploadViaSenser(transport, readerPath, showHexElf, executable = true, config = config)
            uploadViaSenser(transport, writerPath, memWriterElf, executable = true, config = config)

            transition(M3State.UPLOADING_PAYLOAD, checkBefore = true)
            val openMarkerCmd = if (config.openAfterDeploy) {
                ": > /tmp_bt/addon_open"
            } else {
                "rm -f /tmp_bt/addon_open"
            }
            transport.shellCommand(
                "rm -f /tmp_bt/addon_quit /tmp_bt/addon_off; : > /tmp_bt/addon_arm; $openMarkerCmd",
                config.helperTimeoutMs,
            )
            uploadViaSenser(transport, slotPath, soBytes, executable = true, config = config)

            transition(M3State.ALLOCATING_STUB_PAGE, checkBefore = true)
            val mmapElf = Arm32ElfBuilder.patchRemoteSvcMmap2FromTemplate(
                template = templates.template("remote_svc_mmap2_pid158"),
                pid = pid,
                svcAddr = svcAddr,
                args = longArrayOf(0L, config.mmapAllocSizeBytes, 7L, 0x22L, 0xFFFFFFFFL, 0L),
            )
            uploadViaSenser(transport, "/tmp_bt/sdk_mmap", mmapElf, executable = true, config = config)
            val mmapOut = runPtraceStep(
                transport = transport,
                cmd = "/tmp_bt/sdk_mmap; echo SVC_RC_$?",
                timeoutMs = config.helperTimeoutMs,
                expectDlopen = false,
                onUncertain = ::markPoisoned,
            )
            val base = M3Validation.validateMmap2AllocRange(
                M3Validation.parseSyscallResult(mmapOut),
                config.mmapAllocSizeBytes,
            )
            allocBase = base

            transition(M3State.WRITING_STUB)
            val stubBlob = Arm32ElfBuilder.patchDlopenStubFromTemplate(
                template = templates.template("dlopen_stub_slot1"),
                stubBase = base,
                dlopenAddr = dlopenAddr,
                dlerrorAddr = dlerrorAddr,
                remoteSoPath = slotPath,
            )
            uploadViaSenser(transport, "/tmp_bt/sdk_stub.bin", stubBlob, executable = false, config = config)
            val wrOut = transport.shellCommand(
                "$writerPath 0x${base.toString(16)} /tmp_bt/sdk_stub.bin; echo WR_$?",
                config.helperTimeoutMs,
            )
            if (!M3Validation.verifyMemWriterSuccess(wrOut)) {
                throw M3ValidationException("MEM_WRITER_FAILED", "mem_writer failed: '$wrOut'")
            }

            transition(M3State.FLUSHING_ICACHE)
            val cflushElf = Arm32ElfBuilder.patchRemoteSvcCacheflushFromTemplate(
                template = templates.template("remote_svc_cacheflush_pid158"),
                pid = pid,
                svcAddr = svcAddr,
                args = longArrayOf(base, base + 0x1000L, 0L),
            )
            uploadViaSenser(transport, "/tmp_bt/sdk_cflush", cflushElf, executable = true, config = config)
            val cflushOut = runPtraceStep(
                transport = transport,
                cmd = "/tmp_bt/sdk_cflush; echo SVC_RC_$?",
                timeoutMs = config.helperTimeoutMs,
                expectDlopen = false,
                onUncertain = ::markPoisoned,
            )
            M3Validation.parseSyscallResult(cflushOut)

            transition(M3State.CALLING_DLOPEN)
            val dlopenElf = Arm32ElfBuilder.patchRemoteDlopenFromTemplate(
                template = templates.template("remote_dlopen_pid158"),
                pid = pid,
                stackTop = base + config.stubStackOffset,
                stubAddr = base,
                trapAddr = base + 0x34L,
            )
            uploadViaSenser(transport, "/tmp_bt/sdk_dlopen", dlopenElf, executable = true, config = config)
            val dlOut = runPtraceStep(
                transport = transport,
                cmd = "/tmp_bt/sdk_dlopen; echo DL_RC_$?",
                timeoutMs = config.dlopenTimeoutMs,
                expectDlopen = true,
                onUncertain = ::markPoisoned,
            )

            transition(M3State.VERIFYING_HANDLE)
            val resBytes = transport.readMemory(readerPath, base + 0x200L, 8)
            if (resBytes.size == 8 && M3Validation.readUint32Le(resBytes, 0) == 0L) {
                val errPtr = M3Validation.readUint32Le(resBytes, 4)
                if (errPtr in 0x10000L..M3Validation.USER_SPACE_MAX_ADDR) {
                    dlerrorText = try {
                        val errBytes = transport.readMemory(readerPath, errPtr, 128)
                        M3Validation.extractCStringAscii(errBytes, 128).ifEmpty { null }
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            val dlResult = M3Validation.parseDlopenResult(dlOut, resBytes)

            transition(M3State.CLEANING_STUB_PAGE)
            cleanupAttempted = true
            when (val outcome = cleanupStubPage(transport, base, pid, svcAddr, config, warnings, ::markPoisoned)) {
                CleanupOutcome.Ok -> Unit
                is CleanupOutcome.Warn -> warnings.add(outcome.message)
                is CleanupOutcome.Poisoned -> {
                    transition(M3State.POISONED_REBOOT_REQUIRED)
                    result = M3DeployResult.Failure(
                        state = M3State.POISONED_REBOOT_REQUIRED,
                        code = outcome.code,
                        message = outcome.message,
                        poisonedRebootRequired = true,
                        munmapSkipped = false,
                    )
                }
            }

            if (result == null) {
                transition(M3State.READING_LOG)
                val logTail = try {
                    transport.shellCommand(
                        "/bin/busybox tail -n 30 /tmp_bt/addon.log 2>/dev/null || echo '(no log)'",
                        config.helperTimeoutMs,
                    )
                } catch (e: Exception) {
                    warnings.add("addon.log read failed (non-fatal after dlopen): ${e.message}")
                    ""
                }

                transition(M3State.M3_LOADED)
                result = M3DeployResult.Loaded(
                    slotPath = slotPath,
                    pid = pid,
                    handle = dlResult.handle,
                    dlerrorPtr = dlResult.dlerrorPtr,
                    addonLogTail = logTail,
                    warnings = warnings.toList(),
                )
            }
        } catch (t: TimeoutException) {
            if (allocBase != null || ptraceUncertain) {
                markPoisoned(poisonReasonRef.get() ?: (t.message ?: "ptrace timeout"))
                transition(M3State.POISONED_REBOOT_REQUIRED)
                result = M3DeployResult.Failure(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    code = "PTRACER_TIMEOUT",
                    message = t.message ?: "Command timed out after allocation or during ptrace",
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                )
            } else {
                transition(M3State.FAILED)
                result = M3DeployResult.Failure(
                    state = M3State.FAILED,
                    code = "SHELL_TIMEOUT",
                    message = t.message ?: "Command timed out",
                    poisonedRebootRequired = false,
                    munmapSkipped = false,
                )
            }
        } catch (c: CancellationException) {
            if (ptraceUncertain) {
                transition(M3State.POISONED_REBOOT_REQUIRED)
                result = M3DeployResult.Failure(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    code = "PTRACER_CANCELLED",
                    message = c.message ?: "Cancelled during ptrace step; reboot required",
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                )
            } else {
                transition(M3State.CANCELLED)
                result = M3DeployResult.Failure(
                    state = M3State.CANCELLED,
                    code = "CANCELLED",
                    message = c.message ?: "M3 deploy cancelled",
                    poisonedRebootRequired = false,
                    munmapSkipped = false,
                )
            }
        } catch (e: M3ValidationException) {
            if (ptraceUncertain) {
                transition(M3State.POISONED_REBOOT_REQUIRED)
                result = M3DeployResult.Failure(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    code = e.code,
                    message = e.message,
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                    dlerrorText = dlerrorText,
                )
            } else {
                transition(M3State.FAILED)
                result = M3DeployResult.Failure(
                    state = M3State.FAILED,
                    code = e.code,
                    message = e.message,
                    poisonedRebootRequired = false,
                    munmapSkipped = false,
                    dlerrorText = dlerrorText,
                )
            }
        } catch (e: Exception) {
            if (ptraceUncertain) {
                transition(M3State.POISONED_REBOOT_REQUIRED)
                result = M3DeployResult.Failure(
                    state = M3State.POISONED_REBOOT_REQUIRED,
                    code = "PTRACER_TRANSPORT_ERROR",
                    message = e.message ?: "Transport error during ptrace step",
                    poisonedRebootRequired = true,
                    munmapSkipped = true,
                )
            } else {
                transition(M3State.FAILED)
                result = M3DeployResult.Failure(
                    state = M3State.FAILED,
                    code = "TRANSPORT_ERROR",
                    message = e.message ?: e::class.java.simpleName,
                    poisonedRebootRequired = false,
                    munmapSkipped = false,
                )
            }
        } finally {
            val base = allocBase
            if (base != null && !cleanupAttempted && !ptraceUncertain && !poisonedRef.get()) {
                val terminalState = stateRef.get()
                transition(M3State.CLEANING_STUB_PAGE)
                val outcome = cleanupStubPage(transport, base, pid, svcAddr, config, warnings, ::markPoisoned)
                if (outcome is CleanupOutcome.Poisoned) {
                    transition(M3State.POISONED_REBOOT_REQUIRED)
                    result = M3DeployResult.Failure(
                        state = M3State.POISONED_REBOOT_REQUIRED,
                        code = outcome.code,
                        message = outcome.message,
                        poisonedRebootRequired = true,
                        munmapSkipped = false,
                        dlerrorText = dlerrorText,
                    )
                } else {
                    transition(terminalState)
                }
            }
            // Never call UsbDeviceConnection.close(); release Interface 0 only.
            try {
                transport.release()
            } catch (_: Throwable) {
                // Keep primary deploy result/poison state intact.
            }
        }

        result ?: M3DeployResult.Failure(
            state = stateRef.get(),
            code = "UNKNOWN_FAILURE",
            message = "Deploy exited without result",
            poisonedRebootRequired = poisonedRef.get(),
            munmapSkipped = ptraceUncertain,
        )
    }

    private fun uploadViaSenser(
        transport: M3Transport,
        remotePath: String,
        data: ByteArray,
        executable: Boolean,
        config: M3DeployConfig,
    ) {
        M3Validation.validateTmpbtPath(remotePath)
        M3Validation.validateTmpbtData(data)
        if (data.size > M3Validation.MAX_LOGICAL_UPLOAD_BYTES) {
            throw M3ValidationException(
                "SENSER_FRAME_TOO_LARGE",
                "Upload size ${data.size} exceeds logical upload limit ${M3Validation.MAX_LOGICAL_UPLOAD_BYTES}",
            )
        }

        val wantMd5 = if (config.verifyMd5) M3Validation.md5HexLower(data) else ""
        var needsUpload = true
        if (config.verifyMd5) {
            val existing = transport.shellCommand(
                "if [ -f $remotePath ]; then /bin/busybox md5sum $remotePath; fi",
                config.helperTimeoutMs,
            )
            if (M3Validation.parseMd5SumMatches(existing, wantMd5, remotePath)) {
                needsUpload = false
            }
        }

        if (needsUpload) {
            val frame = SenserFileTransfer.buildWriteFrame(
                remotePath = remotePath,
                data = data,
                sequence = transport.currentSequence(),
            )
            if (frame.payload.size > M3Validation.MAX_LOGICAL_FILE_CONTROL_BYTES) {
                throw M3ValidationException(
                    "SENSER_FRAME_TOO_LARGE",
                    "Framed FileControl payload ${frame.payload.size} exceeds logical upload limit ${M3Validation.MAX_LOGICAL_FILE_CONTROL_BYTES}",
                )
            }
            val responseCode = transport.sendSenserPacket(
                SenserFileTransfer.SONY_PFUNC_FILE_CONTROL,
                frame.payload,
            )
            SenserFileTransfer.verifyWriteResponseHeader(
                frame.header.copy(response = responseCode),
                expectedSequence = frame.header.sequence,
            )
            transport.setSequence(frame.nextSequence)

            if (config.verifyMd5) {
                val readback = transport.shellCommand("/bin/busybox md5sum $remotePath", config.helperTimeoutMs)
                if (!M3Validation.parseMd5SumMatches(readback, wantMd5, remotePath)) {
                    throw M3ValidationException(
                        "MD5_MISMATCH",
                        "MD5 verification failed for $remotePath: expected='$wantMd5', got='${readback.trim()}'",
                    )
                }
            }
        }

        if (executable) {
            val chmodOut = transport.shellCommand("/bin/busybox chmod 700 $remotePath; echo RC_$?", config.helperTimeoutMs)
            if (!M3Validation.verifyChmodSuccess(chmodOut)) {
                throw M3ValidationException("CHMOD_FAILED", "chmod 700 failed for $remotePath: '$chmodOut'")
            }
        }
    }

    private fun runPtraceStep(
        transport: M3Transport,
        cmd: String,
        timeoutMs: Long,
        expectDlopen: Boolean,
        onUncertain: (String) -> Unit,
    ): String {
        val out = try {
            transport.shellCommand(cmd, timeoutMs)
        } catch (t: TimeoutException) {
            onUncertain("timeout during '$cmd'")
            throw t
        } catch (c: CancellationException) {
            onUncertain("cancelled during '$cmd'")
            throw c
        } catch (e: Exception) {
            onUncertain("transport error (${e::class.java.simpleName}) during '$cmd'")
            throw e
        }

        val hasCleanMarker = if (expectDlopen) {
            M3Validation.hasCleanDlopenExitMarker(out)
        } else {
            M3Validation.hasCleanSvcExitMarker(out)
        }
        if (!hasCleanMarker) {
            val expected = if (expectDlopen) "DL_RC_*" else "SVC_RC_*"
            onUncertain("missing $expected marker after '$cmd'")
            throw M3ValidationException(
                "PTRACER_OUTPUT_DROPPED",
                "Missing clean $expected marker after '$cmd': '${out.take(120)}'",
            )
        }
        return out
    }

    private fun cleanupStubPage(
        transport: M3Transport,
        base: Long,
        pid: Int,
        svcAddr: Long,
        config: M3DeployConfig,
        warnings: MutableList<String>,
        onUncertain: (String) -> Unit,
    ): CleanupOutcome {
        var munmapUncertain = false
        return try {
            val munmapElf = Arm32ElfBuilder.patchRemoteSvcMunmapFromTemplate(
                template = templates.template("remote_svc_munmap_pid158"),
                pid = pid,
                svcAddr = svcAddr,
                args = longArrayOf(base, config.mmapAllocSizeBytes),
            )
            uploadViaSenser(
                transport = transport,
                remotePath = "/tmp_bt/sdk_munmap",
                data = munmapElf,
                executable = true,
                config = config,
            )
            val munmapOut = runPtraceStep(
                transport = transport,
                cmd = "/tmp_bt/sdk_munmap; echo SVC_RC_$?",
                timeoutMs = config.helperTimeoutMs,
                expectDlopen = false,
                onUncertain = { reason ->
                    munmapUncertain = true
                    onUncertain(reason)
                },
            )
            M3Validation.parseSyscallResult(munmapOut)
            CleanupOutcome.Ok
        } catch (t: TimeoutException) {
            if (munmapUncertain) {
                CleanupOutcome.Poisoned("MUNMAP_PTRACER_TIMEOUT", t.message ?: "sdk_munmap timed out")
            } else {
                CleanupOutcome.Warn("sdk_munmap upload timed out: ${t.message}")
            }
        } catch (c: CancellationException) {
            if (munmapUncertain) {
                CleanupOutcome.Poisoned("MUNMAP_PTRACER_CANCELLED", c.message ?: "sdk_munmap cancelled")
            } else {
                CleanupOutcome.Warn("sdk_munmap cancelled before ptrace: ${c.message}")
            }
        } catch (e: M3ValidationException) {
            if (munmapUncertain) {
                CleanupOutcome.Poisoned("MUNMAP_OUTPUT_DROPPED", e.message)
            } else {
                CleanupOutcome.Warn("sdk_munmap failed cleanly: ${e.message}")
            }
        } catch (e: Exception) {
            if (munmapUncertain) {
                CleanupOutcome.Poisoned("MUNMAP_TRANSPORT_ERROR", e.message ?: "sdk_munmap transport error")
            } else {
                CleanupOutcome.Warn("sdk_munmap upload failed: ${e.message}")
            }
        }
    }
}