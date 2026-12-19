#!/usr/bin/env bash
# Retry Gradle only for transient dependency-repository failures.
set -uo pipefail

if (( $# < 2 )); then
  echo "Usage: gradle_retry.sh LOG_FILE GRADLE_COMMAND [ARG ...]" >&2
  exit 64
fi

log_file="$1"
shift
mkdir -p "$(dirname "$log_file")"
: > "$log_file"

max_attempts=3
for ((attempt = 1; attempt <= max_attempts; attempt++)); do
  echo "=== Gradle attempt $attempt/$max_attempts ===" | tee -a "$log_file"
  if "$@" 2>&1 | tee -a "$log_file"; then
    exit 0
  else
    status=${PIPESTATUS[0]}
  fi

  if (( attempt == max_attempts )) || ! grep -Eiq 'HTTP (429|5[0-9][0-9])|Too Many Requests|HTTP/1\\.[01] 5[0-9][0-9]' "$log_file"; then
    echo "Gradle failed with exit code $status; failure was not eligible for a transient-repository retry." | tee -a "$log_file"
    exit "$status"
  fi

  delay=$((15 * attempt))
  echo "Transient Maven/repository response detected; retrying Gradle in ${delay}s." | tee -a "$log_file"
  sleep "$delay"
done

exit 1
