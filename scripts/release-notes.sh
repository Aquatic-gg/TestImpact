#!/usr/bin/env bash
# Prints the CHANGELOG.md section of a release and fails when the release cannot be cut from it.
# The release workflow runs it first, so a tag without a written changelog never reaches the Portal.
#
#   scripts/release-notes.sh <version>      e.g. 0.1.0 or 0.2.0-rc.1
set -euo pipefail

version="${1:?usage: release-notes.sh <version>}"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]] || [[ "$(printf %s "$version" | tr "[:lower:]" "[:upper:]")" == *SNAPSHOT* ]]; then
  echo "release-notes.sh: '$version' is not a final version; the Portal refuses -SNAPSHOT" >&2
  exit 1
fi

notes="$(awk -v heading="## [$version]" '
  index($0, heading) == 1 { inside = 1; next }
  inside && /^## / { exit }
  inside { print }
' "$repo_root/CHANGELOG.md")"

if [ -z "$(printf '%s' "$notes" | tr -d '[:space:]')" ]; then
  echo "release-notes.sh: CHANGELOG.md has no filled '## [$version]' section" >&2
  exit 1
fi

printf '%s\n' "$notes"
