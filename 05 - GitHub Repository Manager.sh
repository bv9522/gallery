#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
bash "$SCRIPT_DIR/04 - Install or Update Pester.sh"

repo="${1:-}"

if [[ -z "$repo" ]]; then
    read -r -p "Repository name under github.com/bv9522: " repo
fi

repo="${repo%.git}"

[[ "$repo" =~ ^[A-Za-z0-9._-]+$ ]] || {
    echo "Invalid repository name."
    exit 2
}

echo "== Managing bv9522/$repo =="

proot-distro login ubuntu -- env REPO_NAME="$repo" bash -s <<'UBUNTU'
set -Eeuo pipefail

repo="$REPO_NAME"
owner="bv9522"
api="https://api.github.com/repos/$owner/$repo"
remote="https://github.com/$owner/$repo.git"
dest="/root/GitHub/$repo"

tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

# Find the branch with the newest tip-commit timestamp.
page=1
best_branch=""
best_date=""

while :; do
    status="$(curl -sS -w '%{http_code}' -o "$tmp" \
        "$api/branches?per_page=100&page=$page")"

    if [[ "$status" != "200" ]]; then
        echo "GitHub API returned HTTP $status."
        echo "Check the repository name, visibility, or API rate limit."
        cat "$tmp"
        exit 1
    fi

    count="$(jq 'length' "$tmp")"
    (( count > 0 )) || break

    while IFS=$'\t' read -r branch date; do
        [[ -n "$branch" && -n "$date" ]] || continue

        if [[ -z "$best_date" || "$date" > "$best_date" ]]; then
            best_branch="$branch"
            best_date="$date"
        fi
    done < <(
        jq -r '.[] |
        [.name, (.commit.commit.committer.date //
                 .commit.commit.author.date // "")] | @tsv' "$tmp"
    )

    (( count < 100 )) && break
    page=$((page + 1))
done

[[ -n "$best_branch" ]] || {
    echo "No branches found."
    exit 1
}

echo "Selected branch: $best_branch"
echo "Tip commit timestamp: $best_date"

mkdir -p /root/GitHub

if [[ ! -d "$dest/.git" ]]; then
    git clone --single-branch --branch "$best_branch" "$remote" "$dest"
else
    git -C "$dest" remote set-url origin "$remote"

    if [[ -n "$(git -C "$dest" status --porcelain)" ]]; then
        echo "Local changes detected."
        echo "Refusing to switch branches or pull over local changes."
        echo "Commit or stash your changes, then retry."
        exit 1
    fi

    git -C "$dest" fetch --prune origin

    if git -C "$dest" show-ref --verify --quiet \
        "refs/heads/$best_branch"; then
        git -C "$dest" switch "$best_branch"
    else
        git -C "$dest" switch --track \
            -c "$best_branch" "origin/$best_branch"
    fi

    git -C "$dest" pull --ff-only origin "$best_branch"
fi

echo
echo "Repository: $dest"
echo "Checked-out branch: $(git -C "$dest" branch --show-current)"
git -C "$dest" log -1 --format='Latest commit: %h %cI %s'
UBUNTU

