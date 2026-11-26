// The only kit file that imports firebase/ai. One GenerativeModel per instance; the side comes from
// `response.inferenceSource`.
import { getGenerativeModel, InferenceMode, InferenceSource, type AI, type HybridParams, type Part } from 'firebase/ai';
import type { AiBackend, AiModel, InstanceParams } from './interfaces';
import type { CallInput, Mode } from './types';

const MODES: Record<Mode, InferenceMode> = {
  PREFER_ON_DEVICE: InferenceMode.PREFER_ON_DEVICE,
  ONLY_ON_DEVICE: InferenceMode.ONLY_ON_DEVICE,
  PREFER_IN_CLOUD: InferenceMode.PREFER_IN_CLOUD,
  ONLY_IN_CLOUD: InferenceMode.ONLY_IN_CLOUD,
};

// Chrome Prompt API: "For expectedInputs, set the system prompt language and one or more expected user prompt
// languages. Set one or more expectedOutputs languages." Kit prompts are written in English, so inputs are en plus
// the answer language.
const expected = (inputs: Array<'text' | 'image'>, lang: string = 'en') =>
  inputs.map((t) => (t === 'text' ? { type: 'text' as const, languages: [...new Set(['en', lang])] } : { type: 'image' as const }));
const outputs = (lang: string = 'en') => [{ type: 'text' as const, languages: [lang] }];

const parts = (input: CallInput): Array<string | Part> => [
  input.prompt,
  ...(input.attachments ?? []).map((a): Part => ({ type: 'inlineData', inlineData: { data: a.base64, mimeType: a.mimeType } })),
];

/** The side the SDK says answered. A missing or unknown source counts as cloud (bytes sent, never a device success), not reported (R40). */
export const sideOf = (src: unknown): { source: 'device' | 'cloud'; reported: boolean } =>
  src === InferenceSource.ON_DEVICE ? { source: 'device', reported: true } : { source: 'cloud', reported: src === InferenceSource.IN_CLOUD };

export function hybridParams(p: InstanceParams): HybridParams {
  return {
    mode: MODES[p.mode],
    ...(p.cloudModel
      ? {
          inCloudParams: {
            model: p.cloudModel,
            ...(p.jsonSchema ? { generationConfig: { responseMimeType: 'application/json', responseJsonSchema: p.jsonSchema } } : {}),
          },
        }
      : {}),
    // No device answer cap on web: in firebase 13.4.0 OnDeviceParams holds only createOptions and promptOptions
    // (responseConstraint), the Chrome adapter never reads generationConfig.maxOutputTokens, and Chrome's Prompt API
    // has no output token option (developer.chrome.com/docs/ai/prompt-api). Android and iPhone have deviceAnswerTokens.
    onDeviceParams: {
      createOptions: { expectedInputs: expected(p.expectedInputs, p.outputLanguage), expectedOutputs: outputs(p.outputLanguage) },
      ...(p.jsonSchema ? { promptOptions: { responseConstraint: p.jsonSchema } } : {}),
    },
  };
}

export function createFirebaseBackend(ai: AI): AiBackend {
  return {
    model(p: InstanceParams): AiModel {
      const requestOptions = { timeout: p.cloudTimeoutMs };
      let shared: ReturnType<typeof getGenerativeModel> | undefined;
      async function withModel<T>(
        signal: AbortSignal | undefined,
        run: (model: ReturnType<typeof getGenerativeModel>) => Promise<T>,
      ): Promise<T> {
        if (p.mode === 'ONLY_IN_CLOUD' || !signal) {
          shared ??= getGenerativeModel(ai, hybridParams(p), requestOptions);
          return run(shared);
        }
        // Firebase's request signal only reaches the cloud. Chrome takes it via the session and prompt options.
        // Use a fresh Firebase model so concurrent reads have separate signals and sessions.
        const session = new AbortController();
        const deviceSignal = AbortSignal.any([signal, session.signal]);
        const params = hybridParams(p);
        const promptOptions = { ...params.onDeviceParams?.promptOptions, signal: deviceSignal };
        params.onDeviceParams = {
          createOptions: { ...params.onDeviceParams?.createOptions, signal: deviceSignal },
          promptOptions,
        };
        try {
          return await run(getGenerativeModel(ai, params, requestOptions));
        } finally {
          session.abort();
        }
      }
      return {
        async generate(input, signal) {
          return withModel(signal, async (gm) => {
            const r = await gm.generateContent(parts(input), signal ? { signal } : undefined);
            const s = sideOf(r.response.inferenceSource);
            return { text: r.response.text(), source: s.source, sourceReported: s.reported };
          });
        },
        async stream(input, onChunk, signal) {
          return withModel(signal, async (gm) => {
            const r = await gm.generateContentStream(parts(input), signal ? { signal } : undefined);
            // On abort the SDK can reject both the iterator and its separate final response.
            void r.response.catch(() => {});
            for await (const chunk of r.stream) {
              const t = chunk.text();
              if (t) {
                const side = sideOf(chunk.inferenceSource);
                onChunk(t, side.reported ? side.source : undefined);
              }
              signal?.throwIfAborted();
            }
            const final = await r.response;
            const s = sideOf(final.inferenceSource);
            return { text: final.text(), source: s.source, sourceReported: s.reported };
          });
        },
      };
    },
    async initializeDeviceModel(onProgress) {
      const gm = getGenerativeModel(ai, {
        mode: InferenceMode.PREFER_ON_DEVICE,
        onDeviceParams: { createOptions: { expectedInputs: expected(['text', 'image']) } },
      });
      await gm.initializeDeviceModel(onProgress);
    },
  };
}
