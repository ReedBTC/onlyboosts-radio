#!/usr/bin/env bash
# Puts a release on the testers' private page (Reed, 2026-12-19), next to the GitHub Release.
#
#   scripts/tester-upload.sh APK VERSION_NAME
#
# The page lives on the VPS at https://$TESTER_HOST/$TESTER_DIR/ (Caddy serves /app/* on relay.onlyboosts.social;
# OB-back set that up). index.html is what testers see; updates.html is what Obtainium follows: one link, to the
# current APK. Both come from scripts/tester-page/ with the version filled in.
#
# Settings and the folder's name are in ~/.config/onlyboosts-app/tester-page.properties, never in this repository:
# the name is the only thing keeping the page private, so this script never prints it.
#
# The upload key is the data pipelines' (rrsync-jailed to the VPS data folder, which also holds Local Bitcoiners'
# and OnlyBoosts' files), so: paths relative to that folder, only ever under app/<32 hex>/, and never --delete.
set -euo pipefail
cd "$(dirname "$0")/.."

apk=${1:-}; name=${2:-}
[ -f "$apk" ] && [ -n "$name" ] || { echo "usage: scripts/tester-upload.sh APK VERSION_NAME" >&2; exit 2; }
[[ "$name" =~ ^[0-9A-Za-z.+-]+$ ]] || { echo "Unexpected version name: $name" >&2; exit 1; }

cfg=~/.config/onlyboosts-app/tester-page.properties
[ -f "$cfg" ] || { echo "No tester page settings ($cfg); skipping the tester page." >&2; exit 1; }
# shellcheck disable=SC1090
. "$cfg"
[[ "${TESTER_DIR:-}" =~ ^app/[0-9a-f]{32}$ ]] || { echo "TESTER_DIR in $cfg must be app/ then 32 hex characters." >&2; exit 1; }
for v in TESTER_HOST RELAY_VPS_USER RELAY_VPS_HOST RELAY_VPS_PORT RELAY_VPS_KEY; do
    [ -n "${!v:-}" ] || { echo "$v is missing from $cfg." >&2; exit 1; }
done

file="OBRadio-$name.apk"
base="https://$TESTER_HOST/$TESTER_DIR/"
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT

# Two trees, uploaded in order: the APK first, then the pages, so a page never links to a file still uploading.
mkdir -p "$stage/apk/$TESTER_DIR" "$stage/pages/$TESTER_DIR"
cp "$apk" "$stage/apk/$TESTER_DIR/$file"
# Reed's walkthrough recording (2026-12-22; the first was 2026-12-19) and its cover image, kept outside the repository. It goes up with the
# APK, before the pages; without it, the page's link to it is left out.
media=~/apk-builds/onlyboosts-radio/tester-media
drop_walkthrough=()
if [ -f "$media/walkthrough.mp4" ] && [ -f "$media/walkthrough.jpg" ]; then
    cp "$media/walkthrough.mp4" "$media/walkthrough.jpg" "$stage/apk/$TESTER_DIR/"
else
    drop_walkthrough=(-e '/<!-- walkthrough/,/<!-- \/walkthrough -->/d')
fi
for page in index updates; do
    sed "${drop_walkthrough[@]}" -e "s|@VERSION@|$name|g" -e "s|@APK@|$file|g" -e "s|@UPDATES_URL@|${base}updates.html|g" \
        "scripts/tester-page/$page.html" > "$stage/pages/$TESTER_DIR/$page.html"
done
if grep -q '@[A-Z_]*@' "$stage/pages/$TESTER_DIR"/*.html; then echo "A page still has a placeholder." >&2; exit 1; fi
# Caddy runs as another user: everything readable, folders listable by it (the folder has no index of its own
# beyond index.html, and Caddy's file_server has no browse).
find "$stage" -type d -exec chmod 755 {} +
find "$stage" -type f -exec chmod 644 {} +

ssh_cmd="ssh -i $RELAY_VPS_KEY -p $RELAY_VPS_PORT -o StrictHostKeyChecking=accept-new -o BatchMode=yes"
dest="$RELAY_VPS_USER@$RELAY_VPS_HOST:"
rsync -a -e "$ssh_cmd" "$stage/apk/app" "$dest"
rsync -a -e "$ssh_cmd" "$stage/pages/app" "$dest"

# Check what testers and Obtainium will get, without printing the address.
for path in "" updates.html "$file"; do
    code=$(curl -s -o /dev/null -w '%{http_code}' -I --max-time 30 "$base$path")
    [ "$code" = 200 ] || { echo "The tester page's ${path:-index} answered $code, not 200." >&2; exit 1; }
done
echo "Tester page updated to $name (https://$TESTER_HOST/app/…/)."
