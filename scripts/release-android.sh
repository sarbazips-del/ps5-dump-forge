#!/usr/bin/env bash
# Build one signed raw ARM64 APK from the main version, then verify it before copying to dist/.
# No fallback to debug/unsigned and no publishing: artifacts are handed to the canonical workflow.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
fail() { echo "release-android.sh: $*" >&2; exit 1; }
RUNNER_TEMP=${RUNNER_TEMP:-${TMPDIR:-/tmp}}
for name in ANDROID_KEYSTORE_PATH ANDROID_KEY_ALIAS ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_PASSWORD ANDROID_SIGNING_CERT_SHA256; do
  [[ -n ${!name:-} ]] || fail "persistent $name is required; no debug or ephemeral signing key is used"
done
[[ -f $ANDROID_KEYSTORE_PATH ]] || fail 'keystore path does not exist'
[[ $ANDROID_KEYSTORE_PATH == /* ]] || ANDROID_KEYSTORE_PATH=$root/$ANDROID_KEYSTORE_PATH
export ANDROID_KEYSTORE_PATH ANDROID_REQUIRE_RELEASE_SIGNING=true
[[ ${ANDROID_SIGNING_CERT_SHA256} =~ ^([A-Fa-f0-9]{2}:){31}[A-Fa-f0-9]{2}$ || ${ANDROID_SIGNING_CERT_SHA256} =~ ^[A-Fa-f0-9]{64}$ ]] || fail 'ANDROID_SIGNING_CERT_SHA256 must be a public SHA-256 certificate fingerprint'
[[ -n ${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}} ]] || fail 'ANDROID_HOME or ANDROID_SDK_ROOT is required'
[[ -n ${JAVA_HOME:-} ]] || fail 'JAVA_HOME (JDK 21) is required'
if [[ -z ${NDK_HOME:-} && -d ${ANDROID_HOME:-$ANDROID_SDK_ROOT}/ndk/29.0.14206865 ]]; then
  export NDK_HOME=${ANDROID_HOME:-$ANDROID_SDK_ROOT}/ndk/29.0.14206865
fi
if [[ -x $JAVA_HOME/bin/keytool ]]; then keytool=$JAVA_HOME/bin/keytool
elif [[ -x $JAVA_HOME/bin/keytool.exe ]]; then keytool=$JAVA_HOME/bin/keytool.exe
else fail 'keytool not found under JAVA_HOME'; fi
[[ -d app/node_modules ]] || (cd app && npm ci --no-audit --no-fund)

scripts/check-versions.sh
if [[ ${GITHUB_REF_TYPE:-} == tag ]]; then
  info=$(node scripts/android-release-version.mjs --tag "$GITHUB_REF_NAME")
else
  info=$(node scripts/android-release-version.mjs)
fi
version=$(node -e 'console.log(JSON.parse(process.argv[1]).version)' "$info")
code=$(node -e 'console.log(JSON.parse(process.argv[1]).code)' "$info")
name=$(node -e 'console.log(JSON.parse(process.argv[1]).apk)' "$info")
[[ $name != null && $code != null ]] || fail 'Android publication requires a stable main X.Y.Z version'
export CARGO_TARGET_DIR=${CARGO_TARGET_DIR:-$root/target}
[[ $CARGO_TARGET_DIR == /* ]] || CARGO_TARGET_DIR=$root/$CARGO_TARGET_DIR
export CARGO_TARGET_DIR

(cd app && npm run build && npm exec -- tauri android build --ci --target aarch64 --apk)
src=app/src-tauri/gen/android/app/build/outputs/apk/universal/release/app-universal-release.apk
[[ -s $src ]] || fail "$src missing (build first)"
[[ -s app/dist/index.html ]] || fail 'the Tauri frontend must have been built before embedding it in Rust'
python3 -I - "$src" "$version" "$code" <<'PY'
import struct, sys, zipfile
from pathlib import Path
p, version, code = sys.argv[1:]
if not Path(p).is_file(): sys.exit('missing APK')
with zipfile.ZipFile(p) as z:
    assert z.testzip() is None, 'corrupt APK ZIP'
    names = z.namelist()
    native = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
    assert native and all(n.startswith('lib/arm64-v8a/') for n in native), native
    assert 'lib/arm64-v8a/libps5_dump_forge_gui.so' in names, native
    for n in native:
        data = z.read(n)
        assert data[:6] == b'\x7fELF\x02\x01' and struct.unpack_from('<H', data, 18)[0] == 183, n
    assert 'AndroidManifest.xml' in names
PY
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
build_tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)
[[ -n $build_tools ]] || fail 'Android build-tools (aapt2/apksigner) are required'
"$build_tools/apksigner" verify --verbose --min-sdk-version 24 "$src"
manifest=$("$build_tools/aapt2" dump badging "$src")
printf '%s\n' "$manifest" | grep -F "package: name='io.github.quer3q.ps5_dump_forge' versionCode='$code' versionName='$version'" >/dev/null || fail 'APK package/version metadata mismatch'
printf '%s\n' "$manifest" | grep -Fx "native-code: 'arm64-v8a'" >/dev/null || fail 'APK native ABI is not exclusively arm64-v8a'
if printf '%s\n' "$manifest" | grep -q 'application-debuggable'; then fail 'APK is debuggable'; fi
if printf '%s\n' "$manifest" | grep -q 'split='; then fail 'APK is a split APK'; fi
if printf '%s\n' "$manifest" | grep -Eq "native-code:.*(armeabi|x86)"; then fail 'APK contains another ABI'; fi
certificate=$("$build_tools/apksigner" verify --print-certs "$src")
[[ $(printf '%s\n' "$certificate" | grep -c 'certificate SHA-256 digest:') == 1 ]] || fail 'APK must have exactly one signing certificate'
actual=$(printf '%s\n' "$certificate" | sed -n 's/.*SHA-256 digest: *//p' | awk 'NR==1 {print}' | tr -d ': ' | tr '[:upper:]' '[:lower:]')
expected=$(printf '%s' "$ANDROID_SIGNING_CERT_SHA256" | tr -d ': ' | tr '[:upper:]' '[:lower:]')
[[ $actual == "$expected" ]] || fail 'APK signer certificate SHA-256 does not match persistent signer'

# Verify the configured key itself as well, without printing secrets (the public digest is safe).
fingerprint=$(mktemp "$RUNNER_TEMP/forge-signing-fingerprint.XXXXXX")
trap 'rm -f "$fingerprint"' EXIT
if ! LC_ALL=C "$keytool" -list -keystore "$ANDROID_KEYSTORE_PATH" -storetype "${ANDROID_KEYSTORE_TYPE:-JKS}" -storepass:env ANDROID_KEYSTORE_PASSWORD -alias "$ANDROID_KEY_ALIAS" -v 2>/dev/null | sed -n 's/.*SHA256: *//p' | awk 'NR==1 {print}' | tr -d ': ' | tr '[:upper:]' '[:lower:]' > "$fingerprint"; then
  fail 'configured keystore alias could not be read'
fi
[[ $(cat "$fingerprint") == "$expected" ]] || fail 'configured keystore alias does not match persistent signer'

dist=${DIST_DIR:-$root/dist}
[[ $dist == /* ]] || dist=$root/$dist
mkdir -p "$dist"
cp "$src" "$dist/$name"
(cd "$dist" && sha256sum -- "$name" > "$name.sha256")
(cd "$dist" && sha256sum --check "$name.sha256")
echo "Android Release verified: $name (versionName $version, versionCode $code; signer SHA-256 $expected)"
