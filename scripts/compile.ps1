$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot

Push-Location $root
try {
    & mvn "-DskipTests" "package"
    if ($LASTEXITCODE -ne 0) {
        throw "La compilacion Maven fallo con codigo $LASTEXITCODE"
    }
}
finally {
    Pop-Location
}
