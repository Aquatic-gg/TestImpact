#!/usr/bin/env bash
# Mirrors docs/wiki/ into a clone of the wiki repository and commits there.
# It never pushes: read the printed diff, then push the clone yourself.
# No Gradle task runs it.
#
#   scripts/mirror-wiki.sh [--remote <url>] [--dir <clone directory>] [--message <text>]
#
# GitHub creates the wiki repository only after a first page has been saved in the web interface.
set -euo pipefail

remote="https://github.com/Aquatic-gg/TestImpact.wiki.git"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
clone_dir="$(dirname "$repo_root")/TestImpact.wiki"
message="Mirror docs/wiki from the repository"

while [ $# -gt 0 ]; do
  case "$1" in
    --remote) remote="${2:?--remote needs a url}"; shift 2 ;;
    --dir) clone_dir="${2:?--dir needs a path}"; shift 2 ;;
    --message) message="${2:?--message needs a text}"; shift 2 ;;
    -h | --help) sed -n '2,9p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

source_dir="$repo_root/docs/wiki"
[ -d "$source_dir" ] || { echo "no $source_dir" >&2; exit 1; }

clone_abs="$(mkdir -p "$clone_dir" && cd "$clone_dir" && pwd)"
case "$clone_abs/" in
  "$repo_root/"*) echo "$clone_dir is inside this repository; use a separate directory" >&2; exit 1 ;;
esac
[ -n "$(ls -A "$clone_dir")" ] || rmdir "$clone_dir"

if [ -d "$clone_dir/.git" ]; then
  [ "$(git -C "$clone_dir" remote get-url origin)" = "$remote" ] || { echo "$clone_dir is not a clone of $remote" >&2; exit 1; }
  [ -z "$(git -C "$clone_dir" status --porcelain)" ] || { echo "$clone_dir has uncommitted changes; commit, discard or remove it first" >&2; exit 1; }
  git -C "$clone_dir" pull --ff-only --quiet
else
  if ! git clone --quiet "$remote" "$clone_dir"; then
    echo "cannot clone $remote: save a first page in the wiki of the repository on GitHub so that it exists, then run this again" >&2
    exit 1
  fi
fi

# Pages removed from docs/wiki are removed from the wiki too.
find "$clone_dir" -mindepth 1 -maxdepth 1 -not -name .git -exec rm -rf {} +

# Links between pages are written as Page.md#anchor in the repository; the wiki serves Page#anchor.
for page in "$source_dir"/*.md; do
  sed -E 's/\]\(([A-Za-z0-9_-]+)\.md(#[^)]*)?\)/](\1\2)/g' "$page" > "$clone_dir/$(basename "$page")"
done

git -C "$clone_dir" add -A
if git -C "$clone_dir" diff --cached --quiet; then
  echo "the wiki is already up to date with docs/wiki"
  exit 0
fi

git -C "$clone_dir" commit --quiet -m "$message"
git -C "$clone_dir" show --stat --format='%h %s' HEAD
echo
echo "Committed in $clone_dir. Nothing was pushed. To publish: git -C \"$clone_dir\" push"
