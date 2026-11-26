import { HybridError } from '../../kit/errors';
import { hybridParams } from '../../kit/firebaseBackend';
import type { AiBackend, InstanceParams } from '../../kit/interfaces';

const SIGN_IN_LIMIT_MS = 8_000;

interface SignInDependencies {
  hasUser: () => boolean;
  isOnline: () => boolean;
  startSignIn: () => Promise<unknown>;
  deviceReady: (params: InstanceParams) => Promise<boolean>;
  waitingMessage: () => string;
}

export async function deviceReady(params: InstanceParams): Promise<boolean> {
  try {
    const lm = (globalThis as { LanguageModel?: { availability(options: unknown): Promise<string> } }).LanguageModel;
    return await lm?.availability(hybridParams(params).onDeviceParams?.createOptions) === 'available';
  } catch {
    return false;
  }
}

export function signedInFirst(b: AiBackend, deps: SignInDependencies): AiBackend {
  // The shared sign in can settle after this call has already moved on.
  async function startSignIn() {
    try { await deps.startSignIn(); } catch { /* The model reports any auth error. */ }
  }

  const needsSignIn = () => !deps.hasUser() && deps.isOnline();

  async function beforeCall(params: InstanceParams, signal?: AbortSignal) {
    if (!needsSignIn()) return;
    signal?.throwIfAborted();
    if (params.mode === 'PREFER_ON_DEVICE') {
      const ready = await deps.deviceReady(params);
      signal?.throwIfAborted();
      if (!needsSignIn()) return;
      if (ready) {
        void startSignIn();
        return;
      }
    }

    let timer: ReturnType<typeof setTimeout> | undefined;
    let onAbort: (() => void) | undefined;
    const limit = new Promise<true>((resolve, reject) => {
      timer = setTimeout(() => resolve(true), SIGN_IN_LIMIT_MS);
      if (signal) {
        onAbort = () => reject(signal.reason);
        signal.addEventListener('abort', onAbort, { once: true });
      }
    });
    try {
      const timedOut = await Promise.race([startSignIn(), limit]);
      signal?.throwIfAborted();
      if (timedOut && params.mode === 'ONLY_IN_CLOUD') {
        throw new HybridError('offline', deps.waitingMessage());
      }
    } finally {
      clearTimeout(timer);
      if (onAbort) signal?.removeEventListener('abort', onAbort);
    }
  }

  return {
    ...b,
    initializeDeviceModel: (p) => b.initializeDeviceModel(p),
    model(params) {
      const m = b.model(params);
      if (params.mode === 'ONLY_ON_DEVICE') return m;
      return {
        generate: async (input, signal) => { await beforeCall(params, signal); return m.generate(input, signal); },
        stream: async (input, onChunk, signal) => { await beforeCall(params, signal); return m.stream(input, onChunk, signal); },
      };
    },
  };
}
