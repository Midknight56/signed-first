// @vitest-environment jsdom
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { expect, it } from 'vitest';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';
import { app } from '../../src/ui/core';
import { JobEdit } from '../../src/ui/screens/jobs';

it.each([
  ['downloadable', 'Download the model'],
  ['downloading', 'Getting the on device model.'],
  ['unavailable', 'No on device model is available here.'],
  ['error', 'The download stopped. Try again.'],
] as const)('explains the %s model at the pasted client line', async (kind, words) => {
  history.replaceState(null, '', `/?fake=1&seed=ready&device=${kind === 'error' ? 'unavailable' : kind}`);
  const world = await makeWorld();
  world.queue.stop();
  if (kind === 'error') world.gateState.value = { kind, message: 'download failed' };
  app.w = world;
  app.ai = new Ai(world, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  const root = document.createElement('main');
  try {
    await act(() => render(h(JobEdit, { jobKey: undefined }), root));
    expect(root.textContent).toContain(words);
    expect(root.textContent).not.toContain('Nothing was filled.');
  } finally {
    await act(() => render(null, root));
  }
});
