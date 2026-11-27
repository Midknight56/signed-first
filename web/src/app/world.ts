// Builds every kit part once. `?fake=1` swaps the Firebase backend for the kit's test model (tests and captures only;
// the release gate fails a build that ships it).
import { signal, type Signal } from '@preact/signals';
import { createRouter } from '../../kit/router';
import { createWebGate } from '../../kit/gate';
import { createKitConfig } from '../../kit/remoteConfig';
import { createLedger, createKvLedgerStore } from '../../kit/ledger';
import { createSignalWatcher, createManualSignal } from '../../kit/signal';
import { createIdbStore, createMemoryStore } from '../../kit/store';
import { createCloudQueue } from '../../kit/queue';
import { createKvJobStore } from './jobStore';
import { createTelemetry } from '../../kit/telemetry';
import { createPreview } from '../../kit/preview';
import { getDeviceId } from '../../kit/ids';
import { deleteDeviceData, type LocalCache } from '../../kit/deviceData';
import type { AiBackend, CloudQueue, JobStore, Preview, KeyValueStore, KitConfig, Ledger, ModelGate, RemoteSource, Router, SignalWatcher, Telemetry } from '../../kit/interfaces';
import type { FeatureSpec, GateState, Json, QueuePolicy } from '../../kit/types';
import { schemaGuard, routerGuard } from '../domain/schemas';
import { Db } from './db';
import template from '../../../remoteconfig.template.json';
import allowList from '../../../shared/rules/allow-list.json';
import events from '../../../shared/tables/events.json';

export type FeatureId = 'client_line' | 'scope_draft' | 'client_summary' | 'second_reader' | 'clause_cards' | 'job_summary';

/**
 * Spec 5: the six calls and their modes. A mode here is what a call gets when it names none. scope_draft (A1,
 * PREFER_ON_DEVICE), clause_cards (A4) and job_summary (A5, both PREFER_IN_CLOUD) stay ONLY_ON_DEVICE until the yes
 * (spec 5.0, lines 1685 to 1686); ai.ts names their cloud mode on the call, only with consentGiven: true.
 */
export const FEATURES: FeatureSpec[] = [
  { id: 'client_line', mode: 'ONLY_ON_DEVICE', deviceOnly: true, modelListKey: 'cloud_model_list', output: 'json', schemaId: 'client-fields.schema.json', deviceSalvage: true, deviceLineLabels: {} },
  { id: 'scope_draft', mode: 'ONLY_ON_DEVICE', modelListKey: 'cloud_model_list', output: 'json', schemaId: 'scope-draft.schema.json', deviceTimeoutMs: 45000, cloudTimeoutMs: 45000 },
  { id: 'client_summary', mode: 'ONLY_ON_DEVICE', deviceOnly: true, modelListKey: 'cloud_model_list', output: 'text' },
  { id: 'second_reader', mode: 'ONLY_IN_CLOUD', modelListKey: 'second_reader_model', output: 'json', schemaId: 'second-reader.schema.json', cloudTimeoutMs: 45000 },
  { id: 'clause_cards', mode: 'ONLY_ON_DEVICE', modelListKey: 'cloud_model_list', output: 'json', schemaId: 'clause-cards.schema.json', deviceTimeoutMs: 120000 },
  { id: 'job_summary', mode: 'ONLY_ON_DEVICE', modelListKey: 'cloud_model_list', output: 'text' },
];

/** Spec 6.11 back off: min(1800, 30 x 2^(k-1)) seconds plus 0 to 20%; failed after attempt 8. */
export const QUEUE_POLICY: QueuePolicy = {
  backoffMs: (k) => Math.min(1800, 30 * 2 ** (k - 1)) * 1000,
  jitterMs: 6000,
  stepDownAfter: 1,
  onListSpent: 'wait_quota',
  quotaRetryAt: (t, _w, retry) => t + Math.max(retry ?? 0, 30 * 60 * 1000),
  maxAttempts: 8,
  minGapMs: 2000,
  leaseMs: 120000,
  busyRetriesMs: [1000, 3000],
};

/** The model answer is checked item by item by the app (spec 5.0): the router only sees that it is an object. */
const DEFAULTS: Record<string, string> = Object.fromEntries(
  Object.entries(template.parameters as Record<string, { defaultValue: { value: string } }>).map(([k, v]) => [k, v.defaultValue.value]),
);

