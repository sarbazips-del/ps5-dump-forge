// The desktop app's transport: Tauri IPC, Tauri events and Forge's own picker over `list_dir`.

import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { getCurrentWebview } from "@tauri-apps/api/webview";

import { basename } from "./paths";
import { picker, type Listing, type SavedDevices } from "./Picker";
import type { DropEvent, Transport, Unlisten } from "./transport";
import { AndroidUpdateError, androidDiscovery, checkAndroidUpdate, type AndroidCandidate, type InstalledAndroid } from "./android-update";

const IS_ANDROID = /Android/i.test(navigator.userAgent);

/** This device's roots in the picker: the home folder and the volume folders there are (Windows:
 * each drive A: to Z:; Linux: also every mounted disk), checked for existence only by
 * `local_roots`; a root lists when opened. */
async function localRoots(): Promise<Listing> {
  const [home, vols] = await Promise.all([invoke<string | null>("home_folder"), invoke<string[]>("local_roots")]);
  const paths = [...new Set(home === null ? vols : [home, ...vols])];
  return { path: null, parent: null, entries: paths.map((p) => ({ name: basename(p) || p, path: p, dir: true, size: null })) };
}

/** Forge's picker: this device's folders and, while another device is online, a tab for each. */
const androidFiles = IS_ANDROID ? {
  import: (directory: boolean, multiple: boolean, destination?: string) => invoke<string[]>("android_files_pick", { directory, multiple, destination: destination ?? null }),
  export: (path: string) => invoke<boolean>("android_files_export", { path }),
} : undefined;

const { pick, pickFiles } = picker({
  list: (path) => (path === null ? localRoots() : invoke("list_dir", { path })),
  saved: () => invoke<SavedDevices>("connect_state"),
  import: androidFiles?.import,
});

/** The webview's drag and drop (Tauri 2 keeps it on, so the page sees no HTML5 file drops).
 * The page wants CSS pixels. Tauri labels the position physical, but only WebView2 (Windows)
 * reports device pixels: wry passes macOS's NSView points and GTK's logical units through
 * unscaled, so dividing those by the pixel ratio put a Retina drop at half its place. */
const PHYSICAL_DROPS = /Windows/.test(navigator.userAgent);
function onDrop(f: (d: DropEvent) => void, over?: (at: { x: number; y: number } | null) => void): Unlisten {
  let stop: Unlisten | null = null;
  let gone = false;
  void getCurrentWebview()
    .onDragDropEvent(({ payload: e }) => {
      if (e.type === "leave") return over?.(null);
      const r = PHYSICAL_DROPS ? window.devicePixelRatio || 1 : 1;
      const at = { x: e.position.x / r, y: e.position.y / r };
      if (e.type !== "drop") return over?.(at);
      over?.(null);
      const items = e.paths.map((path) => ({ name: basename(path), path }));
      if (items.length > 0) f({ ...at, items });
    })
    .then((u) => (gone ? u() : (stop = u)))
    .catch((e) => console.error("drag and drop unavailable", e));
  return () => {
    gone = true;
    stop?.();
  };
}

let selfUpdates = false;
let android = IS_ANDROID;
let androidCandidate: AndroidCandidate | null = null;

function nativeError(e: unknown): never {
  if (e === "not-found") throw new AndroidUpdateError("http", 404);
  if (typeof e === "string" && ["offline", "timeout", "rate-limit", "http", "invalid", "checksum", "incompatible", "unsupported", "package", "signature", "permission", "cancelled", "installer", "busy"].includes(e)) throw new AndroidUpdateError(e as AndroidUpdateError["code"]);
  if (e instanceof Error) throw e;
  throw new AndroidUpdateError("unsupported");
}

