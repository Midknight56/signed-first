// Test model: an AiBackend that answers from a script. It picks the side the way the Firebase JS SDK does
// (13.4.0, callCloudOrDevice), unless a step names the side.
import type { AiBackend, AiModel, InstanceParams, SignalWatcher } from './interfaces';
import type { CallInput, JsonSchema, Mode, QuotaWindow } from './types';

export type FakeStep =
  | { text: string; source?: 'device' | 'cloud'; sourceReported?: false }
  | { error: { status?: number; message?: string; code?: string; quotaWindow?: QuotaWindow; retryAfterMs?: number; details?: unknown[] } }
  | { deviceError: 'busy' | 'quota' | 'missing' | 'background' }
  | { hang: true };

export type FakeDeviceState = 'unavailable' | 'downloadable' | 'downloading' | 'available';

export interface FakeCall {
  /** The on device answer language the instance was built with. */
  outputLanguage: string;
  mode: Mode;
  cloudModel: string | null;
  prompt: string;
  attachments: number;
  jsonSchema?: JsonSchema;
  source: 'device' | 'cloud' | null;
}

export interface FakeBackend extends AiBackend {
  calls: FakeCall[];
  instances: number;
  /** Queue answers for prompts that match. The first matcher with steps left answers. */
  answer(match: RegExp | string, steps: FakeStep[]): void;
  setDeviceState(s: FakeDeviceState): void;
  deviceState(): FakeDeviceState;
  /** Behave like Android and iPhone: PREFER_IN_CLOUD does not fall back to the device on its own. */
  cloudFallbackOff(): void;
  useSignal(s: SignalWatcher): void;
  /** A stand in for Chrome's `LanguageModel` global, tied to the fake device state. */
  languageModel: { availability(opts?: unknown): Promise<string> };
}

function sdkLikeError(status: number | undefined, message: string, code = 'fetch-error', extra: { quotaWindow?: QuotaWindow; retryAfterMs?: number; details?: unknown[] } = {}) {
  const e = new Error(`AI: ${message} (AI/${code})`) as Error & { code: string; customErrorData?: unknown };
  e.name = 'FirebaseError';
  e.code = code;
  if (status !== undefined) {
    const details: unknown[] = [...(extra.details ?? [])];
    if (extra.quotaWindow && extra.quotaWindow !== 'unknown') {
      details.push({ '@type': 'type.googleapis.com/google.rpc.QuotaFailure', violations: [{ quotaId: extra.quotaWindow === 'day' ? 'GenerateRequestsPerDayPerProjectPerModel-FreeTier' : 'GenerateRequestsPerMinutePerProjectPerModel-FreeTier' }] });
    }
    if (extra.retryAfterMs !== undefined) details.push({ '@type': 'type.googleapis.com/google.rpc.RetryInfo', retryDelay: `${extra.retryAfterMs / 1000}s` });
    e.customErrorData = { status, statusText: '', errorDetails: details };
  }
  return e;
}

function deviceError(kind: 'busy' | 'quota' | 'missing' | 'background') {
  const names = { busy: 'OperationError', quota: 'QuotaExceededError', missing: 'NotSupportedError', background: 'InvalidStateError' } as const;
  const e = new Error(`device ${kind}`);
  e.name = names[kind];
  return e;
}

