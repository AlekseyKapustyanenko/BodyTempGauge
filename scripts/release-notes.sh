#!/bin/bash
# Print the GitHub release notes for a version, built from CHANGELOG.md / CHANGELOG.ru.md.
#   Usage: scripts/release-notes.sh <version> [signed: true|false]
#
# The English and Russian sections sit between HTML comment markers, invisible on GitHub,
# that the app uses to show the changes in the phone's language:
#   <!-- notes:en --> ... <!-- notes:ru --> ... <!-- notes:end -->
# A version without a section in both changelogs is an error, so a release can't go out
# without its changelog. A pre-release (1.3.0-beta1) may fall back to its base version.
set -euo pipefail
cd "$(dirname "$0")/.."

version="${1:?usage: $0 <version> [signed]}"
signed="${2:-true}"

# Body of "## <version>" (optionally "## [<version>]" and trailing text) up to the next "## ".
section() {
  awk -v v="$2" '
    /^## / {
      if (found) exit
      h = $0; sub(/^## +/, "", h); gsub(/[][]/, "", h); split(h, w, /[ \t]/)
      if (w[1] == v) { found = 1; next }
    }
    found { print }
  ' "$1" | sed -e '/./,$!d' | sed -e ':a' -e '/^\n*$/{$d;N;ba' -e '}'
}

find_section() {
  local file="$1" text
  text="$(section "$file" "$version")"
  if [[ -z "$text" && "$version" == *-* ]]; then
    text="$(section "$file" "${version%%-*}")"
  fi
  if [[ -z "$text" ]]; then
    echo "error: no '## $version' section in $file" >&2
    return 1
  fi
  printf '%s\n' "$text"
}

en="$(find_section CHANGELOG.md)"
ru="$(find_section CHANGELOG.ru.md)"

cat <<NOTES
<!-- notes:en -->
## What's new

$en

<!-- notes:ru -->
## Что нового

$ru

<!-- notes:end -->
## Downloads

- \`BodyTempGage-phone-$version.apk\`: install on the phone.
- \`BodyTempGage-wear-$version.apk\`: install on the Wear OS watch (\`adb install\`); later updates come from the phone app.
NOTES

if [[ "$signed" != true ]]; then
  cat <<'NOTES'

> **Debug-signed build.** It cannot be installed over a previous release:
> uninstall the app first (on the phone and on the watch).
NOTES
fi
