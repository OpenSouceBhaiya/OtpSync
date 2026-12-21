# Upload ONLY OTPSync.apk and OTPSync-Extension.zip to:
#   1) Vercel Blob (otpsync-releases, using BLOB_READ_WRITE_TOKEN from .env)
#   2) GitHub Release tag v1.0.0 on OpenSouceBhaiya/OtpSync (--clobber overwrite)
#
# Pass -RepackExtension to force a fresh zip of extension/ before uploading.

param(
    [switch]$RepackExtension,
    [switch]$SkipGitHub,
    [string]$ReleaseTag = "v1.0.0",
    [string]$GitHubRepo = "OpenSouceBhaiya/OtpSync"
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot ".env"
$distDir = Join-Path $repoRoot "Public Launch\In Github Now"

if (-not (Test-Path $envFile)) {
    throw "Missing .env file in repository root ($envFile)"
}

Get-Content $envFile | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*"?(.*?)"?\s*$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], "Process")
    }
}

$tok = $env:BLOB_READ_WRITE_TOKEN
if ([string]::IsNullOrWhiteSpace($tok)) {
    throw "BLOB_READ_WRITE_TOKEN not set in .env"
}

if ($RepackExtension) {
    $extDir = Join-Path $repoRoot "extension"
    $zipOut = Join-Path $distDir "OTPSync-Extension.zip"
    if (Test-Path $zipOut) { Remove-Item $zipOut -Force }
    Write-Host "Repacking $zipOut from $extDir..."
    Compress-Archive -Path "$extDir\*" -DestinationPath $zipOut -CompressionLevel Optimal
}

$files = @("OTPSync.apk", "OTPSync-Extension.zip")
$paths = @()

foreach ($f in $files) {
    $path = Join-Path $distDir $f
    if (-not (Test-Path $path)) { throw "Missing artifact: $path" }
    $paths += $path
    Write-Host "Uploading $f to Vercel Blob..."
    vercel blob put $path --rw-token $tok --access public --allow-overwrite true --cache-control-max-age 300 --pathname $f
    if ($LASTEXITCODE -ne 0) { throw "Failed uploading $f to Vercel Blob" }
}

if (-not $SkipGitHub) {
    $ghCmd = Get-Command gh -ErrorAction SilentlyContinue
    $ghExe = if ($ghCmd) { $ghCmd.Source } elseif (Test-Path "C:\Program Files\GitHub CLI\gh.exe") { "C:\Program Files\GitHub CLI\gh.exe" } else { $null }
    if (-not $ghExe) {
        throw "GitHub CLI (gh) not found. Install GitHub.cli or run with -SkipGitHub."
    }
    & $ghExe auth status | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "GitHub CLI is not authenticated. Run 'gh auth login' first."
    }
    Write-Host "Uploading OTPSync.apk and OTPSync-Extension.zip to GitHub Release $ReleaseTag ($GitHubRepo)..."
    & $ghExe release upload $ReleaseTag $paths --repo $GitHubRepo --clobber
    if ($LASTEXITCODE -ne 0) { throw "Failed uploading assets to GitHub Release $ReleaseTag" }
}
