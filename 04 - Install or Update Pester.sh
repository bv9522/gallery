#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
bash "$SCRIPT_DIR/03 - Install or Update PowerShell.sh"

echo "== Installing/updating latest Pester =="

proot-distro login ubuntu -- pwsh -NoLogo -NoProfile -Command '
$ErrorActionPreference = "Stop"

$latest = (Find-Module -Name Pester -Repository PSGallery).Version

Write-Host "Latest Pester on PSGallery: $latest"

Install-Module -Name Pester `
    -Repository PSGallery `
    -Scope CurrentUser `
    -Force `
    -AllowClobber

$installed = Get-Module -Name Pester -ListAvailable |
    Sort-Object Version -Descending |
    Select-Object -First 1

if (-not $installed -or $installed.Version -lt $latest) {
    throw "Pester installation did not reach the latest published version."
}

Write-Host "Pester $($installed.Version) installed."
'

echo "Pester installation/update complete."