export interface World {
  fake: boolean;
  db: Db;
  kv: KeyValueStore;
  signal: SignalWatcher;
  online: Signal<boolean>;
  gate: ModelGate;
  gateState: Signal<GateState>;
  config: KitConfig;
  configFetchedAt: Signal<number | null>;
  checkConfig(): Promise<boolean>;
  router: Router;
  ledger: Ledger;
  /** Calls back with the feature each time a cloud model answers 429 and the router may try the next (spec 3.8). */
  onCloudStep(cb: (feature: string) => void): () => void;
  queue: CloudQueue;
  jobStore: JobStore;
  /** Delete my data on this device (spec 4.8): the kit's deleteDeviceData (every key, the ledger, the queued jobs,
   *  Firestore's offline cache), then the app state is empty. Reload the page after it: Firestore is stopped. */
  wipeDevice(): Promise<void>;
  /** Set only in the real build: the Firestore copy (sync and Delete my data). */
  cloud?: { erase(): Promise<void>; flush(): Promise<void>; /** Records other than signed ones still waiting in Firestore's cache (spec 3.19). */ pending(): Promise<number> };
  sentLog: Preview;
  telemetry: Telemetry;
  /** Counts only: no time, no id, no free text (spec 4.9, PRIVACY.md). */
  events: Array<{ name: string; params: Record<string, string | number> }>;
  backend: AiBackend;
  auth: { kind: 'anon' | 'google' | 'none'; email?: string; ready: Promise<'signed_in' | 'needs_signal'>; signIn(): Promise<'signed_in' | 'needs_signal'>; linkGoogle(): Promise<'linked' | 'in_use' | 'blocked' | 'cancelled' | 'other'>; signOut(): Promise<void> };
  cloudAccess: Signal<'ok' | 'failed' | 'app_check'>;
  quotaOut: Signal<boolean>;
  /** The second reader's model has used up its free daily limit; its job waits. Drafts are not blocked by it. */
  readerQuotaOut: Signal<boolean>;
  handlers: Partial<Record<FeatureId, (payload: Json) => Promise<Json>>>;
  onJobDone: Set<(feature: string, result: Json, payload: Json | null) => void>;
}

