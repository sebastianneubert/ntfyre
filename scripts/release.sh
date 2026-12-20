#!/bin/sh
# Releases from main in two steps, both with the same command:
#   1. CHANGELOG.md has no section for the version yet: opens a pull request that turns
#      [Unreleased] into it. Needs the GitHub CLI.
#   2. After that pull request is merged: tags main. Pushing the tag builds the release.
set -eu
cd "$(dirname "$0")/.."
version="${1:-}"
echo "$version" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$' || { echo "usage: $0 MAJOR.MINOR.PATCH" >&2; exit 1; }
[ "$(git branch --show-current)" = main ] || { echo "not on main" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "uncommitted changes" >&2; exit 1; }
git fetch -q --tags origin main
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "main differs from origin/main: git pull first" >&2; exit 1; }
! git rev-parse -q --verify "refs/tags/$version" >/dev/null || { echo "tag $version exists" >&2; exit 1; }

if grep -qF "## [$version]" CHANGELOG.md; then
    git tag -a "$version" -m "Release $version"
    echo "Tagged $version. Publish with: git push origin $version"
    exit
fi

notes="$(awk '/^## \[Unreleased\]/{on=1; next} /^## \[/{on=0} on' CHANGELOG.md)"
echo "$notes" | grep -q '[^[:space:]]' || { echo "nothing under [Unreleased] in CHANGELOG.md" >&2; exit 1; }
git switch -q -c "release-$version"
awk -v v="$version" -v d="$(date +%F)" '{print} /^## \[Unreleased\]/{print ""; print "## [" v "] - " d}' CHANGELOG.md > CHANGELOG.tmp
mv CHANGELOG.tmp CHANGELOG.md
# What F-Droid shows for this version; it reads at most 500 characters, under the versionCode of app/build.gradle.
code="$(echo "${version%%-*}" | awk -F. '{print $1 * 1000000 + $2 * 1000 + $3}')"
store="fastlane/metadata/android/en-US/changelogs/$code.txt"
echo "$notes" | grep -v '^###' | sed '/^$/d' | awk '{ n += length($0) + 1 } n <= 500' > "$store"
# F-Droid looks here for new versions, as it cannot work out what app/build.gradle does.
printf 'versionName=%s\nversionCode=%s\n' "$version" "$code" > version.properties
git add CHANGELOG.md "$store" version.properties
git commit -qm "Release $version"
git push -q -u origin "release-$version"
gh pr create --base main --head "release-$version" --title "Release $version" --body "$notes"
git switch -q main
echo "Merge the pull request, then: git pull && $0 $version"
