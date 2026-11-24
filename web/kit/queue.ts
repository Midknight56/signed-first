// Cloud queue: jobs that wait for signal, back off on 429, step down the model list, and are claimed with
// a lease so two devices never run the same job. Each app passes its own numbers (QueuePolicy).
import { HybridError, classifyError, tooBigForQuota } from './errors';
import { newId } from './ids';
import type { CloudQueue, JobHandler, JobStore, KeyValueStore, QueueStatus, SignalWatcher } from './interfaces';
import type { FailureKind, Job, Json, QueuePolicy } from './types';

/** min(base x 2^(attempt-1), cap). */
export const exponentialBackoff = (baseMs: number, capMs: number) => (attempt: number, _failure?: FailureKind) =>
  Math.min(capMs, baseMs * 2 ** Math.max(0, attempt - 1));

/** The listed waits in order; the last one repeats. */
export const scheduleBackoff = (listMs: number[]) => (attempt: number, _failure?: FailureKind) =>
  listMs[Math.min(listMs.length - 1, Math.max(0, attempt - 1))]!;

export function nextHourTop(now: number): number {
  return Math.floor(now / 3_600_000) * 3_600_000 + 3_600_000;
}

const PT = new Intl.DateTimeFormat('en-US', {
  timeZone: 'America/Los_Angeles', hourCycle: 'h23',
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
});
function ptWall(t: number) {
  const p = Object.fromEntries(PT.formatToParts(new Date(t)).map((x) => [x.type, x.value]));
  return { y: +p.year!, m: +p.month!, d: +p.day!, h: +p.hour!, mi: +p.minute!, s: +p.second! };
}
const ptOffset = (t: number) => {
  const w = ptWall(t);
  return Date.UTC(w.y, w.m - 1, w.d, w.h, w.mi, w.s) - Math.floor(t / 1000) * 1000;
};

/** Next midnight Pacific time: "Requests per day (RPD) quotas reset at midnight Pacific time" (aistudio.google.com/docs/rate-limits, read 17 Nov 2026). */
export function nextPacificMidnight(now: number): number {
  const w = ptWall(now);
  const wall = Date.UTC(w.y, w.m - 1, w.d + 1, 0, 0, 0);
  let guess = wall - ptOffset(now);
  guess = wall - ptOffset(guess);
  return guess;
}

const ACTIVE = new Set(['waiting', 'running', 'waiting_quota']);
const FAIL_AT_ONCE = new Set<FailureKind>(['too_big', 'forbidden', 'bad_request', 'forbidden_mode']);
const NO_ATTEMPT = new Set<FailureKind>(['offline', 'cloud_off', 'declined', 'background']);

