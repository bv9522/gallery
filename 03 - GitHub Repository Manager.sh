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

echo "== GitHub Repository Manager: $repo =="

proot-distro login ubuntu -- env REPOSITORY="$repo" bash -s <<'UBUNTU'
set -Eeuo pipefail
export LC_ALL=C
repo="$REPOSITORY"

for tool in gh git jq; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "Required tool is missing in Ubuntu: $tool"
        echo "Run the Dev Studio preparation scripts, then retry."
        exit 1
    }
done

gh auth status >/dev/null 2>&1 || {
    echo "GitHub CLI is not authenticated in Ubuntu."
    echo "Run: proot-distro login ubuntu -- gh auth login --web"
    exit 1
}
gh auth setup-git

repo_info="$(gh repo view "$repo" --json nameWithOwner,url,visibility)" || {
    echo "Repository is inaccessible: $repo"
    echo "Check its name, visibility, and GitHub permissions."
    exit 1
}
repo="$(jq -r '.nameWithOwner' <<< "$repo_info")"
owner="${repo%%/*}"
name="${repo##*/}"
if [[ "$owner" == "bv9522" ]]; then
    dest="/root/GitHub/$name"
else
    dest="/root/GitHub/$owner/$name"
fi

mkdir -p "$(dirname "$dest")"
if [[ ! -e "$dest" ]]; then
    echo "No local checkout found. Cloning the repository's default branch..."
    git clone "https://github.com/$repo.git" "$dest"
elif [[ ! -d "$dest/.git" ]]; then
    echo "Destination exists but is not a Git repository: $dest"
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
    echo "The checkout origin does not match the selected repository:"
    echo "  $current_remote"
    echo "Expected: https://github.com/$repo.git"
    exit 1
}

g() { git -C "$dest" "$@"; }

# Normalize narrow/single-branch clones so every GitHub branch is discoverable.
ensure_all_remote_branches() {
    local desired='+refs/heads/*:refs/remotes/origin/*'
    local configured
    configured="$(g config --get-all remote.origin.fetch || true)"
    if [[ "$configured" != "$desired" ]]; then
        echo "Configuring origin to fetch all GitHub branches..."
        g config --unset-all remote.origin.fetch || true
        g config --add remote.origin.fetch "$desired"
    fi
}

fetch_all_remote_branches() {
    ensure_all_remote_branches
    g fetch --prune origin
}

# Repair existing single-branch clones and normalize newly created clones.
ensure_all_remote_branches

pause() { read -r -p "Press Enter to continue..." _ </dev/tty; }
dirty() { [[ -n "$(g status --porcelain)" ]]; }
confirm() {
    local prompt="$1" answer
    read -r -p "$prompt [y/N] " answer </dev/tty
    [[ "$answer" =~ ^[Yy]$ ]]
}
current_branch() { g branch --show-current; }

sync_current_branch() {
    local branch upstream remote_ref
    if dirty; then
        echo "STOP: Uncommitted changes exist. Commit or stash them before syncing."
        g status --short
        return 0
    fi
    branch="$(current_branch)"
    if [[ -z "$branch" ]]; then
        echo "This checkout is in detached-HEAD state. Switch to a branch first."
        return 0
    fi
    echo "Fetching GitHub updates..."
    fetch_all_remote_branches
    remote_ref="refs/remotes/origin/$branch"
    if ! g show-ref --verify --quiet "$remote_ref"; then
        echo "No origin/$branch branch exists yet."
        if confirm "Publish this local branch to GitHub and set its upstream?"; then
            g push -u origin "$branch"
        fi
        return
    fi
    upstream="$(g rev-parse --abbrev-ref --symbolic-full-name '@{upstream}' 2>/dev/null || true)"
    if [[ "$upstream" != "origin/$branch" ]]; then
        g branch --set-upstream-to="origin/$branch" "$branch"
    fi
    if g merge-base --is-ancestor HEAD "$remote_ref"; then
        if g rev-parse --verify -q "$remote_ref" >/dev/null; then
            if [[ "$(g rev-parse HEAD)" == "$(g rev-parse "$remote_ref")" ]]; then
                echo "Already up to date: $branch"
            else
                g merge --ff-only "$remote_ref"
                echo "Fast-forwarded $branch to GitHub."
            fi
        fi
    elif g merge-base --is-ancestor "$remote_ref" HEAD; then
        echo "Local branch is ahead of GitHub. No changes were pushed."
        echo "Use Publish when you're ready to review and push your commits."
    else
        echo "BRANCH DIVERGENCE: local and GitHub both contain unique commits."
        echo "No merge, reset, rebase, or overwrite was attempted."
        echo "Resolve the divergence manually, then retry."
        return 0
    fi
}

