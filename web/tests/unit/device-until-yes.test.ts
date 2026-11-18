import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { FEATURES } from '../../src/app/world';

// Spec B 5.0 (lines 1685 to 1686), A1 line 1764, A4 line 2019, A5 line 2059: a draft, a clause read and a job
// summary stay on the device until the person's yes. Their registered mode is the one a call gets when it names
// none, so it must be ONLY_ON_DEVICE; a call that names a cloud mode must carry the yes.
const UNTIL_YES = ['scope_draft', 'clause_cards', 'job_summary'];

describe('device until the yes', () => {
  it('registers the three features ONLY_ON_DEVICE', () => {
    for (const id of UNTIL_YES) expect(FEATURES.find((f) => f.id === id)?.mode, id).toBe('ONLY_ON_DEVICE');
  });

  it('names a cloud mode for them only together with the yes', () => {
    const src = readFileSync(new URL('../../src/app/ai.ts', import.meta.url), 'utf8');
    const calls = [...src.matchAll(/(?:router\.run|runOnceMore)\(\s*'(\w+)'[^\n]*/g)].filter((m) => UNTIL_YES.includes(m[1]!));
    expect(calls.length).toBeGreaterThan(4);
    for (const m of calls) {
      if (/'(PREFER_ON_DEVICE|PREFER_IN_CLOUD|ONLY_IN_CLOUD)'/.test(m[0])) expect(m[0], m[0]).toMatch(/consentGiven: true/);
    }
  });
});
