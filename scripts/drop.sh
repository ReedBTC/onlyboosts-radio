#!/usr/bin/env bash
# Builds a test drop of OB Radio for Reed's own phone.
#
#   scripts/drop.sh                         build, test and check the release APK, then copy it to
#                                           ~/apk-builds/onlyboosts-radio/ (reachable from his phone's
#                                           file app through this machine's "home" share)
#   scripts/drop.sh --publish --notes FILE  the same, then tag the commit and attach the APK to a
#                                           GitHub Release on this (public) repository, where Obtainium
#                                           on his phone offers it as an update, and put it on the
#                                           invited testers' private page (scripts/tester-upload.sh)
#
# The version is whatever app/build.gradle.kts says: bump versionCode and versionName in a commit first.
# Android installs a drop over the last one, keeping the app's data, only if it carries the same signing
# key and a versionCode at least as high; the script checks the key. Nothing secret is printed.
set -euo pipefail
cd "$(dirname "$0")/.."

publish=false
notes=""
while [ $# -gt 0 ]; do
    case "$1" in
        --publish) publish=true ;;
        --notes) notes="${2:-}"; shift ;;
        *) echo "usage: scripts/drop.sh [--publish --notes FILE]" >&2; exit 2 ;;
    esac
    shift
done

JAVA_HOME=$(ls -d ~/.jdks/jdk-21* | head -1)
export JAVA_HOME ANDROID_HOME=~/android-sdk
export PATH="$JAVA_HOME/bin:$PATH"
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
release_cert=85762405  # first bytes of the release key's SHA-256 fingerprint

code=$(sed -n 's/^ *versionCode = \([0-9][0-9]*\) *$/\1/p' app/build.gradle.kts)
name=$(sed -n 's/^ *versionName = "\([^"]*\)" *$/\1/p' app/build.gradle.kts)
if [ -z "$code" ] || [ -z "$name" ]; then
    echo "Could not read versionCode and versionName from app/build.gradle.kts." >&2
    exit 1
fi

if $publish; then
    [ -f "$notes" ] || { echo "--publish needs --notes FILE (what changed, in plain English)." >&2; exit 1; }
    [ "$(git branch --show-current)" = main ] || { echo "Publish from main." >&2; exit 1; }
    [ -z "$(git status --porcelain)" ] || { echo "The working tree has uncommitted changes." >&2; exit 1; }
    git fetch -q origin main
    [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo "Push main first." >&2; exit 1; }
    if git rev-parse -q --verify "refs/tags/$name" >/dev/null || git ls-remote --exit-code --tags origin "refs/tags/$name" >/dev/null; then
        echo "$name is already released; bump versionCode and versionName first." >&2
        exit 1
    fi
fi

./gradlew -q :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
apk=app/build/outputs/apk/release/app-release.apk

cert=$("$tools/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
case "$cert" in
    "$release_cert"*) ;;
    *) echo "The APK is not signed with the release key; is ~/.config/onlyboosts-app/signing.properties in place?" >&2; exit 1 ;;
esac
badging=$("$tools/aapt2" dump badging "$apk")
badging=${badging%%$'\n'*}
case "$badging" in
    *"name='social.onlyboosts.app'"*"versionCode='$code'"*"versionName='$name'"*) ;;
    *) echo "The APK's package or version is not what app/build.gradle.kts says: $badging" >&2; exit 1 ;;
esac

out=~/apk-builds/onlyboosts-radio
mkdir -p "$out"
copy="$out/OBRadio-$name.apk"
cp "$apk" "$copy"
# The names in a release build are shortened. A problem report from a tester (Settings, Share A Problem Report) is
# read back with this build's own mapping, so it is kept beside the APK. It stays on this machine.
gzip -c app/build/outputs/mapping/release/mapping.txt > "$out/OBRadio-$name-mapping.txt.gz"
echo "Built $name (versionCode $code): $copy"

if $publish; then
    git tag -a "$name" -m "OB Radio $name"
    git push -q origin "refs/tags/$name"
    gh release create "$name" "$copy" --verify-tag --title "OB Radio $name" --notes-file "$notes"
    # The invited testers' private page on the VPS, which their Obtainium follows (Reed, 2026-12-19).
    scripts/tester-upload.sh "$copy" "$name" || { echo "The GitHub Release is out, but the tester page was not updated; rerun scripts/tester-upload.sh $copy $name." >&2; exit 1; }
fi
