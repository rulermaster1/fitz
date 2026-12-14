#!/usr/bin/env bash
# Build, sign and publish a Fitz release to GitHub.
# Requires: ~/.fitz/keystore.properties (never committed), the GitHub CLI (`gh`) logged in, a clean git tree.
# Produces the assets the in-app updater expects: fitz-<versionName>.apk and fitz-<versionName>.apk.sha256,
# attached to a release tagged v<versionName>, with the matching CHANGELOG.md section as release notes.
set -euo pipefail
cd "$(dirname "$0")/.."

[ -f "$HOME/.fitz/keystore.properties" ] || { echo "Missing ~/.fitz/keystore.properties (release signing key)"; exit 1; }
command -v gh >/dev/null || { echo "Install the GitHub CLI (gh) first"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit or stash your changes first"; exit 1; }

VERSION=$(grep -E '^\s*versionName\s*=' app/build.gradle.kts | head -1 | sed -E 's/.*"([^"]+)".*/\1/')
TAG="v$VERSION"
echo "Releasing Fitz $VERSION ($TAG)"
if git rev-parse "$TAG" >/dev/null 2>&1; then echo "Tag $TAG already exists — bump versionName"; exit 1; fi

./gradlew --quiet clean testDebugUnitTest assembleRelease

mkdir -p dist
APK="dist/fitz-$VERSION.apk"
cp app/build/outputs/apk/release/app-release.apk "$APK"
(cd dist && sha256sum "fitz-$VERSION.apk" > "fitz-$VERSION.apk.sha256")

# Refuse to publish an APK that isn't signed with the release key.
APKSIGNER=$(ls "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)
if [ -n "$APKSIGNER" ]; then
  "$APKSIGNER" verify --print-certs "$APK" | grep -q "CN=Android Debug" && { echo "APK is debug-signed — aborting"; exit 1; }
fi

# Release notes: the CHANGELOG section for this version.
NOTES=$(awk -v v="$VERSION" '$0 ~ "^## "v {f=1; next} /^## / && f {exit} f' CHANGELOG.md)
[ -n "$NOTES" ] || NOTES="Fitz $VERSION"

git tag -a "$TAG" -m "Fitz $VERSION"
git push origin "$TAG"
PRERELEASE=""; [[ "$VERSION" == *-* ]] && PRERELEASE="--prerelease"
gh release create "$TAG" "$APK" "dist/fitz-$VERSION.apk.sha256" --title "Fitz $VERSION" --notes "$NOTES" $PRERELEASE
echo "Published $TAG"
