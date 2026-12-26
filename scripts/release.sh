#!/usr/bin/env bash
# Builds a release of both apps into dist/ (8.4, D55):
#   BackLog-<version>.apk       Android, R8, signed with the release key
#   BackLog-<version>-mac.zip   the Mac app (Release, Personal Team signature)
#   SHA256SUMS                  the sums of both
# <version> is MARKETING_VERSION in version.xcconfig. The script stops if the
# working tree isn't clean or v<version> is already tagged. It tags nothing and
# publishes nothing: 8.6 does that.
#
# The release key comes from backlog.release.* in ~/.gradle/gradle.properties
# (or BACKLOG_RELEASE_* in the environment); 8.4's Notes explain.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

fail() { echo "release: $*" >&2; exit 1; }
# Runs a command without Kotlin/Native's linker noise (CLAUDE.md), keeping its
# exit status (pipefail).
run() { "$@" 2>&1 | { grep -v 'could not open' || true; }; }

version="$(sed -n 's/^MARKETING_VERSION *= *//p' version.xcconfig)"
[[ -n "$version" ]] || fail "no MARKETING_VERSION in version.xcconfig"

if [[ -n "$(git status --porcelain)" ]]; then
  git status --short >&2
  fail "the working tree isn't clean. Commit or stash first."
fi
if git rev-parse -q --verify "refs/tags/v$version" >/dev/null; then
  fail "v$version is already tagged. Bump the version in version.xcconfig first."
fi

# D4: the JDK and SDK every Gradle run uses.
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

# The licences that both apps show must be those of what they ship (8.6).
scripts/licences.py --check || fail "the licence lists are out of date"

dist="$root/dist"
rm -rf "$dist"
mkdir -p "$dist"
apk="BackLog-$version.apk"
zip="BackLog-$version-mac.zip"

echo "== Android release $version"
run ./gradlew --console=plain --quiet :androidApp:assembleRelease || fail "the Android build failed"
built="androidApp/build/outputs/apk/release/androidApp-release.apk"
[[ -f "$built" ]] || fail "Gradle didn't make $built"
cp "$built" "$dist/$apk"
apksigner="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner"
signer="$("$apksigner" verify --print-certs "$dist/$apk" | sed -n 's/^.*[Ss]igner.*certificate DN: //p' | head -1)"
[[ -n "$signer" ]] || fail "$apk isn't signed"
[[ "$signer" != *"Android Debug"* ]] || fail "$apk is signed with the debug key"
echo "   signed by $signer"

echo "== Mac release $version"
derived="$root/build/release-mac"
rm -rf "$derived"
(cd macApp && xcodegen generate --quiet) || fail "xcodegen failed"
run xcodebuild -project macApp/BackLog.xcodeproj -scheme BackLog -configuration Release \
  -destination 'platform=macOS,arch=arm64' -derivedDataPath "$derived" \
  -quiet build || fail "the Mac build failed"
app="$derived/Build/Products/Release/BackLog.app"
[[ -d "$app" ]] || fail "xcodebuild didn't make $app"
codesign --verify --deep --strict "$app" || fail "codesign --verify failed on $app"
shown="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$app/Contents/Info.plist")"
[[ "$shown" == "$version" ]] || fail "the Mac app says $shown, not $version"
ditto -c -k --keepParent "$app" "$dist/$zip"

(cd "$dist" && shasum -a 256 "$apk" "$zip" > SHA256SUMS)
echo "== dist/"
cat "$dist/SHA256SUMS"
