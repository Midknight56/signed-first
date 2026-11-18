// Device proof receipt: the dev build keeps the last 20 raw model answers in memory (never sent, never stored).
import { it, expect } from 'vitest';
import { recordAnswers, type RawAnswer } from '../../src/app/world';
import type { Router } from '../../kit/interfaces';

it('keeps each raw answer with its feature and side, at most 20, in memory only', async () => {
  let n = 0;
  const base = { run: async () => ({ text: `{"lines":[${n++}]}`, source: 'device', modelName: null, modelIndex: null, ms: 1 }) } as unknown as Router;
  const r = recordAnswers(base);
  for (let i = 0; i < 25; i++) await r.run('scope_draft', { prompt: 'x' } as never);
  const log = (globalThis as unknown as { __modelAnswers: RawAnswer[] }).__modelAnswers;
  expect(log).toHaveLength(20);
  expect(log[0]).toEqual({ feature: 'scope_draft', source: 'device', model: null, text: '{"lines":[5]}' });
  expect(log[19]!.text).toBe('{"lines":[24]}');
});