export function createFakeBackend(): FakeBackend {
  let state: FakeDeviceState = 'unavailable';
  let sdkFallback = true;
  let signal: SignalWatcher | null = null;
  const scripts: Array<{ match: RegExp | string; steps: FakeStep[] }> = [];
  const calls: FakeCall[] = [];

  const online = () => signal?.online() ?? true;
  const nextStep = (prompt: string): FakeStep => {
    for (const s of scripts) {
      const hit = typeof s.match === 'string' ? prompt.includes(s.match) : s.match.test(prompt);
      if (hit && s.steps.length) return s.steps.shift()!;
    }
    throw new Error(`fake model: no scripted answer left for prompt "${prompt.slice(0, 60)}"`);
  };
  const deviceUsable = (input: CallInput) =>
    state === 'available' && (input.attachments ?? []).every((a) => a.mimeType === 'image/jpeg' || a.mimeType === 'image/png');

  async function answerOn(side: 'device' | 'cloud', step: FakeStep, signalAbort?: AbortSignal): Promise<{ text: string; source: 'device' | 'cloud'; sourceReported?: false }> {
    if ('hang' in step) {
      return new Promise((_res, rej) => signalAbort?.addEventListener('abort', () => rej(signalAbort.reason)));
    }
    if ('deviceError' in step) throw deviceError(step.deviceError);
    if ('error' in step) {
      throw sdkLikeError(step.error.status, step.error.message ?? `[${step.error.status ?? ''}] scripted error`, step.error.code, {
        ...(step.error.quotaWindow ? { quotaWindow: step.error.quotaWindow } : {}),
        ...(step.error.retryAfterMs !== undefined ? { retryAfterMs: step.error.retryAfterMs } : {}),
        ...(step.error.details ? { details: step.error.details } : {}),
      });
    }
    if (side === 'cloud' && !online()) throw sdkLikeError(undefined, 'Error fetching from https://firebasevertexai.googleapis.com: Failed to fetch', 'error');
    // No source reported: the real SDK path counts it as cloud (firebaseBackend sideOf).
    if (step.sourceReported === false) return { text: step.text, source: 'cloud', sourceReported: false };
    return { text: step.text, source: step.source ?? side };
  }

  function makeModel(p: InstanceParams): AiModel {
    async function generate(input: CallInput, abort?: AbortSignal) {
      const call: FakeCall = { mode: p.mode, cloudModel: p.cloudModel, outputLanguage: p.outputLanguage ?? 'en', prompt: input.prompt, attachments: input.attachments?.length ?? 0, source: null, ...(p.jsonSchema ? { jsonSchema: p.jsonSchema } : {}) };
      calls.push(call);
      const step = nextStep(input.prompt);
      const done = (r: { text: string; source: 'device' | 'cloud'; sourceReported?: false }) => { call.source = r.source; return r; };
      switch (p.mode) {
        case 'ONLY_IN_CLOUD':
          return done(await answerOn('cloud', step, abort));
        case 'ONLY_ON_DEVICE':
          if (!deviceUsable(input)) throw sdkLikeError(undefined, 'Inference mode is ONLY_ON_DEVICE, but an on-device model is not available.', 'unsupported');
          return done(await answerOn('device', step, abort));
        case 'PREFER_ON_DEVICE':
          return done(await answerOn(deviceUsable(input) ? 'device' : 'cloud', step, abort));
        case 'PREFER_IN_CLOUD':
          try {
            return done(await answerOn('cloud', step, abort));
          } catch (e) {
            const code = (e as { code?: string }).code;
            if (sdkFallback && (code === 'fetch-error' || code === 'error') && deviceUsable(input)) {
              return done(await answerOn('device', nextStep(input.prompt), abort));
            }
            throw e;
          }
      }
    }
    return {
      generate,
      async stream(input, onChunk, abort) {
        const r = await generate(input, abort);
        const parts = r.text.match(/\S+\s*/g) ?? [r.text];
        for (const part of parts) {
          if (abort?.aborted) break;
          onChunk(part, r.sourceReported === false ? undefined : r.source);
        }
        return r;
      },
    };
  }

  const fake: FakeBackend = {
    calls,
    instances: 0,
    model(p) {
      fake.instances++;
      return makeModel(p);
    },
    async initializeDeviceModel(onProgress) {
      if (state === 'unavailable') throw deviceError('missing');
      if (state === 'available') { onProgress(1); return; }
      state = 'downloading';
      onProgress(0.42);
      await Promise.resolve();
      onProgress(1);
      state = 'available';
    },
    answer(match, steps) { scripts.push({ match, steps: [...steps] }); },
    setDeviceState(s) { state = s; },
    deviceState: () => state,
    cloudFallbackOff() { sdkFallback = false; },
    useSignal(s) { signal = s; },
    languageModel: { availability: async () => state },
  };
  return fake;
}

/** Steps from a fixture file: `{ "answers": [ { "text": "...", "source": "device" }, { "error": { "status": 429 } } ] }`. */
export function fakeFromFixture(json: { answers: FakeStep[] }): FakeStep[] {
  return json.answers.map((a) => ({ ...a }));
}
