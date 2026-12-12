#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

repo="${1:-}"

if [[ -z "$repo" ]]; then
    read -r -p "Repository name under github.com/bv9522 to test: " repo
fi

repo="${repo%.git}"

[[ "$repo" =~ ^[A-Za-z0-9._-]+$ ]] || {
    echo "Invalid repository name."
    exit 2
}

# This runs scripts 01 through 05 automatically.
bash "$SCRIPT_DIR/05 - GitHub Repository Manager.sh" "$repo"

echo "== Running Pester tests for $repo =="

proot-distro login ubuntu -- env REPO_NAME="$repo" bash -s <<'UBUNTU'
set -Eeuo pipefail

dest="/root/GitHub/$REPO_NAME"

[[ -d "$dest/tests" ]] || {
    echo "No tests directory found at $dest/tests."
    exit 1
}

cd "$dest"

pwsh -NoLogo -NoProfile -Command '
$ErrorActionPreference = "Stop"

$pester = Get-Module Pester -ListAvailable |
    Sort-Object Version -Descending |
    Select-Object -First 1

if (-not $pester) {
    throw "Pester is not installed."
}

Import-Module Pester -RequiredVersion $pester.Version -Force

$result = Invoke-Pester -Path ./tests -PassThru

if ($result.FailedCount -gt 0) {
    exit 1
}
'
UBUNTU

