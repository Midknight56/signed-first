// The six model calls (spec 5), each with its consent rule, its code check and its plain code fallback.
import { signal } from '@preact/signals';
import { HybridError, classifyError } from '../../kit/errors';
import type { Json } from '../../kit/types';
import { buildEnvelope, buildPrompt, envelopeBytes, jobSummaryWorks, readerModelPlan, type RequestEnvelope } from '../domain/prompts';
import { scrub } from '../domain/scrub';
import { schemaGuard } from '../domain/schemas';
import { workWithUncountedMaterials } from '../domain/format';
import { checkClauseCards, checkClientFields, checkIntro, checkScopeDraft, checkSecondReader, checkSummaryIntro, buildJobSummary, clientFieldKeys, CODE_SUMMARY_INTRO, type ClientFieldKey, type ClientFields } from '../domain/checks';
import { CODE_INTRO, NOT_READY_SENTENCE } from '../domain/signing';
import { hasBlankQuantity } from '../domain/pricing';
import { TRADES, type Trade } from '../domain/types';
import { begin, count, msBucket, type Outcome, type Span } from './track';
import type { World, FeatureId } from './world';
import type { Job, Order, RunMeta } from './db';

export type CloudFeature = 'scope_draft' | 'second_reader' | 'clause_cards' | 'job_summary';
export type DraftOpts = { forceCloud?: boolean; quote?: string; signal?: AbortSignal; onRoute?: (r: 'device' | 'cloud') => void; onRetry?: () => void; onStepDown?: () => void };
export type DraftResult = 'applied' | 'nothing' | 'failed' | 'quota' | 'hand' | 'queued' | 'cancelled' | 'stale' | 'noPath';

export interface PreviewAsk {
  feature: CloudFeature;
  envelope: RequestEnvelope;
  bytes: number;
  /** The user's own words, which "Edit words" may change. */
  words: string;
  deviceReady: boolean;
}

export interface PreviewAnswer {
  decision: 'send' | 'device' | 'hand' | 'cancel';
  words?: string;
  always?: boolean;
}

export interface Ui {
  preview(p: PreviewAsk): Promise<PreviewAnswer>;
  /** "For adults using this for work. Are you 18 or older?" Yes or No (spec 3.18, R G13). */
  askAdult(): Promise<boolean>;
}

export type CloudBlock = 'none' | 'noSignal' | 'offByUser' | 'region' | 'access' | 'app_check' | 'quota' | 'notFetched';


type Stored = 'ON_DEVICE' | 'IN_CLOUD' | 'UNKNOWN';
/** The side the SDK reported. No reported side (the kit then says cloud with sourceReported false) is UNKNOWN (R40). */
const stored = (r: { source?: string | null; sourceReported?: boolean }): Stored => (r.sourceReported === false ? 'UNKNOWN' : r.source === 'device' ? 'ON_DEVICE' : 'IN_CLOUD');
export class Ai {
  readonly introTimeouts = signal<ReadonlySet<string>>(new Set());

  clearIntroTimeout(orderKey: string): void {
    if (!this.introTimeouts.value.has(orderKey)) return;
    const timeouts = new Set(this.introTimeouts.value);
    timeouts.delete(orderKey);
    this.introTimeouts.value = timeouts;
  }

  constructor(private w: World, private ui: Ui) {
    w.handlers.second_reader = (p) => this.runQueued('second_reader', p);
    w.handlers.scope_draft = (p) => this.runQueued('scope_draft', p);
    w.handlers.clause_cards = (p) => this.runQueued('clause_cards', p);
    w.signal.subscribe((on) => { if (on) void this.retryWaitingReaders(); });
    w.onJobDone.add((feature, result, payload) => void this.applyJob(feature, result, payload));
    // A queued draft that failed or was set aside has no answer to apply: its order stops waiting. Each job is handled
    // once, so a later request for the same order keeps its own mark.
    w.jobStore.subscribe((jobs) => {
      for (const j of jobs) {
        if (j.feature !== 'scope_draft' || (j.status !== 'failed' && j.status !== 'superseded') || this.endedDrafts.has(j.id)) continue;
        this.endedDrafts.add(j.id);
        const key = (j.payload as { orderKey?: string } | null)?.orderKey;
        if (key) void this.endDraftWait(key);
      }
    });
  }

  private endedDrafts = new Set<string>();

  deviceReady(): boolean {
    return this.w.gateState.value.kind === 'available';
  }

  cloudBlock(): CloudBlock {
    const w = this.w;
    if (!w.online.value) return 'noSignal';
    if (!w.config.userCloudSwitch() || w.db.prefs().adult === false) return 'offByUser';
    if (w.configFetchedAt.value === null) return 'notFetched';
    if (!w.config.cloudEnabled()) return 'region';
    if (w.cloudAccess.value === 'app_check') return 'app_check';
    if (w.cloudAccess.value === 'failed') return 'access';
    if (w.quotaOut.value) return 'quota';
    return 'none';
  }

