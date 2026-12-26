# Android ARM64 Release and updater

English · [فارسی](android-release.fa.md)

Android is part of the canonical `sarbazips-del/ps5-dump-forge` main Release, not a separate Android release. The tag is `vX.Y.Z`, with the same commit, Cargo workspace version, Tauri version and npm version. `versionName` is exactly `X.Y.Z`, with no Android suffix. The formula for `versionCode` is `major * 1_000_000 + minor * 1_000 + patch`, with major `0..2100`, minor/patch `0..999`, and a final code in `1..2_100_000_000`. `0.7.2` is `7002`; `0.8.0` is `8000`. A tag push builds all existing platforms and Android together; publishing is gated on Android and creates a **draft** for manual review. `workflow_dispatch` builds artifacts without publishing. Existing public releases are never changed or backfilled.

## Release assets

- `ps5-dump-forge-X.Y.Z-android-arm64-v8a.apk`: raw, signed, non-debuggable, ARM64-only universal APK; not an AAB, ZIP wrapper or split APK.
- `ps5-dump-forge-X.Y.Z-android-arm64-v8a.apk.sha256`: a single `sha256sum` line naming the exact APK, directly beside it on the same GitHub Release.
- `SHA256SUMS`: includes the APK with the existing platform binaries; the sidecar is separate.

For example, tag `v0.8.0` publishes `ps5-dump-forge-0.8.0-android-arm64-v8a.apk` and `ps5-dump-forge-0.8.0-android-arm64-v8a.apk.sha256`. The Android application ID is `io.github.quer3q.ps5_dump_forge`; minimum Android is 7.0 (API 24). The APK includes `lib/arm64-v8a/libps5_dump_forge_gui.so` and no other native ABI.

## Persistent signing

Use an existing persistent signing key or configure one once for the first Android Release. Never commit a keystore or password, print secrets, use a debug key or generate an ephemeral production key. Keep the same certificate for every Release: Android refuses an update signed by a different certificate. If a previous published Android APK exists, CI checks its version code and certificate before building a new one.

GitHub Actions repository secrets:

| Name | Purpose |
|---|---|
| `ANDROID_SIGNING_KEYSTORE_BASE64` | Base64-encoded persistent JKS/PKCS12 keystore; decoded only to runner temp storage, mode `0600`, then removed. |
| `ANDROID_KEY_ALIAS` | Alias inside the persistent keystore. |
| `ANDROID_KEYSTORE_PASSWORD` | Password of that keystore. |
| `ANDROID_KEY_PASSWORD` | Password of the key entry. |

Repository variables:

| Name | Purpose |
|---|---|
| `ANDROID_SIGNING_CERT_SHA256` | Public SHA-256 certificate fingerprint (64 hex characters, optionally colon-separated); must match both the keystore alias and the APK signer. |
| `ANDROID_KEYSTORE_TYPE` | Optional; defaults to `JKS`. Set `PKCS12` when appropriate. |
| `ANDROID_MIN_VERSION_CODE` | Optional integer floor for a previously published Android build outside this repository's Release history; the next code must be greater. |

Local builds require `ANDROID_KEYSTORE_PATH` instead of `ANDROID_SIGNING_KEYSTORE_BASE64`; all other signing names above still apply. Keep the keystore outside the checkout. The build refuses to fall back to a debug or unsigned APK. A dry run also requires the persistent key; it does not publish anything.

## Build and verification

Prerequisites: Node LTS, Rust `1.100.0` from `rust-toolchain.toml` with `aarch64-linux-android`, JDK 21, Android SDK platform 36, build-tools `37.0.0`, NDK `29.0.14206865`, and the checked-in Gradle 9.6.1 wrapper. `ANDROID_HOME`/`ANDROID_SDK_ROOT` and `JAVA_HOME` must point to installed toolchains. The script builds the frontend and runs Tauri's Android ARM64 Release build, verifies ZIP/ELF ABI, manifest ID/version/debuggable/split flags, APK signing and the persistent certificate, then writes the raw APK and checksum into `dist/` (or `DIST_DIR`).

```sh
node scripts/android-release-version.mjs
node scripts/android-release-version.mjs --test-version 0.8.0
node app/scripts/check-android-update.mjs
node app/scripts/check-update.mjs
(cd app && npm ci && npm run build && npm run build:http)
# With persistent signing material supplied securely in the environment:
scripts/release-android.sh
(cd dist && sha256sum --check ps5-dump-forge-0.7.2-android-arm64-v8a.apk.sha256)
# After the Android build has generated Tauri's Gradle project files:
app/src-tauri/gen/android/gradlew -p app/src-tauri/gen/android :app:testUniversalReleaseUnitTest
```

The `--test-version` flag only exercises naming/version resolution; it does not change the main version or create a tag. The local script builds and verifies artifacts; it never creates a tag, Release or upload. The workflow's publish step requires all existing platform jobs and `android`, verifies exact asset names and checksums, and writes a draft only for a real stable tag push whose commit is reachable from `main`. No older Release is edited.

## In-app update safety

The Android updater lists releases from `https://api.github.com/repos/sarbazips-del/ps5-dump-forge/releases?per_page=100`, follows only same-repository API pagination, and ignores drafts, prereleases, Android-only tags, downgrades and releases without exactly one uploaded, nonempty APK and checksum with the expected names/URLs. The checksum sidecar must contain a single valid SHA-256 and, if GitHub supplies its own APK digest, must agree. Desktop/PS5 retain their existing platform selectors and upstream update sources.

The APK is downloaded to private app cache through HTTPS (redirects are restricted to GitHub and its official release asset hosts). The native updater enforces size, SHA-256, package ID, `versionName`/`versionCode`, non-debuggable/non-split flags, ARM64-only native libraries, and the installed signing certificate before opening the Android installer through `FileProvider`. The app never invokes a silent installer or uses public storage. It opens Android's unknown-app permission settings when needed; the user must allow it and confirm the installation. The download can be cancelled and failed/partial files are discarded. An existing install signed by a different key must not be replaced by the updater.
