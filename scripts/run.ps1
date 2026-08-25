$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot "compile.ps1")

Push-Location $root
try {
    java -cp "out/classes" com.tabi.TabiApplication
}
finally {
    Pop-Location
}
