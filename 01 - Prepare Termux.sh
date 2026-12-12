#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Preparing Termux =="

# Request shared-storage access only when the Termux link is not present.
if [[ ! -d "$HOME/storage/shared" ]]; then
    termux-setup-storage
fi

# Install only missing prerequisites. Avoid a full package upgrade on every run:
# it is noisy, slow, and can repeatedly trigger Termux mirror-selection warnings.
required_packages=(git curl wget proot-distro jq util-linux coreutils apksigner)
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

if ! command -v apksigner >/dev/null 2>&1; then
    echo "ERROR: apksigner installation did not complete."
    exit 1
fi

echo "Termux prerequisites are ready (including apksigner)."

