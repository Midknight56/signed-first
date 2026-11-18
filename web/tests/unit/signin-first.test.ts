// A cloud model call waits for a Firebase user. AI Logic refuses a call with no signed in user (HTTP 401 "Request is
// missing required authentication credential"; seen on another app's judges preview on 17 Nov, each time the call left
// before the anonymous sign up finished). The load sign in runs once; a page opened with no signal never signed in
// again, so every later cloud call failed. Two sign ups at once would make two users, so there is one at a time.
import { describe, it, expect, vi, beforeEach } from 'vitest';

const s = { user: null as null | { uid: string; isAnonymous: boolean }, signIns: 0, online: true, userAtCall: [] as boolean[] };

vi.mock('firebase/auth', () => ({ signOut: async () => {} }));
vi.mock('../../kit/firebaseBase', () => ({
  initKit: () => ({
    ai: {}, auth: {}, db: {},
    currentUser: () => s.user,
    // A quiet sign in takes 30 ms and needs signal.
    signInQuietly: async () => {
      s.signIns++;
      await new Promise((r) => setTimeout(r, 30));
      if (!s.online) return 'needs_signal';
      s.user = { uid: 'u1', isAnonymous: true };
      return 'signed_in';
    },
    remoteSource: () => ({}),
    refreshAuth: async () => {},
    linkGoogle: async () => ({ linked: false, reason: 'other' }),
  }),
}));
vi.mock('../../kit/firebaseBackend', () => ({
  createFirebaseBackend: () => ({
    model: () => ({
      generate: async () => { s.userAtCall.push(s.user !== null); return { text: 'ok', source: 'cloud' }; },
      stream: async () => { s.userAtCall.push(s.user !== null); return { text: 'ok', source: 'cloud' }; },
    }),
    initializeDeviceModel: async () => {},
  }),
}));

const setOnline = (on: boolean) => { s.online = on; Object.defineProperty(globalThis.navigator, 'onLine', { value: on, configurable: true }); };
const call = (b: { model(p: unknown): { generate(i: unknown): Promise<unknown> } }) => b.model({}).generate({ prompt: 'x' });

beforeEach(() => { s.user = null; s.signIns = 0; s.userAtCall = []; vi.resetModules(); });

describe('a Firebase user before a cloud call', () => {
  it('two cloud calls during the load sign in both wait for it, and no second sign up starts', async () => {
    setOnline(true);
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({});
    await Promise.all([call(r.backend as never), call(r.backend as never)]);
    expect(s.userAtCall).toEqual([true, true]);
    expect(s.signIns).toBe(1);
  });

  it('opened with no signal: when the signal is back, a cloud call signs in first', async () => {
    setOnline(false);
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({});
    expect(await r.auth.ready).toBe('needs_signal');
    setOnline(true);
    await call(r.backend as never);
    expect(s.userAtCall).toEqual([true]);
    expect(s.signIns).toBe(2);
  });

  it('with no signal, a call goes straight on (the device answers) and starts no sign in', async () => {
    setOnline(false);
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({});
    await r.auth.ready;
    await call(r.backend as never);
    expect(s.userAtCall).toEqual([false]);
    expect(s.signIns).toBe(1);
  });
  it('the signal coming back while the load sign in still runs joins it: one sign up, sync starts once', async () => {
    setOnline(true);
    const { makeReal } = await import('../../src/app/realWorld');
    const { startSyncWhenSignedIn } = await import('../../src/app/world');
    const { createManualSignal } = await import('../../kit/signal');
    const r = await makeReal({});
    const sig = createManualSignal(false);
    let starts = 0;
    // The same wiring world.ts uses: the load sign in as ready, the shared sign in for the signal path.
    startSyncWhenSignedIn({ ready: r.auth.ready as Promise<string>, signIn: r.signInOnce as () => Promise<string>, signal: sig, sync: { start: async () => { starts++; }, flushJournal: async () => {} } });
    sig.set(true); // the load sign in (30 ms) has not finished yet
    await r.auth.ready;
    await new Promise((res) => setTimeout(res, 50));
    expect(s.signIns).toBe(1);
    expect(starts).toBe(1);
  });
});
