$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$toolchainRoot = if ($env:CAMPUS_TOOLCHAIN_ROOT) { $env:CAMPUS_TOOLCHAIN_ROOT } else { $projectRoot }
$javacPath = Join-Path $toolchainRoot '.tools/jdk/bin/javac.exe'
$javaPath = Join-Path $toolchainRoot '.tools/jdk/bin/java.exe'
if (-not (Test-Path -LiteralPath $javacPath)) {
    $javacPath = 'javac'
    $javaPath = 'java'
}
Push-Location $projectRoot
try {
    New-Item -ItemType Directory -Force -Path 'build/protocol-tests' | Out-Null
    & $javacPath '-encoding' 'UTF-8' '-d' 'build/protocol-tests' 'app/src/main/java/com/ahu/portalhelper/PortalProtocol.java' 'app/src/main/java/com/ahu/portalhelper/NetworkProfile.java' 'app/src/main/java/com/ahu/portalhelper/ConnectionAttempt.java' 'tests/PortalProtocolTest.java' 'tests/NetworkProfileTest.java' 'tests/ConnectionAttemptTest.java'
    if ($LASTEXITCODE -ne 0) { throw 'Protocol test compilation failed.' }
    & $javaPath '-cp' 'build/protocol-tests' 'PortalProtocolTest'
    if ($LASTEXITCODE -ne 0) { throw 'Protocol tests failed.' }
    & $javaPath '-cp' 'build/protocol-tests' 'NetworkProfileTest'
    if ($LASTEXITCODE -ne 0) { throw 'Network profile tests failed.' }
    & $javaPath '-cp' 'build/protocol-tests' 'ConnectionAttemptTest'
    if ($LASTEXITCODE -ne 0) { throw 'Connection state tests failed.' }
} finally {
    Pop-Location
}
