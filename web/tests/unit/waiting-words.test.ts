// @vitest-environment jsdom
import { signal } from '@preact/signals';
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { expect, it, vi } from 'vitest';
import type { Job } from '../../kit/types';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';
import { app } from '../../src/ui/core';
import { PriceCard, ReaderChip } from '../../src/ui/screens/draft';
import { WhatGoesUp } from '../../src/ui/screens/more';

async function checkWaiting(view: 'requests' | 'draft' | 'reader') {
  history.replaceState(null, '', '/?fake=1&seed=ready&net=0');
  const w = await makeWorld();
  w.queue.stop();
  app.w = w;
  app.ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  const user = signal<typeof w.auth.kind>('none');
  Object.defineProperty(w.auth, 'kind', { get: () => user.value });
  const order = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'Add a shelf');
  await w.db.setAsk(order.orderKey, order.ask, order.ask, 'WAITING');
  await w.db.setSecondReader(order.orderKey, { status: 'waiting' });
  const job: Job = {
    id: 'waiting', kind: 'scope_draft', feature: 'scope_draft', status: 'waiting',
    attempts: 0, modelIndex: 0, quotaHits: 0, nextTryAt: null, claimedBy: null, claimUntil: null,
    deviceId: 'test-device', payload: null, payloadRef: null, approved: true, bytes: 0,
    lastError: 'offline', result: null, createdAt: 1, updatedAt: 1,
  };
  await w.jobStore.add(job);
  const root = document.createElement('main');
  const screen = view === 'requests' ? h(WhatGoesUp, {})
    : view === 'draft' ? h(PriceCard, { orderKey: order.orderKey })
      : h(ReaderChip, { o: w.db.order(order.orderKey)! });
  const chips = () => [...root.querySelectorAll('.chip')].map((el) => el.textContent);
  const offline = view === 'reader' ? 'Second reader: waiting for signal' : 'Waiting for signal';
  const label = (words: string) => view === 'reader' ? `Second reader: ${words}` : words;
  try {
    await act(() => render(screen, root));
    await vi.waitFor(() => expect(chips()).toContain(offline));
    await act(() => { w.online.value = true; });
    expect(chips()).toContain(label('Still waiting for sign in.'));
    await act(() => { user.value = 'anon'; });
    expect(chips()).toContain(label('Waiting for the cloud'));
    expect(chips()).not.toContain(offline);
    if (view === 'requests') {
      await act(async () => { await w.jobStore.update(job.id, { nextTryAt: Date.now() + 60_000 }); });
      expect(chips().some((chip) => chip?.startsWith('Trying again at '))).toBe(true);
    }
  } finally {
    await act(() => render(null, root));
  }
}

it('shows why a request is waiting as signal and sign-in return', () => checkWaiting('requests'));
it('shows why a draft is waiting as signal and sign-in return', () => checkWaiting('draft'));
it('shows why a second reader is waiting as signal and sign-in return', () => checkWaiting('reader'));
