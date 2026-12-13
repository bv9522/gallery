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

if (("${#workflows[@]}" == 1)); then
    selection=1
    IFS=$'\t' read -r workflow_name workflow_path <<< "${workflows[0]}"
    echo "Workflow: $workflow_name (only available workflow)"
else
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
fi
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
        # Restrict annotations to check runs belonging to this workflow run's jobs.
        check_runs="$(jq -r '.jobs[]? | [.databaseId, .name] | @tsv' <<< "$run_json")"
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

        run_result="$(gh run view "$run_id" --repo "$repo" --json status,conclusion)"
        run_status="$(jq -r '.status' <<< "$run_result")"
        run_conclusion="$(jq -r '.conclusion // "none"' <<< "$run_result")"
        if [[ "$run_status" != "completed" ]]; then
            echo "Refusing to download artifacts: the selected run has not completed."
            echo "Run status: $run_status | Conclusion: $run_conclusion"
            exit 1
        fi
        if [[ "$run_conclusion" != "success" && "$run_conclusion" != "failure" ]]; then
            echo "Refusing to download artifacts for this run conclusion: $run_conclusion"
            exit 1
        fi

        run_metadata="$(gh api "repos/$repo/actions/runs/$run_id" --jq '{path, head_branch, head_sha, head_repository: .head_repository.full_name, name, run_number, event}')"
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

        # Fetch all artifact pages once. --slurp makes the paginated response
        # one JSON array, avoiding concatenated per-page JSON on larger runs.
        artifacts_json="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run_id/artifacts")"

        artifact_root="/root/GitHub-artifacts/$artifact_repo_path"
        mkdir -p "$artifact_root"
        artifact_dir="$(mktemp -d "$artifact_root/$run_id.XXXXXX")"

        if [[ "$run_conclusion" == "failure" ]]; then
            echo
            echo "The workflow failed. Only troubleshooting artifacts will be collected; executable and APK artifacts will not be downloaded."
            mapfile -t diagnostic_artifacts < <(jq -r --arg run_id "$run_id" '
                .[] | .artifacts[]?
                | select(.expired == false)
                | .name
                | select(test("^[A-Za-z0-9._-]+-ci-diagnostics-" + $run_id + "$"))
            ' <<< "$artifacts_json")
            if (("${#diagnostic_artifacts[@]}" == 0)); then
                echo "No unexpired CI diagnostics artifacts matching the generic '*-ci-diagnostics-<run-id>' convention were found."
                echo "Run logs remain available through GitHub Actions."
                exit 1
            fi

            command -v python3 >/dev/null 2>&1 || {
                echo "Python 3 is required to assemble the diagnostics ZIP."
                exit 1
            }

            diagnostics_dir="$artifact_dir/diagnostics"
            mkdir -p "$diagnostics_dir"
            downloaded=0
            for artifact_name in "${diagnostic_artifacts[@]}"; do
                echo "Downloading troubleshooting artifact: $artifact_name"
                target_dir="$diagnostics_dir/$artifact_name"
                mkdir -p "$target_dir"
                gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$target_dir"
                ((++downloaded))
            done

            {
                echo "Repository: $repo"
                echo "Branch: $(jq -r '.head_branch' <<< "$run_metadata")"
                echo "Commit SHA: $(jq -r '.head_sha' <<< "$run_metadata")"
                echo "Workflow: $(jq -r '.name' <<< "$run_metadata")"
                echo "Workflow path: $(jq -r '.path' <<< "$run_metadata")"
                echo "Run ID: $run_id"
                echo "Run number: $(jq -r '.run_number' <<< "$run_metadata")"
                echo "Event: $(jq -r '.event' <<< "$run_metadata")"
                echo "Status: $run_status"
                echo "Conclusion: $run_conclusion"
                echo "Diagnostics artifacts: $downloaded"
            } > "$diagnostics_dir/run-info.txt"

            zip_file="$artifact_dir/${name}-${run_id}-diagnostics.zip"
            python3 - "$diagnostics_dir" "$zip_file" <<'PYZIP'
import os
import sys
import zipfile

source, destination = sys.argv[1:3]
with zipfile.ZipFile(destination, "w", compression=zipfile.ZIP_DEFLATED) as archive:
    for root, _, files in os.walk(source):
        for filename in sorted(files):
            path = os.path.join(root, filename)
            archive.write(path, os.path.relpath(path, source))
PYZIP

            downloads_dir="/storage/emulated/0/Download/Android-MCP/Diagnostics/$artifact_repo_path/$run_id"
            mkdir -p "$downloads_dir"
            cp -f -- "$zip_file" "$downloads_dir/"
            echo
            echo "Troubleshooting ZIP created and copied to Android Downloads:"
            echo "  $downloads_dir/${zip_file##*/}"
            echo "Original diagnostic files remain at: $diagnostics_dir"
            echo "No APK or Windows executable was downloaded."
            exit 0
        fi

        # On successful runs, download only explicitly named APK deliverables.
        # This keeps successful non-Android workflows from downloading diagnostics or executables.
        mapfile -t apk_artifacts < <(jq -r '
            .[] | .artifacts[]?
            | select(.expired == false)
            | .name
            | select(test("apk"; "i"))
        ' <<< "$artifacts_json")
        if (("${#apk_artifacts[@]}" == 0)); then
            echo "The workflow succeeded and published no APK artifacts."
            echo "No successful-run artifacts were downloaded."
            exit 0
        fi

        for artifact_name in "${apk_artifacts[@]}"; do
            echo "Downloading APK artifact: $artifact_name"
            gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$artifact_dir"
        done
        echo "APK artifacts downloaded to: $artifact_dir"

        # Also expose APKs in Android shared Downloads for easy access from Samsung Files.
        mapfile -d '' -t apk_files < <(find "$artifact_dir" -type f -iname '*.apk' -print0)

        # APKs are copied to Android Downloads only when an exact repository and
        # workflow entry exists in the device-local trust policy. Unknown
        # repositories and workflows fail closed; downloaded originals remain.
        apk_verified=0
        if (( "${#apk_files[@]}" > 0 )); then
            policy_file="/root/.config/android-mcp/trust-policy.json"
            if [[ ! -r "$policy_file" || -L "$policy_file" ]] || ! jq -e '
                .schema_version == 1 and
                .unlisted_repositories == "block" and
                (.repositories | type == "object")
            ' "$policy_file" >/dev/null 2>&1; then
                echo "ERROR: Local APK trust policy is missing, unreadable, or invalid."
                echo "Expected a valid policy at: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            repo_policy_matches="$(jq -c --arg repo "$repo" '
    [.repositories | to_entries[]
     | select((.key | ascii_downcase) == ($repo | ascii_downcase))]
' "$policy_file")"
            repo_policy_match_count="$(jq 'length' <<< "$repo_policy_matches")"
            if (( repo_policy_match_count > 1 )); then
                echo "ERROR: Duplicate case-insensitive repository policy keys were found for: $repo"
                echo "Remove the duplicate entries from: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            if (( repo_policy_match_count == 0 )); then
                echo "BLOCKED: Repository is not listed in the local APK trust policy: $repo"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            repo_policy="$(jq -c '.[0].value' <<< "$repo_policy_matches")"

            workflow_policy="$(jq -c --arg workflow "$workflow_path" '.workflows[$workflow] // empty' <<< "$repo_policy")"
            if [[ -z "$workflow_policy" ]]; then
                echo "BLOCKED: Workflow is not trusted for repository $repo:"
                echo "  $workflow_path"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            package_id="$(jq -r '.package_id // empty' <<< "$workflow_policy")"
            if [[ -z "$package_id" ]] || ! jq -e '.variants | type == "object" and length > 0' <<< "$workflow_policy" >/dev/null; then
                echo "ERROR: The trusted workflow policy has no package ID or variant rules."
                exit 1
            fi

            command -v apksigner >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu apksigner is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }
            aapt_tool="$(command -v aapt || command -v aapt2 || true)"
            [[ -n "$aapt_tool" ]] || {
                echo "ERROR: Neither aapt nor aapt2 is available. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }

            mapfile -t policy_variants < <(jq -r '.variants | keys[]' <<< "$workflow_policy")
            echo "Verifying every APK against the local repository/workflow/variant policy..."
            for apk in "${apk_files[@]}"; do
                relative_path="${apk#"$artifact_dir"/}"
                case "$relative_path" in
                    ""|/*|../*|*/../*)
                        echo "ERROR: APK has an unsafe or invalid artifact-relative path: $relative_path"
                        exit 1
                        ;;
                esac

                matching_variants=()
                relative_path_lower="${relative_path,,}"
                filename_lower="${relative_path_lower##*/}"
                filename_stem="${filename_lower%.*}"
                IFS='/' read -r -a path_parts <<< "$relative_path_lower"
                IFS='._-' read -r -a filename_tokens <<< "$filename_stem"
                for variant_name in "${policy_variants[@]}"; do
                    path_segment="$(jq -r --arg variant "$variant_name" '.variants[$variant].path_segment // empty' <<< "$workflow_policy")"
                    [[ "$path_segment" =~ ^[A-Za-z0-9._-]+$ ]] || {
                        echo "ERROR: Invalid path_segment in trust policy for variant: $variant_name"
                        exit 1
                    }
                    path_segment_lower="${path_segment,,}"
                    variant_match=0
                    for path_part in "${path_parts[@]}"; do
                        if [[ "$path_part" == "$path_segment_lower" ]]; then
                            variant_match=1
                            break
                        fi
                    done
                    if (( variant_match == 0 )); then
                        for filename_token in "${filename_tokens[@]}"; do
                            if [[ "$filename_token" == "$path_segment_lower" ]]; then
                                variant_match=1
                                break
                            fi
                        done
                    fi
                    if (( variant_match == 1 )); then
                        matching_variants+=("$variant_name")
                    fi
                done

                if (( "${#matching_variants[@]}" != 1 )); then
                    echo "ERROR: Could not uniquely classify APK build variant from its artifact path:"
                    echo "  $relative_path"
                    echo "Matching policy variants: ${matching_variants[*]:-none}"
                    exit 1
                fi
                variant="${matching_variants[0]}"

                mapfile -t allowed_digests < <(jq -r --arg variant "$variant" '.variants[$variant].signer_sha256[]?' <<< "$workflow_policy" | tr -d ':' | tr '[:lower:]' '[:upper:]')
                if (( "${#allowed_digests[@]}" == 0 )); then
                    echo "ERROR: No trusted signer fingerprints are configured for variant: $variant"
                    exit 1
                fi
                for allowed_digest in "${allowed_digests[@]}"; do
                    [[ "$allowed_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed trusted signer fingerprint in policy for variant: $variant"
                        exit 1
                    }
                done

                if ! signer_output="$(apksigner verify --print-certs "$apk" 2>&1)"; then
                    echo "ERROR: APK signature verification failed: $relative_path"
                    printf '%s\n' "$signer_output"
                    exit 1
                fi
                mapfile -t signer_digests < <(printf '%s\n' "$signer_output" | awk -F': ' '/certificate SHA-256 digest:/ { gsub(/:/, "", $NF); print toupper($NF) }')
                if (( "${#signer_digests[@]}" == 0 )); then
                    echo "ERROR: No signer SHA-256 digest was reported for: $relative_path"
                    exit 1
                fi
                for signer_digest in "${signer_digests[@]}"; do
                    [[ "$signer_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed signer fingerprint reported for: $relative_path"
                        exit 1
                    }
                    trusted=0
                    for allowed_digest in "${allowed_digests[@]}"; do
                        if [[ "$signer_digest" == "$allowed_digest" ]]; then trusted=1; break; fi
                    done
                    if (( trusted == 0 )); then
                        echo "ERROR: APK signer is not trusted for variant $variant: $relative_path"
                        printf 'Found: %s\n' "$signer_digest"
                        exit 1
                    fi
                done

                if ! package_output="$("$aapt_tool" dump badging "$apk" 2>&1)"; then
                    echo "ERROR: Could not read Android package metadata: $relative_path"
                    printf '%s\n' "$package_output"
                    exit 1
                fi
                mapfile -t package_ids < <(printf '%s\n' "$package_output" | awk -F"'" '/^package: name=/ { print $2 }')
                if (( "${#package_ids[@]}" != 1 )) || [[ "${package_ids[0]:-}" != "$package_id" ]]; then
                    echo "ERROR: Unexpected or unreadable Android package ID: $relative_path"
                    printf 'Expected: %s\n' "$package_id"
                    printf 'Found:    %s\n' "${package_ids[*]:-no package ID found}"
                    exit 1
                fi

                echo "PASS: $relative_path — variant=$variant, signature trusted, package=$package_id"
            done

            apk_verified=1
            echo "All ${#apk_files[@]} APK(s) passed signature, variant, and package-ID verification."
        fi

        if (("${#apk_files[@]}" == 0)); then
            echo "No APK files were included in this run's artifacts."
        else
            android_apk_dir="/storage/emulated/0/Download/Android-MCP/$artifact_repo_path/$run_id"
            if mkdir -p "$android_apk_dir"; then
                copied_apks=0
                for apk in "${apk_files[@]}"; do
                    relative_path="${apk#"$artifact_dir"/}"
                    target_dir="$android_apk_dir/$(dirname "$relative_path")"
                    if mkdir -p "$target_dir" && cp -f -- "$apk" "$target_dir/"; then
                        echo "APK copied to Android Downloads: $target_dir/"
                        ((++copied_apks))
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

        if (( apk_verified == 1 )); then
            echo "All APKs were verified before copying."
            echo "No APK was installed; installation remains a separate manual step."
        fi
        ;;
    *)
        echo "Invalid action."
        exit 2
        ;;
esac
UBUNTU
\t'*} (only available workflow)"
else
    echo "Available workflows:"
    for i in "${!workflows[@]}"; do
        IFS=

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
        # Restrict annotations to check runs belonging to this workflow run's jobs.
        check_runs="$(jq -r '.jobs[]? | [.databaseId, .name] | @tsv' <<< "$run_json")"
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

        run_result="$(gh run view "$run_id" --repo "$repo" --json status,conclusion)"
        run_status="$(jq -r '.status' <<< "$run_result")"
        run_conclusion="$(jq -r '.conclusion // "none"' <<< "$run_result")"
        if [[ "$run_status" != "completed" ]]; then
            echo "Refusing to download artifacts: the selected run has not completed."
            echo "Run status: $run_status | Conclusion: $run_conclusion"
            exit 1
        fi
        if [[ "$run_conclusion" != "success" && "$run_conclusion" != "failure" ]]; then
            echo "Refusing to download artifacts for this run conclusion: $run_conclusion"
            exit 1
        fi

        run_metadata="$(gh api "repos/$repo/actions/runs/$run_id" --jq '{path, head_branch, head_sha, head_repository: .head_repository.full_name, name, run_number, event}')"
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

        # Fetch all artifact pages once. --slurp makes the paginated response
        # one JSON array, avoiding concatenated per-page JSON on larger runs.
        artifacts_json="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run_id/artifacts")"

        artifact_root="/root/GitHub-artifacts/$artifact_repo_path"
        mkdir -p "$artifact_root"
        artifact_dir="$(mktemp -d "$artifact_root/$run_id.XXXXXX")"

        if [[ "$run_conclusion" == "failure" ]]; then
            echo
            echo "The workflow failed. Only troubleshooting artifacts will be collected; executable and APK artifacts will not be downloaded."
            mapfile -t diagnostic_artifacts < <(jq -r --arg run_id "$run_id" '
                .[] | .artifacts[]?
                | select(.expired == false)
                | .name
                | select(test("^[A-Za-z0-9._-]+-ci-diagnostics-" + $run_id + "$"))
            ' <<< "$artifacts_json")
            if (("${#diagnostic_artifacts[@]}" == 0)); then
                echo "No unexpired CI diagnostics artifacts matching the generic '*-ci-diagnostics-<run-id>' convention were found."
                echo "Run logs remain available through GitHub Actions."
                exit 1
            fi

            command -v python3 >/dev/null 2>&1 || {
                echo "Python 3 is required to assemble the diagnostics ZIP."
                exit 1
            }

            diagnostics_dir="$artifact_dir/diagnostics"
            mkdir -p "$diagnostics_dir"
            downloaded=0
            for artifact_name in "${diagnostic_artifacts[@]}"; do
                echo "Downloading troubleshooting artifact: $artifact_name"
                target_dir="$diagnostics_dir/$artifact_name"
                mkdir -p "$target_dir"
                gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$target_dir"
                ((++downloaded))
            done

            {
                echo "Repository: $repo"
                echo "Branch: $(jq -r '.head_branch' <<< "$run_metadata")"
                echo "Commit SHA: $(jq -r '.head_sha' <<< "$run_metadata")"
                echo "Workflow: $(jq -r '.name' <<< "$run_metadata")"
                echo "Workflow path: $(jq -r '.path' <<< "$run_metadata")"
                echo "Run ID: $run_id"
                echo "Run number: $(jq -r '.run_number' <<< "$run_metadata")"
                echo "Event: $(jq -r '.event' <<< "$run_metadata")"
                echo "Status: $run_status"
                echo "Conclusion: $run_conclusion"
                echo "Diagnostics artifacts: $downloaded"
            } > "$diagnostics_dir/run-info.txt"

            zip_file="$artifact_dir/${name}-${run_id}-diagnostics.zip"
            python3 - "$diagnostics_dir" "$zip_file" <<'PYZIP'
import os
import sys
import zipfile

source, destination = sys.argv[1:3]
with zipfile.ZipFile(destination, "w", compression=zipfile.ZIP_DEFLATED) as archive:
    for root, _, files in os.walk(source):
        for filename in sorted(files):
            path = os.path.join(root, filename)
            archive.write(path, os.path.relpath(path, source))
PYZIP

            downloads_dir="/storage/emulated/0/Download/Android-MCP/Diagnostics/$artifact_repo_path/$run_id"
            mkdir -p "$downloads_dir"
            cp -f -- "$zip_file" "$downloads_dir/"
            echo
            echo "Troubleshooting ZIP created and copied to Android Downloads:"
            echo "  $downloads_dir/${zip_file##*/}"
            echo "Original diagnostic files remain at: $diagnostics_dir"
            echo "No APK or Windows executable was downloaded."
            exit 0
        fi

        # On successful runs, download only explicitly named APK deliverables.
        # This keeps successful non-Android workflows from downloading diagnostics or executables.
        mapfile -t apk_artifacts < <(jq -r '
            .[] | .artifacts[]?
            | select(.expired == false)
            | .name
            | select(test("apk"; "i"))
        ' <<< "$artifacts_json")
        if (("${#apk_artifacts[@]}" == 0)); then
            echo "The workflow succeeded and published no APK artifacts."
            echo "No successful-run artifacts were downloaded."
            exit 0
        fi

        for artifact_name in "${apk_artifacts[@]}"; do
            echo "Downloading APK artifact: $artifact_name"
            gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$artifact_dir"
        done
        echo "APK artifacts downloaded to: $artifact_dir"

        # Also expose APKs in Android shared Downloads for easy access from Samsung Files.
        mapfile -d '' -t apk_files < <(find "$artifact_dir" -type f -iname '*.apk' -print0)

        # APKs are copied to Android Downloads only when an exact repository and
        # workflow entry exists in the device-local trust policy. Unknown
        # repositories and workflows fail closed; downloaded originals remain.
        apk_verified=0
        if (( "${#apk_files[@]}" > 0 )); then
            policy_file="/root/.config/android-mcp/trust-policy.json"
            if [[ ! -r "$policy_file" || -L "$policy_file" ]] || ! jq -e '
                .schema_version == 1 and
                .unlisted_repositories == "block" and
                (.repositories | type == "object")
            ' "$policy_file" >/dev/null 2>&1; then
                echo "ERROR: Local APK trust policy is missing, unreadable, or invalid."
                echo "Expected a valid policy at: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            repo_policy_matches="$(jq -c --arg repo "$repo" '
    [.repositories | to_entries[]
     | select((.key | ascii_downcase) == ($repo | ascii_downcase))]
' "$policy_file")"
            repo_policy_match_count="$(jq 'length' <<< "$repo_policy_matches")"
            if (( repo_policy_match_count > 1 )); then
                echo "ERROR: Duplicate case-insensitive repository policy keys were found for: $repo"
                echo "Remove the duplicate entries from: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            if (( repo_policy_match_count == 0 )); then
                echo "BLOCKED: Repository is not listed in the local APK trust policy: $repo"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            repo_policy="$(jq -c '.[0].value' <<< "$repo_policy_matches")"

            workflow_policy="$(jq -c --arg workflow "$workflow_path" '.workflows[$workflow] // empty' <<< "$repo_policy")"
            if [[ -z "$workflow_policy" ]]; then
                echo "BLOCKED: Workflow is not trusted for repository $repo:"
                echo "  $workflow_path"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            package_id="$(jq -r '.package_id // empty' <<< "$workflow_policy")"
            if [[ -z "$package_id" ]] || ! jq -e '.variants | type == "object" and length > 0' <<< "$workflow_policy" >/dev/null; then
                echo "ERROR: The trusted workflow policy has no package ID or variant rules."
                exit 1
            fi

            command -v apksigner >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu apksigner is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }
            aapt_tool="$(command -v aapt || command -v aapt2 || true)"
            [[ -n "$aapt_tool" ]] || {
                echo "ERROR: Neither aapt nor aapt2 is available. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }

            mapfile -t policy_variants < <(jq -r '.variants | keys[]' <<< "$workflow_policy")
            echo "Verifying every APK against the local repository/workflow/variant policy..."
            for apk in "${apk_files[@]}"; do
                relative_path="${apk#"$artifact_dir"/}"
                case "$relative_path" in
                    ""|/*|../*|*/../*)
                        echo "ERROR: APK has an unsafe or invalid artifact-relative path: $relative_path"
                        exit 1
                        ;;
                esac

                matching_variants=()
                relative_path_lower="${relative_path,,}"
                filename_lower="${relative_path_lower##*/}"
                filename_stem="${filename_lower%.*}"
                IFS='/' read -r -a path_parts <<< "$relative_path_lower"
                IFS='._-' read -r -a filename_tokens <<< "$filename_stem"
                for variant_name in "${policy_variants[@]}"; do
                    path_segment="$(jq -r --arg variant "$variant_name" '.variants[$variant].path_segment // empty' <<< "$workflow_policy")"
                    [[ "$path_segment" =~ ^[A-Za-z0-9._-]+$ ]] || {
                        echo "ERROR: Invalid path_segment in trust policy for variant: $variant_name"
                        exit 1
                    }
                    path_segment_lower="${path_segment,,}"
                    variant_match=0
                    for path_part in "${path_parts[@]}"; do
                        if [[ "$path_part" == "$path_segment_lower" ]]; then
                            variant_match=1
                            break
                        fi
                    done
                    if (( variant_match == 0 )); then
                        for filename_token in "${filename_tokens[@]}"; do
                            if [[ "$filename_token" == "$path_segment_lower" ]]; then
                                variant_match=1
                                break
                            fi
                        done
                    fi
                    if (( variant_match == 1 )); then
                        matching_variants+=("$variant_name")
                    fi
                done

                if (( "${#matching_variants[@]}" != 1 )); then
                    echo "ERROR: Could not uniquely classify APK build variant from its artifact path:"
                    echo "  $relative_path"
                    echo "Matching policy variants: ${matching_variants[*]:-none}"
                    exit 1
                fi
                variant="${matching_variants[0]}"

                mapfile -t allowed_digests < <(jq -r --arg variant "$variant" '.variants[$variant].signer_sha256[]?' <<< "$workflow_policy" | tr -d ':' | tr '[:lower:]' '[:upper:]')
                if (( "${#allowed_digests[@]}" == 0 )); then
                    echo "ERROR: No trusted signer fingerprints are configured for variant: $variant"
                    exit 1
                fi
                for allowed_digest in "${allowed_digests[@]}"; do
                    [[ "$allowed_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed trusted signer fingerprint in policy for variant: $variant"
                        exit 1
                    }
                done

                if ! signer_output="$(apksigner verify --print-certs "$apk" 2>&1)"; then
                    echo "ERROR: APK signature verification failed: $relative_path"
                    printf '%s\n' "$signer_output"
                    exit 1
                fi
                mapfile -t signer_digests < <(printf '%s\n' "$signer_output" | awk -F': ' '/certificate SHA-256 digest:/ { gsub(/:/, "", $NF); print toupper($NF) }')
                if (( "${#signer_digests[@]}" == 0 )); then
                    echo "ERROR: No signer SHA-256 digest was reported for: $relative_path"
                    exit 1
                fi
                for signer_digest in "${signer_digests[@]}"; do
                    [[ "$signer_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed signer fingerprint reported for: $relative_path"
                        exit 1
                    }
                    trusted=0
                    for allowed_digest in "${allowed_digests[@]}"; do
                        if [[ "$signer_digest" == "$allowed_digest" ]]; then trusted=1; break; fi
                    done
                    if (( trusted == 0 )); then
                        echo "ERROR: APK signer is not trusted for variant $variant: $relative_path"
                        printf 'Found: %s\n' "$signer_digest"
                        exit 1
                    fi
                done

                if ! package_output="$("$aapt_tool" dump badging "$apk" 2>&1)"; then
                    echo "ERROR: Could not read Android package metadata: $relative_path"
                    printf '%s\n' "$package_output"
                    exit 1
                fi
                mapfile -t package_ids < <(printf '%s\n' "$package_output" | awk -F"'" '/^package: name=/ { print $2 }')
                if (( "${#package_ids[@]}" != 1 )) || [[ "${package_ids[0]:-}" != "$package_id" ]]; then
                    echo "ERROR: Unexpected or unreadable Android package ID: $relative_path"
                    printf 'Expected: %s\n' "$package_id"
                    printf 'Found:    %s\n' "${package_ids[*]:-no package ID found}"
                    exit 1
                fi

                echo "PASS: $relative_path — variant=$variant, signature trusted, package=$package_id"
            done

            apk_verified=1
            echo "All ${#apk_files[@]} APK(s) passed signature, variant, and package-ID verification."
        fi

        if (("${#apk_files[@]}" == 0)); then
            echo "No APK files were included in this run's artifacts."
        else
            android_apk_dir="/storage/emulated/0/Download/Android-MCP/$artifact_repo_path/$run_id"
            if mkdir -p "$android_apk_dir"; then
                copied_apks=0
                for apk in "${apk_files[@]}"; do
                    relative_path="${apk#"$artifact_dir"/}"
                    target_dir="$android_apk_dir/$(dirname "$relative_path")"
                    if mkdir -p "$target_dir" && cp -f -- "$apk" "$target_dir/"; then
                        echo "APK copied to Android Downloads: $target_dir/"
                        ((++copied_apks))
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

        if (( apk_verified == 1 )); then
            echo "All APKs were verified before copying."
            echo "No APK was installed; installation remains a separate manual step."
        fi
        ;;
    *)
        echo "Invalid action."
        exit 2
        ;;
esac
UBUNTU
\t' read -r workflow_name workflow_path <<< "${workflows[$i]}"
        printf '  %d) %s [%s]\n' "$((i + 1))" "$workflow_name" "$workflow_path"
    done

    read -r -p "Select workflow number: " selection </dev/tty
    [[ "$selection" =~ ^[0-9]+$ ]] && ((selection >= 1 && selection <= ${#workflows[@]})) || {
        echo "Invalid workflow selection."
        exit 2
    }
fi

IFS=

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
        # Restrict annotations to check runs belonging to this workflow run's jobs.
        check_runs="$(jq -r '.jobs[]? | [.databaseId, .name] | @tsv' <<< "$run_json")"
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

        run_result="$(gh run view "$run_id" --repo "$repo" --json status,conclusion)"
        run_status="$(jq -r '.status' <<< "$run_result")"
        run_conclusion="$(jq -r '.conclusion // "none"' <<< "$run_result")"
        if [[ "$run_status" != "completed" ]]; then
            echo "Refusing to download artifacts: the selected run has not completed."
            echo "Run status: $run_status | Conclusion: $run_conclusion"
            exit 1
        fi
        if [[ "$run_conclusion" != "success" && "$run_conclusion" != "failure" ]]; then
            echo "Refusing to download artifacts for this run conclusion: $run_conclusion"
            exit 1
        fi

        run_metadata="$(gh api "repos/$repo/actions/runs/$run_id" --jq '{path, head_branch, head_sha, head_repository: .head_repository.full_name, name, run_number, event}')"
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

        # Fetch all artifact pages once. --slurp makes the paginated response
        # one JSON array, avoiding concatenated per-page JSON on larger runs.
        artifacts_json="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run_id/artifacts")"

        artifact_root="/root/GitHub-artifacts/$artifact_repo_path"
        mkdir -p "$artifact_root"
        artifact_dir="$(mktemp -d "$artifact_root/$run_id.XXXXXX")"

        if [[ "$run_conclusion" == "failure" ]]; then
            echo
            echo "The workflow failed. Only troubleshooting artifacts will be collected; executable and APK artifacts will not be downloaded."
            mapfile -t diagnostic_artifacts < <(jq -r --arg run_id "$run_id" '
                .[] | .artifacts[]?
                | select(.expired == false)
                | .name
                | select(test("^[A-Za-z0-9._-]+-ci-diagnostics-" + $run_id + "$"))
            ' <<< "$artifacts_json")
            if (("${#diagnostic_artifacts[@]}" == 0)); then
                echo "No unexpired CI diagnostics artifacts matching the generic '*-ci-diagnostics-<run-id>' convention were found."
                echo "Run logs remain available through GitHub Actions."
                exit 1
            fi

            command -v python3 >/dev/null 2>&1 || {
                echo "Python 3 is required to assemble the diagnostics ZIP."
                exit 1
            }

            diagnostics_dir="$artifact_dir/diagnostics"
            mkdir -p "$diagnostics_dir"
            downloaded=0
            for artifact_name in "${diagnostic_artifacts[@]}"; do
                echo "Downloading troubleshooting artifact: $artifact_name"
                target_dir="$diagnostics_dir/$artifact_name"
                mkdir -p "$target_dir"
                gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$target_dir"
                ((++downloaded))
            done

            {
                echo "Repository: $repo"
                echo "Branch: $(jq -r '.head_branch' <<< "$run_metadata")"
                echo "Commit SHA: $(jq -r '.head_sha' <<< "$run_metadata")"
                echo "Workflow: $(jq -r '.name' <<< "$run_metadata")"
                echo "Workflow path: $(jq -r '.path' <<< "$run_metadata")"
                echo "Run ID: $run_id"
                echo "Run number: $(jq -r '.run_number' <<< "$run_metadata")"
                echo "Event: $(jq -r '.event' <<< "$run_metadata")"
                echo "Status: $run_status"
                echo "Conclusion: $run_conclusion"
                echo "Diagnostics artifacts: $downloaded"
            } > "$diagnostics_dir/run-info.txt"

            zip_file="$artifact_dir/${name}-${run_id}-diagnostics.zip"
            python3 - "$diagnostics_dir" "$zip_file" <<'PYZIP'
import os
import sys
import zipfile

source, destination = sys.argv[1:3]
with zipfile.ZipFile(destination, "w", compression=zipfile.ZIP_DEFLATED) as archive:
    for root, _, files in os.walk(source):
        for filename in sorted(files):
            path = os.path.join(root, filename)
            archive.write(path, os.path.relpath(path, source))
PYZIP

            downloads_dir="/storage/emulated/0/Download/Android-MCP/Diagnostics/$artifact_repo_path/$run_id"
            mkdir -p "$downloads_dir"
            cp -f -- "$zip_file" "$downloads_dir/"
            echo
            echo "Troubleshooting ZIP created and copied to Android Downloads:"
            echo "  $downloads_dir/${zip_file##*/}"
            echo "Original diagnostic files remain at: $diagnostics_dir"
            echo "No APK or Windows executable was downloaded."
            exit 0
        fi

        # On successful runs, download only explicitly named APK deliverables.
        # This keeps successful non-Android workflows from downloading diagnostics or executables.
        mapfile -t apk_artifacts < <(jq -r '
            .[] | .artifacts[]?
            | select(.expired == false)
            | .name
            | select(test("apk"; "i"))
        ' <<< "$artifacts_json")
        if (("${#apk_artifacts[@]}" == 0)); then
            echo "The workflow succeeded and published no APK artifacts."
            echo "No successful-run artifacts were downloaded."
            exit 0
        fi

        for artifact_name in "${apk_artifacts[@]}"; do
            echo "Downloading APK artifact: $artifact_name"
            gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$artifact_dir"
        done
        echo "APK artifacts downloaded to: $artifact_dir"

        # Also expose APKs in Android shared Downloads for easy access from Samsung Files.
        mapfile -d '' -t apk_files < <(find "$artifact_dir" -type f -iname '*.apk' -print0)

        # APKs are copied to Android Downloads only when an exact repository and
        # workflow entry exists in the device-local trust policy. Unknown
        # repositories and workflows fail closed; downloaded originals remain.
        apk_verified=0
        if (( "${#apk_files[@]}" > 0 )); then
            policy_file="/root/.config/android-mcp/trust-policy.json"
            if [[ ! -r "$policy_file" || -L "$policy_file" ]] || ! jq -e '
                .schema_version == 1 and
                .unlisted_repositories == "block" and
                (.repositories | type == "object")
            ' "$policy_file" >/dev/null 2>&1; then
                echo "ERROR: Local APK trust policy is missing, unreadable, or invalid."
                echo "Expected a valid policy at: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            repo_policy_matches="$(jq -c --arg repo "$repo" '
    [.repositories | to_entries[]
     | select((.key | ascii_downcase) == ($repo | ascii_downcase))]
' "$policy_file")"
            repo_policy_match_count="$(jq 'length' <<< "$repo_policy_matches")"
            if (( repo_policy_match_count > 1 )); then
                echo "ERROR: Duplicate case-insensitive repository policy keys were found for: $repo"
                echo "Remove the duplicate entries from: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            if (( repo_policy_match_count == 0 )); then
                echo "BLOCKED: Repository is not listed in the local APK trust policy: $repo"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            repo_policy="$(jq -c '.[0].value' <<< "$repo_policy_matches")"

            workflow_policy="$(jq -c --arg workflow "$workflow_path" '.workflows[$workflow] // empty' <<< "$repo_policy")"
            if [[ -z "$workflow_policy" ]]; then
                echo "BLOCKED: Workflow is not trusted for repository $repo:"
                echo "  $workflow_path"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            package_id="$(jq -r '.package_id // empty' <<< "$workflow_policy")"
            if [[ -z "$package_id" ]] || ! jq -e '.variants | type == "object" and length > 0' <<< "$workflow_policy" >/dev/null; then
                echo "ERROR: The trusted workflow policy has no package ID or variant rules."
                exit 1
            fi

            command -v apksigner >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu apksigner is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }
            aapt_tool="$(command -v aapt || command -v aapt2 || true)"
            [[ -n "$aapt_tool" ]] || {
                echo "ERROR: Neither aapt nor aapt2 is available. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }

            mapfile -t policy_variants < <(jq -r '.variants | keys[]' <<< "$workflow_policy")
            echo "Verifying every APK against the local repository/workflow/variant policy..."
            for apk in "${apk_files[@]}"; do
                relative_path="${apk#"$artifact_dir"/}"
                case "$relative_path" in
                    ""|/*|../*|*/../*)
                        echo "ERROR: APK has an unsafe or invalid artifact-relative path: $relative_path"
                        exit 1
                        ;;
                esac

                matching_variants=()
                relative_path_lower="${relative_path,,}"
                filename_lower="${relative_path_lower##*/}"
                filename_stem="${filename_lower%.*}"
                IFS='/' read -r -a path_parts <<< "$relative_path_lower"
                IFS='._-' read -r -a filename_tokens <<< "$filename_stem"
                for variant_name in "${policy_variants[@]}"; do
                    path_segment="$(jq -r --arg variant "$variant_name" '.variants[$variant].path_segment // empty' <<< "$workflow_policy")"
                    [[ "$path_segment" =~ ^[A-Za-z0-9._-]+$ ]] || {
                        echo "ERROR: Invalid path_segment in trust policy for variant: $variant_name"
                        exit 1
                    }
                    path_segment_lower="${path_segment,,}"
                    variant_match=0
                    for path_part in "${path_parts[@]}"; do
                        if [[ "$path_part" == "$path_segment_lower" ]]; then
                            variant_match=1
                            break
                        fi
                    done
                    if (( variant_match == 0 )); then
                        for filename_token in "${filename_tokens[@]}"; do
                            if [[ "$filename_token" == "$path_segment_lower" ]]; then
                                variant_match=1
                                break
                            fi
                        done
                    fi
                    if (( variant_match == 1 )); then
                        matching_variants+=("$variant_name")
                    fi
                done

                if (( "${#matching_variants[@]}" != 1 )); then
                    echo "ERROR: Could not uniquely classify APK build variant from its artifact path:"
                    echo "  $relative_path"
                    echo "Matching policy variants: ${matching_variants[*]:-none}"
                    exit 1
                fi
                variant="${matching_variants[0]}"

                mapfile -t allowed_digests < <(jq -r --arg variant "$variant" '.variants[$variant].signer_sha256[]?' <<< "$workflow_policy" | tr -d ':' | tr '[:lower:]' '[:upper:]')
                if (( "${#allowed_digests[@]}" == 0 )); then
                    echo "ERROR: No trusted signer fingerprints are configured for variant: $variant"
                    exit 1
                fi
                for allowed_digest in "${allowed_digests[@]}"; do
                    [[ "$allowed_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed trusted signer fingerprint in policy for variant: $variant"
                        exit 1
                    }
                done

                if ! signer_output="$(apksigner verify --print-certs "$apk" 2>&1)"; then
                    echo "ERROR: APK signature verification failed: $relative_path"
                    printf '%s\n' "$signer_output"
                    exit 1
                fi
                mapfile -t signer_digests < <(printf '%s\n' "$signer_output" | awk -F': ' '/certificate SHA-256 digest:/ { gsub(/:/, "", $NF); print toupper($NF) }')
                if (( "${#signer_digests[@]}" == 0 )); then
                    echo "ERROR: No signer SHA-256 digest was reported for: $relative_path"
                    exit 1
                fi
                for signer_digest in "${signer_digests[@]}"; do
                    [[ "$signer_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed signer fingerprint reported for: $relative_path"
                        exit 1
                    }
                    trusted=0
                    for allowed_digest in "${allowed_digests[@]}"; do
                        if [[ "$signer_digest" == "$allowed_digest" ]]; then trusted=1; break; fi
                    done
                    if (( trusted == 0 )); then
                        echo "ERROR: APK signer is not trusted for variant $variant: $relative_path"
                        printf 'Found: %s\n' "$signer_digest"
                        exit 1
                    fi
                done

                if ! package_output="$("$aapt_tool" dump badging "$apk" 2>&1)"; then
                    echo "ERROR: Could not read Android package metadata: $relative_path"
                    printf '%s\n' "$package_output"
                    exit 1
                fi
                mapfile -t package_ids < <(printf '%s\n' "$package_output" | awk -F"'" '/^package: name=/ { print $2 }')
                if (( "${#package_ids[@]}" != 1 )) || [[ "${package_ids[0]:-}" != "$package_id" ]]; then
                    echo "ERROR: Unexpected or unreadable Android package ID: $relative_path"
                    printf 'Expected: %s\n' "$package_id"
                    printf 'Found:    %s\n' "${package_ids[*]:-no package ID found}"
                    exit 1
                fi

                echo "PASS: $relative_path — variant=$variant, signature trusted, package=$package_id"
            done

            apk_verified=1
            echo "All ${#apk_files[@]} APK(s) passed signature, variant, and package-ID verification."
        fi

        if (("${#apk_files[@]}" == 0)); then
            echo "No APK files were included in this run's artifacts."
        else
            android_apk_dir="/storage/emulated/0/Download/Android-MCP/$artifact_repo_path/$run_id"
            if mkdir -p "$android_apk_dir"; then
                copied_apks=0
                for apk in "${apk_files[@]}"; do
                    relative_path="${apk#"$artifact_dir"/}"
                    target_dir="$android_apk_dir/$(dirname "$relative_path")"
                    if mkdir -p "$target_dir" && cp -f -- "$apk" "$target_dir/"; then
                        echo "APK copied to Android Downloads: $target_dir/"
                        ((++copied_apks))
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

        if (( apk_verified == 1 )); then
            echo "All APKs were verified before copying."
            echo "No APK was installed; installation remains a separate manual step."
        fi
        ;;
    *)
        echo "Invalid action."
        exit 2
        ;;
esac
UBUNTU
\t' read -r workflow_name workflow_path <<< "${workflows[$((selection - 1))]}"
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
        # Restrict annotations to check runs belonging to this workflow run's jobs.
        check_runs="$(jq -r '.jobs[]? | [.databaseId, .name] | @tsv' <<< "$run_json")"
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

        run_result="$(gh run view "$run_id" --repo "$repo" --json status,conclusion)"
        run_status="$(jq -r '.status' <<< "$run_result")"
        run_conclusion="$(jq -r '.conclusion // "none"' <<< "$run_result")"
        if [[ "$run_status" != "completed" ]]; then
            echo "Refusing to download artifacts: the selected run has not completed."
            echo "Run status: $run_status | Conclusion: $run_conclusion"
            exit 1
        fi
        if [[ "$run_conclusion" != "success" && "$run_conclusion" != "failure" ]]; then
            echo "Refusing to download artifacts for this run conclusion: $run_conclusion"
            exit 1
        fi

        run_metadata="$(gh api "repos/$repo/actions/runs/$run_id" --jq '{path, head_branch, head_sha, head_repository: .head_repository.full_name, name, run_number, event}')"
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

        # Fetch all artifact pages once. --slurp makes the paginated response
        # one JSON array, avoiding concatenated per-page JSON on larger runs.
        artifacts_json="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run_id/artifacts")"

        artifact_root="/root/GitHub-artifacts/$artifact_repo_path"
        mkdir -p "$artifact_root"
        artifact_dir="$(mktemp -d "$artifact_root/$run_id.XXXXXX")"

        if [[ "$run_conclusion" == "failure" ]]; then
            echo
            echo "The workflow failed. Only troubleshooting artifacts will be collected; executable and APK artifacts will not be downloaded."
            mapfile -t diagnostic_artifacts < <(jq -r --arg run_id "$run_id" '
                .[] | .artifacts[]?
                | select(.expired == false)
                | .name
                | select(test("^[A-Za-z0-9._-]+-ci-diagnostics-" + $run_id + "$"))
            ' <<< "$artifacts_json")
            if (("${#diagnostic_artifacts[@]}" == 0)); then
                echo "No unexpired CI diagnostics artifacts matching the generic '*-ci-diagnostics-<run-id>' convention were found."
                echo "Run logs remain available through GitHub Actions."
                exit 1
            fi

            command -v python3 >/dev/null 2>&1 || {
                echo "Python 3 is required to assemble the diagnostics ZIP."
                exit 1
            }

            diagnostics_dir="$artifact_dir/diagnostics"
            mkdir -p "$diagnostics_dir"
            downloaded=0
            for artifact_name in "${diagnostic_artifacts[@]}"; do
                echo "Downloading troubleshooting artifact: $artifact_name"
                target_dir="$diagnostics_dir/$artifact_name"
                mkdir -p "$target_dir"
                gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$target_dir"
                ((++downloaded))
            done

            {
                echo "Repository: $repo"
                echo "Branch: $(jq -r '.head_branch' <<< "$run_metadata")"
                echo "Commit SHA: $(jq -r '.head_sha' <<< "$run_metadata")"
                echo "Workflow: $(jq -r '.name' <<< "$run_metadata")"
                echo "Workflow path: $(jq -r '.path' <<< "$run_metadata")"
                echo "Run ID: $run_id"
                echo "Run number: $(jq -r '.run_number' <<< "$run_metadata")"
                echo "Event: $(jq -r '.event' <<< "$run_metadata")"
                echo "Status: $run_status"
                echo "Conclusion: $run_conclusion"
                echo "Diagnostics artifacts: $downloaded"
            } > "$diagnostics_dir/run-info.txt"

            zip_file="$artifact_dir/${name}-${run_id}-diagnostics.zip"
            python3 - "$diagnostics_dir" "$zip_file" <<'PYZIP'
import os
import sys
import zipfile

source, destination = sys.argv[1:3]
with zipfile.ZipFile(destination, "w", compression=zipfile.ZIP_DEFLATED) as archive:
    for root, _, files in os.walk(source):
        for filename in sorted(files):
            path = os.path.join(root, filename)
            archive.write(path, os.path.relpath(path, source))
PYZIP

            downloads_dir="/storage/emulated/0/Download/Android-MCP/Diagnostics/$artifact_repo_path/$run_id"
            mkdir -p "$downloads_dir"
            cp -f -- "$zip_file" "$downloads_dir/"
            echo
            echo "Troubleshooting ZIP created and copied to Android Downloads:"
            echo "  $downloads_dir/${zip_file##*/}"
            echo "Original diagnostic files remain at: $diagnostics_dir"
            echo "No APK or Windows executable was downloaded."
            exit 0
        fi

        # On successful runs, download only explicitly named APK deliverables.
        # This keeps successful non-Android workflows from downloading diagnostics or executables.
        mapfile -t apk_artifacts < <(jq -r '
            .[] | .artifacts[]?
            | select(.expired == false)
            | .name
            | select(test("apk"; "i"))
        ' <<< "$artifacts_json")
        if (("${#apk_artifacts[@]}" == 0)); then
            echo "The workflow succeeded and published no APK artifacts."
            echo "No successful-run artifacts were downloaded."
            exit 0
        fi

        for artifact_name in "${apk_artifacts[@]}"; do
            echo "Downloading APK artifact: $artifact_name"
            gh run download "$run_id" --repo "$repo" --name "$artifact_name" --dir "$artifact_dir"
        done
        echo "APK artifacts downloaded to: $artifact_dir"

        # Also expose APKs in Android shared Downloads for easy access from Samsung Files.
        mapfile -d '' -t apk_files < <(find "$artifact_dir" -type f -iname '*.apk' -print0)

        # APKs are copied to Android Downloads only when an exact repository and
        # workflow entry exists in the device-local trust policy. Unknown
        # repositories and workflows fail closed; downloaded originals remain.
        apk_verified=0
        if (( "${#apk_files[@]}" > 0 )); then
            policy_file="/root/.config/android-mcp/trust-policy.json"
            if [[ ! -r "$policy_file" || -L "$policy_file" ]] || ! jq -e '
                .schema_version == 1 and
                .unlisted_repositories == "block" and
                (.repositories | type == "object")
            ' "$policy_file" >/dev/null 2>&1; then
                echo "ERROR: Local APK trust policy is missing, unreadable, or invalid."
                echo "Expected a valid policy at: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            repo_policy_matches="$(jq -c --arg repo "$repo" '
    [.repositories | to_entries[]
     | select((.key | ascii_downcase) == ($repo | ascii_downcase))]
' "$policy_file")"
            repo_policy_match_count="$(jq 'length' <<< "$repo_policy_matches")"
            if (( repo_policy_match_count > 1 )); then
                echo "ERROR: Duplicate case-insensitive repository policy keys were found for: $repo"
                echo "Remove the duplicate entries from: $policy_file"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            if (( repo_policy_match_count == 0 )); then
                echo "BLOCKED: Repository is not listed in the local APK trust policy: $repo"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi
            repo_policy="$(jq -c '.[0].value' <<< "$repo_policy_matches")"

            workflow_policy="$(jq -c --arg workflow "$workflow_path" '.workflows[$workflow] // empty' <<< "$repo_policy")"
            if [[ -z "$workflow_policy" ]]; then
                echo "BLOCKED: Workflow is not trusted for repository $repo:"
                echo "  $workflow_path"
                echo "APKs remain in the artifact directory and were not copied."
                exit 1
            fi

            package_id="$(jq -r '.package_id // empty' <<< "$workflow_policy")"
            if [[ -z "$package_id" ]] || ! jq -e '.variants | type == "object" and length > 0' <<< "$workflow_policy" >/dev/null; then
                echo "ERROR: The trusted workflow policy has no package ID or variant rules."
                exit 1
            fi

            command -v apksigner >/dev/null 2>&1 || {
                echo "ERROR: Ubuntu apksigner is missing. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }
            aapt_tool="$(command -v aapt || command -v aapt2 || true)"
            [[ -n "$aapt_tool" ]] || {
                echo "ERROR: Neither aapt nor aapt2 is available. Run Script 02 - Install Ubuntu LTS.sh."
                exit 1
            }

            mapfile -t policy_variants < <(jq -r '.variants | keys[]' <<< "$workflow_policy")
            echo "Verifying every APK against the local repository/workflow/variant policy..."
            for apk in "${apk_files[@]}"; do
                relative_path="${apk#"$artifact_dir"/}"
                case "$relative_path" in
                    ""|/*|../*|*/../*)
                        echo "ERROR: APK has an unsafe or invalid artifact-relative path: $relative_path"
                        exit 1
                        ;;
                esac

                matching_variants=()
                relative_path_lower="${relative_path,,}"
                filename_lower="${relative_path_lower##*/}"
                filename_stem="${filename_lower%.*}"
                IFS='/' read -r -a path_parts <<< "$relative_path_lower"
                IFS='._-' read -r -a filename_tokens <<< "$filename_stem"
                for variant_name in "${policy_variants[@]}"; do
                    path_segment="$(jq -r --arg variant "$variant_name" '.variants[$variant].path_segment // empty' <<< "$workflow_policy")"
                    [[ "$path_segment" =~ ^[A-Za-z0-9._-]+$ ]] || {
                        echo "ERROR: Invalid path_segment in trust policy for variant: $variant_name"
                        exit 1
                    }
                    path_segment_lower="${path_segment,,}"
                    variant_match=0
                    for path_part in "${path_parts[@]}"; do
                        if [[ "$path_part" == "$path_segment_lower" ]]; then
                            variant_match=1
                            break
                        fi
                    done
                    if (( variant_match == 0 )); then
                        for filename_token in "${filename_tokens[@]}"; do
                            if [[ "$filename_token" == "$path_segment_lower" ]]; then
                                variant_match=1
                                break
                            fi
                        done
                    fi
                    if (( variant_match == 1 )); then
                        matching_variants+=("$variant_name")
                    fi
                done

                if (( "${#matching_variants[@]}" != 1 )); then
                    echo "ERROR: Could not uniquely classify APK build variant from its artifact path:"
                    echo "  $relative_path"
                    echo "Matching policy variants: ${matching_variants[*]:-none}"
                    exit 1
                fi
                variant="${matching_variants[0]}"

                mapfile -t allowed_digests < <(jq -r --arg variant "$variant" '.variants[$variant].signer_sha256[]?' <<< "$workflow_policy" | tr -d ':' | tr '[:lower:]' '[:upper:]')
                if (( "${#allowed_digests[@]}" == 0 )); then
                    echo "ERROR: No trusted signer fingerprints are configured for variant: $variant"
                    exit 1
                fi
                for allowed_digest in "${allowed_digests[@]}"; do
                    [[ "$allowed_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed trusted signer fingerprint in policy for variant: $variant"
                        exit 1
                    }
                done

                if ! signer_output="$(apksigner verify --print-certs "$apk" 2>&1)"; then
                    echo "ERROR: APK signature verification failed: $relative_path"
                    printf '%s\n' "$signer_output"
                    exit 1
                fi
                mapfile -t signer_digests < <(printf '%s\n' "$signer_output" | awk -F': ' '/certificate SHA-256 digest:/ { gsub(/:/, "", $NF); print toupper($NF) }')
                if (( "${#signer_digests[@]}" == 0 )); then
                    echo "ERROR: No signer SHA-256 digest was reported for: $relative_path"
                    exit 1
                fi
                for signer_digest in "${signer_digests[@]}"; do
                    [[ "$signer_digest" =~ ^[A-F0-9]{64}$ ]] || {
                        echo "ERROR: Malformed signer fingerprint reported for: $relative_path"
                        exit 1
                    }
                    trusted=0
                    for allowed_digest in "${allowed_digests[@]}"; do
                        if [[ "$signer_digest" == "$allowed_digest" ]]; then trusted=1; break; fi
                    done
                    if (( trusted == 0 )); then
                        echo "ERROR: APK signer is not trusted for variant $variant: $relative_path"
                        printf 'Found: %s\n' "$signer_digest"
                        exit 1
                    fi
                done

                if ! package_output="$("$aapt_tool" dump badging "$apk" 2>&1)"; then
                    echo "ERROR: Could not read Android package metadata: $relative_path"
                    printf '%s\n' "$package_output"
                    exit 1
                fi
                mapfile -t package_ids < <(printf '%s\n' "$package_output" | awk -F"'" '/^package: name=/ { print $2 }')
                if (( "${#package_ids[@]}" != 1 )) || [[ "${package_ids[0]:-}" != "$package_id" ]]; then
                    echo "ERROR: Unexpected or unreadable Android package ID: $relative_path"
                    printf 'Expected: %s\n' "$package_id"
                    printf 'Found:    %s\n' "${package_ids[*]:-no package ID found}"
                    exit 1
                fi

                echo "PASS: $relative_path — variant=$variant, signature trusted, package=$package_id"
            done

            apk_verified=1
            echo "All ${#apk_files[@]} APK(s) passed signature, variant, and package-ID verification."
        fi

        if (("${#apk_files[@]}" == 0)); then
            echo "No APK files were included in this run's artifacts."
        else
            android_apk_dir="/storage/emulated/0/Download/Android-MCP/$artifact_repo_path/$run_id"
            if mkdir -p "$android_apk_dir"; then
                copied_apks=0
                for apk in "${apk_files[@]}"; do
                    relative_path="${apk#"$artifact_dir"/}"
                    target_dir="$android_apk_dir/$(dirname "$relative_path")"
                    if mkdir -p "$target_dir" && cp -f -- "$apk" "$target_dir/"; then
                        echo "APK copied to Android Downloads: $target_dir/"
                        ((++copied_apks))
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

        if (( apk_verified == 1 )); then
            echo "All APKs were verified before copying."
            echo "No APK was installed; installation remains a separate manual step."
        fi
        ;;
    *)
        echo "Invalid action."
        exit 2
        ;;
esac
UBUNTU
