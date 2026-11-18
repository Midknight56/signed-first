// The real Firebase parts. Config comes from the build environment (copied from the private configs folder; never
// committed). The App Check debug token is read only in a development build.
import { initKit } from '../../kit/firebaseBase';
import { createFirebaseBackend } from '../../kit/firebaseBackend';
import { signOut } from 'firebase/auth';
import type { AiBackend } from '../../kit/interfaces';
import type { World } from './world';

export async function makeReal(defaults: Record<string, string>) {
  const kit = initKit({
    firebaseConfig: {
      apiKey: import.meta.env.VITE_FIREBASE_API_KEY,
      authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN,
      projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID,
      storageBucket: import.meta.env.VITE_FIREBASE_STORAGE_BUCKET,
      messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID,
      appId: import.meta.env.VITE_FIREBASE_APP_ID,
    },
    // With a debug token (development only) App Check uses the debug exchange, so the site key is not read.
    recaptchaSiteKey: import.meta.env.VITE_RECAPTCHA_ENTERPRISE_SITE_KEY || (import.meta.env.DEV ? 'debug-only' : ''),
    ...(import.meta.env.DEV && import.meta.env.VITE_APP_CHECK_DEBUG_TOKEN ? { appCheckDebugToken: import.meta.env.VITE_APP_CHECK_DEBUG_TOKEN as string } : {}),
  });
  // The local emulators (e2e:cloud only, demo project): Auth on 9102, Firestore on 8082 (firebase.json).
  if (import.meta.env.VITE_USE_EMULATORS === '1') {
    const { connectAuthEmulator } = await import('firebase/auth');
    const { connectFirestoreEmulator } = await import('firebase/firestore');
    connectAuthEmulator(kit.auth, 'http://127.0.0.1:9102', { disableWarnings: true });
    connectFirestoreEmulator(kit.db, '127.0.0.1', 8082);
  }
  // One quiet sign in at a time: two anonymous sign ups at once make two users, and sync could keep the first while the
  // SDK keeps the second.
  let pending: ReturnType<typeof kit.signInQuietly> | null = null;
  const signInOnce = () => (pending ??= kit.signInQuietly().finally(() => { pending = null; }));
  const ready = signInOnce();
  const auth: World['auth'] = {
    get kind() {
      const u = kit.currentUser();
      if (!u) return 'none';
      return u.isAnonymous ? 'anon' : 'google';
    },
    get email() {
      return kit.currentUser()?.email ?? undefined;
    },
    ready,
    async linkGoogle() {
      const r = await kit.linkGoogle();
      return r.linked ? 'linked' : r.reason;
    },
    async signOut() {
      await signOut(kit.auth);
    },
  } as World['auth'];
  return {
    kit,
    backend: signedInFirst(createFirebaseBackend(kit.ai), () => kit.currentUser() !== null, signInOnce),
    signInOnce,
    source: kit.remoteSource(defaults),
    auth,
    refreshAuth: () => kit.refreshAuth(),
  };
}

/** A model call waits for a Firebase user when there is signal. AI Logic refuses a call with no signed in user (HTTP 401
 *  "missing required authentication credential"), and a page opened with no signal has no user until something signs
 *  in again. With no signal the call goes straight on, so the device answers. */
function signedInFirst(b: AiBackend, hasUser: () => boolean, signIn: () => Promise<unknown>): AiBackend {
  const ready = async () => { if (!hasUser() && navigator.onLine) await signIn(); };
  return {
    initializeDeviceModel: (p) => b.initializeDeviceModel(p),
    model(params) {
      const m = b.model(params);
      return {
        generate: async (input, signal) => { await ready(); return m.generate(input, signal); },
        stream: async (input, onChunk, signal) => { await ready(); return m.stream(input, onChunk, signal); },
      };
    },
  };
}
