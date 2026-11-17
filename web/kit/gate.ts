// Model gate for Chrome's built in model: reads the state (no inference) and starts the download from a tap.
import type { ModelGate } from './interfaces';
import type { GateState } from './types';

interface LanguageModelLike {
  availability(opts?: unknown): Promise<string>;
}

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

  async function check(set_: Array<'text' | 'image'>): Promise<GateState> {
    if (!lm) return { kind: 'no_api' };
    try {
      const a = await lm.availability(expected(set_));
      switch (a) {
        case 'available': return { kind: 'available' };
        case 'downloadable': return { kind: 'downloadable' };
        case 'downloading': return { kind: 'downloading', progress: state.kind === 'downloading' ? state.progress : 0 };
        default: return { kind: 'unavailable' };
      }
    } catch (e) {
      return { kind: 'error', message: e instanceof Error ? e.message : String(e) };
    }
  }

  return {
    current: () => state,
    async refresh() {
      const s = await check(inputs);
      if (s.kind !== state.kind || (s.kind === 'downloading' && state.kind === 'downloading' && s.progress !== state.progress)) set(s);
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
    check: (set_) => check(set_),
    subscribe(cb) {
      subs.add(cb);
      return () => subs.delete(cb);
    },
  };
}
