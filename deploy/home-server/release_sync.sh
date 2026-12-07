#!/usr/bin/env bash
# Pulls the newest FastShare GitHub release to the home server, verifies it, and
# publishes it for the backend (latest.json in the release dir). Safe to run often:
# it does nothing when the newest release is already published, and any failed
# check leaves the current release untouched.
set -euo pipefail

REPO=${FASTSHARE_RELEASE_REPO:-qos1mov/FastShare}
REL_DIR=${FASTSHARE_APP_RELEASE_DIR:-$HOME/.fastshare/server/releases}
CERT_FILE=${FASTSHARE_RELEASE_CERT_FILE:-$HOME/.fastshare/server/release-cert.sha256}
BT=${ANDROID_BUILD_TOOLS:-/opt/android-sdk/build-tools/37.0.0}
KEEP=3

fail() { echo "release_sync: $*" >&2; exit 1; }

[ -r "$CERT_FILE" ] || fail "expected certificate file missing: $CERT_FILE"
expected=$(tr -d ': \n' < "$CERT_FILE" | tr 'A-F' 'a-f')
[[ $expected =~ ^[0-9a-f]{64}$ ]] || fail "expected certificate is not a sha256 hex digest"

mkdir -p "$REL_DIR"
chmod 700 "$REL_DIR"

tag=$(gh release list -R "$REPO" --limit 1 --exclude-drafts --exclude-pre-releases --json tagName -q '.[0].tagName')
[[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "unexpected latest tag: '$tag'"
name=${tag#v}

current_code=0
if [ -f "$REL_DIR/latest.json" ]; then
  current_name=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("version_name",""))' "$REL_DIR/latest.json" 2>/dev/null || true)
  current_code=$(python3 -c 'import json,sys; print(int(json.load(open(sys.argv[1])).get("version_code",0)))' "$REL_DIR/latest.json" 2>/dev/null || echo 0)
  if [ "${current_name:-}" = "$name" ]; then
    echo "release_sync: $tag already published"
    exit 0
  fi
fi

work=$(mktemp -d "$REL_DIR/.incoming-XXXXXX")
trap 'rm -rf "$work"' EXIT
apk="FastShare-$name.apk"
gh release download "$tag" -R "$REPO" -D "$work" -p "$apk" -p "$apk.sha256"
[ -f "$work/$apk" ] && [ -f "$work/$apk.sha256" ] || fail "$tag lacks $apk or its .sha256"

sha=$(sha256sum "$work/$apk" | awk '{print $1}')
grep -q -i "^$sha" "$work/$apk.sha256" || fail "$apk does not match its .sha256"

"$BT/apksigner" verify "$work/$apk" > /dev/null || fail "apksigner rejected $apk"
cert=$("$BT/apksigner" verify --print-certs "$work/$apk" | grep -m1 'SHA-256 digest' | awk '{print $NF}' | tr 'A-F' 'a-f')
[ "$cert" = "$expected" ] || fail "$apk is signed with an unexpected certificate"

badging=$("$BT/aapt2" dump badging "$work/$apk" | head -1)
pkg=$(sed -n "s/.*name='\([^']*\)'.*/\1/p" <<< "${badging%% versionCode*}")
code=$(sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" <<< "$badging")
vname=$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<< "$badging")
[ "$pkg" = "com.fastshare.app" ] || fail "unexpected package '$pkg'"
[ "$vname" = "$name" ] || fail "versionName '$vname' does not match tag $tag"
[[ $code =~ ^[0-9]+$ ]] && [ "$code" -gt "$current_code" ] || fail "versionCode '$code' is not newer than $current_code"

mv -f "$work/$apk" "$REL_DIR/$apk"
chmod 600 "$REL_DIR/$apk"
python3 - "$REL_DIR" "$code" "$name" "$sha" "$cert" "$apk" <<'PY'
import json, os, sys
d, code, name, sha, cert, apk = sys.argv[1:7]
tmp = os.path.join(d, ".latest.json.tmp")
with open(tmp, "w", encoding="utf-8") as f:
    json.dump({"version_code": int(code), "version_name": name, "sha256": sha,
               "cert_sha256": cert, "file": apk}, f)
os.chmod(tmp, 0o600)
os.replace(tmp, os.path.join(d, "latest.json"))
PY

# Keep the newest few APKs; the one in latest.json is always among them.
ls -1t "$REL_DIR"/FastShare-*.apk 2>/dev/null | tail -n +$((KEEP + 1)) | while read -r old; do
  [ "$(basename "$old")" = "$apk" ] || rm -f -- "$old"
done
echo "release_sync: published $tag (versionCode $code)"
