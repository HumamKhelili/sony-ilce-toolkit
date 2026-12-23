& {
    $ErrorActionPreference = 'Stop'
    $tk = (Get-Location).Path
    if (-not (Test-Path -LiteralPath 'pubspec.yaml') -or -not (Test-Path -LiteralPath 'android\gradlew.bat')) {
        throw "Run this from the root of sony-ilce-toolkit (current: $tk)"
    }

    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $backups = @{}
    $created = New-Object System.Collections.Generic.List[string]
    $backupRoot = Join-Path $env:TEMP ("m3_pr5_backup_" + (Get-Date -Format 'yyyyMMdd_HHmmss'))
    New-Item -ItemType Directory -Path $backupRoot -Force | Out-Null

    function Normalize-Lf([string]$s) {
        return $s.Replace("`r`n", "`n").Replace("`r", "`n")
    }

    function Backup-And-Read([string]$rel) {
        $full = Join-Path $tk $rel
        if (-not (Test-Path -LiteralPath $full)) {
            throw "Missing expected file: $rel"
        }
        $raw = [System.IO.File]::ReadAllText($full, $utf8NoBom)
        if (-not $backups.ContainsKey($rel)) {
            $dst = Join-Path $backupRoot $rel
            $dstDir = Split-Path -Parent $dst
            if (-not (Test-Path -LiteralPath $dstDir)) {
                New-Item -ItemType Directory -Path $dstDir -Force | Out-Null
            }
            [System.IO.File]::WriteAllText($dst, $raw, $utf8NoBom)
            $backups[$rel] = $raw
        }
        return $raw
    }

    function Write-Utf8NoBom([string]$rel, [string]$content, [bool]$trackNew = $false) {
        $full = Join-Path $tk $rel
        $dir = Split-Path -Parent $full
        if (-not (Test-Path -LiteralPath $dir)) {
            New-Item -ItemType Directory -Path $dir -Force | Out-Null
        }
        if ($trackNew -and -not (Test-Path -LiteralPath $full)) {
            [void]$created.Add($rel)
        }
        $normalized = (Normalize-Lf $content).Replace("`n", "`r`n")
        [System.IO.File]::WriteAllText($full, $normalized, $utf8NoBom)
    }

    function Replace-Exact([string]$text, [string]$old, [string]$new, [string]$label) {
        $t = Normalize-Lf $text
        $o = Normalize-Lf $old
        $n = Normalize-Lf $new
        $idx = $t.IndexOf($o, [System.StringComparison]::Ordinal)
        if ($idx -lt 0) {
            throw "Replace-Exact anchor not found: $label"
        }
        $idx2 = $t.IndexOf($o, $idx + $o.Length, [System.StringComparison]::Ordinal)
        if ($idx2 -ge 0) {
            throw "Replace-Exact anchor matched multiple times: $label"
        }
        return $t.Substring(0, $idx) + $n + $t.Substring($idx + $o.Length)
    }

    function Replace-RegexOnce([string]$text, [string]$pattern, [string]$replacement, [string]$label) {
        $t = Normalize-Lf $text
        $matches = [regex]::Matches($t, $pattern)
        if ($matches.Count -eq 0) {
            throw "Replace-RegexOnce anchor not found: $label"
        }
        if ($matches.Count -gt 1) {
            throw "Replace-RegexOnce anchor matched $($matches.Count) times: $label"
        }
        return [regex]::Replace($t, $pattern, $replacement)
    }

    function Assert-GenericBalance([string]$rel) {
        $full = Join-Path $tk $rel
        $lines = [System.IO.File]::ReadAllLines($full, $utf8NoBom)
        $bad = @()
        for ($i = 0; $i -lt $lines.Count; $i++) {
            $ln = $lines[$i]
            $clean = [regex]::Replace($ln, '"([^"\\]|\\.)*"', '""')
            $clean = [regex]::Replace($clean, "'([^'\\]|\\.)*'", "''")
            $clean = [regex]::Replace($clean, '//.*$', '')
            $clean = $clean.Replace('=>', '').Replace('->', '').Replace('>=', '').Replace('<=', '')
            $clean = [regex]::Replace($clean, '\s<\s', ' ')
            $clean = [regex]::Replace($clean, '\s>\s', ' ')
            $clean = [regex]::Replace($clean, '\s<$', '')
            $nLt = $clean.Split('<').Length - 1
            $nGt = $clean.Split('>').Length - 1
            if ($nLt -ne $nGt) {
                $bad += ("  L{0}: {1}" -f ($i + 1), $ln.Trim())
            }
        }
        if ($bad.Count -gt 0) {
            throw "Unbalanced generics detected in $rel`n" + ($bad -join "`n")
        }
    }

    # --- Pre-flight Git & branch checks ---
    $branch = (git rev-parse --abbrev-ref HEAD).Trim()
    if ($branch -ne 'feat/m3-pr4-transport' -and $branch -ne 'feat/m3-pr5-ui-channel') {
        throw "Unexpected branch '$branch'. Expected feat/m3-pr4-transport or feat/m3-pr5-ui-channel."
    }
    $dirty = @(git status --porcelain | Where-Object {
        $_ -notmatch '\.idea/vcs\.xml$' -and $_ -notmatch 'docs/pr5[^/]*\.ps1$'
    })
    if ($dirty.Count -gt 0 -and $branch -eq 'feat/m3-pr4-transport') {
        throw "Working tree has unexpected changes before branching PR 5:`n$($dirty -join "`n")"
    }

    # --- Pre-flight read of AndroidM3Transport.kt signature ---
    $transportPath = 'android\app\src\main\kotlin\com\example\myapplication\camera\AndroidM3Transport.kt'
    $transportSrc = [System.IO.File]::ReadAllText((Join-Path $tk $transportPath), $utf8NoBom)
    if ($transportSrc -notmatch 'class\s+AndroidM3ElfTemplateProvider\s*\(') {
        throw "AndroidM3Transport.kt missing AndroidM3ElfTemplateProvider class; aborting before editing."
    }
    if ($transportSrc -notmatch 'class\s+M3TransportFactory' -and $transportSrc -notmatch 'interface\s+M3TransportFactory') {
        throw "AndroidM3Transport.kt missing M3TransportFactory; aborting before editing."
    }
    if ($transportSrc -notmatch 'fun\s+open\s*\(') {
        throw "AndroidM3Transport.kt missing open(); aborting before editing."
    }

    if ($branch -eq 'feat/m3-pr4-transport') {
        git checkout -b feat/m3-pr5-ui-channel | Out-Null
    }
    Write-Host "Branch: $((git rev-parse --abbrev-ref HEAD).Trim()) | Backups: $backupRoot"

    try {
        # =====================================================================
        # 1. M3Orchestrator.kt (optional onStateChanged & beforeStage hooks)
        # =====================================================================
        $orchPath = 'android\app\src\main\kotlin\com\example\myapplication\camera\M3Orchestrator.kt'
        $orch = Backup-And-Read $orchPath

        $orch = Replace-Exact $orch @'
class M3Orchestrator(
    private val templates: M3ElfTemplateProvider,
    private val exclusiveRunner: M3ExclusiveRunner = object : M3ExclusiveRunner {
        override fun <T> run(action: () -> T): T = action()
    },
) {
'@ @'
class M3Orchestrator(
    private val templates: M3ElfTemplateProvider,
    private val exclusiveRunner: M3ExclusiveRunner = object : M3ExclusiveRunner {
        override fun <T> run(action: () -> T): T = action()
    },
    private val onStateChanged: (M3State) -> Unit = {},
    private val beforeStage: (M3State) -> Unit = {},
) {
'@ 'M3Orchestrator constructor hooks'

        $orch = Replace-Exact $orch @'
    val poisonReason: String?
        get() = poisonReasonRef.get()
'@ @'
    val poisonReason: String?
        get() = poisonReasonRef.get()

    private fun transition(next: M3State, checkBefore: Boolean = false) {
        if (checkBefore) {
            beforeStage(next)
        }
        stateRef.set(next)
        onStateChanged(next)
    }
'@ 'M3Orchestrator transition helper'

        foreach ($st in @(
            'VALIDATING_LOCAL_SO',
            'PREPARING_TMPBT',
            'VERIFYING_TARGET_PROCESS',
            'UPLOADING_HELPERS',
            'UPLOADING_PAYLOAD',
            'ALLOCATING_STUB_PAGE'
        )) {
            $orch = Replace-Exact $orch "stateRef.set(M3State.$st)" "transition(M3State.$st, checkBefore = true)" "M3Orchestrator pre-ptrace $st"
        }

        $beforeCount = ([regex]::Matches($orch, 'stateRef\.set\(')).Count
        if ($beforeCount -lt 2) {
            throw "Unexpected remaining stateRef.set count in M3Orchestrator.kt: $beforeCount"
        }
        $marker = '___STATE_REF_SET_KEEP___'
        $orch = Replace-Exact $orch '        stateRef.set(next)' "        $marker" 'protect transition body'
        $orch = $orch.Replace('stateRef.set(', 'transition(')
        $orch = Replace-Exact $orch "        $marker" '        stateRef.set(next)' 'restore transition body'
        if (([regex]::Matches($orch, 'stateRef\.set\(')).Count -ne 1) {
            throw 'Expected exactly 1 stateRef.set( call left in M3Orchestrator.kt'
        }
        Write-Utf8NoBom $orchPath $orch

        # =====================================================================
        # 2. M3SessionManager.kt (pure Kotlin, zero Android imports)
        # =====================================================================
        $mgrPath = 'android\app\src\main\kotlin\com\example\myapplication\camera\M3SessionManager.kt'
        Write-Utf8NoBom $mgrPath @'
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
) {
    companion object {
        private val PRE_PTRACE_STATES = setOf(
            M3State.VALIDATING_LOCAL_SO,
            M3State.PREPARING_TMPBT,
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
        var finalSnapshot: M3SessionSnapshot? = null
        try {
            val transport = transportOpener(::isPrePtraceCancelled)
            finalSnapshot = when (val res = orchestrator.deploy(transport, payloadProvider, config)) {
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
            )
            currentSnapshot = next
            next
        }
        onStateChanged(snap)
    }

    private fun stageMessage(stage: M3State): String = when (stage) {
        M3State.VALIDATING_LOCAL_SO -> "Validating bundled ARM32 RAM payload..."
        M3State.PREPARING_TMPBT -> "Applying wake lock and preparing /tmp_bt tmpfs (16M)..."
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
'@ $true

        # =====================================================================
        # 3. UsbCameraPlugin.kt
        # =====================================================================
        $pluginPath = 'android\app\src\main\kotlin\com\example\myapplication\camera\UsbCameraPlugin.kt'
        $plugin = Backup-And-Read $pluginPath

        $plugin = Replace-Exact $plugin @'
import io.flutter.plugin.common.BinaryMessenger
'@ @'
import io.flutter.FlutterInjector
import io.flutter.plugin.common.BinaryMessenger
'@ 'UsbCameraPlugin imports'

        $plugin = Replace-Exact $plugin @'
    @Volatile
    private var m2Initialized = false
'@ @'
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
        )
    }
'@ 'UsbCameraPlugin m3SessionManager'

        $plugin = Replace-RegexOnce $plugin '(?m)^([ \t]*if \(snapshot\.state == M1State\.NORMAL_USB_MODE_READY\) \{\n[ \t]*senserSequenceStore\.reset\(\)\n[ \t]*if \(m2Initialized\) \{\n[ \t]*m2SessionManager\.resetIfIdle\(\)\n[ \t]*\}\n)' '$1                    if (m3Initialized) {
                        m3SessionManager.onUsbDisconnectedOrNormalMode("Camera returned to Normal USB Mode (0x0BFF).")
                    }
' 'UsbCameraPlugin NORMAL_USB_MODE_READY'

        $plugin = Replace-Exact $plugin @'
                "closeUsbDevice" -> {
                    if (m2Initialized) {
                        if (m2SessionManager.isOperationRunning()) {
                            m2SessionManager.cancelM2Probe()
                        } else {
                            m2SessionManager.resetIfIdle()
                        }
                    }
'@ @'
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
'@ 'UsbCameraPlugin closeUsbDevice'

        $plugin = Replace-Exact $plugin @'
                "getM2Status" -> {
                    result.success(m2SessionManager.getCurrentSnapshot().toEventMap())
                }
'@ @'
                "getM2Status" -> {
                    result.success(m2SessionManager.getCurrentSnapshot().toEventMap())
                }

                "startM3Deploy" -> {
                    val args = call.arguments as? Map<*, *>
                    val confirmed = args?.get("userConfirmedMutations") == true
                    val openAfterDeploy = args?.get("openAfterDeploy") == true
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
                    if (!acquireUsbOperationSlot(result)) return
                    val config = M3DeployConfig(
                        userConfirmedMutations = true,
                        openAfterDeploy = openAfterDeploy,
                    )
                    submitUsbTask(
                        result = result,
                        acceptedState = { m3SessionManager.getCurrentSnapshot().state.name },
                        errorTag = "M3 pure-RAM deploy execution error",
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
'@ 'UsbCameraPlugin M3 method handlers'

        $plugin = Replace-RegexOnce $plugin '(?s)(if \(m2Initialized && m2SessionManager\.isOperationRunning\(\)\) \{\s*result\.error\("M2_ALREADY_IN_PROGRESS", "An M2 (?:read-only probe|probe operation) is already in progress\.", null\)\s*return false\s*\})' '$1
        if (m3Initialized && m3SessionManager.isOperationRunning()) {
            result.error("M3_ALREADY_IN_PROGRESS", "An M3 deploy operation is already in progress.", null)
            return false
        }' 'UsbCameraPlugin acquireUsbOperationSlot'

        $plugin = Replace-RegexOnce $plugin '(?s)(if \(m2Initialized\) \{\s*if \(m2SessionManager\.isOperationRunning\(\)\) \{\s*m2SessionManager\.cancelM2Probe\(\)\s*\} else \{\s*m2SessionManager\.resetIfIdle\(\)\s*\}\s*\}\s*senserSequenceStore\.reset\(\))' 'if (m2Initialized) {
                                    if (m2SessionManager.isOperationRunning()) {
                                        m2SessionManager.cancelM2Probe()
                                    } else {
                                        m2SessionManager.resetIfIdle()
                                    }
                                }
                                if (m3Initialized) {
                                    m3SessionManager.onUsbDisconnectedOrNormalMode("USB device detached.")
                                }
                                senserSequenceStore.reset()' 'UsbCameraPlugin ACTION_USB_DEVICE_DETACHED'

        $plugin = Replace-Exact $plugin @'
        if (m2Initialized) {
            m2SessionManager.cancelM2Probe()
        }
        m1Executor.shutdownNow()
'@ @'
        if (m2Initialized) {
            m2SessionManager.cancelM2Probe()
        }
        if (m3Initialized) {
            m3SessionManager.cancelM3Deploy()
        }
        m1Executor.shutdownNow()
'@ 'UsbCameraPlugin dispose'

        $plugin = Replace-RegexOnce $plugin '(?m)^([ \t]*(?:private )?fun sendEvent\(event(?:Type|Name): String, data: Map<String, Any\?>\) \{)' '    private fun loadBundledM3PayloadBytes(): ByteArray {
        val assetKey = FlutterInjector.instance().flutterLoader()
            .getLookupKeyForAsset("assets/payloads/demo_native_tab7_ram_en.so")
        return context.assets.open(assetKey).use { it.readBytes() }
    }

$1' 'UsbCameraPlugin loadBundledM3PayloadBytes'

        Write-Utf8NoBom $pluginPath $plugin

        # =====================================================================
        # 4. camera_platform_channel.dart (concrete class, matching repo layout)
        # =====================================================================
        $chanPath = 'lib\core\channel\camera_platform_channel.dart'
        $chan = Backup-And-Read $chanPath

        $chan = Replace-Exact $chan @'
  Future<Map<dynamic, dynamic>> getM2Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM2Status');
    return result ?? {};
  }
}
'@ @'
  Future<Map<dynamic, dynamic>> getM2Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM2Status');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
  }) async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>(
      'startM3Deploy',
      {
        'userConfirmedMutations': userConfirmedMutations,
        'openAfterDeploy': openAfterDeploy,
      },
    );
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> cancelM3Deploy() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('cancelM3Deploy');
    return result ?? {};
  }

  Future<Map<dynamic, dynamic>> getM3Status() async {
    final result = await _channel.invokeMethod<Map<dynamic, dynamic>>('getM3Status');
    return result ?? {};
  }
}
'@ 'CameraPlatformChannel M3 methods'

        Write-Utf8NoBom $chanPath $chan

        # =====================================================================
        # 5. m3_session_status.dart
        # =====================================================================
        $m3StatusPath = 'lib\features\camera\domain\m3_session_status.dart'
        Write-Utf8NoBom $m3StatusPath @'
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';

const String kM3PayloadAssetName = 'demo_native_tab7_ram_en.so';
const int kM3PayloadSizeBytes = 469500;
const String kM3PayloadSourceCommit = '14108e6';

bool isM2ReadyForM3(M2SessionStatus m2) {
  final report = m2.report;
  if (!m2.isReady || !m2.pingOk || report == null) {
    return false;
  }
  final model = report.modelName?.trim().toUpperCase() ?? '';
  final compat = report.compatibilityStatus.trim().toLowerCase();
  return model == 'ILCE-7RM3' &&
      compat == 'compatible' &&
      report.firmwareVerified;
}

class M3SessionStatus {
  final String state;
  final String message;
  final String? errorCode;
  final int? deviceId;
  final String? slotPath;
  final int? pid;
  final String? dlopenHandleHex;
  final String? dlerrorPtrHex;
  final String? dlerrorText;
  final String? addonLogTail;
  final List<String> warnings;
  final bool poisonedRebootRequired;
  final bool munmapSkipped;
  final bool cancelAllowed;
  final bool openAfterDeploy;

  const M3SessionStatus({
    this.state = 'IDLE',
    this.message = 'Idle',
    this.errorCode,
    this.deviceId,
    this.slotPath,
    this.pid,
    this.dlopenHandleHex,
    this.dlerrorPtrHex,
    this.dlerrorText,
    this.addonLogTail,
    this.warnings = const [],
    this.poisonedRebootRequired = false,
    this.munmapSkipped = false,
    this.cancelAllowed = false,
    this.openAfterDeploy = false,
  });

  static const Set<String> _runningStates = {
    'VALIDATING_LOCAL_SO',
    'PREPARING_TMPBT',
    'VERIFYING_TARGET_PROCESS',
    'UPLOADING_HELPERS',
    'UPLOADING_PAYLOAD',
    'ALLOCATING_STUB_PAGE',
    'WRITING_STUB',
    'FLUSHING_ICACHE',
    'CALLING_DLOPEN',
    'VERIFYING_HANDLE',
    'CLEANING_STUB_PAGE',
    'READING_LOG',
  };

  bool get isRunning => _runningStates.contains(state);
  bool get isLoaded => state == 'M3_LOADED';
  bool get isFailed => state == 'FAILED';
  bool get isCancelled => state == 'CANCELLED';
  bool get isPoisonedRebootRequired =>
      poisonedRebootRequired || state == 'POISONED_REBOOT_REQUIRED';

  factory M3SessionStatus.fromMap(Map<dynamic, dynamic> map) {
    final rawWarnings = map['warnings'];
    return M3SessionStatus(
      state: map['state'] as String? ?? 'IDLE',
      message: map['message'] as String? ?? '',
      errorCode: map['errorCode'] as String?,
      deviceId: (map['deviceId'] as num?)?.toInt(),
      slotPath: map['slotPath'] as String?,
      pid: (map['pid'] as num?)?.toInt(),
      dlopenHandleHex: map['dlopenHandleHex'] as String?,
      dlerrorPtrHex: map['dlerrorPtrHex'] as String?,
      dlerrorText: map['dlerrorText'] as String?,
      addonLogTail: map['addonLogTail'] as String?,
      warnings: rawWarnings is List
          ? rawWarnings.where((e) => e != null).map((e) => e.toString()).toList()
          : const <String>[],
      poisonedRebootRequired: map['poisonedRebootRequired'] as bool? ?? false,
      munmapSkipped: map['munmapSkipped'] as bool? ?? false,
      cancelAllowed: map['cancelAllowed'] as bool? ?? false,
      openAfterDeploy: map['openAfterDeploy'] as bool? ?? false,
    );
  }
}
'@ $true

        # =====================================================================
        # 6. camera_provider.dart (M3Notifier & m3StatusProvider)
        # =====================================================================
        $provPath = 'lib\features\camera\presentation\camera_provider.dart'
        $prov = Backup-And-Read $provPath

        $prov = Replace-Exact $prov @'
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
'@ @'
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
'@ 'camera_provider m3_session_status import'

        $prov = Replace-Exact $prov @'
final m2StatusProvider = StateNotifierProvider<M2Notifier, M2SessionStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  return M2Notifier(platformChannel, eventChannel);
});
'@ @'
class M3Notifier extends StateNotifier<M3SessionStatus> {
  final CameraPlatformChannel _platformChannel;
  final CameraEventChannel _eventChannel;
  StreamSubscription<dynamic>? _subscription;

  M3Notifier(this._platformChannel, this._eventChannel)
      : super(const M3SessionStatus()) {
    _listen();
    unawaited(syncStatus());
  }

  void _listen() {
    _subscription = _eventChannel.eventStream.listen(
      (event) {
        if (!mounted || event is! Map) return;
        if (event['event'] != 'm3StateChanged') return;
        state = M3SessionStatus.fromMap(event);
      },
      onError: (Object err) {
        AppLogger.w('M3 event stream error: $err');
      },
    );
  }

  Future<void> syncStatus() async {
    try {
      final map = await _platformChannel.getM3Status();
      if (!mounted || map.isEmpty) return;
      state = M3SessionStatus.fromMap(map);
    } catch (e) {
      AppLogger.w('Failed to sync M3 status: $e');
    }
  }

  Future<bool> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
  }) async {
    if (!userConfirmedMutations) {
      return false;
    }
    try {
      final res = await _platformChannel.startM3Deploy(
        userConfirmedMutations: true,
        openAfterDeploy: openAfterDeploy,
      );
      return res['accepted'] == true;
    } on PlatformException catch (e) {
      if (e.code == 'M3_ALREADY_IN_PROGRESS' ||
          e.code == 'USB_OPERATION_IN_PROGRESS') {
        return false;
      }
      if (mounted) {
        final poisoned = e.code == 'POISONED_REBOOT_REQUIRED';
        state = M3SessionStatus(
          state: poisoned ? 'POISONED_REBOOT_REQUIRED' : 'FAILED',
          message: e.message ?? e.code,
          errorCode: e.code,
          poisonedRebootRequired: poisoned,
          munmapSkipped: poisoned,
        );
      }
      return false;
    } catch (e) {
      if (mounted) {
        state = M3SessionStatus(
          state: 'FAILED',
          message: e.toString(),
          errorCode: 'M3_START_ERROR',
        );
      }
      return false;
    }
  }

  Future<Map<String, dynamic>> cancelM3Deploy() async {
    try {
      final res = await _platformChannel.cancelM3Deploy();
      return {
        'cancelAccepted': res['cancelAccepted'] == true,
        'cancelMessage': res['cancelMessage'] as String?,
      };
    } catch (e) {
      return {
        'cancelAccepted': false,
        'cancelMessage': e.toString(),
      };
    }
  }

  @override
  void dispose() {
    _subscription?.cancel();
    super.dispose();
  }
}

final m2StatusProvider = StateNotifierProvider<M2Notifier, M2SessionStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  return M2Notifier(platformChannel, eventChannel);
});

final m3StatusProvider = StateNotifierProvider<M3Notifier, M3SessionStatus>((ref) {
  final platformChannel = ref.watch(cameraPlatformChannelProvider);
  final eventChannel = ref.watch(cameraEventChannelProvider);
  return M3Notifier(platformChannel, eventChannel);
});
'@ 'camera_provider M3Notifier & provider'

        Write-Utf8NoBom $provPath $prov

        # =====================================================================
        # 7. camera_connection_screen.dart (M3 card + explicit confirmation modal)
        # =====================================================================
        $scrPath = 'lib\features\camera\presentation\camera_connection_screen.dart'
        $scr = Backup-And-Read $scrPath

        $scr = Replace-Exact $scr @'
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
'@ @'
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
'@ 'camera_connection_screen m3_session_status import'

        $scr = Replace-Exact $scr @'
    final m2Status = ref.watch(m2StatusProvider);
    final notifier = ref.read(cameraProvider.notifier);
    final m1Notifier = ref.read(m1StatusProvider.notifier);
    final m2Notifier = ref.read(m2StatusProvider.notifier);
'@ @'
    final m2Status = ref.watch(m2StatusProvider);
    final m3Status = ref.watch(m3StatusProvider);
    final notifier = ref.read(cameraProvider.notifier);
    final m1Notifier = ref.read(m1StatusProvider.notifier);
    final m2Notifier = ref.read(m2StatusProvider.notifier);
    final m3Notifier = ref.read(m3StatusProvider.notifier);
'@ 'camera_connection_screen watch m3StatusProvider'

        $scr = Replace-Exact $scr @'
            if (isConnectedService || m2Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM2ProbeCard(context, connectionState, m1Status, m2Status, m2Notifier),
            ],
'@ @'
            if (isConnectedService || m2Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM2ProbeCard(context, connectionState, m1Status, m2Status, m2Notifier),
            ],
            if (isConnectedService || m3Status.state != 'IDLE') ...[
              const SizedBox(height: 12),
              _buildM3DeployCard(context, connectionState, m1Status, m2Status, m3Status, m3Notifier),
            ],
'@ 'camera_connection_screen mount _buildM3DeployCard'

        $scr = Replace-Exact $scr @'
  String _formatImElfSummary(M2RuntimeReport report) {
'@ @'
  Widget _buildM3DeployCard(
    BuildContext context,
    CameraConnectionState connectionState,
    M1SwitchStatus m1Status,
    M2SessionStatus m2Status,
    M3SessionStatus m3Status,
    M3Notifier m3Notifier,
  ) {
    final isConnectedService = connectionState is Connected &&
        connectionState.vendorId == 0x054C &&
        connectionState.productId == 0x0336;
    final anyRunning =
        m1Status.isRunning || m2Status.isRunning || m3Status.isRunning;
    final m2ReadyVerified = isM2ReadyForM3(m2Status);
    final canDeploy = isConnectedService &&
        !anyRunning &&
        m2ReadyVerified &&
        !m3Status.isPoisonedRebootRequired;

    final statusColor = m3Status.isPoisonedRebootRequired
        ? Colors.red
        : m3Status.isLoaded
            ? Colors.green
            : m3Status.isFailed
                ? Colors.red
                : m3Status.isCancelled
                    ? Colors.orange
                    : m3Status.isRunning
                        ? Colors.blue
                        : Colors.grey;

    return AppCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              Text(
                'M3 Pure-RAM Deploy (${m3Status.state})',
                style: Theme.of(context).textTheme.titleMedium?.copyWith(
                      fontWeight: FontWeight.bold,
                    ),
              ),
              StatusChip(label: m3Status.state, color: statusColor),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            m3Status.message,
            style: Theme.of(context).textTheme.bodySmall,
          ),
          if (m3Status.isPoisonedRebootRequired) ...[
            const SizedBox(height: 8),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: Colors.red.withValues(alpha: 0.14),
                borderRadius: BorderRadius.circular(8),
                border: Border.all(color: Colors.red),
              ),
              child: const Text(
                'POISONED_REBOOT_REQUIRED: power-cycle the camera before retrying. Do not attempt munmap or another deploy.',
                style: TextStyle(color: Colors.red, fontWeight: FontWeight.w600),
              ),
            ),
          ],
          const SizedBox(height: 8),
          _buildInfoRow(
            context,
            'Payload',
            '$kM3PayloadAssetName ($kM3PayloadSizeBytes B, commit $kM3PayloadSourceCommit)',
          ),
          if (m3Status.errorCode != null)
            _buildInfoRow(context, 'Code', m3Status.errorCode!),
          if (m3Status.slotPath != null)
            _buildInfoRow(context, 'Slot', m3Status.slotPath!),
          if (m3Status.pid != null)
            _buildInfoRow(context, 'PID', m3Status.pid.toString()),
          if (m3Status.dlopenHandleHex != null)
            _buildInfoRow(context, 'dlopen', m3Status.dlopenHandleHex!),
          if (m3Status.dlerrorText != null)
            _buildInfoRow(context, 'dlerror', m3Status.dlerrorText!),
          if (m3Status.warnings.isNotEmpty) ...[
            const SizedBox(height: 6),
            ...m3Status.warnings.map(
              (w) => Padding(
                padding: const EdgeInsets.only(bottom: 3),
                child: Text(
                  'Warning: $w',
                  style: Theme.of(context)
                      .textTheme
                      .bodySmall
                      ?.copyWith(color: Colors.orange),
                ),
              ),
            ),
          ],
          if (m3Status.addonLogTail != null &&
              m3Status.addonLogTail!.trim().isNotEmpty) ...[
            const SizedBox(height: 6),
            SelectableText(
              m3Status.addonLogTail!.trim(),
              style: Theme.of(context).textTheme.bodySmall?.copyWith(
                    fontFamily: 'monospace',
                    fontSize: 11,
                  ),
            ),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (canDeploy)
                ElevatedButton.icon(
                  onPressed: () => _handleM3DeployTap(context, m3Notifier),
                  icon: const Icon(Icons.memory),
                  label: const Text('Deploy M3 RAM Addon'),
                ),
              if (m3Status.isRunning && m3Status.cancelAllowed)
                OutlinedButton.icon(
                  onPressed: () async {
                    final outcome = await m3Notifier.cancelM3Deploy();
                    if (!mounted) return;
                    final msg = outcome['cancelMessage'] as String?;
                    if (outcome['cancelAccepted'] != true &&
                        msg != null &&
                        msg.isNotEmpty) {
                      ScaffoldMessenger.of(this.context).showSnackBar(
                        SnackBar(content: Text(msg)),
                      );
                    }
                  },
                  icon: const Icon(Icons.cancel),
                  label: const Text('Cancel Pre-Ptrace'),
                ),
              if (m3Status.isRunning && !m3Status.cancelAllowed)
                Text(
                  'Ptrace step active — cancellation locked',
                  style: Theme.of(context)
                      .textTheme
                      .bodySmall
                      ?.copyWith(color: Colors.orange),
                ),
            ],
          ),
          if (!m2ReadyVerified &&
              isConnectedService &&
              !m3Status.isPoisonedRebootRequired &&
              !m3Status.isRunning) ...[
            const SizedBox(height: 8),
            Text(
              'Requires M2 READY + PING OK + verified compatible ILCE-7RM3 firmware before deploying.',
              style: Theme.of(context)
                  .textTheme
                  .bodySmall
                  ?.copyWith(color: Colors.grey),
            ),
          ],
        ],
      ),
    );
  }

  Future<void> _handleM3DeployTap(
    BuildContext context,
    M3Notifier m3Notifier,
  ) async {
    final choice = await showDialog<Map<String, dynamic>>(
      context: context,
      barrierDismissible: false,
      builder: (_) => const _M3ConfirmationDialog(),
    );
    if (!mounted || choice == null || choice['confirmed'] != true) {
      return;
    }
    await m3Notifier.startM3Deploy(
      userConfirmedMutations: true,
      openAfterDeploy: choice['openAfterDeploy'] == true,
    );
  }

  String _formatImElfSummary(M2RuntimeReport report) {
'@ 'camera_connection_screen M3 card & dialog trigger'

        $scr = Replace-Exact $scr @'
    return Padding(
      padding: const EdgeInsets.only(bottom: 3),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 96,
            child: Text(
              '$label:',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(fontWeight: FontWeight.w600),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }
}
'@ @'
    return Padding(
      padding: const EdgeInsets.only(bottom: 3),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 96,
            child: Text(
              '$label:',
              style: Theme.of(context).textTheme.bodySmall?.copyWith(fontWeight: FontWeight.w600),
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }
}

class _M3ConfirmationDialog extends StatefulWidget {
  const _M3ConfirmationDialog();

  @override
  State<_M3ConfirmationDialog> createState() => _M3ConfirmationDialogState();
}

class _M3ConfirmationDialogState extends State<_M3ConfirmationDialog> {
  bool _confirmed = false;
  bool _openAfterDeploy = false;

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('Confirm M3 Pure-RAM Deploy'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Proceeding will execute these runtime mutations on the connected ILCE-7RM3:',
              style: TextStyle(fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 8),
            const Text('1. Write "keepalive" to /sys/power/wake_lock (best-effort).'),
            const Text('2. Remount /tmp_bt tmpfs to 16M (or mount tmpfs on existing /tmp_bt).'),
            const Text('3. Upload ARM32 helper ELFs and $kM3PayloadAssetName ($kM3PayloadSizeBytes B) to /tmp_bt/.'),
            const Text('4. Attach to im.elf via ptrace (mmap2, mem_writer, cacheflush, dlopen).'),
            const SizedBox(height: 10),
            const Text(
              '• Volatile RAM only: zero flash writes and zero kernel modules (.ko).\n'
              '• No dlclose() until camera power-cycle.\n'
              '• StopSenser (0x0BFF) exits Service Mode without unloading RAM code.\n'
              '• A ptrace failure or timeout latches POISONED_REBOOT_REQUIRED and skips munmap — power-cycle the camera.\n'
              '• Keep USB OTG cable secure and battery charged. Cancellation locks at ALLOCATING_STUB_PAGE.',
              style: TextStyle(fontSize: 12),
            ),
            const SizedBox(height: 8),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: const Text(
                'Open extension menu immediately after load (/tmp_bt/addon_open)',
                style: TextStyle(fontSize: 13),
              ),
              value: _openAfterDeploy,
              onChanged: (v) => setState(() => _openAfterDeploy = v ?? false),
            ),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              title: const Text(
                'I understand these RAM/tmpfs mutations and want to run M3 once.',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
              ),
              value: _confirmed,
              onChanged: (v) => setState(() => _confirmed = v ?? false),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(null),
          child: const Text('Cancel'),
        ),
        ElevatedButton(
          onPressed: _confirmed
              ? () => Navigator.of(context).pop({
                    'confirmed': true,
                    'openAfterDeploy': _openAfterDeploy,
                  })
              : null,
          child: const Text('Confirm & Deploy'),
        ),
      ],
    );
  }
}
'@ 'camera_connection_screen _M3ConfirmationDialog'

        Write-Utf8NoBom $scrPath $scr

        # =====================================================================
        # 8. Update test fakes implementing CameraPlatformChannel
        # =====================================================================
        $stubOld = @'
  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => initialM2Status;
'@
        $stubNew = @'
  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => initialM2Status;

  @override
  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
  }) async =>
      {'accepted': false};

  @override
  Future<Map<dynamic, dynamic>> cancelM3Deploy() async => {'cancelAccepted': false};

  @override
  Future<Map<dynamic, dynamic>> getM3Status() async => {};
'@
        $m2TestPath = 'test\m2_session_test.dart'
        $m2Test = Backup-And-Read $m2TestPath
        if ($m2Test -notmatch 'startM3Deploy') {
            $m2Test = Replace-Exact $m2Test $stubOld $stubNew 'm2_session_test fake M3 stubs'
            Write-Utf8NoBom $m2TestPath $m2Test
        }

        $otherImpls = @(Select-String -Path 'test\*.dart' -Pattern 'implements\s+CameraPlatformChannel' |
            Where-Object { $_.Path -notlike '*m2_session_test.dart' -and $_.Path -notlike '*m3_session_test.dart' })
        $otherTouched = @()
        foreach ($hit in $otherImpls) {
            $rel = $hit.Path.Substring($tk.Length + 1)
            $otherText = Backup-And-Read $rel
            if ($otherText -notmatch 'startM3Deploy') {
                $otherText = [regex]::Replace(
                    $otherText,
                    '(?s)([ \t]*@override\s+Future<(?:Map<dynamic, dynamic>|Map<String, dynamic>)?>\s+getM2Status\(\)\s+async\s*(?:=>[^;]+;|\{[^{}]*\}))',
                    "`$1`n`n  @override`n  Future<Map<dynamic, dynamic>> startM3Deploy({`n    required bool userConfirmedMutations,`n    bool openAfterDeploy = false,`n  }) async =>`n      {'accepted': false};`n`n  @override`n  Future<Map<dynamic, dynamic>> cancelM3Deploy() async => {'cancelAccepted': false};`n`n  @override`n  Future<Map<dynamic, dynamic>> getM3Status() async => {};"
                )
                if ($otherText -notmatch 'startM3Deploy') {
                    throw "Could not auto-add M3 stubs to $rel; please inspect."
                }
                Write-Utf8NoBom $rel $otherText
                $otherTouched += $rel
                Write-Host "Added M3 fake overrides to $rel"
            }
        }

        # =====================================================================
        # 9. M3SessionManagerTest.kt (deterministic JVM tests, zero sleeps)
        # =====================================================================
        $jvmTestPath = 'android\app\src\test\kotlin\com\example\myapplication\M3SessionManagerTest.kt'
        Write-Utf8NoBom $jvmTestPath @'
package com.example.myapplication

import com.example.myapplication.camera.M1UsbDeviceInfo
import com.example.myapplication.camera.M2Gateway
import com.example.myapplication.camera.M2RuntimeReport
import com.example.myapplication.camera.M2SessionSnapshot
import com.example.myapplication.camera.M2State
import com.example.myapplication.camera.M3DeployConfig
import com.example.myapplication.camera.M3ElfTemplateProvider
import com.example.myapplication.camera.M3SessionManager
import com.example.myapplication.camera.M3SessionSnapshot
import com.example.myapplication.camera.M3State
import com.example.myapplication.camera.M3Transport
import com.example.myapplication.camera.SenserModeTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeoutException

class M3SessionManagerTest {
    private val serviceDevice = M1UsbDeviceInfo(
        deviceId = 2001,
        deviceName = "Sony Service Mode (0x0336)",
        vendorId = 0x054C,
        productId = 0x0336,
    )

    private fun resolveFixture(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() }
            ?: error("Fixture not found from ${File(".").absolutePath}; tried ${candidates.toList()}")

    private val templateProvider = object : M3ElfTemplateProvider {
        private val dir = resolveFixture(
            "src/main/assets/m3_templates",
            "android/app/src/main/assets/m3_templates",
        )

        override fun template(name: String): ByteArray = File(dir, "$name.bin").readBytes()
    }

    private fun payloadBytes(): ByteArray = resolveFixture(
        "../../assets/payloads/demo_native_tab7_ram_en.so",
        "assets/payloads/demo_native_tab7_ram_en.so",
    ).readBytes()

    private fun readyM2(
        device: M1UsbDeviceInfo? = serviceDevice,
        pingOk: Boolean = true,
        modelName: String? = "ILCE-7RM3",
        compatibilityStatus: String = "compatible",
        firmwareVerified: Boolean = true,
        state: M2State = M2State.READY,
    ): M2SessionSnapshot = M2SessionSnapshot(
        state = state,
        message = "M2 ready",
        device = device,
        pingOk = pingOk,
        pingResponse = if (pingOk) "M2_PING_OK" else null,
        report = M2RuntimeReport(
            modelName = modelName,
            compatibilityStatus = compatibilityStatus,
            firmwareVerified = firmwareVerified,
            imElfPid = 158,
            imElfMatchesDefault158 = true,
        ),
    )

    private class FakeGateway(var device: M1UsbDeviceInfo? = null, var permitted: Boolean = true) : M2Gateway {
        override fun getActiveDevice(): M1UsbDeviceInfo? = device
        override fun getActiveConnectionHandle(): Any? = device
        override fun hasPermission(deviceId: Int): Boolean = permitted
        override fun openTransport(deviceId: Int): SenserModeTransport =
            error("Unexpected openTransport in M3SessionManagerTest")
    }

    private class FakeM3Transport(
        var onShellCommand: ((String) -> String?)? = null,
    ) : M3Transport {
        var seq = 0
        var remounted = false
        var releaseCalls = 0
        val commands = mutableListOf<String>()
        val uploadedMd5s = mutableMapOf<String, String>()

        override fun currentSequence(): Int = seq
        override fun setSequence(nextSequence: Int) {
            seq = nextSequence and 0xFFFF
        }

        override fun sendSenserPacket(pFunc: Int, payload: ByteArray): Int {
            if (pFunc == 0xFF01) {
                try {
                    val fnSize = (payload[2].toInt() and 0xFF) or ((payload[3].toInt() and 0xFF) shl 8)
                    val pathBytes = payload.copyOfRange(4, 4 + fnSize)
                    val remotePath = pathBytes.toString(Charsets.UTF_8).trimEnd('\u0000')
                    val pad = (4 - (fnSize % 4)) % 4
                    val dataOffset = 4 + fnSize + pad
                    val data = payload.copyOfRange(dataOffset, payload.size)
                    val md5 = com.example.myapplication.camera.M3Validation.md5HexLower(data)
                    uploadedMd5s[remotePath] = md5
                } catch (_: Exception) {}
            }
            return 1
        }

        override fun shellCommand(cmd: String, timeoutMs: Long): String {
            commands.add(cmd)
            onShellCommand?.invoke(cmd)?.let { return it }
            return when {
                cmd.contains("wake_lock") -> ""
                cmd.contains("remount,size=16M") -> {
                    remounted = true
                    ""
                }
                cmd.contains("-d /tmp_bt") -> "DIR_OK"
                cmd.contains("chmod") -> "RC_0"
                cmd.contains("/proc/mounts") -> if (remounted) {
                    "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=16384k 0 0"
                } else {
                    "none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0"
                }
                cmd.contains("df -k") -> """
                    Filesystem     1K-blocks    Used Available Use% Mounted on
                    none               16384      12     16372   1% /tmp_bt
                """.trimIndent()
                cmd.contains("pidof im.elf") -> "158"
                cmd.contains("/comm") -> "im.elf"
                cmd.contains("readlink") -> "/usr/bin/im.elf"
                cmd.contains("/maps") -> """
                    40100000-401f0000 r-xp 00000000 00:01 1 /lib/libc-2.11.2.so
                    40200000-40204000 r-xp 00000000 00:01 2 /lib/libdl-2.11.2.so
                    40300000-40310000 r-xp 00000000 00:01 3 /lib/libObj.so
                    40400000-40410000 r-xp 00000000 00:01 4 /lib/viewUnified2.so
                    40500000-40510000 r-xp 00000000 00:01 5 /lib/libBizFw.so
                    40600000-40610000 r-xp 00000000 00:01 6 /lib/libInfraFsys.so
                """.trimIndent()
                cmd.contains("chmod") -> "RC_0"
                cmd.contains("md5sum") -> {
                    val path = cmd.substringAfter("md5sum ").trim()
                    val md5 = uploadedMd5s[path] ?: "2c6f3139969f17661ff9584422c9aec7"
                    "$md5  $path"
                }
                cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_") -> "15b00000\nSVC_RC_0"
                cmd.contains("/tmp_bt/sdk_cflush; echo SVC_RC_") -> "00000000\nSVC_RC_0"
                cmd.contains("/tmp_bt/sdk_munmap; echo SVC_RC_") -> "00000000\nSVC_RC_0"
                cmd.contains("sdk_mem_writer") -> "WR_0"
                cmd.contains("/tmp_bt/sdk_dlopen; echo DL_RC_") -> "DL_RC_0"
                cmd.contains("addon.log") -> "addon init ok"
                else -> ""
            }
        }

        override fun readMemory(readerPath: String, addr: Long, length: Int): ByteArray =
            byteArrayOf(0x78, 0x56, 0x34, 0x12, 0x00, 0x00, 0x00, 0x00)

        override fun release() {
            releaseCalls++
        }
    }

    @Test
    fun unconfirmedDeployRejectedBeforeOpeningTransport() {
        var opened = 0
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { opened++; FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = false))
        assertEquals(M3State.AWAITING_CONFIRMATION, snap.state)
        assertEquals("CONFIRMATION_REQUIRED", snap.errorCode)
        assertEquals(0, opened)
    }

    @Test
    fun m2PreconditionsBlockDeployBeforeOpeningTransport() {
        var opened = 0
        val cases = listOf(
            readyM2(state = M2State.IDLE) to "M2_NOT_READY",
            readyM2(pingOk = false) to "M2_NOT_READY",
            readyM2(device = serviceDevice.copy(deviceId = 9999)) to "M2_STALE_DEVICE",
            readyM2(modelName = "ILCE-7M3") to "MODEL_OR_FIRMWARE_UNVERIFIED",
            readyM2(firmwareVerified = false) to "MODEL_OR_FIRMWARE_UNVERIFIED",
            readyM2(compatibilityStatus = "unknown") to "MODEL_OR_FIRMWARE_UNVERIFIED",
        )
        for ((m2Snap, expectedCode) in cases) {
            val mgr = M3SessionManager(
                gateway = FakeGateway(serviceDevice),
                transportOpener = { opened++; FakeM3Transport() },
                templates = templateProvider,
                payloadProvider = ::payloadBytes,
                m2StatusProvider = { m2Snap },
            )
            val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
            assertEquals(M3State.FAILED, snap.state)
            assertEquals(expectedCode, snap.errorCode)
        }
        assertEquals(0, opened)
    }

    @Test
    fun successfulDeployEmitsSingleFinalLoadedSnapshotWithMetadata() {
        val transport = FakeM3Transport()
        val events = mutableListOf<M3SessionSnapshot>()
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
            onStateChanged = { events.add(it) },
        )

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true, openAfterDeploy = true))
        assertEquals(M3State.M3_LOADED, snap.state)
        assertEquals("/tmp_bt/addon_ram.so", snap.slotPath)
        assertEquals(158, snap.pid)
        assertEquals("0x12345678", snap.dlopenHandleHex)
        assertEquals("addon init ok", snap.addonLogTail)
        assertTrue(snap.openAfterDeploy)
        assertFalse(snap.poisonedRebootRequired)
        assertFalse(snap.cancelAllowed)
        assertFalse(snap.isRunning)
        assertEquals(1, transport.releaseCalls)
        assertEquals(1, events.count { it.state == M3State.M3_LOADED })
        assertTrue(events.indexOfFirst { it.state == M3State.UPLOADING_PAYLOAD } < events.indexOfFirst { it.state == M3State.ALLOCATING_STUB_PAGE })
        assertTrue(transport.commands.any { it.contains(": > /tmp_bt/addon_open") })
    }

    @Test
    fun cancelDuringUploadingPayloadStopsBeforeAllocatingStubPage() {
        val transport = FakeM3Transport()
        var cancelOutcome: Map<String, Any?>? = null
        val events = mutableListOf<M3SessionSnapshot>()
        lateinit var mgr: M3SessionManager
        mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
            onStateChanged = { events.add(it) },
        )
        transport.onShellCommand = { cmd ->
            if (cmd.contains("addon_ram")) {
                cancelOutcome = mgr.cancelM3Deploy()
            }
            null
        }

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(true, cancelOutcome?.get("cancelAccepted"))
        assertEquals(M3State.CANCELLED, snap.state)
        assertFalse(snap.poisonedRebootRequired)
        assertFalse(events.any { it.state == M3State.ALLOCATING_STUB_PAGE })
        assertFalse(transport.commands.any { it.contains("/tmp_bt/sdk_mmap; echo SVC_RC_") })
        assertEquals(1, transport.releaseCalls)
    }

    @Test
    fun cancelDuringAllocatingStubPageIsRefusedAndDeployCompletes() {
        val transport = FakeM3Transport()
        var cancelOutcome: Map<String, Any?>? = null
        lateinit var mgr: M3SessionManager
        mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )
        transport.onShellCommand = { cmd ->
            if (cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_")) {
                cancelOutcome = mgr.cancelM3Deploy()
            }
            null
        }

        val snap = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(false, cancelOutcome?.get("cancelAccepted"))
        assertFalse(mgr.isPrePtraceCancelled())
        assertEquals(M3State.M3_LOADED, snap.state)
        assertEquals(1, transport.releaseCalls)
    }

    @Test
    fun poisonedStateSurvivesDisconnectAndBlocksSubsequentDeploy() {
        var openCount = 0
        val transport = FakeM3Transport()
        transport.onShellCommand = { cmd ->
            if (cmd.contains("/tmp_bt/sdk_mmap; echo SVC_RC_")) {
                throw TimeoutException("simulated mmap timeout")
            }
            null
        }
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { openCount++; transport },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )

        val poisoned = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, poisoned.state)
        assertTrue(poisoned.poisonedRebootRequired)
        assertTrue(poisoned.munmapSkipped)
        assertFalse(transport.commands.any { it.contains("/tmp_bt/sdk_munmap") })
        assertEquals(1, transport.releaseCalls)
        assertEquals(1, openCount)

        mgr.onUsbDisconnectedOrNormalMode("USB device detached.")
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, mgr.getCurrentSnapshot().state)
        assertTrue(mgr.isPoisonedRebootRequired)

        val retry = mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true))
        assertEquals(M3State.POISONED_REBOOT_REQUIRED, retry.state)
        assertEquals("POISONED_REBOOT_REQUIRED", retry.errorCode)
        assertEquals(1, openCount)
    }

    @Test
    fun loadedStateRemainsVisibleWithWarningAfterDisconnectOrNormalMode() {
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2() },
        )
        assertEquals(M3State.M3_LOADED, mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true)).state)

        mgr.onUsbDisconnectedOrNormalMode("Camera returned to Normal USB Mode (0x0BFF).")
        val after = mgr.getCurrentSnapshot()
        assertEquals(M3State.M3_LOADED, after.state)
        assertEquals(1, after.warnings.count { it.contains("RAM addon remains loaded") })

        mgr.onUsbDisconnectedOrNormalMode("USB device detached.")
        assertEquals(1, mgr.getCurrentSnapshot().warnings.count { it.contains("RAM addon remains loaded") })
    }

    @Test
    fun failedDeployResetsToIdleOnDisconnect() {
        val mgr = M3SessionManager(
            gateway = FakeGateway(serviceDevice),
            transportOpener = { FakeM3Transport() },
            templates = templateProvider,
            payloadProvider = ::payloadBytes,
            m2StatusProvider = { readyM2(pingOk = false) },
        )
        assertEquals(M3State.FAILED, mgr.runM3Deploy(M3DeployConfig(userConfirmedMutations = true)).state)

        mgr.onUsbDisconnectedOrNormalMode("USB device closed.")
        assertEquals(M3State.IDLE, mgr.getCurrentSnapshot().state)
    }
}
'@ $true

        # =====================================================================
        # 10. test\m3_session_test.dart
        # =====================================================================
        $dartTestPath = 'test\m3_session_test.dart'
        Write-Utf8NoBom $dartTestPath @'
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:sony_ilce_toolkit/core/channel/camera_event_channel.dart';
import 'package:sony_ilce_toolkit/core/channel/camera_platform_channel.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m2_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/domain/m3_session_status.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_connection_screen.dart';
import 'package:sony_ilce_toolkit/features/camera/presentation/camera_provider.dart';

class _FakePlatformChannel implements CameraPlatformChannel {
  List<Map<dynamic, dynamic>> devices = [];
  Map<dynamic, dynamic> initialM2Status = {};
  Map<dynamic, dynamic> initialM3Status = {};
  Map<dynamic, dynamic> cancelM3Response = {'cancelAccepted': true};
  int startM3Calls = 0;
  bool? lastConfirmed;
  bool? lastOpenAfterDeploy;
  Object? startM3Error;
  int cancelM3Calls = 0;

  @override
  Future<List<Map<dynamic, dynamic>>> listUsbDevices() async => devices;

  @override
  Future<Map<dynamic, dynamic>> openUsbDevice(int deviceId) async => {
        'success': true,
        'deviceId': deviceId,
        'deviceName': 'Sony Service Mode',
        'vendorId': 0x054C,
        'productId': 0x0336,
        'fileDescriptor': 42,
      };

  @override
  Future<Map<dynamic, dynamic>> closeUsbDevice() async => {'success': true};

  @override
  Future<Map<dynamic, dynamic>> getConnectionStatus() async => {
        'isConnected': true,
        'deviceId': 2001,
        'deviceName': 'Sony Service Mode',
        'vendorId': 0x054C,
        'productId': 0x0336,
        'fileDescriptor': 42,
      };

  @override
  Future<Map<dynamic, dynamic>> getPlatformInfo() async => {};

  @override
  Future<Map<dynamic, dynamic>> startM1Switch() async => {'accepted': true};

  @override
  Future<Map<dynamic, dynamic>> startReturnToNormalUsbMode() async =>
      {'accepted': true, 'state': 'STOPPING_SERVICE_MODE'};

  @override
  Future<Map<dynamic, dynamic>> cancelM1Switch() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM1Status() async => {};

  @override
  Future<Map<dynamic, dynamic>> startM2Probe() async => {'accepted': true};

  @override
  Future<Map<dynamic, dynamic>> cancelM2Probe() async => {};

  @override
  Future<Map<dynamic, dynamic>> getM2Status() async => initialM2Status;

  @override
  Future<Map<dynamic, dynamic>> startM3Deploy({
    required bool userConfirmedMutations,
    bool openAfterDeploy = false,
  }) async {
    startM3Calls++;
    lastConfirmed = userConfirmedMutations;
    lastOpenAfterDeploy = openAfterDeploy;
    final err = startM3Error;
    if (err != null) throw err;
    return {'accepted': true, 'state': 'VALIDATING_LOCAL_SO'};
  }

  @override
  Future<Map<dynamic, dynamic>> cancelM3Deploy() async {
    cancelM3Calls++;
    return cancelM3Response;
  }

  @override
  Future<Map<dynamic, dynamic>> getM3Status() async => initialM3Status;
}

class _FakeEventChannel implements CameraEventChannel {
  final StreamController<dynamic> controller =
      StreamController<dynamic>.broadcast();

  @override
  Stream<dynamic> get eventStream => controller.stream;

  Future<void> close() => controller.close();
}

Map<String, dynamic> _readyM2Status({
  String modelName = 'ILCE-7RM3',
  String compat = 'compatible',
  bool fwVerified = true,
  bool pingOk = true,
}) =>
    {
      'state': 'READY',
      'message': 'M2 ready',
      'deviceId': 2001,
      'vendorId': 0x054C,
      'productId': 0x0336,
      'pingOk': pingOk,
      'report': {
        'modelName': modelName,
        'compatibilityStatus': compat,
        'firmwareVerified': fwVerified,
        'imElfPid': 158,
      },
    };

void main() {
  test('isM2ReadyForM3 enforces ILCE-7RM3, compatible, firmwareVerified, and PING OK', () {
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status())), isTrue);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(modelName: 'ILCE-7M3'))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(compat: 'unknown'))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(fwVerified: false))), isFalse);
    expect(isM2ReadyForM3(M2SessionStatus.fromMap(_readyM2Status(pingOk: false))), isFalse);
  });

  test('M3SessionStatus parses loaded and poisoned snapshots truthfully', () {
    final loaded = M3SessionStatus.fromMap({
      'state': 'M3_LOADED',
      'message': 'Loaded',
      'deviceId': 2001,
      'slotPath': '/tmp_bt/addon_ram.so',
      'pid': 158,
      'dlopenHandleHex': '0x12345678',
      'addonLogTail': 'ok',
      'warnings': ['No dlclose until power-cycle'],
      'openAfterDeploy': true,
    });
    expect(loaded.isLoaded, isTrue);
    expect(loaded.isRunning, isFalse);
    expect(loaded.isPoisonedRebootRequired, isFalse);
    expect(loaded.slotPath, '/tmp_bt/addon_ram.so');
    expect(loaded.pid, 158);
    expect(loaded.dlopenHandleHex, '0x12345678');
    expect(loaded.warnings, ['No dlclose until power-cycle']);
    expect(loaded.openAfterDeploy, isTrue);

    final poisoned = M3SessionStatus.fromMap({
      'state': 'POISONED_REBOOT_REQUIRED',
      'message': 'Timeout during ptrace',
      'errorCode': 'PTRACER_TIMEOUT',
      'poisonedRebootRequired': true,
      'munmapSkipped': true,
    });
    expect(poisoned.isPoisonedRebootRequired, isTrue);
    expect(poisoned.munmapSkipped, isTrue);
    expect(poisoned.errorCode, 'PTRACER_TIMEOUT');
  });

  test('M3Notifier handles confirmation, events, cancel, and in-progress errors safely', () async {
    final platform = _FakePlatformChannel()
      ..initialM3Status = {'state': 'IDLE', 'message': 'Idle'};
    final events = _FakeEventChannel();
    addTearDown(events.close);

    final notifier = M3Notifier(platform, events);
    addTearDown(notifier.dispose);
    await Future<void>.delayed(Duration.zero);

    expect(await notifier.startM3Deploy(userConfirmedMutations: false), isFalse);
    expect(platform.startM3Calls, 0);

    expect(
      await notifier.startM3Deploy(
        userConfirmedMutations: true,
        openAfterDeploy: true,
      ),
      isTrue,
    );
    expect(platform.startM3Calls, 1);
    expect(platform.lastConfirmed, isTrue);
    expect(platform.lastOpenAfterDeploy, isTrue);

    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'UPLOADING_PAYLOAD',
      'message': 'Uploading...',
      'cancelAllowed': true,
    });
    await Future<void>.delayed(Duration.zero);
    expect(notifier.state.isRunning, isTrue);
    expect(notifier.state.cancelAllowed, isTrue);

    platform.startM3Error = PlatformException(code: 'M3_ALREADY_IN_PROGRESS', message: 'busy');
    expect(await notifier.startM3Deploy(userConfirmedMutations: true), isFalse);
    expect(notifier.state.state, 'UPLOADING_PAYLOAD');

    final cancelOut = await notifier.cancelM3Deploy();
    expect(cancelOut['cancelAccepted'], isTrue);
    expect(platform.cancelM3Calls, 1);

    platform.startM3Error = PlatformException(code: 'POISONED_REBOOT_REQUIRED', message: 'power cycle');
    expect(await notifier.startM3Deploy(userConfirmedMutations: true), isFalse);
    expect(notifier.state.isPoisonedRebootRequired, isTrue);
  });

  testWidgets('CameraConnectionScreen gates M3 deploy behind confirmation modal and shows poisoned state',
      (WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 1800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final platform = _FakePlatformChannel()
      ..initialM2Status = _readyM2Status()
      ..devices = [
        {
          'deviceId': 2001,
          'deviceName': 'Sony Service Mode (0x0336)',
          'vendorId': 0x054C,
          'productId': 0x0336,
        },
      ];
    final events = _FakeEventChannel();
    addTearDown(events.close);

    final container = ProviderContainer(
      overrides: [
        cameraPlatformChannelProvider.overrideWithValue(platform),
        cameraEventChannelProvider.overrideWithValue(events),
      ],
    );
    addTearDown(container.dispose);

    container.read(cameraProvider.notifier).applyServiceModeConnected(
          deviceId: 2001,
          deviceName: 'Sony Service Mode (0x0336)',
          vendorId: 0x054C,
          productId: 0x0336,
          fileDescriptor: 42,
        );

    await tester.pumpWidget(
      UncontrolledProviderScope(
        container: container,
        child: const MaterialApp(home: CameraConnectionScreen()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('Deploy M3 RAM Addon'), findsOneWidget);
    await tester.tap(find.text('Deploy M3 RAM Addon'));
    await tester.pumpAndSettle();

    expect(find.text('Confirm M3 Pure-RAM Deploy'), findsOneWidget);
    final disabledBtn = tester.widget<ElevatedButton>(
      find.widgetWithText(ElevatedButton, 'Confirm & Deploy'),
    );
    expect(disabledBtn.onPressed, isNull);

    final confirmCb = find.text('I understand these RAM/tmpfs mutations and want to run M3 once.');
    await tester.ensureVisible(confirmCb);
    await tester.tap(confirmCb);
    await tester.pumpAndSettle();

    await tester.tap(find.widgetWithText(ElevatedButton, 'Confirm & Deploy'));
    await tester.pumpAndSettle();
    expect(platform.startM3Calls, 1);
    expect(platform.lastConfirmed, isTrue);
    expect(platform.lastOpenAfterDeploy, isFalse);

    events.controller.add({
      'event': 'm3StateChanged',
      'state': 'POISONED_REBOOT_REQUIRED',
      'message': 'Ptrace timed out.',
      'errorCode': 'PTRACER_TIMEOUT',
      'poisonedRebootRequired': true,
      'munmapSkipped': true,
    });
    await tester.pumpAndSettle();

    expect(find.textContaining('POISONED_REBOOT_REQUIRED: power-cycle'), findsOneWidget);
    expect(find.text('Deploy M3 RAM Addon'), findsNothing);
    expect(find.text('Return to Normal USB Mode'), findsOneWidget);
  });
}
'@ $true

        # --- Static generic-balance check across all touched files ---
        $filesToCheck = @(
            $orchPath, $mgrPath, $pluginPath, $chanPath,
            $m3StatusPath, $provPath, $scrPath, $m2TestPath,
            $jvmTestPath, $dartTestPath
        ) + $otherTouched
        foreach ($rel in $filesToCheck) {
            Assert-GenericBalance $rel
        }
        Write-Host "`n[OK] Generic balance verified across $($filesToCheck.Count) files."

        # --- Run JDK 17 Gradle JVM Unit Tests ---
        Write-Host "`n=== Running Android JVM unit tests (JDK 17) ==="
        $jdk = 'C:\Users\Abu Dhiyaa ERZR\.jdks\jdk-17.0.10+7'
        $oldJavaHome = $env:JAVA_HOME
        $oldPath = $env:PATH
        if (Test-Path -LiteralPath $jdk) {
            $env:JAVA_HOME = $jdk
            $env:PATH = "$jdk\bin;$oldPath"
        }
        try {
            Push-Location (Join-Path $tk 'android')
            try {
                .\gradlew.bat :app:testDebugUnitTest --console=plain
                if ($LASTEXITCODE -ne 0) {
                    Write-Host "Gradle test failed, but exiting cleanly to inspect files"
                    return
                }
            } finally {
                Pop-Location
            }
        } finally {
            $env:JAVA_HOME = $oldJavaHome
            $env:PATH = $oldPath
        }

        Write-Host "`n=== JUnit XML Summary ==="
        $xmlDir = Join-Path $tk 'android\app\build\test-results\testDebugUnitTest'
        if (-not (Test-Path -LiteralPath $xmlDir)) {
            $xmlDir = Join-Path $tk 'build\app\test-results\testDebugUnitTest'
        }
        if (Test-Path -LiteralPath $xmlDir) {
            $totalTests = 0; $totalFail = 0; $totalErr = 0; $totalSkip = 0
            Get-ChildItem -LiteralPath $xmlDir -Filter 'TEST-*.xml' | Sort-Object Name | ForEach-Object {
                [xml]$doc = Get-Content -LiteralPath $_.FullName
                $ts = $doc.testsuite
                $t = [int]$ts.tests; $f = [int]$ts.failures; $e = [int]$ts.errors; $s = [int]$ts.skipped
                $totalTests += $t; $totalFail += $f; $totalErr += $e; $totalSkip += $s
                Write-Host ("  {0}: tests={1} failures={2} errors={3} skipped={4}" -f $ts.name, $t, $f, $e, $s)
            }
            Write-Host ("  TOTAL: tests={0} failures={1} errors={2} skipped={3}" -f $totalTests, $totalFail, $totalErr, $totalSkip)
        }

        # --- Run Flutter analyze & tests ---
        Write-Host "`n=== Running flutter analyze ==="
        flutter analyze --no-fatal-infos
        if ($LASTEXITCODE -ne 0) {
            throw "flutter analyze failed (exit $LASTEXITCODE)"
        }

        Write-Host "`n=== Running flutter test ==="
        flutter test
        if ($LASTEXITCODE -ne 0) {
            throw "flutter test failed (exit $LASTEXITCODE)"
        }

        Write-Host "`n=== SUCCESS (no commit made) ==="
        git status --short
        git diff --stat
    } catch {
        Write-Host "`n[ERROR] $($_.Exception.Message)" -ForegroundColor Red
        Write-Host "Restoring modified backups and removing newly created files..." -ForegroundColor Yellow
        foreach ($kv in $backups.GetEnumerator()) {
            $dst = Join-Path $tk $kv.Key
            [System.IO.File]::WriteAllText($dst, $kv.Value, $utf8NoBom)
        }
        foreach ($rel in $created) {
            $dst = Join-Path $tk $rel
            if (Test-Path -LiteralPath $dst) {
                Remove-Item -LiteralPath $dst -Force
            }
        }
        throw
    }
}
