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

const expected = (inputs: Array<'text' | 'image'>) =>
  inputs.map((t) => (t === 'text' ? { type: 'text' as const, languages: ['en'] } : { type: 'image' as const }));

const parts = (input: CallInput): Array<string | Part> => [
  input.prompt,
  ...(input.attachments ?? []).map((a): Part => ({ type: 'inlineData', inlineData: { data: a.base64, mimeType: a.mimeType } })),
];

const sideOf = (src: unknown): 'device' | 'cloud' => (src === InferenceSource.ON_DEVICE ? 'device' : 'cloud');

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
    onDeviceParams: {
      createOptions: { expectedInputs: expected(p.expectedInputs) },
      ...(p.jsonSchema ? { promptOptions: { responseConstraint: p.jsonSchema } } : {}),
    },
  };
}

export function createFirebaseBackend(ai: AI): AiBackend {
  return {
    model(p: InstanceParams): AiModel {
      const gm = getGenerativeModel(ai, hybridParams(p), { timeout: p.cloudTimeoutMs });
      return {
        async generate(input, signal) {
          const r = await gm.generateContent(parts(input), signal ? { signal } : undefined);
          return { text: r.response.text(), source: sideOf(r.response.inferenceSource) };
        },
        async stream(input, onChunk, signal) {
          const r = await gm.generateContentStream(parts(input), signal ? { signal } : undefined);
          for await (const chunk of r.stream) {
            const t = chunk.text();
            if (t) onChunk(t);
          }
          const final = await r.response;
          return { text: final.text(), source: sideOf(final.inferenceSource) };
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
