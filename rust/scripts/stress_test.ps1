<#
.SYNOPSIS
    Automated live stress-test runner for Eqho on Windows.
.DESCRIPTION
    Executes --version, --smoke, --soak (N rapid overlay/UI lifecycle cycles with memory delta),
    live --e2e-wav benchmarks across all cached GPU/CPU speech models, and orphaned-process checks.
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\run_stress_test.ps1
#>
param(
    [string]$ExePath = "D:\Vibe Coding\_vm\eqho\0.9.6\0.9.6.14\Eqho.exe",
    [string]$WavPath = "D:\Vibe Coding\_vm\eqho\previews\transcribe-samples\01_english_clean.wav",
    [int]$SoakCycles = 50,
    [string]$ModelDir = (Join-Path $env:LOCALAPPDATA "Eqho\models")
)

$ErrorActionPreference = "Continue"

if (-not (Test-Path $ExePath)) {
    Write-Error "Eqho.exe not found at: $ExePath"
    exit 1
}

function Invoke-EqhoCli {
    param(
        [string]$FilePath,
        [string]$Arguments,
        [int]$TimeoutMs = 90000
    )
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FilePath
    $psi.Arguments = $Arguments
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()
    $stdoutTask = $proc.StandardOutput.ReadToEndAsync()
    $stderrTask = $proc.StandardError.ReadToEndAsync()
    $exited = $proc.WaitForExit($TimeoutMs)
    if (-not $exited) {
        try { $proc.Kill() } catch {}
        return [PSCustomObject]@{ ExitCode = -1; StdOut = ""; StdErr = "Timed out after ${TimeoutMs}ms" }
    }
    return [PSCustomObject]@{
        ExitCode = $proc.ExitCode
        StdOut   = $stdoutTask.Result
        StdErr   = $stderrTask.Result
    }
}

$results = @()
function Add-Result($Name, $Passed, $Detail) {
    $status = if ($Passed) { "PASS" } else { "FAIL" }
    $script:results += [PSCustomObject]@{
        Test   = $Name
        Status = $status
        Detail = $Detail
    }
    $color = if ($Passed) { "Green" } else { "Red" }
    Write-Host ("[{0}] {1}: {2}" -f $status, $Name, $Detail) -ForegroundColor $color
}

Write-Host "=== Eqho Live Windows Stress Test ===" -ForegroundColor Cyan
Write-Host "Binary : $ExePath"
Write-Host "Soak   : $SoakCycles cycles"
Write-Host "Models : $ModelDir"
Write-Host ""

# 1. --version
$r = Invoke-EqhoCli -FilePath $ExePath -Arguments "--version" -TimeoutMs 20000
$verOut = $r.StdOut.Trim()
Add-Result "CLI --version" ($r.ExitCode -eq 0 -and $verOut -match "^Eqho ") $verOut

# 2. --smoke
$r = Invoke-EqhoCli -FilePath $ExePath -Arguments "--smoke" -TimeoutMs 45000
$jsonStart = $r.StdOut.IndexOf("{")
if ($r.ExitCode -eq 0 -and $jsonStart -ge 0) {
    $smoke = $r.StdOut.Substring($jsonStart) | ConvertFrom-Json
    $passedCount = @($smoke.checks | Where-Object { $_.ok }).Count
    Add-Result "CLI --smoke" ([bool]$smoke.ok) "$passedCount/$($smoke.checks.Count) checks ok"
} else {
    Add-Result "CLI --smoke" $false "exit=$($r.ExitCode) err=$($r.StdErr.Trim())"
}

# 3. --soak N
$sw = [System.Diagnostics.Stopwatch]::StartNew()
$r = Invoke-EqhoCli -FilePath $ExePath -Arguments "--soak $SoakCycles" -TimeoutMs 120000
$sw.Stop()
$jsonStart = $r.StdOut.IndexOf("{")
if ($r.ExitCode -eq 0 -and $jsonStart -ge 0) {
    $soak = $r.StdOut.Substring($jsonStart) | ConvertFrom-Json
    $deltaKb = [math]::Round($soak.delta_bytes / 1024.0, 1)
    $detail = "$($soak.cycles) cycles in $([math]::Round($sw.Elapsed.TotalSeconds, 1))s, RAM delta = ${deltaKb} KB"
    Add-Result "Overlay --soak $SoakCycles" ([bool]$soak.ok) $detail
} else {
    Add-Result "Overlay --soak $SoakCycles" $false "exit=$($r.ExitCode) err=$($r.StdErr.Trim())"
}

# 4. --e2e-wav across cached GPU and CPU speech models
if (Test-Path $WavPath) {
    $benchMatrix = @(
        @{ Key = "parakeet-tdt-v2";   Gpu = "false"; File = (Join-Path $ModelDir "onnx\parakeet-tdt-v2\encoder.int8.onnx") },
        @{ Key = "large-v3-turbo-q5"; Gpu = "true";  File = (Join-Path $ModelDir "whispercpp\ggml-large-v3-turbo-q5_0.bin") },
        @{ Key = "medium.en";         Gpu = "true";  File = (Join-Path $ModelDir "whispercpp\ggml-medium.en.bin") },
        @{ Key = "large-v3";          Gpu = "true";  File = (Join-Path $ModelDir "whispercpp\ggml-large-v3.bin") }
    )
    foreach ($entry in $benchMatrix) {
        if (-not (Test-Path $entry.File)) {
            Add-Result "E2E $($entry.Key)" $true "SKIPPED (model not cached on disk)"
            continue
        }
        $argsStr = "--e2e-wav `"$WavPath`" --model $($entry.Key) --gpu $($entry.Gpu)"
        $r = Invoke-EqhoCli -FilePath $ExePath -Arguments $argsStr -TimeoutMs 90000
        $jsonStart = $r.StdOut.IndexOf("{")
        if ($r.ExitCode -eq 0 -and $jsonStart -ge 0) {
            $e2e = $r.StdOut.Substring($jsonStart) | ConvertFrom-Json
            $ok = [bool]$e2e.ok -and ($e2e.clean_text.Length -gt 20)
            $detail = "device=$($e2e.device), load=$($e2e.load_ms)ms, infer=$($e2e.infer_ms)ms for $($e2e.audio_sec)s"
            Add-Result "E2E $($entry.Key)" $ok $detail
        } else {
            Add-Result "E2E $($entry.Key)" $false "exit=$($r.ExitCode) err=$($r.StdErr.Trim())"
        }
    }
} else {
    Add-Result "E2E Benchmarks" $false "Sample WAV missing: $WavPath"
}

# 5. Orphaned child-host process check
$hosts = Get-CimInstance Win32_Process -Filter "Name='Eqho.exe'" | Where-Object {
    $_.CommandLine -match "--model-host|--proofread-host" -and $_.ExecutablePath -eq $ExePath
}
$hostCount = @($hosts).Count
Add-Result "Orphaned worker check" ($hostCount -eq 0) "Found $hostCount lingering worker process(es) for this build"

Write-Host ""
Write-Host "=== Summary ===" -ForegroundColor Cyan
$results | Format-Table -AutoSize

$failed = @($results | Where-Object { $_.Status -eq "FAIL" }).Count
if ($failed -gt 0) {
    exit 1
}
exit 0
