#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Preparing Termux =="

# Keep long package operations alive while Android is in the background.
wake_lock_active=0
if command -v termux-wake-lock >/dev/null 2>&1; then
    if command -v timeout >/dev/null 2>&1 && timeout 3s termux-wake-lock; then
        wake_lock_active=1
        trap 'if (( ${wake_lock_active:-0} )); then termux-wake-unlock >/dev/null 2>&1 || true; fi' EXIT
    else
        echo "WARNING: termux-wake-lock did not respond within 3 seconds (or timeout is unavailable); continuing without it." >&2
    fi
else
    echo "WARNING: termux-wake-lock is unavailable; install/configure Termux:API to protect long operations." >&2
fi

# Request shared-storage access only when the Termux link is not present.
if [[ ! -d "$HOME/storage/shared" ]]; then
    command -v termux-setup-storage >/dev/null 2>&1 || {
        echo "ERROR: termux-setup-storage is unavailable."
        exit 1
    }
    termux-setup-storage
    if [[ ! -d "$HOME/storage/shared" ]]; then
        echo "ERROR: Shared storage is still unavailable."
        echo "Grant Termux storage access in Android settings, then rerun this script."
        exit 1
    fi
fi

# Ensure a mirror group or individual mirror has been selected before any
# package operation. A fresh Termux install or cleared app data needs this once.
chosen_mirrors="$PREFIX/etc/termux/chosen_mirrors"
if [[ ! -e "$chosen_mirrors" ]]; then
    echo "No Termux mirror selection found."
    echo "Choose 'Mirror group', then 'Mirrors in North America'."
    if ! command -v termux-change-repo >/dev/null 2>&1; then
        echo "ERROR: termux-change-repo is unavailable."
        echo "Update or reinstall the Termux base tools before running this script."
        exit 1
    fi
    termux-change-repo
    if [[ ! -e "$chosen_mirrors" ]]; then
        echo "ERROR: No mirror was selected. Termux setup cannot continue."
        exit 1
    fi
else
    echo "Termux mirror selection already configured; keeping the existing selection."
fi

# Install only missing prerequisites. Avoid a full package upgrade on every run.
required_packages=(git curl wget proot-distro jq util-linux coreutils termux-api)
missing_packages=()
for package in "${required_packages[@]}"; do
    package_status="$(dpkg-query -W -f='${db:Status-Status}' "$package" 2>/dev/null || true)"
    if [[ "$package_status" != "installed" ]]; then
        missing_packages+=("$package")
    fi
done

if (("${#missing_packages[@]}" > 0)); then
    echo "Installing missing Termux packages: ${missing_packages[*]}"
    pkg install -y "${missing_packages[@]}"
else
    echo "All required Termux packages are already installed; skipping package operations."
fi

echo "Termux prerequisites are ready."
