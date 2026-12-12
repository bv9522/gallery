#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Installing/updating Pester in existing PowerShell environment =="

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
