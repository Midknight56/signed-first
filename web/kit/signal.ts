// Signal watcher: online or not, and whether the page is in front.
import type { SignalWatcher } from './interfaces';

export function createSignalWatcher(win: Window = globalThis.window): SignalWatcher {
  return {
    online: () => win.navigator.onLine,
    subscribe(cb) {
      const on = () => cb(true);
      const off = () => cb(false);
      win.addEventListener('online', on);
      win.addEventListener('offline', off);
      return () => { win.removeEventListener('online', on); win.removeEventListener('offline', off); };
    },
    inFront: () => win.document.visibilityState === 'visible',
    onFront(cb) {
      const h = () => { if (win.document.visibilityState === 'visible') cb(); };
      win.document.addEventListener('visibilitychange', h);
      return () => win.document.removeEventListener('visibilitychange', h);
    },
  };
}

/** A watcher driven by hand, for tests. */
export function createManualSignal(startOnline = true): SignalWatcher & { set(online: boolean): void; setFront(v: boolean): void } {
  let online = startOnline;
  let front = true;
  const subs = new Set<(o: boolean) => void>();
  const fronts = new Set<() => void>();
  return {
    online: () => online,
    subscribe(cb) { subs.add(cb); return () => subs.delete(cb); },
    inFront: () => front,
    onFront(cb) { fronts.add(cb); return () => fronts.delete(cb); },
    set(v) { online = v; subs.forEach((cb) => cb(v)); },
    setFront(v) { front = v; if (v) fronts.forEach((cb) => cb()); },
  };
}
