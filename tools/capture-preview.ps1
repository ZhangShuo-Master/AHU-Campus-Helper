param(
    [ValidateSet('ready', 'success', 'error', 'empty')]
    [string]$Scenario = 'ready'
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$toolchainRoot = if ($env:CAMPUS_TOOLCHAIN_ROOT) { $env:CAMPUS_TOOLCHAIN_ROOT } else { $projectRoot }
$adb = Join-Path $toolchainRoot '.tools/android-sdk/platform-tools/adb.exe'
$previewPackage = 'com.ahu.portalhelper.preview'
$instrumentStart = New-Object System.Diagnostics.ProcessStartInfo
$instrumentStart.FileName = $adb
$instrumentStart.Arguments = "shell am instrument -w -e scenario $Scenario -e external_launch true $previewPackage/com.ahu.portalhelper.PreviewCapture"
$instrumentStart.UseShellExecute = $false
$instrumentStart.CreateNoWindow = $true
$instrumentStart.RedirectStandardOutput = $true
$instrumentStart.RedirectStandardError = $true
$instrument = [Diagnostics.Process]::Start($instrumentStart)
$instrumentError = $instrument.StandardError.ReadToEndAsync()
$captureLines = New-Object 'System.Collections.Generic.List[string]'
$captureDeadline = [DateTime]::UtcNow.AddSeconds(40)
$launched = $false
try {
    while ([DateTime]::UtcNow -lt $captureDeadline) {
        $lineTask = $instrument.StandardOutput.ReadLineAsync()
        $remaining = [Math]::Max(1, [int]($captureDeadline - [DateTime]::UtcNow).TotalMilliseconds)
        if (-not $lineTask.Wait($remaining)) { throw 'Synthetic preview timed out.' }
        $line = $lineTask.Result
        if ($null -eq $line) { break }
        $captureLines.Add($line)
        if (-not $launched -and $line -match 'stage=waiting_for_activity') {
            & $adb shell am start -n "$previewPackage/com.ahu.portalhelper.MainActivity" | Out-Null
            if ($LASTEXITCODE -ne 0) { throw 'Cannot open isolated preview activity.' }
            $launched = $true
        }
    }
    if (-not $instrument.WaitForExit(2000)) { throw 'Synthetic preview process did not finish.' }
    $captureResult = $captureLines -join "`n"
    if ($instrument.ExitCode -ne 0 -or $captureResult -notmatch 'capture=ok') {
        throw ('Synthetic preview failed: ' + $captureResult)
    }
} finally {
    if (-not $instrument.HasExited) { $instrument.Kill() }
    $instrument.Dispose()
}
$outputDirectory = Join-Path $projectRoot 'build/ui-previews'
[IO.Directory]::CreateDirectory($outputDirectory) | Out-Null
$outputFile = Join-Path $outputDirectory ("ui-preview-$Scenario.png")
# Copy raw stdout bytes; PowerShell's text pipeline must not transform PNG data.
$start = New-Object System.Diagnostics.ProcessStartInfo
$start.FileName = $adb
$start.Arguments = "exec-out run-as $previewPackage cat files/ui-preview-$Scenario.png"
$start.UseShellExecute = $false
$start.CreateNoWindow = $true
$start.RedirectStandardOutput = $true
$start.RedirectStandardError = $true
$process = [Diagnostics.Process]::Start($start)
$stream = [IO.File]::Create($outputFile)
try { $process.StandardOutput.BaseStream.CopyTo($stream) }
finally { $stream.Dispose() }
$process.WaitForExit()
if ($process.ExitCode -ne 0) { throw 'Failed to copy synthetic preview PNG.' }
Write-Output $outputFile
