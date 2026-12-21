# Builds the SivMusic Setup wizard (tools\setup, its own standalone crate)
# and copies it to dist\SivMusic-Setup-<version>.exe + .sha256.
#
# The setup exe embeds the app binary, libmpv-2.dll, the VC++ runtime DLLs,
# the companion uninstaller and the WebView2 bootstrapper at compile time,
# so all payloads must exist before running this script.
#
# Usage:
#   pwsh -File tools\build-setup.ps1
#
# Prerequisites:
#   - src-tauri\vcruntime\*.dll (extracted from a VC++ 2015-2022 x64 redistributable)
#   - target\release\sivmusic-app.exe (built via `cargo tauri build` or `cargo build --release --bin sivmusic-app`)
#   - src-tauri\libmpv-2.dll
param(
    [switch]$SkipChecksum
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root

$conf = Get-Content (Join-Path $root 'src-tauri\tauri.conf.json') -Raw | ConvertFrom-Json
$version = $conf.version
if (-not $version) { throw 'could not read version from src-tauri\tauri.conf.json' }

$payloads = @(
    'target\release\sivmusic-app.exe',
    'src-tauri\libmpv-2.dll',
    'src-tauri\vcruntime\msvcp140.dll',
    'src-tauri\vcruntime\msvcp140_1.dll',
    'src-tauri\vcruntime\vcruntime140.dll',
    'src-tauri\vcruntime\vcruntime140_1.dll'
)
foreach ($rel in $payloads) {
    $p = Join-Path $root $rel
    if (-not (Test-Path -LiteralPath $p)) {
        throw "missing setup payload: $rel (build the app and place the DLLs first)"
    }
    $len = (Get-Item -LiteralPath $p).Length
    if ($len -le 0) { throw "empty setup payload: $rel" }
    Write-Host ("  payload {0,-42} {1,12:N0} bytes" -f $rel, $len)
}

# WebView2 Evergreen bootstrapper - not committed (gitignored), downloaded on demand.
# Pin the exact bytes: the setup exe embeds this file and runs it as the installer.
$wv2Sha256 = 'aa0d34bc63ae42c4f6164c2ee6ecfdf573004a2d073234ef23394a8d8ada2577'
$wv2 = Join-Path $root 'tools\setup\assets\MicrosoftEdgeWebview2Setup.exe'
function Get-Sha256Hex([string]$path) {
    (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
}
$wv2Ok = $false
if ((Test-Path -LiteralPath $wv2) -and (Get-Item -LiteralPath $wv2).Length -ge 1000000) {
    $wv2Ok = (Get-Sha256Hex $wv2) -eq $wv2Sha256
}
if (-not $wv2Ok) {
    Write-Host '  downloading Microsoft Edge WebView2 bootstrapper...'
    New-Item -ItemType Directory -Force -Path (Split-Path $wv2 -Parent) | Out-Null
    $wv2Tmp = "$wv2.download"
    Remove-Item -LiteralPath $wv2Tmp -Force -ErrorAction SilentlyContinue
    Invoke-WebRequest -Uri 'https://go.microsoft.com/fwlink/p/?LinkId=2124703' -OutFile $wv2Tmp -MaximumRedirection 10 -UseBasicParsing
    if (-not (Test-Path -LiteralPath $wv2Tmp) -or (Get-Item -LiteralPath $wv2Tmp).Length -lt 1000000) {
        Remove-Item -LiteralPath $wv2Tmp -Force -ErrorAction SilentlyContinue
        throw 'WebView2 bootstrapper download failed'
    }
    $got = Get-Sha256Hex $wv2Tmp
    if ($got -ne $wv2Sha256) {
        Remove-Item -LiteralPath $wv2Tmp -Force -ErrorAction SilentlyContinue
        throw "WebView2 bootstrapper sha256 mismatch (got $got, expected $wv2Sha256)"
    }
    Move-Item -LiteralPath $wv2Tmp -Destination $wv2 -Force
    $wv2Ok = $true
}
if (-not $wv2Ok) { throw 'WebView2 bootstrapper verification failed' }
Write-Host ("  bootstrapper {0} bytes sha256 {1}" -f (Get-Item -LiteralPath $wv2).Length, $wv2Sha256)

# The tiny uninstall companion must exist first because sivmusic-setup embeds it.
Write-Host 'building sivmusic-uninstall...'
cargo build --release --manifest-path tools\setup\Cargo.toml --bin sivmusic-uninstall
if ($LASTEXITCODE -ne 0) { throw 'uninstall companion build failed' }
$uninst = Join-Path $root 'tools\setup\target\release\sivmusic-uninstall.exe'
if (-not (Test-Path -LiteralPath $uninst)) { throw 'sivmusic-uninstall.exe was not produced' }
Write-Host ("  sivmusic-uninstall.exe {0:N0} bytes" -f (Get-Item -LiteralPath $uninst).Length)

Write-Host 'building sivmusic-setup...'
cargo build --release --manifest-path tools\setup\Cargo.toml --bin sivmusic-setup
if ($LASTEXITCODE -ne 0) { throw 'setup build failed' }

$setup = Join-Path $root 'tools\setup\target\release\sivmusic-setup.exe'
if (-not (Test-Path -LiteralPath $setup)) { throw 'sivmusic-setup.exe was not produced' }

New-Item -ItemType Directory -Force -Path (Join-Path $root 'dist') | Out-Null
$dist = Join-Path $root "dist\SivMusic-Setup-$version.exe"
Copy-Item -LiteralPath $setup -Destination $dist -Force
$info = Get-Item -LiteralPath $dist
Write-Host ("built: {0} ({1:N0} bytes)" -f $info.FullName, $info.Length)

if (-not $SkipChecksum) {
    $hash = (Get-FileHash -LiteralPath $dist -Algorithm SHA256).Hash.ToLowerInvariant()
    $shaPath = "$dist.sha256"
    [System.IO.File]::WriteAllText($shaPath, "$hash  $($info.Name)")
    Write-Host "sha256: $hash  $($info.Name)"
}
