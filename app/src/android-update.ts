// Android-only discovery. Desktop/PS5 retain their existing exact platform selectors and URLs.
import { ANDROID_APPLICATION_ID, ANDROID_REPOSITORY, MAX_VERSION_CODE, androidAssetName, androidChecksumName, androidChecksumUrl, androidDownloadUrl, compareVersions, isCandidateUpdate, parseStableVersion, versionFromTag } from "./android-version.mjs";

export const ANDROID_RELEASES_URL = `https://api.github.com/repos/${ANDROID_REPOSITORY}/releases?per_page=100`;
export const ANDROID_CHECK_TIMEOUT = 15_000;
export const MAX_APK_SIZE = 512 * 1024 * 1024;
export interface InstalledAndroid { versionName: string; versionCode: number; arm64: boolean; applicationId: string }
export interface AndroidCandidate { version: string; versionCode: number; asset: string; checksumAsset: string; checksum: string; size: number }
export type AndroidErrorCode = "offline" | "timeout" | "rate-limit" | "http" | "invalid" | "checksum" | "incompatible" | "unsupported" | "package" | "signature" | "permission" | "cancelled" | "installer" | "busy";
export class AndroidUpdateError extends Error {
  code: AndroidErrorCode;
  status?: number;
  constructor(code: AndroidErrorCode, status?: number) { super(code); this.code = code; this.status = status; }
}

/** Concurrent checks share one request; later checks read the installed package again. */
export function androidDiscovery(info: () => Promise<InstalledAndroid>, find: (installed: InstalledAndroid) => Promise<AndroidCandidate | null>): () => Promise<AndroidCandidate | null> {
  let pending: Promise<AndroidCandidate | null> | null = null;
  return () => {
    if (pending) return pending;
    const request = Promise.resolve().then(info).then(find);
    pending = request;
    const clear = () => { if (pending === request) pending = null; };
    void request.then(clear, clear);
    return request;
  };
}

const record = (v: unknown): Record<string, unknown> | null => typeof v === "object" && v !== null && !Array.isArray(v) ? v as Record<string, unknown> : null;
const positive = (v: unknown): v is number => typeof v === "number" && Number.isSafeInteger(v) && v > 0 && v <= MAX_APK_SIZE;

function exactAsset(release: Record<string, unknown>, name: string, url: string) {
  if (!Array.isArray(release.assets)) return null;
  const matches = release.assets.map(record).filter((a) => a?.name === name);
  if (matches.length !== 1) return null;
  const a = matches[0]!;
  if (a.state !== "uploaded" || !positive(a.size) || a.browser_download_url !== url) return null;
  return a;
}

/** Highest first; only stable main tags with exactly named, uploaded, nonempty APK and checksum assets. */
export function androidCandidates(releases: unknown, installed: InstalledAndroid): { version: string; code: number; size: number; checksumSize: number; digest: string | null }[] {
  if (!Array.isArray(releases) || !installed.arm64 || installed.applicationId !== ANDROID_APPLICATION_ID) return [];
  const candidates = [];
  const versions = new Map<string, number>();
  for (const value of releases) {
    const r = record(value);
    if (!r || r.draft !== false || r.prerelease !== false) continue;
    const parsed = versionFromTag(r.tag_name);
    if (!parsed || !isCandidateUpdate(installed.versionName, installed.versionCode, parsed.version, parsed.code)) continue;
    versions.set(parsed.version, (versions.get(parsed.version) ?? 0) + 1);
    const name = androidAssetName(parsed.version), checksum = androidChecksumName(parsed.version);
    const apk = exactAsset(r, name, androidDownloadUrl(parsed.version));
    const sum = exactAsset(r, checksum, androidChecksumUrl(parsed.version));
    if (!apk || !sum || (sum.size as number) > 4096) continue;
    const digest = typeof apk.digest === "string" ? /^sha256:([a-fA-F0-9]{64})$/.exec(apk.digest)?.[1]?.toLowerCase() ?? null : null;
    if (typeof apk.digest === "string" && apk.digest !== null && !/^sha256:[a-fA-F0-9]{64}$/.test(apk.digest)) continue;
    candidates.push({ version: parsed.version, code: parsed.code, size: apk.size as number, checksumSize: sum.size as number, digest });
  }
  return candidates.filter((c) => versions.get(c.version) === 1).sort((a, b) => compareVersions(b.version, a.version));
}

