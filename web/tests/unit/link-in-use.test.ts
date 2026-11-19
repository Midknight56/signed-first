// V36 to V39 replacement (spec 9.8 line 3297, 4.7 step 3, R E15): a Google account that already belongs to another user
// copies nothing. Link Google answers in_use, this browser keeps its anonymous sign in (same uid), no other sign in
// starts, and nothing is read from or written to Firestore for either account. Android: LinkGoogleTest.
import { it, expect, vi } from 'vitest';

const s = vi.hoisted(() => ({
  user: { uid: 'anon-1', isAnonymous: true } as { uid: string; isAnonymous: boolean },
  calls: [] as string[],
}));

vi.mock('firebase/app', () => ({ initializeApp: () => ({}) }));
vi.mock('firebase/app-check', () => ({ initializeAppCheck: () => { throw new Error('no window'); }, ReCaptchaEnterpriseProvider: class {}, getToken: async () => ({}) }));
vi.mock('firebase/remote-config', () => ({ getRemoteConfig: () => ({}), fetchAndActivate: async () => true, getValue: () => ({}) }));
vi.mock('firebase/ai', () => ({ getAI: () => ({}), GoogleAIBackend: class {} }));
vi.mock('firebase/auth', () => {
  const auth = { get currentUser() { return s.user; } };
  class GoogleAuthProvider { static credentialFromError() { return { providerId: 'google.com', idToken: 'other-account' }; } }
  return {
    getAuth: () => auth,
    GoogleAuthProvider,
    onAuthStateChanged: (_a: unknown, cb: (u: unknown) => void) => { queueMicrotask(() => cb(s.user)); return () => {}; },
    signInAnonymously: async () => { s.calls.push('signInAnonymously'); },
    // Firebase's answer when the Google account already has its own user.
    linkWithPopup: async () => { s.calls.push('linkWithPopup'); throw Object.assign(new Error('in use'), { code: 'auth/credential-already-in-use' }); },
    signInWithCredential: async () => { s.calls.push('signInWithCredential'); },
    signInWithPopup: async () => { s.calls.push('signInWithPopup'); },
  };
});
vi.mock('firebase/firestore', () => {
  const touch = (name: string) => (..._a: unknown[]) => { s.calls.push(`firestore.${name}`); return {}; };
  return Object.fromEntries(['initializeFirestore', 'persistentLocalCache', 'persistentMultipleTabManager', 'terminate', 'clearIndexedDbPersistence', 'collection', 'doc', 'getDoc', 'getDocs', 'setDoc', 'updateDoc', 'onSnapshot', 'runTransaction', 'query', 'orderBy', 'limit', 'writeBatch'].map((n) => [n, touch(n)]));
});

it('V36 to V39: a Google account already in use leaves this sign in as it was and copies nothing', async () => {
  const { initKit } = await import('../../kit/firebaseBase');
  const kit = initKit({ firebaseConfig: {}, recaptchaSiteKey: 'test' });
  const before = kit.currentUser();
  s.calls.length = 0;

  const r = await kit.linkGoogle();

  expect(r.linked).toBe(false);
  expect(r.linked === false && r.reason).toBe('in_use');
  expect(kit.currentUser()).toBe(before);
  expect(kit.currentUser()).toEqual({ uid: 'anon-1', isAnonymous: true });
  // The link was asked once; no other sign in, no Firestore read or write for either account.
  expect(s.calls).toEqual(['linkWithPopup']);
});