/** [opts.store] is for tests only: a reload opens the same saved store again. */
export async function makeWorld(opts: { store?: KeyValueStore } = {}): Promise<World> {
  const q = new URLSearchParams(location.search);
  // The test model exists only in a dev server or a test build (vite build --mode test); a release build has none.
  // A test build with no Firebase key cannot run the real backend, so it opens on the test model unless ?fake=0
  // (the offline shell check loads "/" with no query).
  const keyless = import.meta.env.MODE === 'test' && !import.meta.env.VITE_FIREBASE_API_KEY;
  const fake = (import.meta.env.DEV || import.meta.env.MODE === 'test') && (q.get('fake') === '1' || (keyless && q.get('fake') !== '0'));
  // After Delete my data the start deletes every database of this site before any is opened (spec 4.8).
  if (!fake) await (await import('./purge')).purgeIfAsked(import.meta.env.VITE_FIREBASE_PROJECT_ID ?? '');
  // Test mode only: `store=idb` keeps the test world in IndexedDB, as the real app keeps its data, so a cold restart
  // has saved data to load (V53, tools/dev/offline_v53.mjs).
  const store = opts.store ?? (fake && q.get('store') !== 'idb' ? createMemoryStore() : createIdbStore(fake ? 'signed-first-test' : 'signed-first', 'kv'));
  // Test mode only: `fail=load` makes the first read of the cache throw, so Home and Price book show their error
  // (spec 3.4, 3.13) and "Try again" reads it for real.
  let failLoad = fake && q.get('fail') === 'load';
  const kv: typeof store = failLoad
    ? { ...store, get: (k) => { if (failLoad) return Promise.reject(new Error('test: cache read failed')); return store.get(k); } }
    : store;
  const db = new Db(kv);
  await db.load();
  failLoad = false;
  // Test mode only: `seed=ready` opens on the ready workspace; `net=0` starts with no signal (layout checks, captures).
  if (fake && q.get('seed') === 'ready') { await db.setPrefs({ tourDone: true }); if (!db.business()) await db.loadReadyWorkspace(); }
  if (fake && q.get('seed') === 'setup') await db.setPrefs({ tourDone: true });
  // Test mode auth=google: a linked account whose signed records are already up (fake builds have no Firestore).
  if (fake && q.get('auth') === 'google') for (const k of Object.keys(db.state.value.journal)) await db.setJournalState(k, 'synced');
  // Test mode only: `consent=scope_draft,clause_cards` starts with those standing yeses (and the age answer).
  if (fake && q.get('consent')) await db.setPrefs({ adult: true, consent: Object.fromEntries(q.get('consent')!.split(',').map((f) => [f, true])) });
  const sig = fake && q.get('net') === '0' ? createManualSignal(false) : createSignalWatcher();
  const online = signal(sig.online());
  sig.subscribe((v) => (online.value = v));

  let backend: AiBackend;
  let source: RemoteSource;
  let withFreshConfig = (fetch: () => Promise<boolean>) => fetch();
  let languageModel: { availability(o?: unknown): Promise<string> } | undefined;
  let auth: World['auth'];
  let localCache: LocalCache | undefined;
  let refreshAuth: (() => Promise<void>) | undefined;
  let cloud: World['cloud'];
  if (fake) {
    const f = await import('./fakeWorld');
    const made = f.makeFakeBackend(q, sig);
    backend = made.backend;
    languageModel = made.languageModel;
    source = f.fakeRemote(DEFAULTS, q.get('cloud') !== '0');
    // Test mode: auth=google starts with a linked Google account, so Sign out can be reached (SF-PARITY W4). Sign out
    // reloads the page, so the fake notes it in sessionStorage for the test to read.
    const google = q.get('auth') === 'google';
    let signInFails = q.get('auth') === 'retry';
    auth = {
      kind: google ? 'google' : 'anon', ...(google ? { email: 'owner@example.com' } : {}), ready: Promise.resolve(q.get('auth') === 'retry' ? 'needs_signal' : 'signed_in'),
      signIn: async () => {
        if (!signInFails) return 'signed_in';
        signInFails = false;
        return 'needs_signal';
      },
      // Test mode: link=blocked answers as a pop-up blocker would; the default is a closed Google window.
      linkGoogle: async () => (q.get('link') === 'blocked' ? 'blocked' : 'cancelled'),
      signOut: async () => { try { sessionStorage.setItem('fake.signedOut', '1'); } catch { /* no storage */ } },
    };
  } else {
    const r = await import('./realWorld');
    const made = await r.makeReal(DEFAULTS, sig.online);
    backend = made.backend;
    source = made.source;
    withFreshConfig = made.withFreshConfig;
    languageModel = (globalThis as { LanguageModel?: typeof languageModel }).LanguageModel;
    auth = made.auth;
    refreshAuth = made.refreshAuth;
    const { createSync } = await import('./sync');
    localCache = made.kit;
    const sync = createSync({ fs: made.kit.db, user: () => made.kit.currentUser(), db, kv, onError: (where, e) => console.warn('sync', where, (e as Error)?.message ?? e) });
    cloud = {
      erase: () => {
        // Model calls and reconnects must not create a new user after sync deletes this one.
        made.stopSignIn();
        return sync.erase();
      },
      flush: () => sync.flushJournal(),
      pending: () => sync.pendingChanges(),
    };
    auth.signIn = startSyncWhenSignedIn({ ready: auth.ready, signIn: made.signInOnce, signal: sig, sync });
  }

  const config = createKitConfig({ defaults: DEFAULTS, allowList: allowList as string[], modelListKeys: ['cloud_model_list', 'second_reader_model'], source });
  if (db.prefs().cloudSwitch === false) config.setUserCloudSwitch(false);
  const ledgerStore = createKvLedgerStore(kv);
  const ledger = createLedger({ store: ledgerStore });
  // The router writes a failed rate_limited row before it steps down its model list; the card listens for it.
  const cloudSteps = new Set<(feature: string) => void>();
  const onCloudStep = (cb: (feature: string) => void) => { cloudSteps.add(cb); return () => { cloudSteps.delete(cb); }; };
  const routerLedger: Ledger = {
    ...ledger,
    record: async (row) => {
      if (!row.ok && row.failure === 'rate_limited' && row.source === 'cloud') for (const cb of cloudSteps) cb(row.feature);
      return ledger.record(row);
    },
  };
  const routerRef: { r?: Router } = {};
  const gate = createWebGate({ init: (cb) => routerRef.r!.initializeDeviceModel(cb), languageModel });
  const gateState = signal<GateState>(gate.current());
  gate.subscribe((s) => (gateState.value = s));
  void gate.refresh().then((s) => (gateState.value = s));
  // Consent is asked by the app before every cloud call (spec 16 C2); this kit part only keeps the log of what went up.
  // The four cloud features may be remembered (spec 16 C2, lines 1683-1686, 3803, 3981); the on device ones never.
  const sentLog = createPreview({ store: kv, ask: async () => 'not_now', canRemember: (f) => ['scope_draft', 'second_reader', 'clause_cards', 'job_summary'].includes(f) });
  await sentLog.load();
  const baseRouter = createRouter({ backend, config, gate, features: FEATURES, guard: routerGuard(), ledger: routerLedger, signal: sig, preview: sentLog });
  // Dev server and test runs only (a release build drops this): keeps the last raw answers in memory for the device proof receipt.
  const router = import.meta.env.DEV ? recordAnswers(baseRouter) : baseRouter;
  routerRef.r = router;

  const evts: World['events'] = [];
  const base = createTelemetry({
    events: events as unknown as Record<string, Record<string, 'int' | string[]>>,
    sink: (name, params) => { evts.unshift({ name, params }); evts.length = Math.min(evts.length, 500); },
    strict: fake,
  });
  const telemetry = guardCounts(base, fake);

  const configFetchedAt = signal<number | null>(null);
  const cloudAccess = signal<World['cloudAccess']['value']>('ok');
  const quotaOut = signal(false);
  const handlers: World['handlers'] = {};
  const onJobDone = new Set<World['onJobDone'] extends Set<infer T> ? T : never>();
  // Saved with the rest of the app's data, so a reload keeps the queue and each job's yes.
  const jobStore = createKvJobStore(kv);
  const queue = createCloudQueue({
    store: jobStore,
    payloads: kv,
    deviceId: await getDeviceId(kv),
    policy: QUEUE_POLICY,
    // A job sends with its own Send (approved at enqueue) or the standing yes ticked on the sheet, read at each run
    // (spec 16 C2: standingConsent per feature; any of the four may have one).
    hasStandingYes: (feature) => db.prefs().consent?.[feature as keyof NonNullable<ReturnType<typeof db.prefs>['consent']>] === true,
    handlers: Object.fromEntries(FEATURES.map((f) => [f.id, async (job) => {
      const h = handlers[f.id as FeatureId];
      if (!h) throw new Error('no handler');
      return h(job.payload);
    }])),
    signal: sig,
    isCloudOn: () => config.cloudEnabled(),
    modelCount: (feat) => config.modelList(FEATURES.find((f) => f.id === feat)?.modelListKey ?? 'cloud_model_list').length,
    ...(refreshAuth ? { refreshAuth } : {}),
    onFinished: (job) => { if (job.status === 'done' && job.result !== null) onJobDone.forEach((cb) => cb(job.feature, job.result!, job.payload)); },
  });
  // Test mode: quota=1 starts with today's cloud limit used up.
  const quotaForced = fake && q.get('quota') === '1';
  quotaOut.value = quotaForced;
  // Each model list has its own free daily limits: a job on the second reader's model waiting for its quota does not
  // block drafts on the draft models (cloud_model_list), and the reader shows its own waiting state.
  const readerQuotaOut = signal(false);
  const listOf = (feat: string) => FEATURES.find((f) => f.id === feat)?.modelListKey ?? 'cloud_model_list';
  queue.subscribe(() => void jobStore.list().then((jobs) => {
    const waiting = jobs.filter((j) => j.status === 'waiting_quota');
    quotaOut.value = quotaForced || waiting.some((j) => listOf(j.feature) === 'cloud_model_list');
    readerQuotaOut.value = waiting.some((j) => listOf(j.feature) === 'second_reader_model');
  }));

  const wipeDevice = async () => {
    await deleteDeviceData({ stores: [kv], ledger: ledgerStore, jobs: jobStore, ...(localCache ? { cache: localCache } : {}) });
    await db.wipe();
  };
  const w: World = { fake, db, kv, wipeDevice, signal: sig, online, gate, gateState, config, configFetchedAt, checkConfig: () => withFreshConfig(() => fetchConfig(w)), router, ledger, onCloudStep, queue, jobStore, readerQuotaOut, sentLog, telemetry, ...(cloud ? { cloud } : {}), events: evts, backend, auth, cloudAccess, quotaOut, handlers, onJobDone };
  void fetchConfig(w);
  queue.start();
  return w;
}

