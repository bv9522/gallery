#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

repo="${1:-}"
if [[ -z "$repo" ]]; then
    read -r -p "Repository (default owner bv9522; owner/repo also accepted): " repo
fi

repo="${repo%.git}"
[[ "$repo" == */* ]] || repo="bv9522/$repo"

[[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || {
    echo "Invalid repository. Use owner/repository."
    exit 2
}

echo "== Managing $repo =="

proot-distro login ubuntu -- env REPOSITORY="$repo" bash -s <<'UBUNTU'
set -Eeuo pipefail

repo="$REPOSITORY"
export LC_ALL=C

command -v gh >/dev/null && command -v git >/dev/null && command -v jq >/dev/null || {
    echo "Git, jq, and GitHub CLI are required. Run the preparation scripts first."
    exit 1
}

gh auth status >/dev/null 2>&1 || {
    echo "GitHub CLI is not authenticated in Ubuntu."
    echo "Run: proot-distro login ubuntu -- gh auth login --web"
    exit 1
}
gh auth setup-git

repo_info="$(gh repo view "$repo" --json nameWithOwner,url,visibility)" || {
    echo "Repository is inaccessible: $repo"
    echo "Check its name, visibility, and your GitHub account permissions."
    exit 1
}
repo="$(jq -r '.nameWithOwner' <<< "$repo_info")"
owner="${repo%%/*}"
name="${repo##*/}"
if [[ "$owner" == "bv9522" ]]; then
    # Preserve the existing default-owner checkout path.
    dest="/root/GitHub/$name"
else
    # Keep repositories with identical names from different owners separate.
    dest="/root/GitHub/$owner/$name"
fi

echo "Finding the branch with the newest tip commit..."
echo "Reading branch names and tip SHAs..."

# The branches endpoint returns each tip SHA, but does not include the
# nested commit metadata/date. Fetch each SHA from the commits endpoint.
branch_rows="$(gh api --paginate "repos/$repo/branches?per_page=100" \
    --jq '.[] | [.name, .commit.sha] | @tsv')"

best_branch=""
best_date=""
best_epoch=-1

while IFS=$'\t' read -r branch sha; do
    [[ -n "$branch" && -n "$sha" ]] || continue

    date_iso="$(gh api "repos/$repo/commits/$sha" \
        --jq '.commit.committer.date // .commit.author.date // empty')"

    [[ -n "$date_iso" ]] || {
        echo "WARNING: No readable commit date for branch: $branch" >&2
        continue
    }

    if ! tip_epoch="$(date -u -d "$date_iso" +%s 2>/dev/null)"; then
        echo "WARNING: Could not parse the tip-commit date for branch: $branch" >&2
        continue
    fi

    # Compare actual Unix timestamps. Use C-locale branch ordering as a
    # deterministic tie-breaker when two branches have the same timestamp.
    if (( tip_epoch > best_epoch )) || \
        { (( tip_epoch == best_epoch )) && [[ -z "$best_branch" || "$branch" < "$best_branch" ]]; }; then
        best_branch="$branch"
        best_date="$date_iso"
        best_epoch="$tip_epoch"
    fi
done <<< "$branch_rows"

[[ -n "$best_branch" ]] || {
    echo "No branches with readable tip-commit dates were returned."
    exit 1
}

echo "Selected branch: $best_branch"
echo "Tip commit date: $best_date (Unix: $best_epoch)"

mkdir -p "$(dirname "$dest")"

if [[ ! -e "$dest" ]]; then
    git clone --single-branch --branch "$best_branch" "https://github.com/$repo.git" "$dest"
elif [[ ! -d "$dest/.git" ]]; then
    echo "Destination exists but is not a Git repository: $dest"
    exit 1
else
    if [[ -n "$(git -C "$dest" status --porcelain)" ]]; then
        echo "Local changes detected at $dest."
        echo "Refusing to switch branches or pull over local changes."
        echo "Commit, stash, or otherwise resolve them before retrying."
        exit 1
    fi

    current_remote="$(git -C "$dest" remote get-url origin)"
    normalized_remote="${current_remote%.git}"
    normalized_remote="${normalized_remote#https://}"
    normalized_remote="${normalized_remote#http://}"
    normalized_remote="${normalized_remote#ssh://git@}"
    normalized_remote="${normalized_remote#git@}"
    normalized_remote="${normalized_remote/:/\/}"

    [[ "$normalized_remote" == "github.com/$repo" ]] || {
        echo "The existing origin does not match $repo:"
        echo "  $current_remote"
        echo "Refusing to change the remote automatically."
        exit 1
    }

    git -C "$dest" fetch --prune origin

    if git -C "$dest" show-ref --verify --quiet "refs/heads/$best_branch"; then
        git -C "$dest" switch "$best_branch"
    else
        git -C "$dest" switch --track -c "$best_branch" "origin/$best_branch"
    fi

    if ! git -C "$dest" merge-base --is-ancestor HEAD "origin/$best_branch"; then
        echo "Local branch contains commits not present on origin/$best_branch."
        echo "Refusing to reset or overwrite local commits."
        exit 1
    fi

    git -C "$dest" merge --ff-only "origin/$best_branch"
fi

echo
echo "Repository: $dest"
echo "Checked-out branch: $(git -C "$dest" branch --show-current)"
git -C "$dest" log -1 --format='Latest commit: %h %cI %s'
UBUNTU
