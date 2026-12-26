#!/usr/bin/env bash
# Read-only check of the last published Android APK; never edits an existing release.
set -euo pipefail
fail() { echo "check-android-history.sh: $*" >&2; exit 1; }
[[ -n ${PREVIOUS_TAG:-} && -n ${PREVIOUS_APK:-} && -n ${PREVIOUS_CODE:-} ]] || fail 'previous tag, APK and versionCode are required'
[[ -n ${ANDROID_SIGNING_CERT_SHA256:-} ]] || fail 'persistent public signing fingerprint is required'
[[ -n ${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}} ]] || fail 'Android SDK is required'
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
gh release download "$PREVIOUS_TAG" --pattern "$PREVIOUS_APK" --dir "$work"
[[ -s $work/$PREVIOUS_APK ]] || fail 'previous APK missing'
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
build_tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)
[[ -n $build_tools ]] || fail 'Android build-tools are required'
"$build_tools/apksigner" verify --verbose --min-sdk-version 24 "$work/$PREVIOUS_APK"
manifest=$("$build_tools/aapt2" dump badging "$work/$PREVIOUS_APK")
version=${PREVIOUS_TAG#v}
printf '%s\n' "$manifest" | grep -F "package: name='io.github.quer3q.ps5_dump_forge' versionCode='$PREVIOUS_CODE' versionName='$version'" >/dev/null || fail 'previous APK versionName/versionCode do not match its main tag'
certificate=$("$build_tools/apksigner" verify --print-certs "$work/$PREVIOUS_APK")
[[ $(printf '%s\n' "$certificate" | grep -c 'certificate SHA-256 digest:') == 1 ]] || fail 'previous APK must have exactly one signing certificate'
actual=$(printf '%s\n' "$certificate" | sed -n 's/.*SHA-256 digest: *//p' | awk 'NR==1 {print}' | tr -d ': ' | tr '[:upper:]' '[:lower:]')
expected=$(printf '%s' "$ANDROID_SIGNING_CERT_SHA256" | tr -d ': ' | tr '[:upper:]' '[:lower:]')
[[ $actual == "$expected" ]] || fail 'previous APK was signed by a different certificate; refusing a signer change'
