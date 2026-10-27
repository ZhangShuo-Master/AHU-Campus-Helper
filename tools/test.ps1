$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$javacPath = Join-Path $projectRoot '.tools/jdk/bin/javac.exe'
$javaPath = Join-Path $projectRoot '.tools/jdk/bin/java.exe'
if (-not (Test-Path -LiteralPath $javacPath)) {
    $javacPath = 'javac'
    $javaPath = 'java'
}
Push-Location $projectRoot
try {
    New-Item -ItemType Directory -Force -Path 'build/protocol-tests' | Out-Null
    & $javacPath '-encoding' 'UTF-8' '-d' 'build/protocol-tests' `
        'app/src/main/java/com/ahu/portalhelper/PortalProtocol.java' `
        'app/src/main/java/com/ahu/portalhelper/NetworkProfile.java' `
        'tests/PortalProtocolTest.java' `
        'tests/NetworkProfileTest.java'
    if ($LASTEXITCODE -ne 0) { throw 'Protocol test compilation failed.' }
    & $javaPath '-cp' 'build/protocol-tests' 'PortalProtocolTest'
    if ($LASTEXITCODE -ne 0) { throw 'Protocol tests failed.' }
    & $javaPath '-cp' 'build/protocol-tests' 'NetworkProfileTest'
    if ($LASTEXITCODE -ne 0) { throw 'Network profile tests failed.' }
} finally {
    Pop-Location
}
