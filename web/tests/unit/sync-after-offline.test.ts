// A page opened with no signal: the load sign in failed, so sync did not start, and nothing tried again when the signal
// came back; no change went up until a reload. Now the signal coming back signs in and starts sync, once.
import { it, expect } from 'vitest';
import { startSyncWhenSignedIn } from '../../src/app/world';
import { createManualSignal } from '../../kit/signal';

const tick = () => new Promise((r) => setTimeout(r, 5));

it('opened offline: when the signal is back, it signs in and starts sync once', async () => {
  let online = false;
  const n = { signIns: 0, starts: 0, flushes: 0 };
  const signIn = async () => { n.signIns++; return online ? 'signed_in' : 'needs_signal'; };
  const sig = createManualSignal(false);
  startSyncWhenSignedIn({ ready: signIn(), signIn, signal: sig, sync: { start: async () => { n.starts++; }, flushJournal: async () => { n.flushes++; } } });
  await tick();
  expect(n.starts).toBe(0);
  online = true;
  sig.set(true);
  await tick();
  expect(n).toEqual({ signIns: 2, starts: 1, flushes: 1 });
  sig.set(false);
  sig.set(true);
  await tick();
  expect(n).toEqual({ signIns: 2, starts: 1, flushes: 2 });
});

it('signed in at load: sync starts once and the signal does not sign in again', async () => {
  const n = { signIns: 0, starts: 0 };
  const signIn = async () => { n.signIns++; return 'signed_in'; };
  const sig = createManualSignal(true);
  startSyncWhenSignedIn({ ready: signIn(), signIn, signal: sig, sync: { start: async () => { n.starts++; }, flushJournal: async () => {} } });
  await tick();
  sig.set(false);
  sig.set(true);
  await tick();
  expect(n).toEqual({ signIns: 1, starts: 1 });
});
