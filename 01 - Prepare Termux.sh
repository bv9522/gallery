#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Preparing Termux =="
pkg update -y && pkg upgrade -y && pkg install -y \
    git curl wget proot-distro jq util-linux coreutils

echo "Termux prerequisites are ready."