  /** The 18 or older answer, asked once before the first cloud send on every path (spec 3.18, 4.7 "Cloud off",
   *  R G13). No one there to ask (a send started by the app, not a tap): no cloud. "No" turns the cloud off. */
  private async adult(ask = true): Promise<boolean> {
    const a = this.w.db.prefs().adult;
    if (a !== undefined) return a;
    if (!ask) return false;
    const yes = await this.ui.askAdult();
    if (!yes) this.w.config.setUserCloudSwitch(false);
    await this.w.db.setPrefs(yes ? { adult: true } : { adult: false, cloudSwitch: false });
    return yes;
  }

  consent(f: CloudFeature): boolean {
    return this.w.db.prefs().consent?.[f] === true;
  }

  /** The standing yeses, in the spec's order, for the off switches in Settings, Models (spec line 3803). */
  standingYeses(): CloudFeature[] {
    return (['scope_draft', 'second_reader', 'clause_cards', 'job_summary'] as const).filter((f) => this.consent(f));
  }

  /** Settings, Models: the off switch. Queued jobs that relied on this yes wait (the kit reads it at each run). */
  async takeBackConsent(f: CloudFeature): Promise<void> {
    await this.w.db.setPrefs({ consent: { ...this.w.db.prefs().consent, [f]: false } });
  }

  private async giveConsent(f: CloudFeature): Promise<void> {
    await this.w.db.setPrefs({ consent: { ...this.w.db.prefs().consent, [f]: true } });
  }

  /** Chrome needs a tap before the model loads (spec 3.0): every model button calls this first. */
  ensureDeviceModel(): void {
    if (this.w.gateState.value.kind === 'downloadable') void this.w.gate.get().catch(() => undefined);
  }

  trades(): Trade[] {
    const r = this.w.db.business()?.tradeRates ?? {};
    return TRADES.filter((t) => (r[t] ?? 0) > 0);
  }

  private scrubFor(text: string, job?: Job): string {
    return scrub(text, { clientName: job?.clientName, siteAddress: job?.siteAddress, clientContact: job?.clientContact, businessName: this.w.db.business()?.businessName });
  }

  private models(f: FeatureId): string[] {
    return this.w.config.modelList(f === 'second_reader' ? 'second_reader_model' : 'cloud_model_list');
  }

  private meta(r: { source: 'device' | 'cloud'; modelName: string | null; ms: number }, kept: number, dropped: number): RunMeta {
    return { source: r.source, model: r.modelName, ms: r.ms, kept, dropped };
  }

  private async appRow(feature: FeatureId): Promise<void> {
    await this.w.ledger.record({ feature, source: 'app', ok: true, modelName: null, ms: 0, bytesUp: 0 });
  }

  private async leftOut(n: number): Promise<void> {
    if (n <= 0) return;
    const cur = (await this.w.kv.get<number>('left_out')) ?? 0;
    await this.w.kv.set('left_out', cur + n);
  }

  // ---------- A1 ----------
  /**
   * Drafts the lines. Device first with no consent; the cloud only after the preview sheet or standing consent.
   * Returns what the Price card should show.
   */
  async draft(orderKey: string, opts: DraftOpts = {}): Promise<DraftResult> {
    const span = begin(this.w.telemetry, 'draft');
    this.draftInfo = {};
    try {
      const r = await this.draftRun(orderKey, opts);
      const i = this.draftInfo;
      const outcome: Outcome = r === 'applied' ? 'success' : r === 'hand' || r === 'cancelled' || r === 'queued' ? 'cancelled' : 'failed';
      const reason = r === 'applied' ? 'none' : r === 'nothing' ? 'empty' : r === 'quota' ? 'quota' : r === 'stale' ? 'stale' : outcome === 'cancelled' ? 'cancelled' : i.schema ? 'schema' : 'error';
      span.end(outcome, { ...(i.source ? { source: i.source } : {}), lines: count(i.lines ?? 0), dropped: count(i.dropped ?? 0), tool_calls: 0, ...(i.ms !== undefined ? { ms_bucket: msBucket(i.ms) } : {}), reason });
      return r;
    } catch (e) {
      span.end(opts.signal?.aborted ? 'cancelled' : 'failed', { reason: opts.signal?.aborted ? 'cancelled' : 'error' });
      throw e;
    }
  }

  private draftInfo: { source?: Stored; lines?: number; dropped?: number; ms?: number; schema?: boolean } = {};

