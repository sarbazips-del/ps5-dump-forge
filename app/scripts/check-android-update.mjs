// Android release/updater safety tests; plain Node, no network or signing material.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { ANDROID_APPLICATION_ID, ANDROID_REPOSITORY, MAX_VERSION_CODE, androidAssetName, androidChecksumName, androidChecksumUrl, androidDownloadUrl, compareVersions, isCandidateUpdate, parseStableVersion, versionCode, versionFromTag } from "../src/android-version.mjs";
import { resolveRelease } from "../../scripts/android-release-version.mjs";
import { assertMainCommit, inspectHistory } from "../../scripts/android-release-history.mjs";
const U = await import("../src/android-update.ts");

const installed = { versionName: "0.7.2", versionCode: 7002, arm64: true, applicationId: ANDROID_APPLICATION_ID };
const hash = "a".repeat(64);
const asset = (v, overrides = {}) => ({ name: androidAssetName(v), state: "uploaded", size: 100, browser_download_url: androidDownloadUrl(v), digest: `sha256:${hash}`, ...overrides });
const checksum = (v, overrides = {}) => ({ name: androidChecksumName(v), state: "uploaded", size: 80, browser_download_url: androidChecksumUrl(v), ...overrides });
const release = (v, overrides = {}) => ({ tag_name: `v${v}`, draft: false, prerelease: false, assets: [asset(v), checksum(v)], ...overrides });
const response = (value, status = 200, headers) => new Response(typeof value === "string" ? value : JSON.stringify(value), { status, headers });

assert.equal(versionCode("0.7.2"), 7002);
assert.equal(versionCode("0.8.0"), 8000);
assert.equal(versionCode("1.2.3"), 1_002_003);
assert.equal(versionCode("2100.0.0"), MAX_VERSION_CODE);
for (const v of ["0.0.0", "01.2.3", "1.02.3", "1.2.03", "1.2.3-pre", "1.2.3+build", "1.1000.0", "2100.0.1", "2101.0.0", "-1.2.3", "1.2", "", null]) assert.equal(parseStableVersion(v), null, String(v));
assert.equal(versionFromTag("v0.8.0")?.version, "0.8.0");
assert.equal(versionFromTag("v0.8.0-android"), null);
assert.equal(compareVersions("0.10.0", "0.9.99") > 0, true);
assert.equal(isCandidateUpdate("0.7.2", 7002, "0.8.0", 8000), true);
assert.equal(isCandidateUpdate("0.7.2", 8001, "0.8.0", 8000), false);
assert.equal(isCandidateUpdate("0.7.2", 7003, "0.8.0", 8000), false);
assert.equal(isCandidateUpdate("0.8.0", 8000, "0.7.2", 7002), false);
assert.equal(isCandidateUpdate("0.7.2", 7002, "0.8.0", 7999), false);
assert.equal(androidAssetName("0.8.0"), "ps5-dump-forge-0.8.0-android-arm64-v8a.apk");
assert.equal(androidChecksumName("0.8.0"), "ps5-dump-forge-0.8.0-android-arm64-v8a.apk.sha256");
assert.equal(androidDownloadUrl("0.8.0"), `https://github.com/${ANDROID_REPOSITORY}/releases/download/v0.8.0/ps5-dump-forge-0.8.0-android-arm64-v8a.apk`);

