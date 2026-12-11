# Upload OTPSync.apk and OTPSync-Extension.zip to Vercel Blob (otpsync-releases)
# Reads BLOB_READ_WRITE_TOKEN from gitignored .env in repository root.

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot ".env"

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

$distDir = Join-Path $repoRoot "Public Launch\In Github Now"
$files = @("OTPSync.apk", "OTPSync-Extension.zip")

foreach ($f in $files) {
    $path = Join-Path $distDir $f
    if (-not (Test-Path $path)) { throw "Missing artifact: $path" }
    Write-Host "Uploading $f to Vercel Blob..."
    vercel blob put $path --rw-token $tok --access public --allow-overwrite true --cache-control-max-age 300 --pathname $f
    if ($LASTEXITCODE -ne 0) { throw "Failed uploading $f" }
}