  private async draftRun(orderKey: string, opts: DraftOpts): Promise<DraftResult> {
    const db = this.w.db;
    const o = db.order(orderKey);
    const job = o && db.job(o.jobKey);
    if (!o || !job) return 'failed';
    let words = opts.quote ? this.scrubFor(opts.quote, job) : (o.askScrubbed ?? this.scrubFor(o.ask, job));
    if (!opts.quote) await db.setAsk(orderKey, o.ask, words, 'HAND');
    const rev = db.order(orderKey)!.draftRevision;
    const build = (ask: string) => buildPrompt('scope_draft', { ask, trades: this.trades() });
    const device = this.deviceReady();
    const block = this.cloudBlock();

    const apply = async (raw: string, r: { source: 'device' | 'cloud'; modelName: string | null; ms: number }, at: number): Promise<'applied' | 'nothing' | 'failed' | 'stale'> => {
      const checked = checkScopeDraft(raw, { askScrubbed: opts.quote ? this.scrubFor(opts.quote, job) : words, tradesWithRate: this.trades(), book: db.items(), currency: job.currency });
      this.draftInfo = { source: stored(r), lines: checked.lines.length, dropped: checked.dropped, ms: r.ms, schema: checked.failed };
      if (checked.failed) return 'failed';
      await this.leftOut(checked.dropped);
      if (checked.lines.length === 0) {
        if (db.order(orderKey)?.draftRevision !== at) return 'stale';
        await db.recordDroppedLines(orderKey, at, checked.droppedLines);
        return 'nothing';
      }
      if (opts.quote) checked.daysAdded = 0;
      const ok = await db.applyDraft(orderKey, at, checked, stored(r), r.modelName, this.meta(r, checked.lines.length, checked.dropped), !!opts.quote);
      if (!ok) return 'stale';
      return 'applied';
    };

    const runDevice = async (): Promise<'applied' | 'nothing' | 'failed' | 'stale'> => {
      opts.onRoute?.('device');
      try {
        const r = await this.runOnceMore('scope_draft', build(words).text, { mode: 'ONLY_ON_DEVICE', ...(opts.signal ? { signal: opts.signal } : {}) }, opts.onRetry);
        return apply(r.text, r, db.order(orderKey)!.draftRevision);
      } catch (e) {
        if (opts.signal?.aborted) throw e;
        return 'failed';
      }
    };

    if (device && !opts.forceCloud && (!this.consent('scope_draft') || block !== 'none')) {
      const d = await runDevice();
      if (d !== 'failed') return d;
      if (block !== 'none') return 'failed';
    }
    if (block === 'quota') return 'quota';
    if (block !== 'none') return device ? 'failed' : 'noPath';
    if (!(await this.adult())) return device ? runDevice() : 'noPath';

    let always = this.consent('scope_draft');
    if (!always) {
      const p = build(words);
      const env = buildEnvelope(p, this.models('scope_draft'), rev);
      const a = await this.ui.preview({ feature: 'scope_draft', envelope: env, bytes: envelopeBytes(env), words, deviceReady: device });
      if (a.decision === 'cancel') return 'cancelled';
      if (a.decision === 'hand') return 'hand';
      if (a.decision === 'device') return device ? runDevice() : 'hand';
      if (a.words !== undefined && a.words !== words) {
        // Words typed on the sheet are scrubbed too: a phone or a name typed there never leaves the phone.
        words = this.scrubFor(a.words, job);
        if (!opts.quote) await db.setAsk(orderKey, o.ask, words, 'HAND');
      }
      if (a.always) await this.giveConsent('scope_draft');
      always = true;
    }
    opts.onRoute?.('cloud');
    // Spec 3.8 quota: a 429 on one cloud model, then the router tries the next; the card says so.
    const off = this.w.onCloudStep((feature) => { if (feature === 'scope_draft') opts.onStepDown?.(); });
    try {
      const at = db.order(orderKey)!.draftRevision;
      const r = await this.runOnceMore('scope_draft', build(words).text, { mode: device ? 'PREFER_ON_DEVICE' : 'ONLY_IN_CLOUD', consentGiven: true, ...(opts.signal ? { signal: opts.signal } : {}) }, opts.onRetry);
      return apply(r.text, r, at);
    } catch (e) {
      if (opts.signal?.aborted) throw e;
      const err = e instanceof HybridError ? e : classifyError(e, { online: this.w.signal.online() });
      if (err.kind === 'rate_limited') { this.w.quotaOut.value = true; return 'quota'; }
      if (err.kind === 'app_check') this.w.cloudAccess.value = 'app_check';
      if (err.kind === 'unauthenticated') this.w.cloudAccess.value = 'failed';
      return 'failed';
    } finally {
      off();
    }
  }

  /** One call; an answer that breaks the schema gets one retry on the same side with the broken rule named first,
   *  then fails (spec, plain code check step 2). A device answer cut off at its output budget or its time gets the same
   *  one retry, and onRetry lets the card say it is trying once more.
   *  Any other error is thrown as it was. */
  private async runOnceMore(feature: FeatureId, prompt: string, o: Parameters<World['router']['run']>[2] & object, onRetry?: () => void) {
    try {
      return await this.w.router.run(feature, { prompt }, o);
    } catch (e) {
      // Chrome's model can run past its output budget (QuotaExceededError, too_big); that is random, so it gets the same one retry.
      // A device answer past its time (45 s for a draft, lead pick 18 Nov) is the same runaway, cut off by the clock.
      const onDevice = e instanceof HybridError && e.source !== 'cloud';
      const runaway = onDevice && ((e as HybridError).kind === 'too_big' || (e as HybridError).kind === 'timeout');
      if (!(e instanceof HybridError) || (e.kind !== 'bad_output' && !runaway) || o.signal?.aborted) throw e;
      const rule = runaway ? 'keep the answer short, at most 6 lines' : e.message.includes(': ') ? e.message.slice(e.message.indexOf(': ') + 2) : e.message;
      onRetry?.();
      const side = e.source === 'cloud' ? 'ONLY_IN_CLOUD' : 'ONLY_ON_DEVICE';
      return this.w.router.run(feature, { prompt: `${schemaGuard().retryLine(rule)}

${prompt}` }, { ...o, mode: side, consentGiven: true });
    }
  }