const nativeFetch: typeof fetch = async (input, init) => {
  const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
  const match = /^https:\/\/github\.com\/sarbazips-del\/ps5-dump-forge\/releases\/download\/v([^/]+)\/[^/]+\.apk\.sha256$/.exec(url);
  if (!match) return fetch(input, init);
  if (init?.signal?.aborted) throw new AndroidUpdateError("cancelled");
  const result = await invoke<{ text: string }>("android_update_checksum", { version: match[1] }).catch(nativeError);
  return new Response(result.text, { status: 200 });
};

const findAndroidUpdate = androidDiscovery(
  () => invoke<InstalledAndroid>("android_update_info").catch(nativeError),
  (installed) => checkAndroidUpdate(installed, nativeFetch),
);

export async function discoverAndroidUpdate(): Promise<string | null> {
  if (!android) return null;
  try {
    androidCandidate = await findAndroidUpdate();
    return androidCandidate?.version ?? null;
  } catch (e) {
    androidCandidate = null;
    throw e;
  }
}

export async function installAndroidUpdate(version: string): Promise<void> {
  if (!android || !androidCandidate || androidCandidate.version !== version) throw new AndroidUpdateError("invalid");
  const { checksum, size } = androidCandidate;
  let last = -1;
  let downloading = true;
  const timer = setInterval(() => {
    void invoke<{ done: number; total: number; active: boolean }>("android_update_status").then((s) => {
      if (downloading && s.done !== last) {
        last = s.done;
        window.dispatchEvent(new CustomEvent("forge-android-progress", { detail: { done: s.done, total: s.total, stage: "downloading" } }));
      }
    }).catch(() => {});
  }, 400);
  try {
    await invoke("android_update_download", { version, checksum, size }).catch(nativeError);
    downloading = false;
    window.dispatchEvent(new CustomEvent("forge-android-progress", { detail: { done: size, total: size, stage: "installing" } }));
    await invoke("android_update_install", { version, checksum, size }).catch(nativeError);
  } finally { downloading = false; clearInterval(timer); }
}

export async function cancelAndroidUpdate(): Promise<void> {
  await invoke("android_update_cancel").catch(nativeError);
}

export const transport: Transport = {
  web: false,
  call: (cmd, args) => invoke(cmd, args),
  listen: <T,>(event: string, f: (payload: T) => void): Promise<Unlisten> =>
    // The restore event is the http poller's; nothing in the app sends it.
    event === "jobs://restore" ? Promise.resolve(() => {}) : listen<T>(event, (e) => f(e.payload)),
  pick,
  pickFiles,
  hostTree: (path) => invoke("host_tree", { path }),
  useOffline: () => false,
  address: () => null,
  debug: () => false,
  platform: () => Promise.resolve(IS_ANDROID ? "android" : "host"),
  notifications: () => Promise.resolve(null),
  setNotifications: () => Promise.resolve(null),
  updateTarget: async () => {
    const t = await invoke<{ version: string; asset: string; selfUpdate?: boolean; platform?: "android" | "desktop"; repository?: string }>("update_target");
    selfUpdates = t.selfUpdate === true;
    android = t.platform === "android";
    return t;
  },
  startUpdate: (version) => android ? installAndroidUpdate(version) : invoke(selfUpdates ? "install_update" : "open_update", { version }),
  discoverAndroidUpdate,
  cancelAndroidUpdate,
  androidFiles,
  onDrop,
  // A drop here is a host path: an `add` takes it as it is.
  stage: () => Promise.reject("Uploads are for the web page only."),
  forgetJobs: () => Promise.resolve(),
  queueHold: (held) => invoke("queue_hold", { held }),
  queueHeld: () => invoke("queue_held"),
  discardStaged: () => Promise.resolve(),
  connect: (cmd, args) => invoke(`connect_${cmd}`, args),
  connectUpload: () => Promise.reject("uploads come from the http build only"),
  connectDownloadUrl: () => null,
  connectInstall: (keyId, path) => invoke("connect_install", { keyId, path }),
  connectSpeedTest: (keyId, run) => invoke("connect_speed_test", { keyId, run }),
  connectSpeedTestCancel: (keyId, run) => invoke("connect_speed_test_cancel", { keyId, run }),
};