show_branches() {
    echo
    echo "Local branches:"
    g branch --format='  %(HEAD) %(refname:short) %(upstream:short)'
    echo
    echo "GitHub branches:"
    g branch -r --format='  %(refname:short)' | sed '/origin\/HEAD ->/d'
}

choose_remote_branch() {
    local -a branches=()
    local i choice
    mapfile -t branches < <(g branch -r --format='%(refname:short)' | sed -n 's#^origin/##p' | grep -v '^HEAD$' | sort -u)
    if (("${#branches[@]}" == 0)); then
        echo "No remote branches found. Fetch first." >&2
        return 1
    fi
    echo "Available GitHub branches:" >&2
    for i in "${!branches[@]}"; do printf '  %d) %s\n' "$((i + 1))" "${branches[$i]}" >&2; done
    read -r -p "Branch number (0 to cancel): " choice </dev/tty
    [[ "$choice" =~ ^[0-9]+$ ]] && (( choice >= 0 && choice <= ${#branches[@]} )) || {
        echo "Invalid selection." >&2; return 1;
    }
    (( choice == 0 )) && return 1
    printf '%s' "${branches[$((choice - 1))]}"
}

branch_manager() {
    local action branch new_branch
    echo
    echo "BRANCH MANAGER"
    echo "1) List branches"
    echo "2) Switch to a GitHub branch"
    echo "3) Create a new branch from the current branch"
    echo "4) Return"
    read -r -p "Choose: " action </dev/tty
    case "$action" in
        1) fetch_all_remote_branches; show_branches ;;
        2)
            if dirty; then echo "Commit or stash local changes before switching."; return 0; fi
            fetch_all_remote_branches
            branch="$(choose_remote_branch)" || return 0
            if g show-ref --verify --quiet "refs/heads/$branch"; then
                if ! g merge-base --is-ancestor "refs/heads/$branch" "origin/$branch" &&
                   ! g merge-base --is-ancestor "origin/$branch" "refs/heads/$branch"; then
                    echo "That local branch and GitHub branch have diverged."
                    echo "Refusing to switch into a conflicting local branch."
                    return 0
                fi
                g switch "$branch"
                g branch --set-upstream-to="origin/$branch" "$branch"
            else
                g switch --track -c "$branch" "origin/$branch"
            fi
            echo "Now on branch: $(current_branch)"
            g status --short --branch
            ;;
        3)
            if [[ -z "$(current_branch)" ]]; then echo "Detached HEAD; cannot create branch safely."; return 0; fi
            if dirty; then echo "Commit or stash local changes before creating a branch."; return 0; fi
            read -r -p "New branch name: " new_branch </dev/tty
            [[ "$new_branch" =~ ^[A-Za-z0-9._/-]+$ && "$new_branch" != -* ]] || {
                echo "Invalid branch name."; return 0;
            }
            g check-ref-format --branch "$new_branch" >/dev/null || { echo "Invalid branch name."; return 0; }
            if g show-ref --verify --quiet "refs/heads/$new_branch"; then
                echo "That local branch already exists."; return 0
            fi
            g switch -c "$new_branch"
            echo "Created and switched to $new_branch."
            ;;
        4) return 0 ;;
        *) echo "Invalid selection." ;;
    esac
}

inspect_repo() {
    echo
    echo "REPOSITORY STATUS"
    echo "Path:   $dest"
    echo "Branch: $(current_branch)"
    g status --short --branch
    echo
    echo "Changed files:"
    g status --short
    echo
    if ! dirty; then
        echo "Working tree is clean."
        return
    fi
    echo "1) Show unstaged diff"
    echo "2) Show staged diff"
    echo "3) Show both"
    echo "4) Return"
    local choice
    read -r -p "Diff view: " choice </dev/tty
    case "$choice" in
        1) g diff -- ;;
        2) g diff --cached -- ;;
        3) g diff --; g diff --cached -- ;;
        4) return ;;
        *) echo "Invalid selection." ;;
    esac
}