  /** "Draft when signal is back": a cloud job that waits on this device (spec 3.7). */
  async queueDraft(orderKey: string): Promise<'queued' | 'cancelled'> {
    const db = this.w.db;
    const o = db.order(orderKey)!;
    const job = db.job(o.jobKey);
    let words = o.askScrubbed ?? this.scrubFor(o.ask, job);
    if (!(await this.adult())) return 'cancelled';
    const approved = !this.consent('scope_draft');
    if (!this.consent('scope_draft')) {
      // The queue sends later with no one there, so the yes is asked now, while the person is here.
      const p0 = buildPrompt('scope_draft', { ask: words, trades: this.trades() });
      const env0 = buildEnvelope(p0, this.models('scope_draft'), o.draftRevision);
      const a = await this.ui.preview({ feature: 'scope_draft', envelope: env0, bytes: envelopeBytes(env0), words, deviceReady: false });
      if (a.decision !== 'send') return 'cancelled';
      if (a.words !== undefined && a.words !== words) words = this.scrubFor(a.words, job);
      if (a.always) await this.giveConsent('scope_draft');
    }
    await db.setAsk(orderKey, o.ask, words, 'WAITING');
    const p = buildPrompt('scope_draft', { ask: words, trades: this.trades() });
    const env = buildEnvelope(p, this.models('scope_draft'), db.order(orderKey)!.draftRevision);
    await this.w.queue.enqueue('scope_draft', 'scope_draft', { orderKey, revision: env.targetRevision, prompt: p.text, words } as Json, { bytes: envelopeBytes(env), approved });
    return 'queued';
  }

  async editQueuedDraft(id: string, payload: Json, edited: string): Promise<boolean> {
    const job = await this.w.jobStore.get(id);
    if (job?.feature !== 'scope_draft' || (job.status !== 'waiting' && job.status !== 'waiting_quota')) return false;
    const p = payload as { orderKey?: string; revision?: number } | null;
    const order = p?.orderKey ? this.w.db.order(p.orderKey) : undefined;
    if (!order || order.status !== 'draft' || order.draftRevision !== p?.revision) return false;
    const words = this.scrubFor(edited.trim().slice(0, 600), this.w.db.job(order.jobKey));
    if (!words.trim()) return false;
    const prompt = buildPrompt('scope_draft', { ask: words, trades: this.trades() });
    const env = buildEnvelope(prompt, this.models('scope_draft'), order.draftRevision);
    await this.w.queue.edit(id, { ...p, words, prompt: prompt.text }, envelopeBytes(env));
    return true;
  }

  // ---------- A2 ----------
  async writeIntro(orderKey: string): Promise<void> {
    const first = this.w.db.order(orderKey);
    if (!first || first.status !== 'draft' || first.lines.length === 0 || first.note?.introSource === 'TYPED') return;
    this.clearIntroTimeout(orderKey);
    const span = begin(this.w.telemetry, 'note');
    try {
      await this.writeIntroRun(orderKey);
      const src = this.w.db.order(orderKey)?.note?.introSource;
      span.end('success', src ? { source: src } : {});
    } catch (e) {
      span.end('failed');
      throw e;
    }
  }

  private async writeIntroRun(orderKey: string): Promise<void> {
    const db = this.w.db;
    const o = db.order(orderKey)!;
    if (!this.deviceReady()) {
      if (o.note?.intro !== CODE_INTRO) await db.setIntro(orderKey, CODE_INTRO, 'APP');
      await this.appRow('client_summary');
      return;
    }
    const works = o.lines.map((l) => this.scrubFor(l.work, db.job(o.jobKey)));
    try {
      const r = await this.w.router.run('client_summary', { prompt: buildPrompt('client_summary', { works }).text }, { mode: 'ONLY_ON_DEVICE' });
      const current = db.order(orderKey);
      if (current?.status !== 'draft' || current.draftRevision !== o.draftRevision || current.note?.introSource === 'TYPED') return;
      const c = checkIntro(r.text, works);
      if (c.ok) await db.setIntro(orderKey, c.text, 'ON_DEVICE', undefined, this.meta(r, 1, 0));
      else { await db.setIntro(orderKey, CODE_INTRO, 'APP'); await this.appRow('client_summary'); await this.leftOut(1); }
    } catch (e) {
      const current = db.order(orderKey);
      if (current?.status !== 'draft' || current.draftRevision !== o.draftRevision || current.note?.introSource === 'TYPED') return;
      await db.setIntro(orderKey, CODE_INTRO, 'APP');
      await this.appRow('client_summary');
      if (e instanceof HybridError && e.kind === 'timeout') {
        this.introTimeouts.value = new Set([...this.introTimeouts.value, orderKey]);
      }
    }
  }