const candidate = U.androidCandidates([release("0.7.2"), release("0.8.0"), release("0.9.0"), release("0.10.0", { prerelease: true }), release("0.11.0", { draft: true })], installed);
assert.deepEqual(candidate.map((x) => x.version), ["0.9.0", "0.8.0"]);
for (const bad of [
  release("0.8.0", { assets: [asset("0.8.0", { name: "other.apk" }), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0", { browser_download_url: "https://example.invalid/apk" }), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0", { state: "starter" }), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0", { size: 0 }), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0", { digest: "sha256:bad" }), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0"), checksum("0.8.0", { name: "SHA256SUMS" })] }),
  release("0.8.0", { assets: [asset("0.8.0"), asset("0.8.0"), checksum("0.8.0")] }),
  release("0.8.0", { assets: [asset("0.8.0"), checksum("0.8.0", { size: 4097 })] }),
  release("0.8.0", { tag_name: "v0.8.0-android" }),
]) assert.deepEqual(U.androidCandidates([bad], installed), []);
assert.deepEqual(U.androidCandidates([release("0.8.0")], { ...installed, arm64: false }), []);
assert.deepEqual(U.androidCandidates([release("0.8.0")], { ...installed, applicationId: "other" }), []);
assert.deepEqual(U.androidCandidates([release("0.8.0"), release("0.8.0")], installed), [], "ambiguous duplicate tag");

const apk = androidAssetName("0.8.0");
for (const text of [hash, `${hash}\n`, `${hash}  ${apk}\n`, `${hash.toUpperCase()} *${apk}\r\n`]) assert.equal(U.parseAndroidChecksum(text, apk), hash);
for (const text of ["", "bad", `${hash}  wrong.apk`, `${hash}\n${hash}`, `${hash}\n\n`, `${hash}  ${apk}\n${hash}`, `${hash}  ./${apk}`, "a".repeat(4097)]) assert.equal(U.parseAndroidChecksum(text, apk), null);

const byUrl = (data) => async (url, init) => {
  assert.equal(init.cache, "no-store"); assert.equal(init.credentials, "omit"); assert.ok(init.signal);
  if (url === U.ANDROID_RELEASES_URL) return response(data.releases ?? []);
  if (data[url] !== undefined) return data[url];
  throw new Error(`unexpected ${url}`);
};
assert.deepEqual(await U.checkAndroidUpdate(installed, byUrl({ releases: [release("0.8.0")], [androidChecksumUrl("0.8.0")]: response(`${hash}  ${apk}\n`) })), { version: "0.8.0", versionCode: 8000, asset: apk, checksumAsset: `${apk}.sha256`, checksum: hash, size: 100 });
assert.equal(await U.checkAndroidUpdate(installed, byUrl({ releases: [release("0.8.0")], [androidChecksumUrl("0.8.0")]: response(`${"b".repeat(64)}  ${apk}`) })), null, "API digest and sidecar must agree");
assert.equal(await U.checkAndroidUpdate(installed, byUrl({ releases: [release("0.8.0")], [androidChecksumUrl("0.8.0")]: response(`${hash}  wrong.apk`) })), null);
assert.equal((await U.checkAndroidUpdate(installed, byUrl({ releases: [release("0.9.0"), release("0.8.0")], [androidChecksumUrl("0.9.0")]: response("", 404), [androidChecksumUrl("0.8.0")]: response(hash) })))?.version, "0.8.0");
await assert.rejects(U.checkAndroidUpdate(installed, byUrl({ releases: [release("0.8.0")], [androidChecksumUrl("0.8.0")]: response("", 500) })), (e) => e.code === "http" && e.status === 500);
await assert.rejects(U.checkAndroidUpdate(installed, async () => response("", 403)), (e) => e.code === "rate-limit");
await assert.rejects(U.checkAndroidUpdate(installed, async () => response("not JSON")), (e) => e.code === "invalid");
await assert.rejects(U.checkAndroidUpdate(installed, async () => { throw new TypeError("offline"); }), (e) => e.code === "offline");
await assert.rejects(U.checkAndroidUpdate({ ...installed, arm64: false }, async () => { throw new Error("must not fetch"); }), (e) => e.code === "incompatible");
await assert.rejects(U.checkAndroidUpdate({ ...installed, versionCode: 7003 }, async () => { throw new Error("must not fetch"); }), (e) => e.code === "package");
const controller = new AbortController(); controller.abort();
await assert.rejects(U.checkAndroidUpdate(installed, async () => { throw new Error("must not fetch"); }, controller.signal), (e) => e.code === "cancelled");
const realTimeout = globalThis.setTimeout;
try {
  globalThis.setTimeout = (f, ms, ...rest) => realTimeout(f, ms === U.ANDROID_CHECK_TIMEOUT ? 5 : ms, ...rest);
  await assert.rejects(U.checkAndroidUpdate(installed, async (_, init) => new Promise((_ok, reject) => init.signal.addEventListener("abort", () => reject(new DOMException("aborted", "AbortError"))))), (e) => e.code === "timeout");
} finally { globalThis.setTimeout = realTimeout; }

const page2 = `${U.ANDROID_RELEASES_URL}&page=2`;
const pages = async (url) => url === U.ANDROID_RELEASES_URL ? response([release("0.8.0")], 200, { Link: `<${page2}>; rel="next"` }) : url === page2 ? response([release("0.9.0")]) : response("", 404);
assert.deepEqual((await U.listAndroidReleases(pages)).map((r) => r.tag_name), ["v0.8.0", "v0.9.0"]);

const main = resolveRelease();
assert.equal(main.tag, `v${main.version}`);
assert.equal(main.code, versionCode(main.version));
assert.equal(resolveRelease({ versionOverride: "0.8.0" }).apk, apk);
assert.throws(() => resolveRelease({ tag: "v0.8.0-android" }), /Android-only/);
assert.throws(() => resolveRelease({ tag: "v0.8.0-android-beta" }), /Android-only/);
assert.throws(() => resolveRelease({ tag: "v0.8.0+android" }), /Android-only/);
assert.throws(() => resolveRelease({ tag: main.tag, versionOverride: "0.8.0" }), /override/);
assert.deepEqual(inspectHistory([], "v0.8.0", "0.8.0"), { previous_tag: "", previous_apk: "", previous_code: "" });
assert.equal(inspectHistory([release("0.7.2")], "v0.8.0", "0.8.0").previous_code, "7002");
assert.throws(() => inspectHistory([release("0.8.0")], "v0.8.0", "0.8.0"), /already exists/);
assert.throws(() => inspectHistory([release("0.9.0")], "v0.8.0", "0.8.0"), /not newer/);
assert.throws(() => inspectHistory([], "v0.8.0", "0.8.0", 8000), /floor/);
assert.equal(inspectHistory([release("0.7.2", { prerelease: true })], "v0.8.0", "0.8.0").previous_tag, "");

const temp = mkdtempSync(path.join(tmpdir(), "forge-main-history-"));
const git = (args) => execFileSync("git", args, { cwd: temp, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }).trim();
try {
  git(["init", "-b", "main"]);
  git(["-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "base"]);
  const base = git(["rev-parse", "HEAD"]);
  git(["checkout", "-b", "feature"]);
  git(["-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "feature"]);
  const feature = git(["rev-parse", "HEAD"]);
  git(["checkout", "main"]);
  git(["-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "main"]);
  const main = git(["rev-parse", "HEAD"]);
  git(["update-ref", "refs/remotes/origin/main", main]);
  assert.doesNotThrow(() => assertMainCommit(main, { cwd: temp }));
  assert.doesNotThrow(() => assertMainCommit(base, { cwd: temp }));
  assert.throws(() => assertMainCommit(feature, { cwd: temp }), /not on main/);
  assert.throws(() => assertMainCommit("bad", { cwd: temp }), /full Git SHA/);
} finally { rmSync(temp, { recursive: true, force: true }); }

let metadata = installed, lookups = 0, finish;
const discovery = U.androidDiscovery(async () => { lookups++; return metadata; }, async (i) => new Promise((resolve) => { finish = () => resolve(i.versionName === "0.8.0" ? null : { version: "0.8.0", versionCode: 8000, asset: apk, checksumAsset: `${apk}.sha256`, checksum: hash, size: 100 }); }));
const first = discovery(), concurrent = discovery();
assert.equal(first, concurrent, "concurrent checks share one request");
await new Promise(setImmediate);
assert.equal(lookups, 1);
finish(); assert.equal((await first)?.version, "0.8.0");
metadata = { ...installed, versionName: "0.8.0", versionCode: 8000 };
const afterInstall = discovery();
await new Promise(setImmediate);
finish(); assert.equal(await afterInstall, null, "the next check rereads package metadata");
assert.equal(lookups, 2);
let attempts = 0;
const retry = U.androidDiscovery(async () => { if (++attempts === 1) throw new Error("offline"); return installed; }, async () => null);
await assert.rejects(retry(), /offline/); assert.equal(await retry(), null); assert.equal(attempts, 2);
console.log("Android updater: canonical version/assets, stable ordering, checksum integrity, GitHub failures, pagination, fresh package state and release history");
