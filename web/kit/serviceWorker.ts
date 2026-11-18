// The page side of the offline shell. The worker itself is built by swBuild.mjs (swPlugin) into dist/sw.js.
// noShell: no saved copy of the app yet and no signal, so a reload would not load: the app says so honestly.
// updateReady: a new version is saved and waiting. With the default waitForTap it never turns on by itself, so it
// never interrupts an edit; the app shows a button, and apply() swaps it in and reloads once it takes over.
// Call it only in a built app, not in the dev server (its files change on every edit).
import type { SignalWatcher } from './interfaces';

export interface SwState {
  noShell: boolean;
  updateReady: boolean;
}

export interface SwOptions {
  /** Called with the new state each time it changes. */
  onChange: (state: SwState) => void;
  /** The worker's address. Default /sw.js. */
  url?: string;
  /** Called once a tapped update has taken over. Default location.reload(). */
  reload?: () => void;
}

export interface SwHandle {
  /** Turns the waiting version on (the person tapped Update). Does nothing when none is waiting. */
  apply(): void;
}

export async function startServiceWorker(nav: Navigator, signal: Pick<SignalWatcher, 'online' | 'subscribe'>, opts: SwOptions): Promise<SwHandle | null> {
  const sw = nav.serviceWorker;
  if (!sw) return null;
  const reload = opts.reload ?? (() => location.reload());
  const state: SwState = { noShell: false, updateReady: false };
  const set = (next: Partial<SwState>) => {
    const s = { ...state, ...next };
    if (s.noShell === state.noShell && s.updateReady === state.updateReady) return;
    Object.assign(state, s);
    opts.onChange({ ...state });
  };
  let hadShell = !!sw.controller;
  const check = () => set({ noShell: !hadShell && !signal.online() });
  signal.subscribe(check);
  check();
  let applying = false;
  let waiting: ServiceWorker | null = null;
  sw.addEventListener('controllerchange', () => {
    // The first install taking control changes nothing on screen; only a tapped update reloads.
    if (applying) reload();
    hadShell = true;
    check();
  });
  const handle: SwHandle = {
    apply() {
      if (!waiting) return;
      applying = true;
      waiting.postMessage({ type: 'SKIP_WAITING' });
    },
  };
  let reg: ServiceWorkerRegistration;
  try { reg = await sw.register(opts.url ?? '/sw.js'); } catch { return handle; }
  const offer = () => {
    const w = reg.waiting;
    if (!w || !sw.controller) return; // no old version on screen: nothing to swap
    waiting = w;
    set({ updateReady: true });
  };
  offer();
  reg.addEventListener('updatefound', () => {
    const n = reg.installing;
    n?.addEventListener('statechange', () => { if (n.state === 'installed') offer(); });
  });
  return handle;
}
