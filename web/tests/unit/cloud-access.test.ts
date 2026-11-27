// @vitest-environment jsdom
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { expect, it, vi } from 'vitest';
import { HybridError } from '../../kit/errors';
import { Ai } from '../../src/app/ai';
import { fetchConfig, makeWorld } from '../../src/app/world';
import { app } from '../../src/ui/core';
import { Models } from '../../src/ui/screens/more';

it.each([
  ['app_check', 'The cloud check did not pass in this browser. Try another browser.'],
  ['unauthenticated', 'Cloud access could not be checked.'],
] as const)('shows the cloud access message for %s', async (kind, words) => {
  history.replaceState(null, '', '/?fake=1&seed=ready&device=unavailable&net=0&consent=scope_draft');
  const w = await makeWorld();
  w.queue.stop();
  (w.signal as typeof w.signal & { set(online: boolean): void }).set(true);
  await fetchConfig(w);
  app.w = w;
  app.ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  const order = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'Add a shelf');
  const read = vi.spyOn(w.router, 'run').mockRejectedValueOnce(new HybridError(kind, kind));
  const root = document.createElement('main');
  try {
    expect(await app.ai.draft(order.orderKey)).toBe('failed');
    expect(read).toHaveBeenCalledWith('scope_draft', expect.anything(), { mode: 'ONLY_IN_CLOUD', consentGiven: true });
    await act(() => render(h(Models, {}), root));
    expect(root.querySelector('p.hint')?.textContent).toBe(words);
  } finally {
    await act(() => render(null, root));
    read.mockRestore();
  }
});
