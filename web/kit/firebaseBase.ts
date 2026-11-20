// Firebase base: app, App Check, quiet anonymous sign in, Link Google, Firestore with the offline cache,
// AI Logic on the Gemini Developer API, Remote Config, and Firestore stores for the queue and the ledger.
import { initializeApp, type FirebaseApp, type FirebaseOptions } from 'firebase/app';
import { initializeAppCheck, ReCaptchaEnterpriseProvider, getToken, type AppCheck } from 'firebase/app-check';
import {
  getAuth, signInAnonymously, linkWithPopup, GoogleAuthProvider, onAuthStateChanged, type Auth, type User,
} from 'firebase/auth';
import {
  initializeFirestore, persistentLocalCache, terminate, clearIndexedDbPersistence, persistentMultipleTabManager, collection, doc, getDoc, getDocs, setDoc,
  updateDoc, onSnapshot, runTransaction, query, orderBy, limit as qLimit, writeBatch, type Firestore,
} from 'firebase/firestore';
import { getRemoteConfig, fetchAndActivate, getValue, type RemoteConfig } from 'firebase/remote-config';
import { getAI, GoogleAIBackend, type AI } from 'firebase/ai';
import type { JobStore, LedgerStore, RemoteSource } from './interfaces';
import type { Job, LedgerEntry } from './types';

export interface Kit {
  app: FirebaseApp;
  auth: Auth;
  db: Firestore;
  ai: AI;
  appCheck: AppCheck | null;
  remoteConfig: RemoteConfig;
  signInQuietly(): Promise<'signed_in' | 'needs_signal'>;
  /**
   * Links Google to this sign in with a popup. When it does not link, [code] is the Firebase error code (auth/...), or
   * 'unknown': a code only, never a token or an email, so the app can log why without keeping anything personal.
   * 'blocked': the browser refused the window (auth/popup-blocked) or shut it less than BLOCKED_CLOSE_MS after it
   * opened, before anyone could pick an account (a pop-up blocker extension does this).
   * 'cancelled': the person closed it later. No redirect fallback: authDomain is another origin, so redirect is not
   * reliable in Chrome.
   */
  linkGoogle(): Promise<{ linked: true } | { linked: false; reason: 'in_use' | 'blocked' | 'cancelled' | 'other'; code?: string; credential?: unknown }>;
  /** Refresh the App Check token and the sign in (the queue's `refreshAuth`). */
  refreshAuth(): Promise<void>;
  currentUser(): User | null;
  remoteSource(defaults: Record<string, string | number | boolean>, minimumFetchIntervalMillis?: number): RemoteSource;
  /**
   * "Delete my data": stops Firestore and deletes its offline cache in this browser (records the person synced and
   * then turned sync off for stay there otherwise). Firestore: "After calling terminate() only the
   * clearIndexedDbPersistence() function may be used", so reload the page after it.
   */
  clearLocalCache(): Promise<void>;
}

/** A Google window shut sooner than this was shut by the browser, not by a person picking or closing (20 Nov: about 2 s). */
export const BLOCKED_CLOSE_MS = 4_000;

export function initKit(o: {
  firebaseConfig: FirebaseOptions;
  /** reCAPTCHA Enterprise site key for App Check on the web. */
  recaptchaSiteKey: string;
  /** Dev builds only: a registered debug token, or true to print a new one in the console. Never in a release build. */
  appCheckDebugToken?: string | true;
}): Kit {
  const app = initializeApp(o.firebaseConfig);
  if (o.appCheckDebugToken !== undefined) {
    (globalThis as { FIREBASE_APPCHECK_DEBUG_TOKEN?: string | boolean }).FIREBASE_APPCHECK_DEBUG_TOKEN = o.appCheckDebugToken;
  }
  let appCheck: AppCheck | null = null;
  try {
    appCheck = initializeAppCheck(app, { provider: new ReCaptchaEnterpriseProvider(o.recaptchaSiteKey), isTokenAutoRefreshEnabled: true });
  } catch {
    appCheck = null; // no window (tests); every device path still works
  }
  const auth = getAuth(app);
  const store = createFirestoreHolder(app, () => initializeFirestore(app, { localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() }) }));
  // Limited use tokens stay off: one reCAPTCHA assessment per token refresh, not per request.
  const ai = getAI(app, { backend: new GoogleAIBackend() });
  const remoteConfig = getRemoteConfig(app);

  const authReady = new Promise<User | null>((resolve) => {
    const un = onAuthStateChanged(auth, (u) => { un(); resolve(u); });
  });

  // One anonymous sign in at a time: a second caller waits for the first one's answer instead of making a second user.
  let signingIn: Promise<'signed_in' | 'needs_signal'> | null = null;
  const signInOnce = async (): Promise<'signed_in' | 'needs_signal'> => {
    if (auth.currentUser) return 'signed_in';
    try {
      await signInAnonymously(auth);
      return 'signed_in';
    } catch {
      return 'needs_signal';
    }
  };

  return {
    async clearLocalCache() {
      await store.restart();
    },
    get db() { return store.db; },
    app, auth, ai, appCheck, remoteConfig,
    async signInQuietly() {
      const u = await authReady;
      if (u ?? auth.currentUser) return 'signed_in';
      signingIn ??= signInOnce().finally(() => { signingIn = null; });
      return signingIn;
    },
    async linkGoogle() {
      const user = auth.currentUser;
      if (!user) return { linked: false, reason: 'other' };
      const opened = Date.now();
      try {
        await linkWithPopup(user, new GoogleAuthProvider());
        return { linked: true };
      } catch (e) {
        const code = (e as { code?: string }).code || 'unknown';
        if (code === 'auth/credential-already-in-use' || code === 'auth/email-already-in-use') {
          const credential = GoogleAuthProvider.credentialFromError(e as never) ?? undefined;
          return { linked: false, reason: 'in_use', ...(credential ? { credential } : {}) };
        }
        console.warn('linkGoogle did not link:', code);
        if (code === 'auth/popup-blocked') return { linked: false, reason: 'blocked', code };
        if (code === 'auth/popup-closed-by-user' && Date.now() - opened < BLOCKED_CLOSE_MS) return { linked: false, reason: 'blocked', code };
        if (code === 'auth/popup-closed-by-user' || code === 'auth/cancelled-popup-request') return { linked: false, reason: 'cancelled', code };
        return { linked: false, reason: 'other', code };
      }
    },
    async refreshAuth() {
      if (appCheck) await getToken(appCheck, true).catch(() => undefined);
      await auth.currentUser?.getIdToken(true).catch(() => undefined);
    },
    currentUser: () => auth.currentUser,
    remoteSource(defaults, minimumFetchIntervalMillis = 3_600_000) {
      remoteConfig.settings.minimumFetchIntervalMillis = minimumFetchIntervalMillis;
      remoteConfig.defaultConfig = defaults;
      return {
        fetchAndActivate: () => fetchAndActivate(remoteConfig),
        getString(key) {
          const v = getValue(remoteConfig, key);
          return v.getSource() === 'remote' ? v.asString() : undefined;
        },
        hasFetched: () => remoteConfig.fetchTimeMillis > 0,
      };
    },
  };
}

