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

# Keep GitHub CLI's APT signing key current. GitHub rotated its Linux
# repository key in 2026; refresh an existing keyring before any APT update.
gh_keyring_path="/etc/apt/keyrings/githubcli-archive-keyring.gpg"
gh_keyring_sha256="6084d5d7bd8e288441e0e94fc6275570895da18e6751f70f057485dc2d1a811b"

refresh_gh_keyring() {
    local temporary_keyring
    install -d -m 0755 /etc/apt/keyrings

    if [[ -f "$gh_keyring_path" ]] && \
        printf '%s  %s\n' "$gh_keyring_sha256" "$gh_keyring_path" | sha256sum -c - >/dev/null 2>&1; then
        echo "GitHub CLI APT keyring is already current."
        return 0
    fi

    temporary_keyring="$(mktemp)"
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL https://cli.github.com/packages/githubcli-archive-keyring.gpg -o "$temporary_keyring"
    elif command -v wget >/dev/null 2>&1; then
        wget -qO "$temporary_keyring" https://cli.github.com/packages/githubcli-archive-keyring.gpg
    else
        rm -f "$temporary_keyring"
        echo "ERROR: curl or wget is required to refresh the GitHub CLI APT keyring."
        return 1
    fi

    if ! printf '%s  %s\n' "$gh_keyring_sha256" "$temporary_keyring" | sha256sum -c -; then
        rm -f "$temporary_keyring"
        echo "ERROR: Downloaded GitHub CLI APT keyring failed its SHA-256 check."
        return 1
    fi

    install -m 0644 "$temporary_keyring" "$gh_keyring_path"
    rm -f "$temporary_keyring"
    echo "GitHub CLI APT keyring refreshed and verified."
}

# Refresh an existing GitHub CLI key before any APT update uses that source.
if [[ -f /etc/apt/sources.list.d/github-cli.list ]]; then
    refresh_gh_keyring
fi

# Install only missing Ubuntu packages. Do not run a full system upgrade here.
required_packages=(ca-certificates curl wget git jq tar gzip xz-utils apksigner aapt)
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
    refresh_gh_keyring

    architecture="$(dpkg --print-architecture)"
    echo "deb [arch=${architecture} signed-by=${gh_keyring_path}] https://cli.github.com/packages stable main" \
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
