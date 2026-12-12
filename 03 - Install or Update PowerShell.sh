#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
bash "$SCRIPT_DIR/02 - Install Ubuntu 24.04.sh"

echo "== Installing/updating latest stable PowerShell =="

proot-distro login ubuntu -- bash -s <<'UBUNTU'
set -Eeuo pipefail

command -v jq >/dev/null || {
    apt-get update
    apt-get install -y jq curl ca-certificates tar
}

release_json="$(mktemp)"
work="$(mktemp -d)"
trap 'rm -f "$release_json"; rm -rf "$work"' EXIT

curl -fsSL \
    https://api.github.com/repos/PowerShell/PowerShell/releases/latest \
    -o "$release_json"

version="$(jq -r '.tag_name | ltrimstr("v")' "$release_json")"

asset_name="$(jq -r \
    '.assets[] | select(.name | test("^powershell-.*-linux-arm64\\.tar\\.gz$")) | .name' \
    "$release_json" | head -n 1)"

asset_url="$(jq -r \
    '.assets[] | select(.name | test("^powershell-.*-linux-arm64\\.tar\\.gz$")) | .browser_download_url' \
    "$release_json" | head -n 1)"

asset_digest="$(jq -r --arg n "$asset_name" \
    '.assets[] | select(.name == $n) | .digest // empty' \
    "$release_json" | head -n 1)"

hash_url="$(jq -r \
    '.assets[] | select(.name == "hashes.sha256") | .browser_download_url' \
    "$release_json" | head -n 1)"

[[ -n "$version" && -n "$asset_name" && -n "$asset_url" ]] || {
    echo "Could not locate the latest ARM64 PowerShell release."
    exit 1
}

echo "Latest stable PowerShell: $version"

curl -fL "$asset_url" -o "$work/$asset_name"

expected_hash=""

if [[ "$asset_digest" == sha256:* ]]; then
    expected_hash="${asset_digest#sha256:}"
elif [[ -n "$hash_url" ]]; then
    curl -fsSL "$hash_url" -o "$work/hashes.sha256"
    expected_hash="$(awk -v n="$asset_name" \
        '$2 == n || $2 == "*"n {print $1; exit}' \
        "$work/hashes.sha256")"
fi

[[ -n "$expected_hash" ]] || {
    echo "No usable SHA-256 checksum found. Installation cancelled."
    exit 1
}

printf '%s  %s\n' "$expected_hash" "$work/$asset_name" |
    sha256sum -c -

# Extract into a temporary directory first.
staging="$work/powershell"
mkdir -p "$staging"
tar -xzf "$work/$asset_name" -C "$staging"
chmod 755 "$staging/pwsh"

staged_version="$("$staging/pwsh" -NoLogo -NoProfile \
    -Command '$PSVersionTable.PSVersion.ToString()')"

[[ "$staged_version" == "$version" ]] || {
    echo "Archive version mismatch. Installation cancelled."
    exit 1
}

# Replace the existing installation only after verification.
install_dir="/opt/microsoft/powershell/7"
mkdir -p /opt/microsoft/powershell
rm -rf "$install_dir"
mv "$staging" "$install_dir"

ln -sfn "$install_dir/pwsh" /usr/local/bin/pwsh

installed="$(pwsh -NoLogo -NoProfile \
    -Command '$PSVersionTable.PSVersion.ToString()')"

[[ "$installed" == "$version" ]] || {
    echo "Installed version verification failed."
    exit 1
}

echo "PowerShell $installed installed successfully."
echo "SHA-256 verification passed."
UBUNTU

echo "PowerShell installation/update complete."

# Create/update the Termux pwsh launcher.
echo "== Configuring direct pwsh command =="

mkdir -p "$PREFIX/bin"

cat > "$PREFIX/bin/pwsh" <<'LAUNCHER'
#!/data/data/com.termux/files/usr/bin/bash
exec proot-distro login ubuntu -- pwsh -NoLogo "$@"
LAUNCHER

chmod 700 "$PREFIX/bin/pwsh"

echo "You can now enter PowerShell by typing: pwsh"
