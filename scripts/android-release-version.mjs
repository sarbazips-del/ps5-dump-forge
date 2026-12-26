#!/usr/bin/env node
// Resolves the existing Cargo workspace version; never introduces an Android-only version source.
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { ANDROID_APPLICATION_ID, androidAssetName, androidChecksumName, parseStableVersion, versionCode } from "../app/src/android-version.mjs";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(root, p), "utf8");

export function resolveRelease({ tag, versionOverride, githubOutput } = {}) {
  const cargo = read("Cargo.toml");
  const workspace = cargo.split("[workspace.package]")[1]?.split(/^\[/m)[0] ?? "";
  const match = /^version\s*=\s*"([^"]+)"\s*$/m.exec(workspace);
  if (!match) throw new Error("Cargo.toml [workspace.package] version is missing");
  const cargoVersion = match[1];
  const tauri = JSON.parse(read("app/src-tauri/tauri.conf.json"));
  const npm = JSON.parse(read("app/package.json"));
  if (tauri.version !== cargoVersion || npm.version !== cargoVersion) {
    throw new Error(`versions differ: Cargo.toml ${cargoVersion}, tauri.conf.json ${tauri.version}, package.json ${npm.version}`);
  }
  if (tauri.identifier.replaceAll("-", "_") !== ANDROID_APPLICATION_ID) {
    throw new Error(`Tauri identifier no longer matches the Android applicationId ${ANDROID_APPLICATION_ID}`);
  }
  if (tag && /^v\d+\.\d+\.\d+[-+]android(?:[.-]|$)/.test(tag)) throw new Error(`Android-only tags are forbidden: ${tag}`);
  if (tag && tag !== `v${cargoVersion}`) throw new Error(`tag ${tag} does not match Cargo.toml version ${cargoVersion}`);
  const version = versionOverride ?? cargoVersion;
  const stable = parseStableVersion(version) !== null;
  if (versionOverride && !stable) throw new Error("test version overrides must be stable X.Y.Z");
  if (versionOverride && tag) throw new Error("a test version override cannot be used for a tagged release");
  if (tag && !stable && !/^v\d+\.\d+\.\d+[-+][0-9A-Za-z.-]+$/.test(tag)) throw new Error(`invalid main release tag: ${tag}`);
  const code = stable ? versionCode(version) : null;
  const result = { tag: tag ?? `v${version}`, version, code, stable, applicationId: ANDROID_APPLICATION_ID,
    apk: stable ? androidAssetName(version) : null, checksum: stable ? androidChecksumName(version) : null };
  if (githubOutput) {
    const outputs = { tag: result.tag, version: result.version, code: result.code ?? "", stable: String(result.stable),
      apk: result.apk ?? "", checksum: result.checksum ?? "" };
    fs.appendFileSync(githubOutput, Object.entries(outputs).map(([k, v]) => `${k}=${v}`).join("\n") + "\n");
  }
  return result;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const args = process.argv.slice(2);
    const option = (name) => { const i = args.indexOf(name); return i < 0 ? undefined : args[i + 1]; };
    if (args.some((a) => a.startsWith("--") && !["--tag", "--test-version", "--github-output"].includes(a))) throw new Error("usage: android-release-version.mjs [--tag vX.Y.Z] [--test-version X.Y.Z] [--github-output file]");
    const result = resolveRelease({ tag: option("--tag"), versionOverride: option("--test-version"), githubOutput: option("--github-output") });
    console.log(JSON.stringify(result));
  } catch (e) {
    console.error(`Android release version: ${e.message}`);
    process.exitCode = 1;
  }
}
