#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import { execFileSync, spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { ANDROID_REPOSITORY, MAX_VERSION_CODE, androidAssetName, compareVersions, versionCode, versionFromTag } from "../app/src/android-version.mjs";

export function assertMainCommit(commit, { cwd = process.cwd(), main = "refs/remotes/origin/main" } = {}) {
  if (!/^[a-f0-9]{40}$/i.test(commit)) throw new Error("commit must be a full Git SHA");
  const result = spawnSync("git", ["merge-base", "--is-ancestor", commit, main], { cwd, encoding: "utf8" });
  if (result.error) throw new Error(`cannot check main ancestry: ${result.error.message}`);
  if (result.status === 1) throw new Error(`tag commit ${commit} is not on main (${main}); refusing to publish from another branch`);
  if (result.status !== 0) throw new Error(`cannot check main ancestry (${main}): ${String(result.stderr ?? "").trim() || `git exited ${result.status}`}`);
}

export function inspectHistory(releases, tag, version, floor = 0, commit = "") {
  if (!Array.isArray(releases)) throw new Error("GitHub releases must be an array");
  if (!Number.isSafeInteger(floor) || floor < 0 || floor > MAX_VERSION_CODE) throw new Error("invalid Android versionCode floor");
  const current = versionCode(version);
  if (current <= floor) throw new Error(`versionCode ${current} is not greater than configured floor ${floor}`);
  const same = releases.find((r) => r && r.tag_name === tag);
  if (same) throw new Error(`release/tag ${tag} already exists (${same.draft ? "draft" : "published"}); refusing to overwrite it`);
  if (commit && !/^[a-f0-9]{40}$/i.test(commit)) throw new Error("commit must be a full Git SHA");
  const stable = releases.filter((r) => r && r.draft === false && r.prerelease === false && versionFromTag(r.tag_name));
  stable.sort((a, b) => compareVersions(versionFromTag(b.tag_name).version, versionFromTag(a.tag_name).version));
  if (stable.length && compareVersions(version, versionFromTag(stable[0].tag_name).version) <= 0) {
    throw new Error(`${tag} is not newer than published main release ${stable[0].tag_name}; refusing to move latest`);
  }
  const previous = stable.find((r) => Array.isArray(r.assets) && r.assets.some((a) => a?.name === androidAssetName(versionFromTag(r.tag_name).version) && a.state === "uploaded" && a.size > 0));
  if (!previous) return { previous_tag: "", previous_apk: "", previous_code: "" };
  const v = versionFromTag(previous.tag_name).version;
  const code = versionCode(v);
  if (current <= code) throw new Error(`versionCode ${current} is not greater than ${previous.tag_name} (${code})`);
  return { previous_tag: previous.tag_name, previous_apk: androidAssetName(v), previous_code: String(code) };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const args = process.argv.slice(2);
    const option = (name) => { const i = args.indexOf(name); return i < 0 ? undefined : args[i + 1]; };
    const tag = option("--tag"), version = option("--version"), input = option("--releases"), output = option("--github-output"), commit = option("--commit");
    if (!tag || !version) throw new Error("usage: android-release-history.mjs --tag vX.Y.Z --version X.Y.Z [--commit SHA] [--releases file] [--github-output file]");
    if (commit) assertMainCommit(commit);
    const repo = process.env.GH_REPO || ANDROID_REPOSITORY;
    const raw = input ? fs.readFileSync(input, "utf8") : execFileSync("gh", ["api", "--paginate", "--slurp", `repos/${repo}/releases?per_page=100`], { encoding: "utf8" });
    const parsed = JSON.parse(raw);
    const releases = Array.isArray(parsed) && Array.isArray(parsed[0]) ? parsed.flat() : parsed;
    const floor = process.env.ANDROID_MIN_VERSION_CODE ? Number(process.env.ANDROID_MIN_VERSION_CODE) : 0;
    const result = inspectHistory(releases, tag, version, floor, commit);
    if (output) fs.appendFileSync(output, Object.entries(result).map(([k, v]) => `${k}=${v}`).join("\n") + "\n");
    console.log(JSON.stringify(result));
  } catch (e) {
    console.error(`Android release history: ${e.message}`);
    process.exitCode = 1;
  }
}