  // ---------- A3 ----------
  private readerRequest(o: Order, ask?: string) {
    const job = this.w.db.job(o.jobKey);
    const prompt = buildPrompt('second_reader', { ask: ask ?? o.askScrubbed ?? this.scrubFor(o.ask, job), lineRows: o.lines.map((l) => ({ work: this.scrubFor(l.work, job), source: l.source })) });
    if (!hasBlankQuantity(o.lines)) return prompt;
    const input = `${prompt.input}${NOT_READY_SENTENCE}\n`;
    return { ...prompt, input, text: prompt.instructions + input };
  }

  readerPrompt(o: Order, ask?: string): string {
    return this.readerRequest(o, ask).text;
  }

  /** Queues the second reader after A1 is applied (never while it runs), for this draft revision (R G04). */
  async queueReader(orderKey: string, fromTap = false): Promise<void> {
    const db = this.w.db;
    const o = db.order(orderKey);
    if (!o || o.lines.length === 0 || !(o.askScrubbed ?? o.ask)) return;
    const block = this.cloudBlock();
    if (block === 'noSignal') return db.setSecondReader(orderKey, { status: 'waiting', forRevision: o.draftRevision });
    if (block !== 'none' && block !== 'quota') return db.setSecondReader(orderKey, { status: 'off', forRevision: o.draftRevision });
    if (!(await this.adult(fromTap))) return db.setSecondReader(orderKey, { status: 'off', forRevision: o.draftRevision });
    let edited: string | undefined;
    const approved = !this.consent('second_reader');
    if (!this.consent('second_reader')) {
      if (!fromTap) return db.setSecondReader(orderKey, { status: 'off', forRevision: o.draftRevision });
      const p = this.readerRequest(o, o.askScrubbed ?? o.ask);
      const env = buildEnvelope(p, this.models('second_reader'), o.draftRevision);
      const a = await this.ui.preview({ feature: 'second_reader', envelope: env, bytes: envelopeBytes(env), words: o.askScrubbed ?? o.ask, deviceReady: false });
      if (a.decision !== 'send') return;
      if (a.always) await this.giveConsent('second_reader');
      if (a.words !== undefined) edited = this.scrubFor(a.words, db.job(o.jobKey));
    }
    const prompt = this.readerPrompt(db.order(orderKey)!, edited);
    const excludeModel = this.draftCloudModel(orderKey);
    if (!readerModelPlan(this.models('second_reader'), excludeModel)) return db.setSecondReader(orderKey, { status: 'unavailable', forRevision: o.draftRevision });
    await db.setSecondReader(orderKey, { status: 'waiting', forRevision: o.draftRevision });
    await this.w.queue.enqueue('second_reader', 'second_reader', { orderKey, revision: o.draftRevision, prompt, ...(excludeModel ? { excludeModel } : {}) } as Json, { bytes: new TextEncoder().encode(prompt).length, approved });
    this.w.telemetry.log('second_reader_queued');
    void this.w.queue.tick();
  }

  /**
   * Remove in What goes up (spec 3.20, 9.5 B12): the job leaves the queue. A draft that was waiting on it stops waiting,
   * unless another request for the order is still queued, and a second reader that was waiting on it is off again, so
   * its chip reads "Second reader is off" and a tap can send it once more.
   */
  async removeWaiting(job: { id: string; feature: string; payload?: unknown }): Promise<void> {
    await this.w.queue.remove(job.id);
    const key = (job.payload as { orderKey?: string } | null)?.orderKey;
    if (!key) return;
    if (job.feature === 'scope_draft') return this.endDraftWait(key);
    if (job.feature !== 'second_reader') return;
    const o = this.w.db.order(key);
    if (o?.secondReader?.status === 'waiting') await this.w.db.setSecondReader(key, { status: 'off', forRevision: o.draftRevision });
  }

  private async endDraftWait(orderKey: string): Promise<void> {
    const queued = (await this.w.jobStore.list()).some((j) => j.feature === 'scope_draft' && (j.status === 'waiting' || j.status === 'running' || j.status === 'waiting_quota' || j.status === 'blocked') && (j.payload as { orderKey?: string } | null)?.orderKey === orderKey);
    const o = this.w.db.order(orderKey);
    if (queued || o?.status !== 'draft' || o.draftSource !== 'WAITING') return;
    await this.w.db.setAsk(orderKey, o.ask, o.askScrubbed ?? o.ask, 'HAND');
  }

  private async retryWaitingReaders(): Promise<void> {
    for (const o of Object.values(this.w.db.state.value.orders)) {
      if (o.status === 'draft' && o.secondReader?.status === 'waiting') await this.queueReader(o.orderKey);
    }
  }

