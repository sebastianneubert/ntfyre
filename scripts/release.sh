#!/bin/sh
# Turns [Unreleased] in CHANGELOG.md into a version, commits and tags it. Does not push.
set -eu
cd "$(dirname "$0")/.."
version="${1:-}"
echo "$version" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$' || { echo "usage: $0 MAJOR.MINOR.PATCH" >&2; exit 1; }
[ "$(git branch --show-current)" = main ] || { echo "not on main" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes" >&2; exit 1; }
! git rev-parse -q --verify "refs/tags/$version" >/dev/null || { echo "tag $version exists" >&2; exit 1; }

if ! grep -q "^## \[$version\]" CHANGELOG.md; then
    notes="$(awk '/^## \[Unreleased\]/{on=1; next} /^## \[/{on=0} on' CHANGELOG.md | grep -v '^[[:space:]]*$' || true)"
    [ -n "$notes" ] || { echo "nothing under [Unreleased] in CHANGELOG.md" >&2; exit 1; }
    awk -v v="$version" -v d="$(date +%F)" '{print} /^## \[Unreleased\]/{print ""; print "## [" v "] - " d}' CHANGELOG.md > CHANGELOG.tmp
    mv CHANGELOG.tmp CHANGELOG.md
    git commit -qm "Release $version" CHANGELOG.md
fi
git tag -a "$version" -m "Release $version"
echo "Tagged $version. Publish with: git push origin main $version"