export function createCloudQueue(o: {
  store: JobStore;
  /** Device store for private payloads. */
  payloads: KeyValueStore;
  deviceId: string;
  policy: QueuePolicy;
  handlers: Record<string, JobHandler>;
  signal: SignalWatcher;
  isCloudOn: () => boolean;
  /**
   * Read at each run: is there a standing yes to send this feature to the cloud now (for example "do not ask again"
   * on the What goes up sheet)? A job runs only when the person approved it with Send, or this says yes. A yes
   * withdrawn or deleted after the job was queued stops it; the job waits, untouched, until a yes comes back.
   */
  hasStandingYes: (feature: string) => boolean;
  /** Length of the cloud model list for a feature. */
  modelCount: (feature: string) => number;
  /** Refresh App Check and sign in after a 401 or 403. */
  refreshAuth?: () => Promise<void>;
  /** Called with a finished job, to run the app's plain code check on its result. */
  onFinished?: (job: Job) => void | Promise<void>;
  /**
   * The source draft's version now, for a job queued with a sourceVersion. A different value when the answer comes
   * back marks the job superseded (spec C 3747): its result is kept and onFinished is not called.
   */
  sourceVersion?: (job: Job) => string | null | Promise<string | null>;
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
  random?: () => number;
}): CloudQueue {
  const now = o.now ?? (() => Date.now());
  const sleep = o.sleep ?? ((ms: number) => new Promise<void>((r) => setTimeout(r, ms)));
  const random = o.random ?? Math.random;
  const p = o.policy;
  let lastCallAt = -Infinity;
  let busy = false;
  let timer: ReturnType<typeof setTimeout> | null = null;
  const unsubs: Array<() => void> = [];

  const payloadIsHere = (j: Job) => !j.payloadRef || j.deviceId === o.deviceId;
  const hasYes = (j: Job) => j.approved === true || o.hasStandingYes(j.feature);
  const lapsed = (j: Job, t: number) => j.status === 'running' && j.claimUntil !== null && j.claimUntil < t;
  const due = (j: Job, t: number) =>
    ((j.status === 'waiting' || j.status === 'waiting_quota') && (j.nextTryAt === null || j.nextTryAt <= t)) ||
    (p.onLapse !== 'hold' && lapsed(j, t));

  // R10: a run that lapsed with no saved answer may have reached the cloud. Hold it as failed and uncertain, so the
  // app shows it with a Try now; it is never sent again by itself (one resend could commit twice).
  async function holdLapsed(jobs: Job[], t: number) {
    if (p.onLapse !== 'hold') return;
    for (const j of jobs) {
      if (lapsed(j, t)) await o.store.update(j.id, { status: 'failed', uncertain: true, claimedBy: null, claimUntil: null, nextTryAt: null, updatedAt: t });
    }
  }

  async function finish(job: Job, patch: Partial<Job>) {
    await o.store.update(job.id, { ...patch, claimedBy: null, claimUntil: null, updatedAt: now() });
    if ((patch.status === 'done' || patch.status === 'removed') && job.payloadRef) await o.payloads.delete(job.payloadRef);
  }

  // An answer counts only while this run still holds the job: the same claim, still running. A lapsed lease that
  // another claim took (V45), a Remove or an Edit (V46) mean the answer belongs to words or a run that is gone.
  async function stillOurs(job: Job): Promise<boolean> {
    const cur = await o.store.get(job.id);
    return !!cur && cur.status === 'running' && cur.claimedBy === job.claimedBy && cur.claimUntil === job.claimUntil;
  }

  async function runHandler(job: Job, payload: Json | null): Promise<Json> {
    const handler = o.handlers[job.kind];
    if (!handler) throw new HybridError('other', `no handler for job kind "${job.kind}"`);
    const ctx = { payload, modelIndex: job.modelIndex };
    for (let i = 0; ; i++) {
      try {
        return await handler(job, ctx);
      } catch (e) {
        const err = classifyError(e, { online: o.signal.online() });
        if (err.kind === 'server_busy' && i < p.busyRetriesMs.length - 1) {
          await sleep(p.busyRetriesMs[i]!);
          continue;
        }
        throw err;
      }
    }
  }

  async function runOne(job: Job) {
    const payload = job.payloadRef ? ((await o.payloads.get<Json>(job.payloadRef)) ?? null) : job.payload;
    if (job.payloadRef && payload === null) {
      await finish(job, { status: 'failed', lastError: 'other' });
      return;
    }
    lastCallAt = now();
    try {
      let result: Json;
      try {
        result = await runHandler(job, payload);
      } catch (e) {
        const err = classifyError(e);
        if ((err.kind === 'app_check' || err.kind === 'unauthenticated') && o.refreshAuth) {
          await o.refreshAuth();
          result = await runHandler(job, payload);
        } else {
          throw err;
        }
      }
      if (!(await stillOurs(job))) return;
      if (job.sourceVersion !== undefined && o.sourceVersion && (await o.sourceVersion(job)) !== job.sourceVersion) {
        await finish(job, { status: 'superseded', result, lastError: null });
        return;
      }
      const doneJob = { ...job, status: 'done' as const, result, lastError: null };
      await finish(job, { status: 'done', result, lastError: null });
      await o.onFinished?.(doneJob);
    } catch (e) {
      if (!(await stillOurs(job))) return;
      await onFailure(job, tooBigForQuota(classifyError(e, { online: o.signal.online() }), job.bytes));
    }
  }

  async function onFailure(job: Job, err: HybridError) {
    const t = now();
    const kind = err.kind;
    if (NO_ATTEMPT.has(kind)) {
      await finish(job, { status: 'waiting', nextTryAt: null, lastError: kind });
      return;
    }
    if (kind === 'app_check' || kind === 'unauthenticated') {
      // Still refused after the one refresh: no access, not a bad job. No attempt counted, no model step (V48).
      await finish(job, { status: 'blocked', nextTryAt: null, lastError: kind });
      return;
    }
    if (FAIL_AT_ONCE.has(kind)) {
      await finish(job, { status: 'failed', lastError: kind });
      return;
    }
    const attempts = job.attempts + 1;
    const jitter = Math.floor(random() * p.jitterMs);
    let wait = p.backoffMs(attempts, kind) + jitter;
    let modelIndex = job.modelIndex;
    let quotaHits = job.quotaHits;
    if (kind === 'rate_limited') {
      // A wait longer than the backoff cap means this model is spent now (spec A 9a, T22): step down at once, and on a
      // spent list wait for the quota. Another model does not inherit this model's wait.
      const spentNow = err.retryAfterMs !== null && err.retryAfterMs > p.backoffMs(p.maxAttempts, kind);
      const before = modelIndex;
      quotaHits = spentNow ? Math.max(quotaHits + 1, p.stepDownAfter) : quotaHits + 1;
      if (quotaHits >= p.stepDownAfter) {
        quotaHits = 0;
        modelIndex++;
        if (modelIndex >= Math.max(1, o.modelCount(job.feature))) {
          modelIndex = 0;
          if (p.onListSpent === 'wait_quota') {
            await finish(job, { status: 'waiting_quota', attempts, modelIndex, quotaHits, lastError: kind, nextTryAt: p.quotaRetryAt(t, err.quotaWindow, err.retryAfterMs) });
            return;
          }
        }
      }
      if (err.retryAfterMs !== null && !(spentNow && modelIndex !== before)) wait = Math.max(wait, err.retryAfterMs);
    } else if (kind === 'server_busy' || kind === 'timeout') {
      // Busy past its quick retries, or too slow: the next try uses the next model in the config's order, wrapping at the
      // end. Before, the job kept a busy first model and never reached the next one. maxAttempts still caps the tries.
      modelIndex = (modelIndex + 1) % Math.max(1, o.modelCount(job.feature));
      quotaHits = 0;
    }
    if (attempts >= p.maxAttempts) {
      await finish(job, { status: 'failed', attempts, modelIndex, quotaHits, lastError: kind, nextTryAt: null });
      return;
    }
    await finish(job, { status: 'waiting', attempts, modelIndex, quotaHits, lastError: kind, nextTryAt: t + wait });
  }

  async function tick(onlyId?: string) {
    if (busy) return;
    // Held before the signal, cloud and gap checks, so the app can show the job as uncertain offline too.
    if (p.onLapse === 'hold') await holdLapsed(await o.store.list(), now());
    if (!o.signal.online() || !o.isCloudOn() || !o.signal.inFront()) return;
    const t = now();
    if (t - lastCallAt < p.minGapMs) { schedule(); return; }
    busy = true;
    try {
      const jobs = (await o.store.list())
        .filter((j) => (onlyId ? j.id === onlyId : true) && payloadIsHere(j) && due(j, t) && hasYes(j))
        .sort((a, b) => a.createdAt - b.createdAt);
      for (const j of jobs) {
        const claimed = await o.store.claim(j.id, o.deviceId, t, p.leaseMs);
        if (!claimed) continue;
        await runOne(claimed);
        break;
      }
    } finally {
      busy = false;
      schedule();
    }
  }

  function schedule() {
    if (!timer && unsubs.length === 0) return; // not started: tests and apps call tick() themselves
    if (timer) clearTimeout(timer);
    timer = null;
    void o.store.list().then((jobs) => {
      if (unsubs.length === 0) return;
      const t = now();
      // A job with no yes sets no timer (it would fire at once, forever); a new yes runs it at the next tick.
      const times = jobs.filter((j) => ACTIVE.has(j.status) && payloadIsHere(j) && hasYes(j)).map((j) =>
        j.status === 'running' ? j.claimUntil ?? t : j.nextTryAt ?? t);
      if (times.length === 0) return;
      const next = Math.max(Math.min(...times), lastCallAt + p.minGapMs);
      timer = setTimeout(() => { timer = null; void tick(); }, Math.min(60_000, Math.max(0, next - t)));
    });
  }

  async function status(): Promise<QueueStatus> {
    const jobs = await o.store.list();
    const active = jobs.filter((j) => ACTIVE.has(j.status));
    const times = active.map((j) => j.nextTryAt).filter((x): x is number => x !== null);
    return {
      waiting: jobs.filter((j) => j.status === 'waiting').length,
      running: jobs.filter((j) => j.status === 'running').length,
      waitingQuota: jobs.filter((j) => j.status === 'waiting_quota').length,
      failed: jobs.filter((j) => j.status === 'failed').length,
      uncertain: jobs.filter((j) => j.status === 'failed' && j.uncertain === true).length,
      superseded: jobs.filter((j) => j.status === 'superseded').length,
      blocked: jobs.filter((j) => j.status === 'blocked').length,
      elsewhere: active.filter((j) => !payloadIsHere(j)).length,
      nextTryAt: times.length ? Math.min(...times) : null,
      waitingForCloud: jobs.some((j) => j.status === 'waiting_quota'),
    };
  }

  return {
    async enqueue(kind, feature, payload, opt) {
      const t = now();
      const id = newId(t);
      let payloadRef: string | null = null;
      if (opt.private) {
        payloadRef = `job_payload_${id}`;
        await o.payloads.set(payloadRef, payload);
      }
      const job: Job = {
        id, kind, feature, status: 'waiting', attempts: 0, modelIndex: 0, quotaHits: 0, nextTryAt: null,
        claimedBy: null, claimUntil: null, deviceId: o.deviceId, payload: opt.private ? null : payload, payloadRef,
        bytes: opt.bytes, ...(opt.approved ? { approved: true } : {}), ...(opt.sourceVersion !== undefined ? { sourceVersion: opt.sourceVersion } : {}), lastError: null, result: null, createdAt: t, updatedAt: t,
      };
      await o.store.add(job);
      schedule();
      return job;
    },
    start() {
      if (unsubs.length) return;
      unsubs.push(o.signal.subscribe((on) => { if (on) void tick(); }));
      unsubs.push(o.signal.onFront(() => void tick()));
      unsubs.push(o.store.subscribe(() => schedule()));
      void tick();
    },
    stop() {
      unsubs.splice(0).forEach((u) => u());
      if (timer) clearTimeout(timer);
      timer = null;
    },
    tick: () => tick(),
    async runNow(id) {
      const j = await o.store.get(id);
      if (!j || j.status === 'done' || j.status === 'removed' || j.status === 'running' || j.status === 'superseded') return;
      await o.store.update(id, { status: 'waiting', nextTryAt: null, ...(j.status === 'failed' ? { attempts: 0, quotaHits: 0 } : {}), ...(j.uncertain ? { uncertain: false } : {}), updatedAt: now() });
      await tick(id);
    },
    async remove(id) {
      const j = await o.store.get(id);
      if (!j) return;
      await finish(j, { status: 'removed' });
    },
    async supersede(id) {
      const j = await o.store.get(id);
      if (!j || j.status === 'done' || j.status === 'removed') return;
      // A running call loses its claim, so its late answer is dropped by stillOurs.
      await o.store.update(id, { status: 'superseded', claimedBy: null, claimUntil: null, nextTryAt: null, updatedAt: now() });
    },
    async edit(id, payload, bytes) {
      const j = await o.store.get(id);
      if (!j) return;
      // A call already running is for the old words: release its claim so its answer is dropped and the new words run.
      const release = j.status === 'running' ? { status: 'waiting' as const, nextTryAt: null, claimedBy: null, claimUntil: null } : {};
      if (j.payloadRef) {
        await o.payloads.set(j.payloadRef, payload);
        await o.store.update(id, { ...release, bytes, updatedAt: now() });
      } else {
        await o.store.update(id, { ...release, payload, bytes, updatedAt: now() });
      }
    },
    status,
    subscribe(cb) {
      return o.store.subscribe(() => { void status().then(cb); });
    },
  };
}

