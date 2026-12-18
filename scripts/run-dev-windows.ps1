# Run SivMusic in development mode on Windows.
#
# One-time setup this script checks for:
#   1. src-tauri/libmpv-2.dll  - the pinned libmpv build (gitignored, ~117 MB)
#   2. .libmpv/mpv.lib         - an MSVC import library made from that DLL
#   3. ui/node_modules         - pnpm install
#   4. tauri CLI on PATH       - npm install -g @tauri-apps/cli@^2
#
# Usage:  powershell -ExecutionPolicy Bypass -File scripts\run-dev-windows.ps1

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$dll = Join-Path $root 'src-tauri\libmpv-2.dll'
$mpvDir = Join-Path $root '.libmpv'
$mpvLib = Join-Path $mpvDir 'mpv.lib'
$mpvUrl = 'https://github.com/SimoHypers/limusic/releases/download/deps/libmpv-2-x86_64-20260610-git-304426c.7z'
$mpvSha = 'af708edcdf6ed12ac7b2bb31b4cbeba0bf7d4eef345a715ef5de782c0ddd6671'

function Get-MsvcTool([string]$name) {
	$tool = Get-Command $name -ErrorAction SilentlyContinue
	if ($tool) { return $tool.Source }
	$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
	if (-not (Test-Path $vswhere)) { throw "$name not found: install Visual Studio Build Tools with the C++ workload." }
	$vs = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
	if (-not $vs) { throw "$name not found: install the MSVC x64 C++ tools." }
	$found = Get-ChildItem (Join-Path $vs 'VC\Tools\MSVC') -Recurse -Filter "$name.exe" -ErrorAction SilentlyContinue |
		Where-Object { $_.FullName -match 'Hostx64\\x64' } | Select-Object -First 1
	if (-not $found) { throw "$name.exe not found under $vs." }
	return $found.FullName
}

# 1. libmpv DLL
if (-not (Test-Path $dll)) {
	Write-Host "libmpv-2.dll missing - downloading the pinned build..."
	New-Item -ItemType Directory -Force -Path $mpvDir | Out-Null
	$archive = Join-Path $mpvDir 'libmpv.7z'
	curl.exe -fsSL --noproxy '*' -o $archive $mpvUrl
	if ($LASTEXITCODE -ne 0) { throw "download failed: $mpvUrl" }
	$hash = (Get-FileHash $archive -Algorithm SHA256).Hash.ToLower()
	if ($hash -ne $mpvSha) { throw "libmpv archive SHA-256 mismatch: $hash" }
	tar.exe -xf $archive -C $mpvDir
	if (-not (Test-Path (Join-Path $mpvDir 'libmpv-2.dll'))) { throw 'libmpv-2.dll not found in the archive.' }
	Copy-Item (Join-Path $mpvDir 'libmpv-2.dll') $dll -Force
}

# 2. MSVC import library
if (-not (Test-Path $mpvLib)) {
	Write-Host 'building .libmpv\mpv.lib from the DLL exports...'
	$dumpbin = Get-MsvcTool 'dumpbin'
	$lib = Get-MsvcTool 'lib'
	$names = & $dumpbin /exports $dll |
		Select-String -Pattern '^\s+\d+\s+[0-9A-Fa-f]+\s+[0-9A-Fa-f]+\s+(\w+)' |
		ForEach-Object { $_.Matches[0].Groups[1].Value }
	if ($names.Count -lt 50) { throw "parsed only $($names.Count) exports - dumpbin output changed?" }
	@('EXPORTS') + ($names | ForEach-Object { "    $_" }) | Set-Content (Join-Path $mpvDir 'mpv.def') -Encoding ascii
	& $lib /def:(Join-Path $mpvDir 'mpv.def') /name:libmpv-2.dll /out:$mpvLib /machine:x64 | Out-Null
	if (-not (Test-Path $mpvLib)) { throw 'lib.exe did not produce mpv.lib.' }
}

# 3. frontend deps
if (-not (Test-Path (Join-Path $root 'ui\node_modules'))) {
	Push-Location (Join-Path $root 'ui')
	try { pnpm install --frozen-lockfile } finally { Pop-Location }
}

# 4. CLI
if (-not (Get-Command tauri -ErrorAction SilentlyContinue)) {
	throw 'tauri CLI not found: run  npm install -g @tauri-apps/cli@^2'
}

# The Rust player crate links `mpv`, which lives in .libmpv as mpv.lib.
# CARGO_ENCODED_RUSTFLAGS, not RUSTFLAGS: the repo path can contain spaces, and
# RUSTFLAGS is split on whitespace. \x1f is cargo's argument separator.
$env:CARGO_ENCODED_RUSTFLAGS = "-L$([char]0x1F)native=$mpvDir"
Write-Host "CARGO_ENCODED_RUSTFLAGS=$env:CARGO_ENCODED_RUSTFLAGS"
tauri dev