export async function fetchConfig(w: World): Promise<boolean> {
  if (!w.signal.online()) return false;
  try {
    const ok = await w.config.fetch();
    if (ok) w.configFetchedAt.value = Date.now();
    return ok;
  } catch {
    return false;
  }
}

/** A number in an event is a count from 0 to 999, never an id or a time. Test builds throw; a release caps it. */
export function guardCounts(t: Telemetry, strict: boolean): Telemetry {
  return {
    ...t,
    log(name, params) {
      if (!params) return t.log(name);
      const out: Record<string, string | number> = {};
      for (const [k, v] of Object.entries(params)) {
        if (typeof v === 'number' && !(Number.isInteger(v) && v >= 0 && v <= 999)) {
          if (strict) throw new Error(`event "${name}.${k}" holds ${v}; a count is a whole number from 0 to 999`);
          out[k] = Math.min(999, Math.max(0, Math.round(v)));
        } else out[k] = v;
      }
      return t.log(name, out);
    },
    refused: () => t.refused(),
  };
}

export interface RawAnswer { feature: string; source: string; model: string | null; text: string; error?: string }

/** Keeps the last 20 raw model answers on globalThis.__modelAnswers, in memory only. Never sent, never stored. */
export function recordAnswers(r: Router): Router {
  const log: RawAnswer[] = [];
  Object.assign(globalThis, { __modelAnswers: log });
  const keep = <R extends { text?: unknown; source?: unknown; modelName?: unknown }>(feature: string, res: R): R => {
    if (res && typeof res.text === 'string') {
      log.push({ feature, source: String(res.source ?? ''), model: typeof res.modelName === 'string' ? res.modelName : null, text: res.text.slice(0, 20000) });
      if (log.length > 20) log.splice(0, log.length - 20);
    }
    return res;
  };
  // A call that threw: its kind and message (no input, no answer), so a failed run says why.
  const fail = (feature: string, e: unknown, mode: unknown) => {
    const kind = (e as { kind?: unknown })?.kind;
    log.push({ feature, source: String(mode ?? ''), model: null, text: '', error: `${typeof kind === 'string' ? kind : 'error'}: ${String((e as Error)?.message ?? e).slice(0, 500)}` });
    if (log.length > 20) log.splice(0, log.length - 20);
  };
  return {
    run<T>(f: string, i: Parameters<Router['run']>[1], o?: Parameters<Router['run']>[2]) { return r.run<T>(f, i, o).then((res) => keep(f, res), (e) => { fail(f, e, o?.mode); throw e; }); },
    runChecked<T>(f: string, i: Parameters<Router['runChecked']>[1], o?: Parameters<Router['runChecked']>[2]) { return r.runChecked<T>(f, i, o as never).then((res) => keep(f, res as never) as typeof res); },
    willUseCloud: (f, i, o) => r.willUseCloud(f, i, o),
    describe: (f, i, o) => r.describe(f, i, o),
    initializeDeviceModel: (cb) => r.initializeDeviceModel(cb),
    feature: (id) => r.feature(id),
  };
}

/** Sync starts after the first sign in. A page opened with no signal never signed in at load: when the signal is back
 *  it signs in (one sign in at a time) and starts sync, once. Each return of the signal also sends the journal. */
export function startSyncWhenSignedIn<Result extends string>(o: {
  ready: Promise<string>;
  signIn: () => Promise<Result>;
  signal: { subscribe(cb: (on: boolean) => void): unknown };
  sync: { start(): Promise<void>; flushJournal(): Promise<void> };
}) {
  let started = false;
  const go = (r: string) => { if (r === 'signed_in' && !started) { started = true; void o.sync.start(); } };
  const signIn = async () => {
    const result = await o.signIn();
    go(result);
    return result;
  };
  void o.ready.then(go);
  o.signal.subscribe((on) => {
    if (!on) return;
    if (!started) void signIn();
    void o.sync.flushJournal();
  });
  return signIn;
}
