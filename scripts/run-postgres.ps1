$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot

Push-Location $root
try {
    & mvn "spring-boot:run"
    if ($LASTEXITCODE -ne 0) {
        throw "Tabi finalizo con codigo $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}
