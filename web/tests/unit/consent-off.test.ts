// Spec line 3803: a tick on the sheet is a standing yes for that feature, "shown with an off switch in Settings,
// Models". The switch only takes a yes back; a new yes is given on the sheet, where the words are shown.
import { it, expect } from 'vitest';

it('lists the standing yeses and takes one back', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  await w.db.setPrefs({ adult: true, consent: { scope_draft: true, clause_cards: true } });
  expect(ai.standingYeses()).toEqual(['scope_draft', 'clause_cards']);
  await ai.takeBackConsent('scope_draft');
  expect(ai.consent('scope_draft')).toBe(false);
  expect(ai.standingYeses()).toEqual(['clause_cards']);
});
