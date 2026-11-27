// The real Firebase parts. Config comes from the build environment (copied from the private configs folder; never
// committed). The App Check debug token is read only in a development build.
import { initKit } from '../../kit/firebaseBase';
import { createFirebaseBackend } from '../../kit/firebaseBackend';
import { signOut } from 'firebase/auth';
import { signal } from '@preact/signals';
import strings from '../../../shared/strings/en.json';
import { deviceReady, signedInFirst } from './signedInFirst';
import type { World } from './world';

export async function makeReal(defaults: Record<string, string>, isOnline: () => boolean) {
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
  let signInStopped = false;
  const signInOnce = (): ReturnType<typeof kit.signInQuietly> => {
    if (signInStopped) return Promise.resolve('needs_signal');
    return (pending ??= kit.signInQuietly().finally(() => { pending = null; }));
  };
  const ready = signInOnce();
  const accountKind = (): World['auth']['kind'] => {
    const user = kit.currentUser();
    return user ? (user.isAnonymous ? 'anon' : 'google') : 'none';
  };
  const kind = signal(accountKind());
  kit.auth.onIdTokenChanged(() => { kind.value = accountKind(); });
  const auth: World['auth'] = {
    get kind() {
      return kind.value;
    },
    get email() {
      return kit.currentUser()?.email ?? undefined;
    },
    ready,
    signIn: signInOnce,
    async linkGoogle() {
      const r = await kit.linkGoogle();
      kind.value = accountKind();
      return r.linked ? 'linked' : r.reason;
    },
    async signOut() {
      await signOut(kit.auth);
    },
  } as World['auth'];
  const source = kit.remoteSource(defaults);
  let configCheck: Promise<boolean> | null = null;
  async function fetchFreshConfig(fetch: () => Promise<boolean>) {
    const settings = kit.remoteConfig.settings;
    const interval = settings.minimumFetchIntervalMillis;
    settings.minimumFetchIntervalMillis = 0;
    try {
      return await fetch();
    } finally {
      settings.minimumFetchIntervalMillis = interval;
    }
  }
  return {
    kit,
    backend: signedInFirst(createFirebaseBackend(kit.ai), {
      hasUser: () => kit.currentUser() !== null,
      isOnline,
      startSignIn: signInOnce,
      deviceReady,
      waitingMessage: () => strings['wait.sign_in'],
    }),
    signInOnce,
    stopSignIn: () => { signInStopped = true; },
    source: {
      ...source,
      async fetchAndActivate() {
        await source.fetchAndActivate();
        return true;
      },
    },
    withFreshConfig: (fetch: () => Promise<boolean>) =>
      (configCheck ??= fetchFreshConfig(fetch).finally(() => { configCheck = null; })),
    auth,
    refreshAuth: () => kit.refreshAuth(),
  };
}
