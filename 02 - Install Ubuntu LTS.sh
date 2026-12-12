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

apt-get update && apt-get upgrade -y && apt-get install -y \
    ca-certificates curl wget git jq tar gzip xz-utils libicu-dev apksigner aapt

# Install GitHub CLI from GitHub's official signed APT repository.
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

apt-get update && apt-get install -y gh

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
