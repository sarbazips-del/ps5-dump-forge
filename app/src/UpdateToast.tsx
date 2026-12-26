// The update toast: checked once per start (update.ts); Later hides it until the app or page closes.

import { useEffect, useRef, useState } from "react";

import { api, errorText, events, prettyBytes, runtimePlatform, web, type UpdateProgress } from "./api";
import { useMessages } from "./i18n";
import english from "./locales/en";
import { Icon } from "./icons";
import { checkUpdate, UPDATE_TIMEOUT } from "./update";
import { transport } from "forge-transport";
import { AndroidUpdateError } from "./android-update";

// One check per start, StrictMode's second mount included; any failure is no toast.
let check: Promise<string | null> | null = null;
// The PS5's page reloads into the new version; a desktop app updates and restarts in place;
// elsewhere the download opens in the browser.
let reloads = false;
let installs = false;
let android = false;
function newer(): Promise<string | null> {
  check ??= api
    .updateTarget()
    .then(async (t) => {
      if (!t) return null;
      reloads = web && (await runtimePlatform()) === "ps5";
      installs = !web && t.selfUpdate === true;
      android = t.platform === "android";
      return t.platform === "android" ? (transport.discoverAndroidUpdate?.() ?? Promise.resolve(null)) : checkUpdate(t);
    })
    .catch(() => null);
  return check;
}

type State = { step: "offer" | "updating" | "opened" } | { step: "failed"; reason: string };

export function UpdateToast(props: { onShow: (shown: boolean) => void }) {
  const t = useMessages().update;
  const [version, setVersion] = useState<string | null>(null);
  const [state, setState] = useState<State>({ step: "offer" });
  const manual = useRef(false);
  const updating = useRef(false);
  useEffect(() => {
    const onManual = (e: Event) => {
      const version = (e as CustomEvent<string>).detail;
      if (typeof version === "string" && !updating.current) {
        // Settings can finish before the automatic target lookup; this event is Android-only.
        android = true; installs = true; reloads = false;
        manual.current = true; setVersion(version); setState({ step: "offer" });
      }
    };
    window.addEventListener("forge-android-update", onManual);
    return () => window.removeEventListener("forge-android-update", onManual);
  }, []);
  const [progress, setProgress] = useState<UpdateProgress | null>(null);
  useEffect(() => {
    let live = true;
    void newer().then((v) => live && !manual.current && setVersion(v));
    return () => {
      live = false;
    };
  }, []);
  useEffect(() => {
    if (!version || !installs) return;
    let live = true;
    const native = (e: Event) => { if (live) setProgress((e as CustomEvent<UpdateProgress>).detail); };
    window.addEventListener("forge-android-progress", native);
    const sub = events.updateProgress((u) => {
      if (live) setProgress(u);
    });
    return () => {
      live = false;
      window.removeEventListener("forge-android-progress", native);
      void sub.then((unlisten) => unlisten());
    };
  }, [version]);
  const { onShow } = props;
  useEffect(() => onShow(version !== null), [version, onShow]);
  // An always-mounted status region holds the title, so screen readers announce the offer and
  // each change of it (a region that mounts already filled is often not read).
  const announce = (text: string) => (
    <span className="visually-hidden" role="status">
      {text}
    </span>
  );
  // The same shape as below (the region, then the toast), so the region is kept, not remounted.
  if (!version) return <>{announce("")}{null}</>;

  const close = () => setVersion(null);
  const cancel = () => { void transport.cancelAndroidUpdate?.().catch(() => {}); };
  const update = async () => {
    if (updating.current) return;
    updating.current = true;
    setProgress(null);
    setState({ step: "updating" });
    try {
      await api.startUpdate(version);
      // The PS5 reloads by itself and the desktop app restarts into the updated copy.
      if (!reloads && !installs) setState({ step: "opened" });
      if (android) setState({ step: "opened" });
    } catch (e) {
      setProgress(null);
      if (android && e instanceof AndroidUpdateError && e.code === "cancelled") { setState({ step: "offer" }); return; }
      setState({ step: "failed", reason: e === UPDATE_TIMEOUT ? t.timeout(version) : android && e instanceof AndroidUpdateError ? (t.androidErrors ?? english.update.androidErrors)?.[e.code] ?? e.code : errorText(e) });
    } finally { updating.current = false; }
  };
  // Opening the download answers at once: its buttons just wait, no spinner.
  const spinning = state.step === "updating" && (reloads || installs);
  const busy = state.step === "updating";
  const title = spinning ? t.updating : state.step === "failed" ? t.failed(version) : t.available(version);
  const total = progress?.total ?? null;
  const done = progress?.done ?? 0;
  const pct = total !== null && total > 0 ? Math.min(100, Math.round((done / total) * 100)) : null;

  return (
    <>
      {announce(title)}
      <div className="update-toast card">
        <div className="update-head">
          {spinning ? (
            <span className="spinner" aria-hidden="true" />
          ) : (
            <span className={state.step === "failed" ? "head-icon warn" : "head-icon"}>
              <Icon name={state.step === "failed" ? "alert" : "download"} />
            </span>
          )}
          <span className="update-title">{title}</span>
        </div>
        {spinning && installs ? (
          <div className="update-progress">
            {progress?.stage === "installing" ? (
              <>
                <div className="update-bar installing" role="progressbar" aria-label={android ? t.androidStage ?? english.update.androidStage : t.installingStage}>
                  <div className="update-bar-fill" />
                </div>
                <p className="muted">{android ? t.androidStage ?? english.update.androidStage : t.installingStage}</p>
              </>
            ) : total !== null && total > 0 ? (
              <>
                <progress value={done} max={total} aria-label={t.updating} />
                <p className="muted meta">
                  {prettyBytes(done)} / {prettyBytes(total)} ({pct}%)
                </p>
              </>
            ) : (
              <>
                <div className="update-bar indeterminate" role="progressbar" aria-label={t.updating}>
                  <div className="update-bar-fill" />
                </div>
                <p className="muted meta">{done > 0 ? prettyBytes(done) : android ? t.androidStage ?? english.update.androidStage : t.installingNote}</p>
              </>
            )}
          </div>
        ) : (
          spinning && <p className="muted">{t.updatingNote}</p>
        )}
        {state.step === "opened" && <p className="muted">{android ? t.androidInstalling ?? english.update.androidInstalling : web ? t.downloadingCli : t.downloading}</p>}
        {state.step === "failed" && <p className="muted backend">{state.reason}</p>}
        {spinning && android && progress?.stage !== "installing" && <div className="row end"><button className="small" onClick={cancel}>{t.androidCancel ?? english.update.androidCancel}</button></div>}
        {!spinning && (
          <div className="row end">
            {state.step === "offer" || state.step === "updating" ? (
              <>
                <button className="small" disabled={busy} onClick={close}>
                  {t.later}
                </button>
                <button className="small primary" disabled={busy} onClick={() => void update()}>
                  {t.update}
                </button>
              </>
            ) : state.step === "opened" ? (
              <button className="small" onClick={close}>
                {t.close}
              </button>
            ) : (
              <>
                <button className="small" onClick={close}>
                  {t.close}
                </button>
                <button className="small primary" onClick={() => void update()}>
                  {t.retry}
                </button>
              </>
            )}
          </div>
        )}
      </div>
    </>
  );
}
