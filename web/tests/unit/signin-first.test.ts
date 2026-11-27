// A cloud model call waits for a Firebase user. AI Logic refuses a call with no signed in user (HTTP 401 "Request is
// missing required authentication credential"; seen on another app's judges preview on 17 Nov, each time the call left
// before the anonymous sign up finished). The load sign in runs once; a page opened with no signal never signed in
// again, so every later cloud call failed. Two sign ups at once would make two users, so there is one at a time.
import { describe, it, expect, vi, beforeEach } from 'vitest';
import type { AiBackend, InstanceParams } from '../../kit/interfaces';

const s = { user: null as null | { uid: string; isAnonymous: boolean }, signIns: 0, online: true, userAtCall: [] as boolean[], onUser: () => {} };

const settings = { minimumFetchIntervalMillis: 3600000 };
const fetchAndActivate = vi.fn(async () => false);

vi.mock('firebase/auth', () => ({ signOut: async () => {} }));
vi.mock('../../kit/firebaseBase', () => ({
  initKit: () => ({
    ai: {}, auth: { onIdTokenChanged: (cb: () => void) => { s.onUser = cb; return () => {}; } }, db: {},
    currentUser: () => s.user,
    // A quiet sign in takes 30 ms and needs signal.
    signInQuietly: async () => {
      s.signIns++;
      await new Promise((r) => setTimeout(r, 30));
      if (!s.online) return 'needs_signal';
      s.user = { uid: 'u1', isAnonymous: true };
      s.onUser();
      return 'signed_in';
    },
    remoteConfig: { settings },
    remoteSource: () => ({ fetchAndActivate }),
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

const isOnline = () => s.online;
const call = (backend: AiBackend, mode: InstanceParams['mode'] = 'ONLY_IN_CLOUD') => backend.model({
  mode, cloudModel: null, expectedInputs: ['text'], cloudTimeoutMs: 45_000,
}).generate({ prompt: 'x' });

beforeEach(() => { s.user = null; s.signIns = 0; s.online = true; s.userAtCall = []; vi.resetModules(); });

it('Check now fetches fresh values and succeeds when settings did not change', async () => {
  const { makeReal } = await import('../../src/app/realWorld');
  const r = await makeReal({}, isOnline);
  await r.auth.ready;
  fetchAndActivate.mockImplementationOnce(async () => {
    expect(settings.minimumFetchIntervalMillis).toBe(0);
    return false;
  });
  expect(await r.withFreshConfig(r.source.fetchAndActivate)).toBe(true);
  expect(settings.minimumFetchIntervalMillis).toBe(3600000);

  fetchAndActivate.mockRejectedValueOnce(new Error('Settings unavailable'));
  await expect(r.withFreshConfig(r.source.fetchAndActivate)).rejects.toThrow('Settings unavailable');
  expect(settings.minimumFetchIntervalMillis).toBe(3600000);
});

describe('a Firebase user before a cloud call', () => {
  it('two cloud calls during the load sign in both wait for it, and no second sign up starts', async () => {
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({}, isOnline);
    await Promise.all([call(r.backend), call(r.backend)]);
    expect(s.userAtCall).toEqual([true, true]);
    expect(s.signIns).toBe(1);
  });

  it('opened with no signal: when the signal is back, a cloud call signs in first', async () => {
    s.online = false;
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({}, isOnline);
    expect(await r.auth.ready).toBe('needs_signal');
    expect(r.auth.kind).toBe('none');
    s.online = true;
    await call(r.backend);
    expect(r.auth.kind).toBe('anon');
    expect(s.userAtCall).toEqual([true]);
    expect(s.signIns).toBe(2);
  });

  it('with no signal, a call goes straight on (the device answers) and starts no sign in', async () => {
    s.online = false;
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({}, isOnline);
    await r.auth.ready;
    await call(r.backend, 'PREFER_ON_DEVICE');
    expect(s.userAtCall).toEqual([false]);
    expect(s.signIns).toBe(1);
  });
  it('the signal coming back while the load sign in still runs joins it: one sign up, sync starts once', async () => {
    const { makeReal } = await import('../../src/app/realWorld');
    const { startSyncWhenSignedIn } = await import('../../src/app/world');
    const { createManualSignal } = await import('../../kit/signal');
    const r = await makeReal({}, isOnline);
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

  it('a device-only read reaches the backend while the startup sign-in is pending', async () => {
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({}, isOnline);
    await call(r.backend, 'ONLY_ON_DEVICE');
    expect(s.userAtCall).toEqual([false]);
    await r.auth.ready;
    expect(s.signIns).toBe(1);
  });

  it('a model call or reconnect cannot create a new user during account deletion', async () => {
    const { makeReal } = await import('../../src/app/realWorld');
    const r = await makeReal({}, isOnline);
    await r.auth.ready;
    r.stopSignIn();
    s.user = null;
    await Promise.all([call(r.backend), r.signInOnce()]);
    expect(s.signIns).toBe(1);
    expect(s.user).toBeNull();
  });
});
