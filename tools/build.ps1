param(
    [string[]]$Tasks = @('assembleRelease', 'lintRelease')
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$toolchainRoot = if ($env:CAMPUS_TOOLCHAIN_ROOT) { $env:CAMPUS_TOOLCHAIN_ROOT } else { $projectRoot }
$portableJdk = Join-Path $toolchainRoot '.tools/jdk'
$portableSdk = Join-Path $toolchainRoot '.tools/android-sdk'
if (Test-Path -LiteralPath (Join-Path $portableJdk 'bin/java.exe')) {
    $env:JAVA_HOME = $portableJdk
    $env:PATH = (Join-Path $portableJdk 'bin') + [IO.Path]::PathSeparator + $env:PATH
}
if (Test-Path -LiteralPath $portableSdk) {
    $env:ANDROID_HOME = $portableSdk
    $env:ANDROID_SDK_ROOT = $portableSdk
}
if (Test-Path -LiteralPath (Join-Path $toolchainRoot '.tools')) {
    $env:GRADLE_USER_HOME = Join-Path $toolchainRoot '.tools/gradle-user-home'
}
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
    throw 'Set JAVA_HOME to a JDK 17 installation or install a portable JDK in .tools/jdk.'
}
Push-Location $projectRoot
try {
    & (Join-Path $projectRoot 'gradlew.bat') @Tasks '--no-daemon' '--console=plain'
    if ($LASTEXITCODE -ne 0) { throw "Gradle exited with code $LASTEXITCODE" }
} finally {
    Pop-Location
}
