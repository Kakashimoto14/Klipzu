#!/usr/bin/env bash
# Copies this repository's latest release to the public downloads repository ($TARGET).
set -euo pipefail

if [ -z "${TARGET_TOKEN:-}" ]; then
  echo "::notice::No KLIPZU_DOWNLOADS_TOKEN secret, so nothing was copied to $TARGET."
  exit 0
fi

tag=$(GH_TOKEN=$SOURCE_TOKEN gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .tag_name)
if GH_TOKEN=$TARGET_TOKEN gh release view "$tag" --repo "$TARGET" >/dev/null 2>&1; then
  echo "$TARGET already has $tag."
  exit 0
fi

work=$(mktemp -d)
GH_TOKEN=$SOURCE_TOKEN gh release download "$tag" --repo "$GITHUB_REPOSITORY" --dir "$work"
GH_TOKEN=$SOURCE_TOKEN gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .body > "$work.notes"
(cd "$work" && sha256sum -c SHA256SUMS.txt)

export GH_TOKEN=$TARGET_TOKEN
# A release needs a commit to point at, and a new repository has none.
if ! gh api "repos/$TARGET/contents/README.md" >/dev/null 2>&1; then
  readme="# Klipzu downloads

Get the [latest version](https://github.com/$TARGET/releases/latest). Pick \`arm64-v8a\` for almost any phone."
  gh api -X PUT "repos/$TARGET/contents/README.md" -f message="Add download page" \
    -f content="$(printf '%s\n' "$readme" | base64 -w0)" >/dev/null
fi
# gh uploads to a draft first, so phones never see a release with files missing.
gh release create "$tag" "$work"/* --repo "$TARGET" --title "Klipzu ${tag#v}" --notes-file "$work.notes"
