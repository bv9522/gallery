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

proot-distro login ubuntu -- env REPOSITORY="$repo" bash -s <<'UBUNTU'
set -Eeuo pipefail

repo="$REPOSITORY"

command -v gh >/dev/null && command -v git >/dev/null && command -v jq >/dev/null || {
    echo "GitHub CLI, Git, and jq are required in Ubuntu."
    exit 1
}
gh auth status >/dev/null 2>&1 || {
    echo "GitHub CLI is not authenticated in Ubuntu."
    echo "Run: proot-distro login ubuntu -- gh auth login --web"
    exit 1
}
gh auth setup-git

repo_info="$(gh repo view "$repo" --json nameWithOwner)" || {
    echo "Repository is inaccessible: $repo"
    exit 1
}
repo="$(jq -r '.nameWithOwner' <<< "$repo_info")"
owner="${repo%%/*}"
name="${repo##*/}"
if [[ "$owner" == "bv9522" ]]; then
    dest="/root/GitHub/$name"
    artifact_repo_path="$name"
else
    dest="/root/GitHub/$owner/$name"
    artifact_repo_path="$owner/$name"
fi

[[ -d "$dest/.git" ]] || {
    echo "Local repository checkout not found: $dest"
    echo "Run the repository manager first, then retry."
    exit 1
}

# Verify that this checkout belongs to the repository selected above.
current_remote="$(git -C "$dest" remote get-url origin)"
normalized_remote="${current_remote%.git}"
normalized_remote="${normalized_remote#https://}"
normalized_remote="${normalized_remote#http://}"
normalized_remote="${normalized_remote#ssh://git@}"
normalized_remote="${normalized_remote#git@}"
normalized_remote="${normalized_remote/:/\/}"
[[ "$normalized_remote" == "github.com/$repo" ]] || {
    echo "The local origin does not match the selected repository:"
    echo "  $current_remote"
    exit 1
}

branch="$(git -C "$dest" branch --show-current)"
[[ -n "$branch" ]] || {
    echo "The local checkout is in a detached-HEAD state."
    echo "Check out a branch with the repository manager first."
    exit 1
}

if [[ -n "$(git -C "$dest" status --porcelain)" ]]; then
    echo "Local uncommitted changes detected at $dest."
    echo "GitHub Actions can only build committed content from GitHub."
    echo "Commit and push the intended changes, then synchronize the repository before dispatch."
    exit 1
fi

local_sha="$(git -C "$dest" rev-parse HEAD)"
remote_sha="$(git -C "$dest" ls-remote --exit-code --heads origin "refs/heads/$branch" | awk 'NR == 1 {print $1}')"
[[ -n "$remote_sha" && "$local_sha" == "$remote_sha" ]] || {
    echo "The local branch does not match the current GitHub branch: $branch"
    echo "Run the repository manager to synchronize it before dispatch."
    exit 1
}

echo "Repository: $repo"
echo "Source branch: $branch"
echo

workflow_output="$(gh workflow list --repo "$repo" --all --limit 100 --json name,path,state \
    --jq '.[] | select(.state == "active") | [.name, .path] | @tsv')" || {
    echo "ERROR: Could not retrieve GitHub Actions workflows for $repo."
    exit 1
}
workflows=()
if [[ -n "$workflow_output" ]]; then
    mapfile -t workflows <<< "$workflow_output"
fi

(("${#workflows[@]}" > 0)) || {
    echo "No active GitHub Actions workflows were found in $repo."
    echo "A workflow YAML file must exist under .github/workflows/ on the repository's default branch."
    exit 1
}

echo "Available workflows:"
for i in "${!workflows[@]}"; do
    IFS=$'\t' read -r workflow_name workflow_path <<< "${workflows[$i]}"
    printf '  %d) %s [%s]\n' "$((i + 1))" "$workflow_name" "$workflow_path"
done

