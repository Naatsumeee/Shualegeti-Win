param(
    [switch]$Portable,
    [switch]$Msi
)

$ErrorActionPreference = 'Stop'

if (-not $Portable -and -not $Msi) {
    $Portable = $true
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$defaultJdk = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath $env:JAVA_HOME)) {
    if (Test-Path -LiteralPath $defaultJdk) {
        $env:JAVA_HOME = $defaultJdk
    }
}
if (-not $env:GRADLE_USER_HOME) {
    $env:GRADLE_USER_HOME = Join-Path $repoRoot '.gradle-user-home'
}

$gradlew = Join-Path $repoRoot 'gradlew.bat'
$distRoot = Join-Path $repoRoot 'build\compose\binaries\main'

function Invoke-Gradle([string]$Task) {
    Push-Location $repoRoot
    try {
        & $gradlew $Task --console=plain
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle task failed: $Task (exit $LASTEXITCODE)"
        }
    } finally {
        Pop-Location
    }
}

if ($Portable) {
    Invoke-Gradle 'createDistributable'
    $appDir = Join-Path $distRoot 'app\Shualegeti-Win'
    if (-not (Test-Path -LiteralPath $appDir)) {
        $appRoot = Join-Path $distRoot 'app'
        $candidate = Get-ChildItem -LiteralPath $appRoot -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($null -eq $candidate) {
            throw "Portable distribution directory not found under $appRoot"
        }
        $appDir = $candidate.FullName
    }
    $zipDir = Join-Path $distRoot 'zip'
    New-Item -ItemType Directory -Force -Path $zipDir | Out-Null
    $zipPath = Join-Path $zipDir 'Shualegeti-Win-portable.zip'
    if (Test-Path -LiteralPath $zipPath) {
        Remove-Item -LiteralPath $zipPath -Force
    }
    Compress-Archive -Path (Join-Path $appDir '*') -DestinationPath $zipPath -CompressionLevel Optimal
    Write-Host "Portable zip: $zipPath"
}

if ($Msi) {
    Invoke-Gradle 'packageMsi'
    $msiDir = Join-Path $distRoot 'msi'
    $msi = Get-ChildItem -LiteralPath $msiDir -Filter '*.msi' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if ($null -eq $msi) {
        throw "MSI installer not found under $msiDir"
    }
    Write-Host "MSI installer: $($msi.FullName)"
}
