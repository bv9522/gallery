#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
bash "$SCRIPT_DIR/01 - Prepare Termux.sh"

echo "== Installing/checking Ubuntu 24.04 =="

if ! proot-distro list --installed 2>/dev/null | grep -qi ubuntu; then
    proot-distro install ubuntu:24.04
else
    echo "Ubuntu is already installed."
fi

proot-distro login ubuntu -- bash -s <<'UBUNTU'
set -Eeuo pipefail

. /etc/os-release

if [[ "${VERSION_ID:-}" != "24.04" ]]; then
    echo "Expected Ubuntu 24.04; found ${PRETTY_NAME:-unknown}."
    exit 1
fi

export DEBIAN_FRONTEND=noninteractive

apt-get update
apt-get upgrade -y
apt-get install -y \
    ca-certificates curl wget git jq \
    tar gzip xz-utils \
    libicu74 libstdc++6 libssl3 zlib1g

echo "Ubuntu 24.04 prerequisites are ready."
UBUNTU

echo "Ubuntu preparation complete."
