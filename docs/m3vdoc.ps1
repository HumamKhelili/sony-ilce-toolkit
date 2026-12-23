& {
    $ErrorActionPreference = 'Stop'
    $tk = 'C:\Users\Abu Dhiyaa ERZR\StudioProjects\sony-ilce-toolkit'
    $jdk = 'C:\Users\Abu Dhiyaa ERZR\.jdks\jdk-17.0.10+7'
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $stamp = Get-Date -Format 'yyyyMMdd_HHmmss'
    $backupDir = Join-Path $env:TEMP "m2_fresh_auth_backup_$stamp"
    New-Item -ItemType Directory -Path $backupDir -Force | Out-Null

    $m2Path = Join-Path $tk 'android\app\src\main\kotlin\com\example\myapplication\camera\M2SessionManager.kt'
    $plPath = Join-Path $tk 'android\app\src\main\kotlin\com\example\myapplication\camera\UsbCameraPlugin.kt'
    $m2TestPath = Join-Path $tk 'android\app\src\test\kotlin\com\example\myapplication\camera\M2SessionManagerTest.kt'
    $backups = @{}

    function Replace-Exact([string]$text, [string]$old, [string]$new, [string]$label) {
        $oldN = $old.Replace("`r`n", "`n")
        $newN = $new.Replace("`r`n", "`n")
        $idx = $text.IndexOf($oldN, [System.StringComparison]::Ordinal)
        if ($idx -lt 0) { throw "Replace-Exact anchor not found: $label" }
        if ($text.IndexOf($oldN, $idx + $oldN.Length, [System.StringComparison]::Ordinal) -ge 0) {
            throw "Replace-Exact anchor matched more than once: $label"
        }
        return $text.Substring(0, $idx) + $newN + $text.Substring($idx + $oldN.Length)
    }

    function Invoke-Native([string]$label, [scriptblock]$cmd) {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $out = @(& $cmd 2>&1 | ForEach-Object { "$_" })
            $code = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prev
        }
        if ($code -ne 0) {
            $out | Out-Host
            throw "$label failed (exit $code)"
        }
        return $out
    }

    Push-Location -LiteralPath $tk
    $wroteFiles = $false
    try {
        # 1. Back up the 3 target files
        foreach ($p in @($m2Path, $plPath, $m2TestPath)) {
            $bak = Join-Path $backupDir (Split-Path -Leaf $p)
            [System.IO.File]::WriteAllBytes($bak, [System.IO.File]::ReadAllBytes($p))
            $backups[$p] = $bak
        }
        $wroteFiles = $true

        # 2. Patch M2SessionManager.kt (always fresh auth + clean verifyEchoPing trace)
        $m2Raw = [System.IO.File]::ReadAllText($m2Path, [System.Text.Encoding]::UTF8)
        $m2Nl = if ($m2Raw.Contains("`r`n")) { "`r`n" } else { "`n" }
        $m2 = $m2Raw.Replace("`r`n", "`n")

        $oldM2Probe = @'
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
'@
        $newM2Probe = @'
            // 1. Always run fresh Service Mode auth + terminal enable (avoids ~15.4 s usbfs
            //    bulk write stall observed when probing a closed ep=1 terminal).
            @Suppress("ControlFlowWithEmptyBody")
            if (true) {
'@
        $m2 = Replace-Exact $m2 $oldM2Probe $newM2Probe 'M2SessionManager probe-first block'

        $oldM2Ping = @'
                val out = try {
                    protocol.shellCommand("echo PING", timeoutMs = PING_TIMEOUT_MS).trim()
                } catch (e: CancellationException) {
'@
        $newM2Ping = @'
                val out = try {
                    m2TraceStep("verifyEchoPing") {
                        protocol.shellCommand("echo PING", timeoutMs = PING_TIMEOUT_MS).trim()
                    }
                } catch (e: CancellationException) {
'@
        $m2 = Replace-Exact $m2 $oldM2Ping $newM2Ping 'M2SessionManager verifyEchoPing trace'
        [System.IO.File]::WriteAllText($m2Path, $m2.Replace("`n", $m2Nl), $utf8NoBom)
        Write-Host "[OK] Patched M2SessionManager.kt"

        # 3. Patch UsbCameraPlugin.kt (neutral opLabel in submitUsbTask M2TRACE logs)
        $plRaw = [System.IO.File]::ReadAllText($plPath, [System.Text.Encoding]::UTF8)
        $plNl = if ($plRaw.Contains("`r`n")) { "`r`n" } else { "`n" }
        $pl = $plRaw.Replace("`r`n", "`n")

        if ($pl.Contains('errorTag = "M1 switch execution error"')) {
            $pl = Replace-Exact $pl 'errorTag = "M1 switch execution error"' 'opLabel = "M1 switch"' 'Plugin M1 label'
            $pl = Replace-Exact $pl 'errorTag = "Return to Normal USB Mode execution error"' 'opLabel = "Return to Normal USB Mode"' 'Plugin StopSenser label'
            $pl = Replace-Exact $pl 'errorTag = "M2 read-only probe execution error"' 'opLabel = "M2 read-only probe"' 'Plugin M2 label'
            $pl = Replace-Exact $pl 'errorTag = "M3 pure-RAM deploy execution error",' 'opLabel = "M3 pure-RAM deploy",' 'Plugin M3 label'

            $oldSubmit = @'
    private fun submitUsbTask(
        result: MethodChannel.Result,
        acceptedState: () -> String,
        errorTag: String,
        task: () -> Unit
    ) {
        try {
            Log.i("M2TRACE", "submitUsbTask QUEUE tag=$errorTag")
            m1Executor.execute {
                Log.i("M2TRACE", "submitUsbTask START tag=$errorTag thread=${Thread.currentThread().name}")
                try {
                    task()
                } catch (e: Exception) {
                    Log.e(TAG, "$errorTag: ${e.message}", e)
                    Log.i("M2TRACE", "submitUsbTask ERROR tag=$errorTag err=${e.message}")
                } finally {
                    usbOpBusy.set(false)
                    Log.i("M2TRACE", "submitUsbTask END   tag=$errorTag usbOpBusy=false")
                }
            }
'@
            $newSubmit = @'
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
'@
            $pl = Replace-Exact $pl $oldSubmit $newSubmit 'Plugin submitUsbTask'
            [System.IO.File]::WriteAllText($plPath, $pl.Replace("`n", $plNl), $utf8NoBom)
            Write-Host "[OK] Patched UsbCameraPlugin.kt"
        } else {
            Write-Host "[OK] UsbCameraPlugin.kt already patched"
        }

        # 4. Patch M2SessionManagerTest.kt
        $mtRaw = [System.IO.File]::ReadAllText($m2TestPath, [System.Text.Encoding]::UTF8)
        $mtNl = if ($mtRaw.Contains("`r`n")) { "`r`n" } else { "`n" }
        $mt = $mtRaw.Replace("`r`n", "`n")

        $oldTest1 = @'
            listOf(
                M2State.VALIDATING,
                M2State.PROBING_EXISTING_TERMINAL,
                M2State.AUTHENTICATING,
                M2State.ENABLING_TERMINAL,
                M2State.VERIFYING_PING,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
'@
        $newTest1 = @'
            listOf(
                M2State.VALIDATING,
                M2State.AUTHENTICATING,
                M2State.ENABLING_TERMINAL,
                M2State.VERIFYING_PING,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
'@
        $mt = Replace-Exact $mt $oldTest1 $newTest1 'M2SessionManagerTest freshAuthPath states'

        $oldTest2 = @'
    @Test
    fun probeFirstIdempotentPath_skipsAuthAndEnable() {
        val t = FakeSessionTransport().apply { terminalAlreadyOpen = true }
        val states = mutableListOf<M2State>()
        val snap = newManager(FakeM2Gateway(t), closeTerminalOnExit = true, states = states).runM2Probe()

        assertEquals(M2State.READY, snap.state)
        assertTrue(snap.terminalAlreadyOpen)
        assertEquals(0, t.authPacketCount)
        assertTrue(t.termEnableCalls.isEmpty())
        assertEquals(
            listOf(
                M2State.VALIDATING,
                M2State.PROBING_EXISTING_TERMINAL,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
            states
        )
        assertEquals(1, t.releaseCount)
    }
'@
        $newTest2 = @'
    @Test
    fun alwaysPerformsFreshAuth_evenWhenTerminalAlreadyOpen() {
        val t = FakeSessionTransport().apply { terminalAlreadyOpen = true }
        val states = mutableListOf<M2State>()
        val snap = newManager(FakeM2Gateway(t), closeTerminalOnExit = false, states = states).runM2Probe()

        assertEquals(M2State.READY, snap.state)
        assertFalse(snap.terminalAlreadyOpen)
        assertEquals(7, t.authPacketCount)
        assertEquals(listOf(true), t.termEnableCalls)
        assertEquals(
            listOf(
                M2State.VALIDATING,
                M2State.AUTHENTICATING,
                M2State.ENABLING_TERMINAL,
                M2State.VERIFYING_PING,
                M2State.INSPECTING_CAMERA,
                M2State.READY
            ),
            states
        )
        assertEquals(1, t.releaseCount)
    }
'@
        $mt = Replace-Exact $mt $oldTest2 $newTest2 'M2SessionManagerTest alwaysPerformsFreshAuth'
        [System.IO.File]::WriteAllText($m2TestPath, $mt.Replace("`n", $mtNl), $utf8NoBom)
        Write-Host "[OK] Patched M2SessionManagerTest.kt"

        # 5. Run JDK 17 JVM Unit Tests + Flutter Test + Flutter Analyze
        Write-Host "`n=== Running JDK 17 JVM Unit Tests ==="
        $oldJavaHome = $env:JAVA_HOME; $oldPath = $env:PATH
        $env:JAVA_HOME = $jdk; $env:PATH = "$jdk\bin;$oldPath"
        try {
            Push-Location -LiteralPath (Join-Path $tk 'android')
            try {
                $gradleOut = Invoke-Native 'gradlew testDebugUnitTest' {
                    .\gradlew.bat :app:testDebugUnitTest --console=plain --rerun-tasks
                }
                $gradleOut | Select-Object -Last 8 | Out-Host
            } finally { Pop-Location }
        } finally {
            $env:JAVA_HOME = $oldJavaHome; $env:PATH = $oldPath
        }

        $xmlDir = Join-Path $tk 'build\app\test-results\testDebugUnitTest'
        $totalT = 0; $totalF = 0; $totalE = 0
        foreach ($xf in (Get-ChildItem -LiteralPath $xmlDir -Filter 'TEST-*.xml')) {
            [xml]$doc = Get-Content -LiteralPath $xf.FullName -Encoding UTF8
            $totalT += [int]$doc.testsuite.tests
            $totalF += [int]$doc.testsuite.failures
            $totalE += [int]$doc.testsuite.errors
        }
        Write-Host "[OK] JVM: $totalT/$totalT passed ($totalF failures, $totalE errors)"

        Write-Host "`n=== Running flutter test ==="
        Invoke-Native 'flutter test' { flutter test } | Select-Object -Last 3 | Out-Host

        Write-Host "`n=== Running flutter analyze --no-fatal-infos ==="
        Invoke-Native 'flutter analyze' { flutter analyze --no-fatal-infos } | Select-Object -Last 3 | Out-Host

        # 6. Diff summary & optional commit
        Write-Host "`n=== git diff --stat ==="
        Invoke-Native 'git diff --stat' { git --no-pager diff --stat } | Out-Host

        $ans = Read-Host "Commit these 3 files on feat/m3-pr5-ui-channel? (y/N)"
        if ($ans -in @('y', 'Y')) {
            $files = @(
                'android/app/src/main/kotlin/com/example/myapplication/camera/M2SessionManager.kt',
                'android/app/src/main/kotlin/com/example/myapplication/camera/UsbCameraPlugin.kt',
                'android/app/src/test/kotlin/com/example/myapplication/camera/M2SessionManagerTest.kt'
            )
            Invoke-Native 'git add' { git add -- $files } | Out-Null
            Invoke-Native 'git commit' { git commit -m "fix(m2,usb): always run fresh M2 auth, clean up verifyEchoPing and submitUsbTask logs" } | Out-Host
            Invoke-Native 'git log' { git --no-pager log -n 3 --oneline } | Out-Host
        } else {
            Write-Host "Left changes uncommitted (backups in $backupDir)."
        }
    } catch {
        Write-Host "`n[ERROR] $($_.Exception.Message)" -ForegroundColor Red
        if ($wroteFiles) {
            Write-Host "Restoring backups from $backupDir ..." -ForegroundColor Yellow
            foreach ($kv in $backups.GetEnumerator()) {
                [System.IO.File]::WriteAllBytes($kv.Key, [System.IO.File]::ReadAllBytes($kv.Value))
            }
        }
        throw
    } finally {
        Pop-Location
    }
}
