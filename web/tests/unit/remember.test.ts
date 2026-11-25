// "Do not ask again" per feature (spec 16 C2, lines 1683-1686: the standing consent ticked on the sheet once for that
// feature; line 3803: one box on the sheet; line 3981: the preferences hold scope_draft, second_reader, clause_cards and
// job_summary). The on device only features never get it. The kit's default is no, so the app declares the four.
import { it, expect } from 'vitest';

it('the four cloud features may be remembered, the on device ones may not', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const w = await makeWorld();
  for (const f of ['scope_draft', 'second_reader', 'clause_cards', 'job_summary']) expect(w.sentLog.canRemember(f), f).toBe(true);
  for (const f of ['client_line', 'client_summary']) expect(w.sentLog.canRemember(f), f).toBe(false);
});