  /** The cloud model that answered A1 for this order, or null when A1 answered on the device or by hand. */
  private draftCloudModel(orderKey: string): string | null {
    const run = this.w.db.order(orderKey)?._runs?.draft;
    return run?.source === 'cloud' && run.model ? run.model : null;
  }

  /** Second reader runs that answered and wait for their result to be applied (their end event). */
  private readerSpans = new Map<string, { span: Span; modelIndex: number }>();

  private async runQueued(feature: CloudFeature, payload: Json): Promise<Json> {
    const p = payload as { prompt: string; excludeModel?: string; orderKey?: string; revision?: number };
    if (this.w.db.prefs().adult !== true) throw new HybridError('forbidden_mode', 'no 18 or older answer');
    const plan = feature === 'second_reader' ? readerModelPlan(this.models('second_reader'), p.excludeModel ?? null) : { modelIndex: 0, stepDown: true };
    if (!plan) {
      // The model list changed after the job was queued and only the excluded model is left.
      if (p.orderKey) await this.w.db.setSecondReader(p.orderKey, { status: 'unavailable', ...(p.revision !== undefined ? { forRevision: p.revision } : {}) });
      throw new HybridError('forbidden_mode', 'no allowed second reader model');
    }
    if (feature === 'second_reader' && p.orderKey) {
      // V25: A3 reads the accepted draft. A reader queued for older lines ends with no cloud call (the new draft queues
      // its own), and one whose order still has an A1 to run waits for it; the queue counts no try for that wait.
      const o = this.w.db.order(p.orderKey);
      if (!o || o.draftRevision !== p.revision) return { text: '', model: null, ms: 0, stale: true } as Json;
      const a1 = (await this.w.jobStore.list()).some((j) => j.feature === 'scope_draft' && (j.status === 'waiting' || j.status === 'running' || j.status === 'waiting_quota') && (j.payload as { orderKey?: string } | null)?.orderKey === p.orderKey);
      if (a1) throw new HybridError('background', 'waits for the accepted draft');
    }
    if (feature === 'scope_draft' && p.orderKey) {
      // The order moved on while the draft waited: its answer could not be applied, so nothing is sent (as Android).
      const o = this.w.db.order(p.orderKey);
      if (!o || o.status !== 'draft' || o.draftRevision !== p.revision) return { text: '', model: null, ms: 0, stale: true } as Json;
    }
    const span = feature === 'second_reader' ? begin(this.w.telemetry, 'second_reader') : null;
    try {
      const r = await this.w.router.run(feature, { prompt: p.prompt }, { mode: 'ONLY_IN_CLOUD', consentGiven: true, modelIndex: plan.modelIndex, stepDown: plan.stepDown });
      if (span) this.readerSpans.set(`${p.orderKey}|${p.revision}`, { span, modelIndex: r.modelIndex ?? 0 });
      return { text: r.text, model: r.modelName, ms: r.ms } as Json;
    } catch (e) {
      const kind = e instanceof HybridError ? e.kind : classifyError(e, { online: this.w.signal.online() }).kind;
      span?.end('failed', { reason: kind === 'rate_limited' ? 'quota' : 'error' });
      throw e;
    }
  }

  private async applyJob(feature: string, result: Json, payload: Json | null): Promise<void> {
    const db = this.w.db;
    const res = result as { text: string; model: string | null; ms: number; stale?: boolean };
    const p = (payload ?? {}) as { orderKey?: string; revision?: number; words?: string };
    if (feature === 'second_reader' && p.orderKey) {
      const o = db.order(p.orderKey);
      const run = this.readerSpans.get(`${p.orderKey}|${p.revision}`);
      this.readerSpans.delete(`${p.orderKey}|${p.revision}`);
      if (!o || o.draftRevision !== p.revision) { run?.span.end('failed', { reason: 'stale', model_index: count(run.modelIndex) }); return; }
      const c = checkSecondReader(res.text, { askScrubbed: o.askScrubbed ?? o.ask, lines: o.lines, book: db.items(), currency: o.rates.currency });
      run?.span.end(c.failed ? 'failed' : 'success', { missed: count(c.missed.length), dropped: count(c.dropped), model_index: count(run.modelIndex), reason: c.failed ? 'schema' : 'none' });
      await this.leftOut(c.dropped);
      const meta: RunMeta = { source: 'cloud', model: res.model, ms: res.ms, kept: c.missed.length, dropped: c.dropped };
      if (c.failed) return db.setSecondReader(o.orderKey, { status: 'failed', forRevision: o.draftRevision }, meta);
      await db.setSecondReader(o.orderKey, { status: c.missed.length ? 'missed' : c.dropped ? 'failed' : 'agrees', forRevision: o.draftRevision, missed: c.missed, at: new Date().toISOString() }, meta);
    }
    if (feature === 'scope_draft' && p.orderKey) {
      if (res.stale) return this.endDraftWait(p.orderKey);
      const o = db.order(p.orderKey);
      if (!o || o.status !== 'draft') return;
      const job = db.job(o.jobKey)!;
      const checked = checkScopeDraft(res.text, { askScrubbed: p.words ?? '', tradesWithRate: this.trades(), book: db.items(), currency: job.currency });
      if (!checked.failed && checked.lines.length > 0 && (await db.applyDraft(o.orderKey, p.revision ?? -1, checked, 'IN_CLOUD', res.model, { source: 'cloud', model: res.model, ms: res.ms, kept: checked.lines.length, dropped: checked.dropped }))) {
        await this.writeIntro(o.orderKey);
        await this.queueReader(o.orderKey);
        // The answer was not usable, or the order moved on while it waited.
      } else {
        if (!checked.failed) await db.recordDroppedLines(o.orderKey, p.revision ?? -1, checked.droppedLines);
        await this.endDraftWait(o.orderKey);
      }
    }
    if (feature === 'clause_cards') {
      const c = checkClauseCards(res.text, db.clause().text);
      if (!c.failed) await db.setClause({ cards: c.cards, dropped: c.dropped, status: 'read', source: 'IN_CLOUD', removed: false, matchTicked: false });
      else await db.setClause({ status: 'failed' });
    }
  }

