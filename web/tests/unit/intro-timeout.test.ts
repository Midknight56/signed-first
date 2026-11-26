// @vitest-environment jsdom
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { expect, it, vi } from 'vitest';
import { HybridError } from '../../kit/errors';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';
import { app } from '../../src/ui/core';
import { PriceCard } from '../../src/ui/screens/draft';

it('keeps the fallback intro after a device timeout and lets the person type a replacement', async () => {
  history.replaceState(null, '', '/?fake=1&seed=ready&device=available&net=0');
  const w = await makeWorld();
  w.queue.stop();
  app.w = w;
  app.ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  const order = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'Add a shelf');
  const { orderKey } = order;
  await w.db.addLine(orderKey, { work: 'Add a shelf', trade: 'carpentry', qtyMilli: 1000, unit: 'each', credit: false });
  const read = vi.spyOn(w.router, 'run').mockRejectedValueOnce(new HybridError('timeout', 'the model did not answer in time'));
  const root = document.createElement('main');
  try {
    await act(() => render(h(PriceCard, { orderKey }), root));
    await act(() => app.ai.writeIntro(orderKey));
    expect(read).toHaveBeenCalledWith('client_summary', expect.anything(), { mode: 'ONLY_ON_DEVICE' });
    expect(w.db.order(orderKey)?.note?.introSource).toBe('APP');
    expect(root.textContent).toContain('This device could not read it. Try again or type it.');
    await act(() => root.querySelector<HTMLButtonElement>('button[aria-label="Change For the client"]')!.click());
    const field = root.querySelector('textarea')!;
    await act(() => {
      field.value = 'We will fit the shelf.';
      field.dispatchEvent(new Event('input', { bubbles: true }));
    });
    const save = [...root.querySelectorAll('button')].find((b) => b.textContent === 'Save')!;
    await act(async () => { save.click(); });
    expect(w.db.order(orderKey)?.note).toMatchObject({ intro: 'We will fit the shelf.', introSource: 'TYPED' });
    await vi.waitFor(() => expect(root.textContent).not.toContain('This device could not read it.'));
  } finally {
    await act(() => render(null, root));
    vi.restoreAllMocks();
  }
});
