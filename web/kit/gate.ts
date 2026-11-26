// Model gate for Chrome's built in model: reads the state (no inference) and starts the download from a tap.
import type { ModelGate } from './interfaces';
import type { GateState } from './types';

interface LanguageModelLike {
  availability(opts?: unknown): Promise<string>;
}

// Leave time for the app to recover when the browser never answers a readiness check.
const READY_TIMEOUT_MS = 5_000;
const TIMED_OUT = Symbol('readiness timeout');
const CHECK_FAILED = { kind: 'error', reason: 'check_failed', message: 'Could not check the on device model. Try again.' } as const;

const expected = (inputs: Array<'text' | 'image'>) => ({
  expectedInputs: inputs.map((t) => (t === 'text' ? { type: 'text', languages: ['en'] } : { type: 'image' })),
});

export function createWebGate(o: {
  /** Default inputs for `current()` and `refresh()`. */
  expectedInputs?: Array<'text' | 'image'>;
  /** Starts the download through the SDK (the router's `initializeDeviceModel`). */
  init: (onProgress: (p: number) => void) => Promise<void>;
  /** Chrome's `LanguageModel` global. Pass `undefined` to say the API is missing. */
  languageModel?: LanguageModelLike | undefined;
}): ModelGate {
  const inputs = o.expectedInputs ?? ['text'];
  const lm: LanguageModelLike | undefined =
    'languageModel' in o ? o.languageModel : (globalThis as { LanguageModel?: LanguageModelLike }).LanguageModel;
  let state: GateState = { kind: lm ? 'downloadable' : 'no_api' };
  const subs = new Set<(s: GateState) => void>();
  const set = (s: GateState) => {
    state = s;
    subs.forEach((cb) => cb(s));
  };

  async function check(set_: Array<'text' | 'image'>, signal?: AbortSignal): Promise<GateState> {
    if (!lm) return { kind: 'no_api' };
    signal?.throwIfAborted();
    let timer: ReturnType<typeof setTimeout>;
    let onAbort: () => void;
    const limit = new Promise<typeof TIMED_OUT>((resolve, reject) => {
      timer = setTimeout(() => resolve(TIMED_OUT), READY_TIMEOUT_MS);
      onAbort = () => reject(signal?.reason);
      signal?.addEventListener('abort', onAbort);
    });
    try {
      // Chrome accepts no cancellation signal for availability itself.
      const a = await Promise.race([lm.availability(expected(set_)), limit]);
      switch (a) {
        case TIMED_OUT: return { ...CHECK_FAILED, timedOut: true };
        case 'available': return { kind: 'available' };
        case 'downloadable': return { kind: 'downloadable' };
        case 'downloading': return { kind: 'downloading', progress: state.kind === 'downloading' ? state.progress : 0 };
        case 'unavailable': return { kind: 'unavailable' };
        default: return { ...CHECK_FAILED };
      }
    } catch {
      signal?.throwIfAborted();
      return { ...CHECK_FAILED };
    } finally {
      clearTimeout(timer!);
      signal?.removeEventListener('abort', onAbort!);
    }
  }

  return {
    current: () => state,
    async refresh() {
      const s = await check(inputs);
      if (s.kind === 'error' && s.reason === 'check_failed' && state.kind === 'error' && !state.reason) return state;
      if (s.kind !== state.kind
        || (s.kind === 'downloading' && state.kind === 'downloading' && s.progress !== state.progress)
        || (s.kind === 'error' && state.kind === 'error' && (s.reason !== state.reason || s.timedOut !== state.timedOut || s.message !== state.message))) set(s);
      return state;
    },
    async get(onProgress) {
      if (!lm) { set({ kind: 'no_api' }); return state; }
      set({ kind: 'downloading', progress: 0 });
      try {
        await o.init((p) => {
          set({ kind: 'downloading', progress: p });
          onProgress?.(p);
        });
      } catch (e) {
        set({ kind: 'error', message: e instanceof Error ? e.message : String(e) });
        return state;
      }
      return this.refresh();
    },
    check,
    subscribe(cb) {
      subs.add(cb);
      return () => subs.delete(cb);
    },
  };
}
