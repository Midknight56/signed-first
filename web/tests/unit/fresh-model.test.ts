// @vitest-environment jsdom
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { expect, it, vi } from 'vitest';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';
import { app } from '../../src/ui/core';
import { JobEdit } from '../../src/ui/screens/jobs';
import { ModelGate } from '../../src/ui/screens/start';

it.each([
  ['downloadable', 'Download the model'],
  ['downloading', 'Getting the on device model.'],
  ['unavailable', 'No on device model is available here.'],
  ['error', 'The download stopped. Try again.'],
  ['check_failed', 'Could not check the model. Try again.'],
] as const)('explains the %s model at the pasted client line', async (kind, words) => {
  history.replaceState(null, '', `/?fake=1&seed=ready&device=${kind === 'error' || kind === 'check_failed' ? 'unavailable' : kind}`);
  const world = await makeWorld();
  world.queue.stop();
  if (kind === 'error') world.gateState.value = { kind, message: 'download failed' };
  if (kind === 'check_failed') world.gateState.value = { kind: 'error', reason: kind, message: 'check failed' };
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

it('recovers when checking fails after getting the model', async () => {
  history.replaceState(null, '', '/?fake=1&seed=ready&device=downloadable');
  const world = await makeWorld();
  world.queue.stop();
  app.w = world;
  const blocked = { kind: 'error', reason: 'check_failed', message: 'check failed' } as const;
  vi.spyOn(world.gate, 'get').mockImplementation(async () => { world.gateState.value = blocked; return blocked; });
  const ready = { kind: 'available' } as const;
  const refresh = vi.spyOn(world.gate, 'refresh').mockImplementation(async () => { world.gateState.value = ready; return ready; });
  const root = document.createElement('main');
  const click = (text: string) => [...root.querySelectorAll('button')].find((button) => button.textContent === text)!.click();
  try {
    await act(() => render(h(ModelGate, {}), root));
    await act(() => click('Download the model'));
    expect(root.textContent).toContain('Could not check the model. Try again.');
    expect(root.textContent).toContain('Type it in');
    await act(() => click('Try again'));
    expect(refresh).toHaveBeenCalledOnce();
    expect(root.textContent).not.toContain('The download stopped.');
    expect(root.textContent).not.toContain('Could not check the model.');
  } finally {
    await act(() => render(null, root));
  }
});