  // ---------- A4 ----------
  async readClause(): Promise<'read' | 'failed' | 'queued' | 'cancelled' | 'quota'> {
    const span = begin(this.w.telemetry, 'clause');
    try {
      const r = await this.readClauseRun();
      const cl = this.w.db.clause();
      span.end(r === 'read' ? 'success' : r === 'cancelled' || r === 'queued' ? 'cancelled' : 'failed', r === 'read' ? { ...(cl.source ? { source: cl.source } : {}), cards: count(cl.cards.length), dropped: count(cl.dropped) } : {});
      return r;
    } catch (e) {
      span.end('failed');
      throw e;
    }
  }

  private async readClauseRun(): Promise<'read' | 'failed' | 'queued' | 'cancelled' | 'quota'> {
    const db = this.w.db;
    const text = db.clause().text;
    let prompt = buildPrompt('clause_cards', { clause: this.scrubFor(text) });
    const block = this.cloudBlock();
    const device = this.deviceReady();
    const finish = async (raw: string, src: Stored) => {
      const c = checkClauseCards(raw, text);
      if (c.failed) { await db.setClause({ status: 'failed' }); return 'failed' as const; }
      await this.leftOut(c.dropped);
      await db.setClause({ cards: c.cards, dropped: c.dropped, status: 'read', source: src, removed: false, matchTicked: false });
      return 'read' as const;
    };
    const onDevice = async () => {
      try {
        const r = await this.w.router.run('clause_cards', { prompt: prompt.text }, { mode: 'ONLY_ON_DEVICE' });
        return finish(r.text, 'ON_DEVICE');
      } catch { await db.setClause({ status: 'failed' }); return 'failed' as const; }
    };
    if (block !== 'none') {
      if (device) return onDevice();
      if (block === 'quota') return 'quota';
      if (block !== 'noSignal' || !(await this.adult())) return 'cancelled';
      const approved = !this.consent('clause_cards');
      if (!this.consent('clause_cards')) {
        // The queue sends later with no one there, so the yes is asked now, while the person is here.
        const env0 = buildEnvelope(prompt, this.models('clause_cards'), 0);
        const a = await this.ui.preview({ feature: 'clause_cards', envelope: env0, bytes: envelopeBytes(env0), words: prompt.input, deviceReady: false });
        if (a.decision !== 'send') return 'cancelled';
        if (a.words !== undefined) prompt = buildPrompt('clause_cards', { clause: this.scrubFor(a.words) });
        if (a.always) await this.giveConsent('clause_cards');
      }
      await db.setClause({ status: 'waiting' });
      if (block === 'noSignal') await this.w.queue.enqueue('clause_cards', 'clause_cards', { prompt: prompt.text } as Json, { bytes: new TextEncoder().encode(prompt.text).length, approved });
      return 'queued';
    }
    if (!(await this.adult())) return device ? onDevice() : 'cancelled';
    if (!this.consent('clause_cards')) {
      const env = buildEnvelope(prompt, this.models('clause_cards'), 0);
      const a = await this.ui.preview({ feature: 'clause_cards', envelope: env, bytes: envelopeBytes(env), words: prompt.input, deviceReady: device });
      if (a.decision === 'cancel' || a.decision === 'hand') return 'cancelled';
      if (a.decision === 'device') return device ? onDevice() : 'cancelled';
      if (a.always) await this.giveConsent('clause_cards');
      if (a.words !== undefined) prompt = buildPrompt('clause_cards', { clause: this.scrubFor(a.words) });
    }
    try {
      const r = await this.w.router.run('clause_cards', { prompt: prompt.text }, { mode: 'PREFER_IN_CLOUD', consentGiven: true });
      return finish(r.text, stored(r));
    } catch (e) {
      const err = classifyError(e, { online: this.w.signal.online() });
      if (err.kind === 'rate_limited') { this.w.quotaOut.value = true; return 'quota'; }
      await db.setClause({ status: 'failed' });
      return 'failed';
    }
  }