read -r -p "Select workflow number: " selection </dev/tty
[[ "$selection" =~ ^[0-9]+$ ]] && ((selection >= 1 && selection <= ${#workflows[@]})) || {
    echo "Invalid workflow selection."
    exit 2
}

IFS=$'\t' read -r workflow_name workflow_path <<< "${workflows[$((selection - 1))]}"
workflow_file="${workflow_path##*/}"

echo
echo "Selected: $workflow_name"
echo "Workflow: $workflow_path"
echo "Branch:   $branch"
echo
echo "1) Dispatch workflow"
echo "2) List recent runs"
echo "3) View a run's details and failed logs"
echo "4) Download a run's artifacts"
read -r -p "Action: " action </dev/tty

case "$action" in
    1)
        echo "You are about to dispatch:"
        echo "  Repository: $repo"
        echo "  Workflow:   $workflow_name"
        echo "  Branch:     $branch"
        read -r -p "Type DISPATCH to confirm: " confirmation </dev/tty
        [[ "$confirmation" == "DISPATCH" ]] || {
            echo "Dispatch cancelled."
            exit 0
        }
        gh workflow run "$workflow_file" --repo "$repo" --ref "$branch"
        echo
        echo "Workflow dispatched. Recent runs:"
        gh run list --repo "$repo" --workflow "$workflow_file" --branch "$branch" --limit 5
        echo
        echo "Use this script again and choose option 2 or 3 to monitor the run."
        ;;
    2)
        echo "Recent workflow runs (one run per block):"
        echo
        gh run list --repo "$repo" --workflow "$workflow_file" --branch "$branch" --limit 20 \
            --json databaseId,status,conclusion,displayTitle,headBranch,event,createdAt \
            --jq '.[] |
                (if .conclusion == "success" then "SUCCESS"
                 elif .conclusion == "failure" then "FAILURE"
                 elif .status == "in_progress" then "RUNNING"
                 elif .status == "queued" then "QUEUED"
                 else ((.conclusion // .status // "unknown") | ascii_upcase) end) as $result |
                "[\($result)] \(.displayTitle)\n  Run ID: \(.databaseId)\n  Branch: \(.headBranch) | Event: \(.event)\n  Created: \(.createdAt)\n"'
        ;;
    3)
        read -r -p "Run ID to inspect: " run_id </dev/tty
        [[ "$run_id" =~ ^[0-9]+$ ]] || { echo "Invalid run ID."; exit 2; }

        run_json="$(gh run view "$run_id" --repo "$repo" --json databaseId,status,conclusion,displayTitle,event,headBranch,headSha,createdAt,updatedAt,url,jobs)"
        echo
        echo "RUN SUMMARY"
        jq -r '
            "Title:      \(.displayTitle)",
            "Result:     \(.conclusion // .status)",
            "Run ID:     \(.databaseId)",
            "Branch:     \(.headBranch)",
            "Event:      \(.event)",
            "Commit:     \(.headSha)",
            "Created:    \(.createdAt)",
            "Updated:    \(.updatedAt)",
            "GitHub URL: \(.url)"
        ' <<< "$run_json"

        echo
        echo "JOBS"
        jq -r '.jobs[]? | "  [\(.conclusion // .status)] \(.name) | Check run: \(.databaseId)"' <<< "$run_json"

        echo
        echo "ANNOTATIONS"
        check_runs="$(gh api --paginate "repos/$repo/commits/$(jq -r '.headSha' <<< "$run_json")/check-runs" \
            --jq '.check_runs[] | [.id, .name] | @tsv')"
        if [[ -z "$check_runs" ]]; then
            echo "  No check-run annotations are available."
        else
            while IFS=$'\t' read -r check_run_id check_name; do
                [[ -n "$check_run_id" ]] || continue
                annotations="$(gh api --paginate "repos/$repo/check-runs/$check_run_id/annotations" \
                    --jq '.[] | "[\(.annotation_level | ascii_upcase)] \(.title // "Annotation")\n  \(.message // "")\n  File: \(.path // "not specified") | Lines: \(.start_line // "?")-\(.end_line // "?")\n"' 2>/dev/null || true)"
                if [[ -n "$annotations" ]]; then
                    echo "  $check_name:"
                    printf '%s\n' "$annotations"
                fi
            done <<< "$check_runs"
        fi
        echo
        read -r -p "Show failed job logs? [y/N] " show_logs </dev/tty
        if [[ "$show_logs" =~ ^[Yy]$ ]]; then
            gh run view "$run_id" --repo "$repo" --log-failed
        fi
        ;;
    4)
        echo "Recent workflow runs (one run per block):"
        echo
        gh run list --repo "$repo" --workflow "$workflow_file" --branch "$branch" --limit 20 \
            --json databaseId,status,conclusion,displayTitle,headBranch,event,createdAt \
            --jq '.[] |
                (if .conclusion == "success" then "SUCCESS"
                 elif .conclusion == "failure" then "FAILURE"
                 elif .status == "in_progress" then "RUNNING"
                 elif .status == "queued" then "QUEUED"
                 else ((.conclusion // .status // "unknown") | ascii_upcase) end) as $result |
                "[\($result)] \(.displayTitle)\n  Run ID: \(.databaseId)\n  Branch: \(.headBranch) | Event: \(.event)\n  Created: \(.createdAt)\n"'
        read -r -p "Run ID to download: " run_id </dev/tty
        [[ "$run_id" =~ ^[0-9]+$ ]] || { echo "Invalid run ID."; exit 2; }

        # Never download artifacts from a failed run or a different workflow/repository/branch.
        run_result="$(gh run view "$run_id" --repo "$repo" --json status,conclusion)"
        if ! jq -e '.status == "completed" and .conclusion == "success"' >/dev/null <<< "$run_result"; then
            echo "Refusing to download artifacts: the selected run is not completed successfully."
            jq -r '"Run status: \(.status) | Conclusion: \(.conclusion // "none")"' <<< "$run_result"
            exit 1
        fi

        run_metadata="$(gh api "repos/$repo/actions/runs/$run_id" --jq '{path, head_branch, head_sha, head_repository: .head_repository.full_name}')"
        if ! jq -e --arg path "$workflow_path" --arg branch "$branch" --arg repo "$repo" '
            .path == $path and
            .head_branch == $branch and
            ((.head_repository // "") | ascii_downcase) == ($repo | ascii_downcase)
        ' >/dev/null <<< "$run_metadata"; then
            echo "Refusing to download artifacts: the run does not belong to the selected workflow, repository, and branch."
            jq -r '"Workflow: \(.path)\nRepository: \(.head_repository // "unknown")\nBranch: \(.head_branch // "unknown")\nCommit: \(.head_sha // "unknown")"' <<< "$run_metadata"
            exit 1
        fi

        echo "Verified run provenance:"
        jq -r '"  Workflow: \(.path)\n  Repository: \(.head_repository)\n  Branch: \(.head_branch)\n  Commit: \(.head_sha)"' <<< "$run_metadata"

        artifact_root="/root/GitHub-artifacts/$artifact_repo_path"
        mkdir -p "$artifact_root"
        artifact_dir="$(mktemp -d "$artifact_root/$run_id.XXXXXX")"
        gh run download "$run_id" --repo "$repo" --dir "$artifact_dir"
        echo "Artifacts downloaded to: $artifact_dir"

        # Also expose APKs in Android shared Downloads for easy access from Samsung Files.
        mapfile -d '' -t apk_files < <(find "$artifact_dir" -type f -iname '*.apk' -print0)

        # Gallery artifacts must match the repository-pinned update signing certificate.
        if [[ "$repo" == "bv9522/gallery" && "$workflow_path" == ".github/workflows/build_android.yaml" ]]; then
            # Script 02 installs these tools in Ubuntu. Keep this action read-only:
            # artifact verification must not trigger package installation or upgrades.
            command -v apksigner >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu apksigner is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }
            command -v aapt >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu aapt is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }

            expected_certificate="AD74215CFA10F3C8D9D99BCA96512D52EB26ABB83A379C7E479E3AF26D0853E4"
            if (("${#apk_files[@]}" != 2)); then
                echo "ERROR: Expected exactly two Gallery APKs (debug and release); found ${#apk_files[@]}."
                exit 1
            fi

            for expected_name in app-shizuku-debug.apk app-shizuku-release.apk; do
                found=0
                for apk in "${apk_files[@]}"; do
                    if [[ "${apk##*/}" == "$expected_name" ]]; then found=1; break; fi
                done
                if ((found == 0)); then
                    echo "ERROR: Required APK is missing: $expected_name"
                    exit 1
                fi
            done

            echo "Verifying Gallery APK signatures against the trusted certificate..."
            for apk in "${apk_files[@]}"; do
                if ! signer_output="$(apksigner verify --print-certs "$apk" 2>&1)"; then
                    echo "ERROR: APK signature verification failed: ${apk##*/}"
                    printf '%s\n' "$signer_output"
                    exit 1
                fi
                mapfile -t signer_digests < <(printf '%s\n' "$signer_output" | awk -F': ' '/certificate SHA-256 digest:/ { gsub(/:/, "", $NF); print toupper($NF) }')
                if (("${#signer_digests[@]}" != 1)) || [[ "${signer_digests[0]:-}" != "$expected_certificate" ]]; then
                    echo "ERROR: Trusted signing-certificate mismatch: ${apk##*/}"
                    printf 'Expected: %s\n' "$expected_certificate"
                    printf 'Found:    %s\n' "${signer_digests[*]:-no SHA-256 signer digest found}"
                    exit 1
                fi
                echo "PASS: ${apk##*/} — signature valid; trusted SHA-256 certificate matches."

                package_output="$(aapt dump badging "$apk" 2>&1)" || {
                    echo "ERROR: Could not read Android package metadata: ${apk##*/}"
                    printf '%s\n' "$package_output"
                    exit 1
                }
                mapfile -t package_ids < <(printf '%s\n' "$package_output" | awk -F"'" '/^package: name=/ { print $2 }')
                if (("${#package_ids[@]}" != 1)) || [[ "${package_ids[0]:-}" != "com.google.aiedge.gallery.shizuku" ]]; then
                    echo "ERROR: Unexpected or unreadable Android package ID: ${apk##*/}"
                    printf 'Expected: %s\n' "com.google.aiedge.gallery.shizuku"
                    printf 'Found:    %s\n' "${package_ids[*]:-no package ID found}"
                    exit 1
                fi
                echo "PASS: ${apk##*/} — package ID matches com.google.aiedge.gallery.shizuku."
            done
            echo "Both Gallery APKs passed signing verification."
        fi

        if [[ "$repo" == "bv9522/gallery" && "$workflow_path" != ".github/workflows/build_android.yaml" && "${#apk_files[@]}" -gt 0 ]]; then
            echo "WARNING: This is not the trusted Gallery Android build workflow."
            echo "APK files were not copied to Downloads because they were not verified."
            echo "The downloaded artifacts remain available at: $artifact_dir"
            exit 0
        fi

        if (("${#apk_files[@]}" == 0)); then
            echo "No APK files were included in this run's artifacts."
        else
            android_apk_dir="/storage/emulated/0/Download/Android-MCP/$artifact_repo_path/$run_id"
            if mkdir -p "$android_apk_dir"; then
                copied_apks=0
                for apk in "${apk_files[@]}"; do
                    relative_path="${apk#${artifact_dir}/}"
                    target_dir="$android_apk_dir/$(dirname "$relative_path")"
                    if mkdir -p "$target_dir" && cp -f -- "$apk" "$target_dir/"; then
                        echo "APK copied to Android Downloads: $target_dir/"
                        ((copied_apks += 1))
                    else
                        echo "WARNING: Could not copy APK to Android Downloads: $apk"
                    fi
                done
                echo "APK files copied to Android Downloads: $copied_apks/${#apk_files[@]}"
            else
                echo "WARNING: Android shared Downloads is unavailable or not writable."
                echo "The original artifacts remain available at: $artifact_dir"
            fi
        fi

        if [[ "$repo" == "bv9522/gallery" && "$workflow_path" == ".github/workflows/build_android.yaml" ]]; then
            echo "Both Gallery APKs passed signature and package-ID verification."
            echo "No APK was installed; installation remains a separate manual step."
        fi
        ;;
    *)
        echo "Invalid action."
        exit 2
        ;;
esac
UBUNTU