/** Accepts sha256sum's plain/asterisk filename forms or a single bare hash. Rejects ambiguity. */
export function parseAndroidChecksum(text: unknown, asset: string): string | null {
  if (typeof text !== "string" || text.length > 4096) return null;
  const lines = text.replace(/\r\n/g, "\n").split("\n");
  if (lines[lines.length - 1] === "") lines.pop();
  if (lines.length !== 1) return null;
  const line = lines[0];
  const bare = /^([a-fA-F0-9]{64})$/.exec(line);
  if (bare) return bare[1].toLowerCase();
  const named = /^([a-fA-F0-9]{64})[ \t]+\*?([^\r\n]+)$/.exec(line);
  return named && named[2] === asset ? named[1].toLowerCase() : null;
}

function nextPage(link: string | null): string | null {
  if (!link) return null;
  for (const part of link.split(",")) {
    const match = /<([^>]+)>;\s*rel="next"/.exec(part);
    if (!match) continue;
    try {
      const u = new URL(match[1]);
      const page = u.searchParams.get("page") ?? "", perPage = u.searchParams.get("per_page");
      if (u.origin === "https://api.github.com" && !u.username && !u.password && !u.hash && u.pathname === `/repos/${ANDROID_REPOSITORY}/releases` && (perPage === null || perPage === "100") && /^[1-9]\d*$/.test(page)) return u.href;
    } catch { /* malformed Link */ }
  }
  return null;
}

async function request(url: string, f: typeof fetch, signal?: AbortSignal): Promise<{ response: Response; text: string }> {
  const controller = new AbortController();
  const cancel = () => controller.abort();
  if (signal?.aborted) throw new AndroidUpdateError("cancelled");
  signal?.addEventListener("abort", cancel, { once: true });
  const timer = setTimeout(cancel, ANDROID_CHECK_TIMEOUT);
  try {
    const response = await f(url, { cache: "no-store", credentials: "omit", redirect: "follow", signal: controller.signal, headers: { Accept: url.startsWith("https://api.github.com/") ? "application/vnd.github+json" : "text/plain" } });
    if (response.status === 403 || response.status === 429) throw new AndroidUpdateError("rate-limit", response.status);
    if (!response.ok) throw new AndroidUpdateError("http", response.status);
    return { response, text: await response.text() };
  } catch (e) {
    if (signal?.aborted) throw new AndroidUpdateError("cancelled");
    if (e instanceof AndroidUpdateError) throw e;
    if (e instanceof Error && (e.name === "AbortError" || e.name === "TimeoutError")) throw new AndroidUpdateError("timeout");
    throw new AndroidUpdateError("offline");
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener("abort", cancel);
  }
}

/** The GitHub releases list, not /latest. Follow only same-repository API pagination. */
export async function listAndroidReleases(f: typeof fetch = fetch, signal?: AbortSignal): Promise<unknown[]> {
  const releases: unknown[] = [], seen = new Set<string>();
  let url: string | null = ANDROID_RELEASES_URL;
  while (url && !seen.has(url)) {
    seen.add(url);
    const { response, text } = await request(url, f, signal);
    let page: unknown;
    try { page = JSON.parse(text); } catch { throw new AndroidUpdateError("invalid"); }
    if (!Array.isArray(page)) throw new AndroidUpdateError("invalid");
    releases.push(...page);
    url = nextPage(response.headers.get("link"));
  }
  return releases;
}

export async function checkAndroidUpdate(installed: InstalledAndroid, f: typeof fetch = fetch, signal?: AbortSignal): Promise<AndroidCandidate | null> {
  const current = parseStableVersion(installed.versionName);
  if (installed.applicationId !== ANDROID_APPLICATION_ID || !current || !Number.isSafeInteger(installed.versionCode) || installed.versionCode !== current.code || installed.versionCode < 1 || installed.versionCode > MAX_VERSION_CODE) throw new AndroidUpdateError("package");
  if (!installed.arm64) throw new AndroidUpdateError("incompatible");
  const releases = await listAndroidReleases(f, signal);
  for (const c of androidCandidates(releases, installed)) {
    let text: string;
    try { ({ text } = await request(androidChecksumUrl(c.version), f, signal)); }
    catch (e) { if (e instanceof AndroidUpdateError && e.code === "http" && e.status === 404) continue; throw e; }
    if (text.length > 4096) continue;
    const checksum = parseAndroidChecksum(text, androidAssetName(c.version));
    if (!checksum || (c.digest && checksum !== c.digest)) continue;
    return { version: c.version, versionCode: c.code, asset: androidAssetName(c.version), checksumAsset: androidChecksumName(c.version), checksum, size: c.size };
  }
  return null;
}