publish_changes() {
    local branch answer commit_message
    local -a changed=() selected=()
    branch="$(current_branch)"
    [[ -n "$branch" ]] || { echo "Detached HEAD. Switch to a branch before publishing."; return 0; }

    mapfile -d '' -t changed < <(g ls-files --modified --deleted --others --exclude-standard -z)
    if (("${#changed[@]}" == 0)); then
        echo "No unstaged files to add. Checking for already-staged changes..."
    else
        echo "Files available to stage:"
        local i
        for i in "${!changed[@]}"; do printf '  %d) %s\n' "$((i + 1))" "${changed[$i]}"; done
        echo "Enter comma-separated numbers (A = all listed, 0 = stage none)."
        read -r -p "Files to stage: " answer </dev/tty
        if [[ "$answer" =~ ^[Aa]$ ]]; then
            selected=("${changed[@]}")
        elif [[ "$answer" != "0" && -n "$answer" ]]; then
            IFS=',' read -r -a picks <<< "$answer"
            for pick in "${picks[@]}"; do
                pick="${pick//[[:space:]]/}"
                [[ "$pick" =~ ^[0-9]+$ ]] && (( pick >= 1 && pick <= ${#changed[@]} )) || {
                    echo "Invalid file selection; nothing staged."; return 0;
                }
                selected+=("${changed[$((pick - 1))]}")
            done
        fi
        if (("${#selected[@]}" > 0)); then
            g add -- "${selected[@]}"
        fi
    fi

    if ! g diff --cached --quiet; then
        echo
        echo "STAGED CHANGE REVIEW"
        g diff --cached --stat
        echo
        g diff --cached --no-ext-diff --
        echo
        confirm "Commit exactly these staged changes?" || { echo "Commit cancelled."; return 0; }
        read -r -p "Commit message: " commit_message </dev/tty
        [[ -n "$commit_message" ]] || { echo "Commit message cannot be empty."; return 0; }
        g commit -m "$commit_message"
    else
        echo "No staged changes to commit."
    fi

    if [[ -z "$(g status --porcelain)" ]]; then
        echo "Working tree is clean."
    else
        echo "Unstaged changes remain; they will not be included in the push."
        g status --short
    fi

    echo
    echo "Checking GitHub before pushing..."
    fetch_all_remote_branches
    if g show-ref --verify --quiet "refs/remotes/origin/$branch"; then
        if ! g merge-base --is-ancestor "origin/$branch" HEAD; then
            echo "PUSH BLOCKED: GitHub has commits not contained in this local branch."
            echo "Sync/reconcile first. No force-push will ever be issued by this script."
            return 0
        fi
    fi
    if g rev-parse --verify -q '@{upstream}' >/dev/null; then
        if [[ "$(g rev-parse HEAD)" == "$(g rev-parse '@{upstream}')" ]]; then
            echo "Nothing new to push."
            return 0
        fi
    fi
    confirm "Push branch '$branch' to GitHub now?" || { echo "Push cancelled."; return 0; }
    g push -u origin "$branch"
    echo "Published branch: $branch"
}

repository_info() {
    echo
    echo "REPOSITORY INFORMATION"
    echo "Repository: $repo"
    echo "Visibility: $(jq -r '.visibility' <<< "$repo_info")"
    echo "URL:        $(jq -r '.url' <<< "$repo_info")"
    echo "Local path: $dest"
    echo "Branch:     $(current_branch)"
    echo "Commit:     $(g log -1 --format='%h %cI %s')"
    echo "Origin:     $(g remote get-url origin)"
    echo
    g status --short --branch
    echo
    if g rev-parse --verify -q '@{upstream}' >/dev/null; then
        g rev-list --left-right --count HEAD...'@{upstream}' | awk '{printf "Ahead of upstream: %s\nBehind upstream: %s\n", $1, $2}'
    else
        echo "Upstream: not configured"
    fi
}

while true; do
    echo
    echo "========================================"
    echo " GITHUB REPOSITORY MANAGER"
    echo " $repo"
    echo " Local branch: $(current_branch)"
    echo "========================================"
    echo "1) Clone / Sync current branch"
    echo "2) Inspect repository and diffs"
    echo "3) Publish reviewed changes"
    echo "4) Branch Manager"
    echo "5) Repository Info"
    echo "0) Exit"
    read -r -p "Select an action: " action </dev/tty
    case "$action" in
        1) sync_current_branch ;;
        2) inspect_repo ;;
        3) publish_changes ;;
        4) branch_manager ;;
        5) repository_info ;;
        0) echo "Exiting Repository Manager."; exit 0 ;;
        *) echo "Invalid selection. Choose 0-5." ;;
    esac
    pause
done
UBUNTU
