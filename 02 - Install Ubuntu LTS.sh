#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Installing/checking the latest Ubuntu LTS supported by proot-distro =="

if ! proot-distro list --installed 2>/dev/null | grep -qi ubuntu; then
    # Let proot-distro select its current supported Ubuntu image.
    # This avoids pinning the setup to a release number that will age.
    proot-distro install ubuntu
else
    echo "An Ubuntu environment is already installed; it will not be replaced."
fi

proot-distro login ubuntu -- bash -s <<'UBUNTU'
set -Eeuo pipefail

. /etc/os-release
[[ "${ID:-}" == "ubuntu" ]] || {
    echo "Expected Ubuntu; found ${PRETTY_NAME:-unknown}."
    exit 1
}
echo "Selected Ubuntu release: ${PRETTY_NAME}"
export DEBIAN_FRONTEND=noninteractive

# Install only missing Ubuntu packages. Do not run a full system upgrade here.
required_packages=(ca-certificates curl wget git jq tar gzip xz-utils libicu-dev apksigner aapt)
missing_packages=()
for package in "${required_packages[@]}"; do
    package_status="$(dpkg-query -W -f='${db:Status-Status}' "$package" 2>/dev/null || true)"
    if [[ "$package_status" != "installed" ]]; then
        missing_packages+=("$package")
    fi
done

if (("${#missing_packages[@]}" > 0)); then
    echo "Installing missing Ubuntu packages: ${missing_packages[*]}"
    apt-get update
    apt-get install -y "${missing_packages[@]}"
else
    echo "All required Ubuntu packages are already installed; skipping package operations."
fi

# Install GitHub CLI from GitHub's official signed APT repository only when absent.
if ! command -v gh >/dev/null 2>&1; then
    install -d -m 0755 /etc/apt/keyrings
    curl -fsSL https://cli.github.com/packages/githubcli-archive-keyring.gpg \
        -o /etc/apt/keyrings/githubcli-archive-keyring.gpg
    printf '%s  %s\n' \
        '6084d5d7bd8e288441e0e94fc6275570895da18e6751f70f057485dc2d1a811b' \
        '/etc/apt/keyrings/githubcli-archive-keyring.gpg' | sha256sum -c -
    chmod go+r /etc/apt/keyrings/githubcli-archive-keyring.gpg

    architecture="$(dpkg --print-architecture)"
    echo "deb [arch=${architecture} signed-by=/etc/apt/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main" \
        > /etc/apt/sources.list.d/github-cli.list

    apt-get update
    apt-get install -y gh
else
    echo "GitHub CLI is already installed; skipping its package installation."
fi

command -v gh >/dev/null || {
    echo "GitHub CLI (gh) was not installed successfully."
    exit 1
}

command -v apksigner >/dev/null && command -v aapt >/dev/null || {
    echo "APK verification tools (apksigner and aapt) were not installed successfully."
    exit 1
}

echo "Ubuntu, GitHub CLI, and APK verification tools are ready."
gh --version | head -n 1
UBUNTU

echo "Ubuntu preparation complete."
