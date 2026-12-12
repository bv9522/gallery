#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Installing/checking Ubuntu 24.04 =="

if ! proot-distro list --installed 2>/dev/null | grep -qi ubuntu; then
    proot-distro install ubuntu:24.04
else
    echo "Ubuntu is already installed."
fi

proot-distro login ubuntu -- bash -s <<'UBUNTU'
set -Eeuo pipefail

. /etc/os-release
[[ "${VERSION_ID:-}" == "24.04" ]] || {
    echo "Expected Ubuntu 24.04; found ${PRETTY_NAME:-unknown}."
    exit 1
}

export DEBIAN_FRONTEND=noninteractive
apt-get update && apt-get upgrade -y && apt-get install -y \
    ca-certificates curl wget git jq gh \
    tar gzip xz-utils

command -v gh >/dev/null || {
    echo "GitHub CLI (gh) was not installed from the Ubuntu package sources."
    echo "Install it using GitHub's official Linux installation instructions."
    exit 1
}

echo "Ubuntu 24.04 and GitHub CLI are ready."
gh --version | head -n 1
UBUNTU

echo "Ubuntu preparation complete."
