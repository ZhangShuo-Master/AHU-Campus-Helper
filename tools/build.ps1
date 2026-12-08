param(
    [string[]]$Tasks = @('assembleRelease', 'lintRelease')
)
$ErrorActionPreference = 'Stop'

function Ensure-AsciiPath {
    param([string]$LinkName, [string]$TargetPath)
    $fullTarget = [IO.Path]::GetFullPath($TargetPath).TrimEnd('\', '/')
    if ($fullTarget -notmatch '[^\x00-\x7F]') { return $fullTarget }
    $tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\', '/')
    if ($tempRoot -match '[^\x00-\x7F]') {
        throw "Temp path '$tempRoot' also contains non-ASCII characters."
    }
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($fullTarget.ToLowerInvariant())
        $hash = ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').Substring(0, 8).ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
    $linkPath = Join-Path $tempRoot ($LinkName + '-' + $hash)
    if (Test-Path -LiteralPath $linkPath) {
        $item = Get-Item -LiteralPath $linkPath -Force
        if (-not ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $item.LinkType -ne 'Junction') {
            throw "Existing path '$linkPath' is not a directory junction."
        }
        $currentTargets = @($item.Target) | ForEach-Object { ([string]$_).TrimEnd('\', '/') }
        if ($currentTargets -contains $fullTarget) { return $linkPath }
        [IO.Directory]::Delete($linkPath)
    }
    New-Item -ItemType Junction -Path $linkPath -Target $fullTarget | Out-Null
    return $linkPath
}

$projectRoot = Split-Path -Parent $PSScriptRoot
$toolchainRoot = if ($env:CAMPUS_TOOLCHAIN_ROOT) { $env:CAMPUS_TOOLCHAIN_ROOT } else { $projectRoot }
$workRoot = Ensure-AsciiPath -LinkName 'ahu-portalhelper-project' -TargetPath $projectRoot
$effectiveToolchain = if ([IO.Path]::GetFullPath($toolchainRoot) -eq [IO.Path]::GetFullPath($projectRoot)) {
    $workRoot
} else {
    Ensure-AsciiPath -LinkName 'ahu-portalhelper-toolchain' -TargetPath $toolchainRoot
}

$portableJdk = Join-Path $effectiveToolchain '.tools/jdk'
$portableSdk = Join-Path $effectiveToolchain '.tools/android-sdk'
if (Test-Path -LiteralPath (Join-Path $portableJdk 'bin/java.exe')) {
    $env:JAVA_HOME = $portableJdk
    $env:PATH = (Join-Path $portableJdk 'bin') + [IO.Path]::PathSeparator + $env:PATH
}
if (Test-Path -LiteralPath $portableSdk) {
    $env:ANDROID_HOME = $portableSdk
    $env:ANDROID_SDK_ROOT = $portableSdk
    $sdkLine = 'sdk.dir=' + ($portableSdk -replace '\\', '/') + "`n"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [IO.File]::WriteAllText((Join-Path $workRoot 'local.properties'), $sdkLine, $utf8NoBom)
}
if (Test-Path -LiteralPath (Join-Path $effectiveToolchain '.tools')) {
    $env:GRADLE_USER_HOME = Join-Path $effectiveToolchain '.tools/gradle-user-home'
}
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
    throw 'Set JAVA_HOME to a JDK 17 installation or install a portable JDK in .tools/jdk.'
}
Push-Location $workRoot
try {
    & (Join-Path $workRoot 'gradlew.bat') @Tasks '--no-daemon' '--console=plain'
    if ($LASTEXITCODE -ne 0) { throw "Gradle exited with code $LASTEXITCODE" }
} finally {
    Pop-Location
}
