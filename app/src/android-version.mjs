// Shared by the main release resolver and the Android updater. Keep the bounds in sync with
// Android's published limit and with the native Kotlin policy (which also checks downloaded APKs).
export const MAX_VERSION_CODE = 2_100_000_000;
export const ANDROID_APPLICATION_ID = "io.github.quer3q.ps5_dump_forge";
export const ANDROID_REPOSITORY = "sarbazips-del/ps5-dump-forge";

/** Stable, unambiguous SemVer: no leading zeroes, suffixes, or parts that alias another version. */
export function parseStableVersion(value) {
  if (typeof value !== "string" || !/^(0|[1-9]\d{0,3})\.(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})$/.test(value)) return null;
  const [major, minor, patch] = value.split(".").map(Number);
  const code = major * 1_000_000 + minor * 1_000 + patch;
  if (major > 2100 || minor > 999 || patch > 999 || code < 1 || code > MAX_VERSION_CODE) return null;
  return { version: value, major, minor, patch, code };
}

export function versionFromTag(tag) {
  if (typeof tag !== "string" || !tag.startsWith("v")) return null;
  return parseStableVersion(tag.slice(1));
}

export function versionCode(version) {
  const parsed = parseStableVersion(version);
  if (!parsed) throw new Error(`unsupported stable version: ${String(version)} (expected vX.Y.Z; major 0..2100, minor/patch 0..999, code 1..${MAX_VERSION_CODE})`);
  return parsed.code;
}

export function compareVersions(left, right) {
  const a = parseStableVersion(left);
  const b = parseStableVersion(right);
  if (!a || !b) throw new Error(`cannot compare unsupported versions: ${String(left)}, ${String(right)}`);
  return a.major - b.major || a.minor - b.minor || a.patch - b.patch;
}

export function isCandidateUpdate(installedVersion, installedCode, candidateVersion, candidateCode) {
  const installed = parseStableVersion(installedVersion);
  const candidate = parseStableVersion(candidateVersion);
  return !!installed && !!candidate && Number.isSafeInteger(installedCode) && installedCode === installed.code &&
    installedCode >= 1 && installedCode <= MAX_VERSION_CODE && Number.isSafeInteger(candidateCode) && candidateCode === candidate.code &&
    candidateCode > installedCode && compareVersions(candidateVersion, installedVersion) > 0;
}

export function androidAssetName(version) {
  versionCode(version);
  return `ps5-dump-forge-${version}-android-arm64-v8a.apk`;
}

export function androidChecksumName(version) {
  return `${androidAssetName(version)}.sha256`;
}

export function androidDownloadUrl(version) {
  return `https://github.com/${ANDROID_REPOSITORY}/releases/download/v${version}/${androidAssetName(version)}`;
}

export function androidChecksumUrl(version) {
  return `${androidDownloadUrl(version)}.sha256`;
}
