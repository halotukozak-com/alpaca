#!/usr/bin/env bash
# Finds the files a job added to the dependency cache directories ($DEPS_CACHE_PATHS), so that they can be added to the
# cache saved on the default branch.
#   deps-cache-delta.sh snapshot           records the files currently in the cache directories
#   deps-cache-delta.sh collect <archive>  archives the files added since the snapshot; creates no archive if none
#   deps-cache-delta.sh apply <dir>        adds the files from the archives in <dir> (if any) to the cache directories
# Only added files are collected, not changed ones: released artifacts never change. Do not cache SNAPSHOTs this way.
set -euo pipefail

snapshot="$RUNNER_TEMP/deps-cache-files.txt"

# paths relative to $HOME, sorted
list_files() {
  while IFS= read -r path; do
    [[ -z "$path" ]] && continue
    dir="${path/#\~/$HOME}"
    if [[ -d "$dir" ]]; then find "$dir" -type f; fi
  done <<< "$DEPS_CACHE_PATHS" |
    # these change on every run, and would cause saving the cache every time
    { grep -v -E '\.(lock|part|log)$' || true; } |
    sed "s|^$HOME/||" |
    LC_ALL=C sort
}

case "$1" in
  snapshot)
    list_files > "$snapshot"
    ;;
  collect)
    archive="$2"
    if [[ ! -f "$snapshot" ]]; then
      echo "No snapshot, skipping"
      exit 0
    fi
    added="$RUNNER_TEMP/deps-cache-added.txt"
    list_files | LC_ALL=C comm -13 "$snapshot" - > "$added"
    if [[ -s "$added" ]]; then
      echo "$(wc -l < "$added") new files, e.g.:"
      sed -n '1,50p' "$added"
      tar -C "$HOME" -cf "$archive" -T "$added"
    else
      echo "No new files"
    fi
    ;;
  apply)
    shopt -s nullglob
    for f in "$2"/*.tar; do tar -C "$HOME" -xf "$f"; done
    ;;
  *)
    echo "Unknown command: $1" >&2
    exit 1
    ;;
esac