  // ---------- A5 ----------
  async jobSummary(jobKey: string): Promise<'done' | 'cancelled'> {
    const span = begin(this.w.telemetry, 'job_summary');
    try {
      const r = await this.jobSummaryRun(jobKey);
      const src = this.w.db.job(jobKey)?.summary?.source;
      span.end(r === 'done' ? 'success' : 'cancelled', r === 'done' && src ? { source: src } : {});
      return r;
    } catch (e) {
      span.end('failed');
      throw e;
    }
  }

  private async jobSummaryRun(jobKey: string): Promise<'done' | 'cancelled'> {
    const db = this.w.db;
    const job = db.job(jobKey)!;
    const signed = db.ordersFor(jobKey).filter((o) => o.status === 'signed').sort((a, b) => a.number - b.number);
    const signedWorks = signed.flatMap((o) => o.lines.map((line) => line.work));
    const rows = signed.map((o) => ({ label: o.displayLabel, works: o.lines.map(workWithUncountedMaterials).join(', '), totalCents: o.totals.totalCents, days: o.daysAdded }));
    let prompt = buildPrompt('job_summary', { works: jobSummaryWorks(signed.map((o) => ({ number: o.number, status: o.status, works: this.scrubFor(o.lines.map((l) => l.work).join(', '), job) }))) });
    const at = new Date().toISOString();
    const byApp = async () => {
      await db.setSummary(jobKey, { text: buildJobSummary(CODE_SUMMARY_INTRO, rows, job.currency), source: 'APP', at });
      await this.appRow('job_summary');
      return 'done' as const;
    };
    const take = async (text: string, src: Stored, model: string | null) => {
      const c = checkSummaryIntro(text, db.ordersFor(jobKey).every((order) => order.status === 'signed'), signedWorks);
      if (!c.ok) { await this.leftOut(1); return byApp(); }
      const s = { text: buildJobSummary(c.text, rows, job.currency), source: src, at, ...(model ? { model } : {}) };
      await db.setSummary(jobKey, s);
      return 'done' as const;
    };
    const onDevice = async () => {
      try {
        const r = await this.w.router.run('job_summary', { prompt: prompt.text }, { mode: 'ONLY_ON_DEVICE' });
        return take(r.text, 'ON_DEVICE', null);
      } catch { return byApp(); }
    };
    const block = this.cloudBlock();
    const device = this.deviceReady();
    if (block !== 'none') return device ? onDevice() : byApp();
    if (!(await this.adult())) return device ? onDevice() : byApp();
    if (!this.consent('job_summary')) {
      const env = buildEnvelope(prompt, this.models('job_summary'), job.draftRevision);
      const a = await this.ui.preview({ feature: 'job_summary', envelope: env, bytes: envelopeBytes(env), words: prompt.input, deviceReady: device });
      if (a.decision === 'cancel') return 'cancelled';
      if (a.decision === 'hand') return byApp();
      if (a.decision === 'device') return device ? onDevice() : byApp();
      if (a.always) await this.giveConsent('job_summary');
      if (a.words !== undefined) { const input = this.scrubFor(a.words, job); prompt = { ...prompt, input, text: prompt.instructions + input }; }
    }
    try {
      const r = await this.w.router.run('job_summary', { prompt: prompt.text }, { mode: 'PREFER_IN_CLOUD', consentGiven: true });
      return take(r.text, stored(r), r.modelName);
    } catch {
      return device ? onDevice() : byApp();
    }
  }

  // ---------- A0 ----------
  async splitClient(line: string): Promise<{ fields: ClientFields; leftOut: ClientFieldKey[]; nothingFilled: boolean }> {
    const empty = { fields: { name: '', siteAddress: '', phone: '', email: '' }, leftOut: [], nothingFilled: true };
    const span = begin(this.w.telemetry, 'client_line');
    if (!this.deviceReady()) { span.end('failed', { kept: 0, dropped: 0 }); return empty; }
    try {
      const r = await this.w.router.runChecked<ClientFields>('client_line', { prompt: buildPrompt('client_line', { line }).text }, { opts: { mode: 'ONLY_ON_DEVICE' } });
      if (!r.ok) {
        span.end('failed', { kept: 0, dropped: 0 });
        return empty;
      }
      const c = checkClientFields(JSON.stringify(r.value), line);
      const leftOut = clientFieldKeys.filter((key) => c.leftOut.includes(key) || r.leftOut?.some(({ path }) => path === '/' + key));
      await this.leftOut(leftOut.length);
      const kept = Object.values(c.fields).filter(Boolean).length;
      span.end(c.nothingFilled ? 'failed' : 'success', { kept: count(kept), dropped: count(leftOut.length) });
      return { fields: c.fields, leftOut, nothingFilled: c.nothingFilled };
    } catch {
      span.end('failed', { kept: 0, dropped: 0 });
      return empty;
    }
  }
}
