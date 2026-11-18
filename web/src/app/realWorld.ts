// The real Firebase parts. Config comes from the build environment (copied from the private configs folder; never
// committed). The App Check debug token is read only in a development build.
import { initKit } from '../../kit/firebaseBase';
import { createFirebaseBackend } from '../../kit/firebaseBackend';
import { signOut } from 'firebase/auth';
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
  const ready = kit.signInQuietly();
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
    backend: createFirebaseBackend(kit.ai),
    source: kit.remoteSource(defaults),
    auth,
    refreshAuth: () => kit.refreshAuth(),
  };
}
