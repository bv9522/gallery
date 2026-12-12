#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Preparing Termux =="

# Request access to Android shared storage for repository and download files.
termux-setup-storage
pkg update -y && pkg upgrade -y && pkg install -y \
    git curl wget proot-distro jq util-linux coreutils apksigner

if ! command -v apksigner >/dev/null 2>&1; then
    echo "ERROR: apksigner installation did not complete."
    exit 1
fi

echo "Termux prerequisites are ready (including apksigner)."