// The Firestore instance in use, per app. "Delete my data" stops one and starts a fresh one; every kit store reads
// the current one through liveDb, so none keeps writing to a stopped client.
const current = new WeakMap<FirebaseApp, Firestore>();
export const liveDb = (db: Firestore): Firestore => current.get(db.app) ?? db;

export interface FirestoreHolder {
  /** The instance in use now. Read it each time; do not keep it. */
  readonly db: Firestore;
  /** Stops Firestore, deletes its offline cache, starts a fresh instance with the same settings. */
  restart(): Promise<Firestore>;
}

export function createFirestoreHolder(
  app: FirebaseApp,
  make: () => Firestore,
  o: { clearPersistence?: (db: Firestore) => Promise<void> } = {},
): FirestoreHolder {
  current.set(app, make());
  return {
    get db() { return current.get(app)!; },
    async restart() {
      const old = current.get(app)!;
      await terminate(old);
      await (o.clearPersistence ?? clearIndexedDbPersistence)(old);
      const fresh = make();
      current.set(app, fresh);
      return fresh;
    },
  };
}

/** Jobs under a collection path (for example `users/{uid}/jobs`). Times are epoch milliseconds. */
export function createFirestoreJobStore(db: Firestore, collectionPath: string): JobStore {
  const col = () => collection(liveDb(db), collectionPath);
  return {
    async add(job) { await setDoc(doc(col(), job.id), job); },
    async get(id) { const s = await getDoc(doc(col(), id)); return s.exists() ? (s.data() as Job) : undefined; },
    async list() { return (await getDocs(col())).docs.map((d) => d.data() as Job); },
    async claim(id, deviceId, t, leaseMs) {
      try {
        return await runTransaction(liveDb(db), async (tx) => {
          const ref = doc(col(), id);
          const s = await tx.get(ref);
          if (!s.exists()) return null;
          const j = s.data() as Job;
          const free = ((j.status === 'waiting' || j.status === 'waiting_quota') && (j.nextTryAt === null || j.nextTryAt <= t)) ||
            (j.status === 'running' && (j.claimUntil ?? 0) < t);
          if (!free) return null;
          const patch = { status: 'running' as const, claimedBy: deviceId, claimUntil: t + leaseMs, updatedAt: t };
          tx.update(ref, patch);
          return { ...j, ...patch };
        });
      } catch {
        return null; // a transaction needs signal; offline means no claim
      }
    },
    async update(id, patch) { await updateDoc(doc(col(), id), patch as Record<string, unknown>); },
    // A listener started before a delete stops with the old client; subscribe again after the delete.
    subscribe(cb) { return onSnapshot(col(), (snap) => cb(snap.docs.map((d) => d.data() as Job))); },
  };
}

/** Ledger rows under a collection path (for example `users/{uid}/aiRuns`), newest first. */
export function createFirestoreLedgerStore(db: Firestore, collectionPath: string): LedgerStore {
  const col = () => collection(liveDb(db), collectionPath);
  return {
    async add(e) { await setDoc(doc(col(), e.id), e); },
    async list(limit) {
      const q = limit === undefined ? query(col(), orderBy('at', 'desc')) : query(col(), orderBy('at', 'desc'), qLimit(limit));
      return (await getDocs(q)).docs.map((d) => d.data() as LedgerEntry);
    },
    async clear() {
      const snap = await getDocs(col());
      for (let i = 0; i < snap.docs.length; i += 400) {
        const b = writeBatch(liveDb(db));
        snap.docs.slice(i, i + 400).forEach((d) => b.delete(d.ref));
        await b.commit();
      }
    },
  };
}