export function createMemoryJobStore(): JobStore {
  const jobs = new Map<string, Job>();
  const subs = new Set<(j: Job[]) => void>();
  const emit = () => { const list = [...jobs.values()].map((j) => ({ ...j })); subs.forEach((cb) => cb(list)); };
  return {
    async add(job) { jobs.set(job.id, { ...job }); emit(); },
    async clearLocal() { jobs.clear(); emit(); },
    async get(id) { const j = jobs.get(id); return j ? { ...j } : undefined; },
    async list() { return [...jobs.values()].map((j) => ({ ...j })); },
    async claim(id, deviceId, t, leaseMs) {
      const j = jobs.get(id);
      if (!j) return null;
      const free = ((j.status === 'waiting' || j.status === 'waiting_quota') && (j.nextTryAt === null || j.nextTryAt <= t)) ||
        (j.status === 'running' && (j.claimUntil ?? 0) < t);
      if (!free) return null;
      const next = { ...j, status: 'running' as const, claimedBy: deviceId, claimUntil: t + leaseMs, updatedAt: t };
      jobs.set(id, next);
      emit();
      return { ...next };
    },
    async update(id, patch) {
      const j = jobs.get(id);
      if (!j) return;
      jobs.set(id, { ...j, ...patch });
      emit();
    },
    subscribe(cb) { subs.add(cb); return () => subs.delete(cb); },
  };
}
