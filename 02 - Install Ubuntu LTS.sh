#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

echo "== Installing/checking the latest Ubuntu LTS supported by proot-distro =="

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"

# Accept the repository's canonical config/ layout and the flat layout used
# by the Termux Scripts folder. The checksum's downloaded .txt suffix is also
# accepted, but its contents must still be exactly one SHA-256 digest.
checksum_file=""
for candidate in \
    "$script_dir/config/github-cli-archive-keyring.sha256" \
    "$script_dir/github-cli-archive-keyring.sha256" \
    "$script_dir/github-cli-archive-keyring.sha256.txt"; do
    if [[ -f "$candidate" && -r "$candidate" ]]; then
        checksum_file="$candidate"
        break
    fi
done

policy_template=""
for candidate in \
    "$script_dir/config/android-mcp-trust-policy.template.json" \
    "$script_dir/android-mcp-trust-policy.template.json"; do
    if [[ -f "$candidate" && -r "$candidate" ]]; then
        policy_template="$candidate"
        break
    fi
done

[[ -n "$checksum_file" && -n "$policy_template" ]] || {
    echo "ERROR: Required config files could not be found."
    echo "Accepted checksum paths: config/github-cli-archive-keyring.sha256,"
    echo "  github-cli-archive-keyring.sha256, or github-cli-archive-keyring.sha256.txt"
    echo "Accepted policy paths: config/android-mcp-trust-policy.template.json"
    echo "  or android-mcp-trust-policy.template.json"
    exit 1
}
gh_keyring_sha256="$(tr -d '[:space:]' < "$checksum_file")"
[[ "$gh_keyring_sha256" =~ ^[A-Fa-f0-9]{64}$ ]] || {
    echo "ERROR: The GitHub CLI keyring SHA-256 config is malformed."
    exit 1
}

# Protect Ubuntu installation and APT operations from background CPU sleep.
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

if ! proot-distro list --installed 2>/dev/null | grep -qi ubuntu; then
    # Let proot-distro select its current supported Ubuntu image.
    # This avoids pinning the setup to a release number that will age.
    proot-distro install ubuntu
else
    echo "An Ubuntu environment is already installed; it will not be replaced."
fi

policy_template_json="$(< "$policy_template")"

proot-distro login ubuntu -- env GH_KEYRING_SHA256="$gh_keyring_sha256" POLICY_TEMPLATE_JSON="$policy_template_json" bash -s <<'UBUNTU'
set -Eeuo pipefail

. /etc/os-release
[[ "${ID:-}" == "ubuntu" ]] || {
    echo "Expected Ubuntu; found ${PRETTY_NAME:-unknown}."
    exit 1
}
echo "Selected Ubuntu release: ${PRETTY_NAME}"
export DEBIAN_FRONTEND=noninteractive

# Keep GitHub CLI's APT signing key current using a separately pinned digest.
gh_keyring_path="/etc/apt/keyrings/githubcli-archive-keyring.gpg"
gh_keyring_sha256="${GH_KEYRING_SHA256:?Missing pinned GitHub CLI keyring SHA-256}"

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
        if ! curl -fsSL https://cli.github.com/packages/githubcli-archive-keyring.gpg -o "$temporary_keyring"; then
            rm -f "$temporary_keyring"
            echo "ERROR: Could not download the GitHub CLI APT keyring."
            return 1
        fi
    elif command -v wget >/dev/null 2>&1; then
        if ! wget -qO "$temporary_keyring" https://cli.github.com/packages/githubcli-archive-keyring.gpg; then
            rm -f "$temporary_keyring"
            echo "ERROR: Could not download the GitHub CLI APT keyring."
            return 1
        fi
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

    if ! install -m 0644 "$temporary_keyring" "$gh_keyring_path"; then
        rm -f "$temporary_keyring"
        echo "ERROR: Could not install the verified GitHub CLI APT keyring."
        return 1
    fi
    rm -f "$temporary_keyring"
    echo "GitHub CLI APT keyring refreshed and verified."
}

# Refresh an existing GitHub CLI key before any APT update uses that source.
if [[ -f /etc/apt/sources.list.d/github-cli.list ]]; then
    refresh_gh_keyring
fi

# Install only missing Ubuntu packages. Do not run a full system upgrade here.
required_packages=(ca-certificates curl wget git jq tar gzip xz-utils apksigner)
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

# Seed a device-local trust policy once. Later runs never overwrite user edits.
policy_path="/root/.config/android-mcp/trust-policy.json"
install -d -m 0700 "$(dirname "$policy_path")"
chmod 0700 "$(dirname "$policy_path")"
if [[ -L "$policy_path" ]]; then
    echo "ERROR: The local APK trust policy must not be a symbolic link."
    exit 1
fi
if [[ ! -e "$policy_path" ]]; then
    [[ -n "${POLICY_TEMPLATE_JSON:-}" ]] || {
        echo "ERROR: The APK trust-policy template content was not passed into Ubuntu."
        exit 1
    }
    printf '%s\n' "$POLICY_TEMPLATE_JSON" | jq -e '
        .schema_version == 1 and
        .unlisted_repositories == "block" and
        (.repositories | type == "object")
    ' >/dev/null || {
        echo "ERROR: The supplied APK trust-policy template is invalid."
        exit 1
    }
    (umask 077; printf '%s\n' "$POLICY_TEMPLATE_JSON" > "$policy_path")
fi
chmod 0600 "$policy_path"
jq -e '
    .schema_version == 1 and
    .unlisted_repositories == "block" and
    (.repositories | type == "object")
' "$policy_path" >/dev/null || {
    echo "ERROR: The local APK trust policy is malformed or uses an unsupported schema."
    echo "Review: $policy_path"
    exit 1
}

# Install an available Android package-metadata reader. Script 04 prefers aapt
# and falls back to aapt2, since Ubuntu package availability varies by release.
if ! command -v aapt >/dev/null 2>&1 && ! command -v aapt2 >/dev/null 2>&1; then
    apt-get update
    if apt-cache show aapt >/dev/null 2>&1; then
        apt-get install -y aapt
    elif apt-cache show aapt2 >/dev/null 2>&1; then
        apt-get install -y aapt2
    else
        echo "ERROR: Neither aapt nor aapt2 is available from the configured Ubuntu repositories."
        exit 1
    fi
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

command -v apksigner >/dev/null || {
    echo "APK signature verification tool (apksigner) was not installed successfully."
    exit 1
}
if command -v aapt >/dev/null 2>&1; then
    echo "APK metadata reader: aapt"
elif command -v aapt2 >/dev/null 2>&1; then
    echo "APK metadata reader: aapt2"
else
    echo "APK metadata reader (aapt or aapt2) is unavailable."
    exit 1
fi

echo "Ubuntu, GitHub CLI, and APK verification tools are ready."
gh --version | head -n 1
UBUNTU

echo "Ubuntu preparation complete."
