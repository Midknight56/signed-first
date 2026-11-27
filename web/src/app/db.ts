// The device store: every record lives here first (local first), then syncs. One writer: this class.
import { signal, computed } from '@preact/signals';
import type { KeyValueStore } from '../../kit/interfaces';
import { hasBlankQuantity, priceOrder, ratesFromBusiness } from '../domain/pricing';
import { buildNote, CODE_INTRO, draftLabel, NOT_READY_SENTENCE, type Stroke } from '../domain/signing';
import { roundHalfAway, mul, sum } from '../domain/numbers';
import { canonicalJson, sha256Hex } from '../domain/canonical';
import { buildSnapshot, localIso, signRecord, type SavedRecord, type Snapshot } from './record';
import { checkIntro, type LeftOut, type ScopeResult } from '../domain/checks';
import type { Currency, Line, Material, PriceItem, Rates, Totals, Trade, Unit } from '../domain/types';
import w1 from '../../../shared/fixtures/workspace.w1.json';
import starter from '../../../shared/fixtures/starter-book.json';

export type Source = 'ON_DEVICE' | 'IN_CLOUD' | 'UNKNOWN' | 'HAND' | 'WAITING'; // UNKNOWN: the SDK reply named no side (R40)

export interface Business {
  schemaVersion: 1;
  businessName: string;
  currency: Currency;
  taxLabel: string;
  taxBp: number;
  markupBp: number;
  tradeRates: Partial<Record<Trade, number>>;
  usedReadyWorkspace?: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface Item extends PriceItem {
  currency: Currency;
  confirmed: boolean;
  order: number;
}

export interface Job {
  schemaVersion: 1;
  jobKey: string;
  currency: Currency;
  name: string;
  clientName?: string;
  siteAddress?: string;
  clientContact?: string;
  contractCents?: number;
  status: 'open' | 'closed' | 'deleted';
  draftRevision: number;
  nextNumber: number;
  rollup?: { signedCount: number; signedTotalCents: number; signedDays: number; draftCount: number };
  summary?: { text: string; source: 'ON_DEVICE' | 'IN_CLOUD' | 'UNKNOWN' | 'APP'; model?: string; at: string };
  createdAt: string;
  updatedAt: string;
}

export interface Note {
  intro: string;
  introSource: 'ON_DEVICE' | 'APP' | 'TYPED';
  model?: string;
  text: string;
}

export interface SecondReader {
  status: 'off' | 'waiting' | 'agrees' | 'missed' | 'seen' | 'failed' | 'unavailable';
  forRevision?: number;
  at?: string;
  missed?: Array<{ item: string; quote: string }>;
}

export interface Signature {
  signerName: string;
  method: 'drawn';
  strokes: Stroke[];
  aspectMilli: number;
  signedAtDevice: string;
  signedZoneOffsetMinutes: number;
  signal: 'online' | 'offline';
  platform: 'web';
  strokesDigest: string;
  recordHash: string;
}

export interface RunMeta {
  source: 'device' | 'cloud' | 'app';
  model: string | null;
  ms: number;
  kept: number;
  dropped: number;
}

export interface Order {
  schemaVersion: 1;
  jobKey: string;
  orderKey: string;
  number: number;
  displayLabel: string;
  status: 'draft' | 'signed' | 'declined' | 'void';
  ask: string;
  askScrubbed?: string;
  askedOn: string;
  draftSource?: Source;
  draftModel?: string;
  droppedLines?: string[];
  leftOut?: LeftOut[];
  draftRevision: number;
  detailsApprovedRevision: number;
  lines: Line[];
  rates: Rates;
  totals: Totals;
  daysAdded: number;
  note?: Note;
  secondReader?: SecondReader;
  clauseCheck?: Array<{ kind: string; quote: string; days?: number; met: 'yes' | 'no' | 'check' }>;
  signature?: Signature;
  evidenceVersion?: 2;
  signedCoreJson?: string;
  declinedAtDevice?: string;
  voidReason?: string;
  voidedAtDevice?: string;
  replacedBy?: string;
  revisionOf?: string;
  createdAt: string;
  updatedAt: string;
  /** Device only: who wrote each answer, for the source chip sheet. Never synced. */
  _runs?: Partial<Record<'draft' | 'note' | 'reader', RunMeta>>;
}

export interface JournalEntry {
  schemaVersion: 1;
  opId: string;
  kind: 'sign' | 'replace' | 'void';
  orderKey: string;
  jobKey: string;
  write: Record<string, unknown>;
  digest: string;
  state: 'local' | 'pending' | 'synced' | 'conflict' | 'failed';
  createdAt: string;
}

export interface ClauseState {
  text: string;
  status: 'none' | 'waiting' | 'read' | 'failed';
  cards: Array<{ kind: string; quote: string; days?: number }>;
  dropped: number;
  removed: boolean;
  matchTicked: boolean;
  source?: 'ON_DEVICE' | 'IN_CLOUD' | 'UNKNOWN';
}

export interface Prefs {
  tourDone?: boolean;
  coachSeen?: number;
  examplesSeen?: number;
  consent?: Partial<Record<string, boolean>>;
  adult?: boolean;
  cloudSwitch?: boolean;
  setupDone?: boolean;
}

interface State {
  business?: Business;
  items: Record<string, Item>;
  jobs: Record<string, Job>;
  orders: Record<string, Order>;
  journal: Record<string, JournalEntry>;
  clause: ClauseState;
  prefs: Prefs;
}

const EMPTY_CLAUSE: ClauseState = { text: '', status: 'none', cards: [], dropped: 0, removed: false, matchTicked: false };
const KEYS = ['business', 'items', 'jobs', 'orders', 'journal', 'clause', 'prefs'] as const;
type Key = (typeof KEYS)[number];

const ALNUM = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
export function key20(): string {
  const b = new Uint8Array(20);
  crypto.getRandomValues(b);
  return [...b].map((x) => ALNUM[x % 62]).join('');
}

export interface NewLine {
  work: string;
  source?: string;
  trade: Trade;
  qtyMilli: number;
  unit: Unit;
  credit: boolean;
  taskItemId?: string;
  minutes?: number;
  minutesFrom?: 'stated' | 'book' | 'typed';
  materials?: Material[];
}

/** Setup or the ready workspace was asked for while a business is already saved. Nothing was written. */
export class BusinessExistsError extends Error {
  constructor() { super('a business is already set up'); this.name = 'BusinessExistsError'; }
}

export class Db {
  readonly state = signal<State>({ items: {}, jobs: {}, orders: {}, journal: {}, clause: EMPTY_CLAUSE, prefs: {} });
  readonly loaded = signal(false);
  /** Spec 3.4 and 3.13 Error: the local cache could not be read. Home and Price book offer "Try again" (load again). */
  readonly loadError = signal(false);
  private listeners = new Set<(kind: 'job' | 'order' | 'item' | 'business' | 'clause', id: string) => void>();

  constructor(
    private kv: KeyValueStore,
    private clock: { now: () => Date; offsetMinutes: () => number } = { now: () => new Date(), offsetMinutes: () => -new Date().getTimezoneOffset() },
  ) {}

  readonly openJobsSig = computed(() => this.sortJobs(Object.values(this.state.value.jobs).filter((j) => j.status === 'open')));

  async load(): Promise<void> {
    const s = { ...this.state.value };
    try {
      for (const k of KEYS) {
        const v = await this.kv.get(k);
        if (v !== undefined) (s as Record<string, unknown>)[k] = v;
      }
    } catch {
      this.loadError.value = true;
      return;
    }
    this.state.value = s;
    this.loadError.value = false;
    this.loaded.value = true;
  }

  onChange(cb: (kind: 'job' | 'order' | 'item' | 'business' | 'clause', id: string) => void): () => void {
    this.listeners.add(cb);
    return () => this.listeners.delete(cb);
  }

  private async put(patch: Partial<State>, changed: Array<['job' | 'order' | 'item' | 'business' | 'clause', string]> = []): Promise<void> {
    // Storage first: memory changes only after every write landed, so a failed write never shows as saved (V54).
    const next = { ...this.state.value, ...patch };
    for (const k of Object.keys(patch) as Key[]) await this.kv.set(k, next[k]);
    this.state.value = next;
    for (const [kind, id] of changed) this.listeners.forEach((cb) => cb(kind, id));
  }

  private iso(): string {
    return localIso(this.clock.now(), this.clock.offsetMinutes());
  }
  today(): string {
    return this.iso().slice(0, 10);
  }

  // ---------- reads ----------
  business(): Business | undefined { return this.state.value.business; }
  prefs(): Prefs { return this.state.value.prefs; }
  clause(): ClauseState { return this.state.value.clause; }
  items(): Item[] { return Object.values(this.state.value.items).sort((a, b) => a.order - b.order); }
  item(id: string): Item | undefined { return this.state.value.items[id]; }
  jobs(): Job[] { return this.sortJobs(Object.values(this.state.value.jobs).filter((j) => j.status !== 'deleted')); }
  openJobs(): Job[] { return this.jobs().filter((j) => j.status === 'open'); }
  job(id: string): Job | undefined { return this.state.value.jobs[id]; }
  order(id: string): Order | undefined {
    const order = this.state.value.orders[id];
    return order?.status === 'draft' ? this.withDraftNote(order) : order;
  }
  journal(orderKey: string): JournalEntry | undefined { return this.state.value.journal[orderKey]; }
  ordersFor(jobKey: string): Order[] {
    return Object.values(this.state.value.orders).filter((o) => o.jobKey === jobKey).sort((a, b) => b.number - a.number || b.createdAt.localeCompare(a.createdAt));
  }
  private sortJobs(j: Job[]): Job[] { return j.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)); }

  rates(): Rates {
    const b = this.business();
    if (!b) throw new Error('no business');
    return ratesFromBusiness(b) as Rates;
  }
  unconfirmed(): Set<string> {
    return new Set(this.items().filter((i) => !i.confirmed).map((i) => i.id));
  }
  signedTotal(jobKey: string): { cents: number; days: number; count: number } {
    const s = this.ordersFor(jobKey).filter((o) => o.status === 'signed');
    return { cents: sum(s.map((o) => o.totals.totalCents)), days: sum(s.map((o) => o.daysAdded)), count: s.length };
  }
  jobNowCents(job: Job): number {
    return (job.contractCents ?? 0) + this.signedTotal(job.jobKey).cents;
  }
  canDeleteJob(jobKey: string): boolean {
    return this.ordersFor(jobKey).every((o) => o.status === 'draft');
  }
  savedRecord(o: Order): SavedRecord | null {
    if (!o.signature || !o.signedCoreJson) return null;
    return { signedCoreJson: o.signedCoreJson, recordHash: o.signature.recordHash, strokes: o.signature.strokes, totals: o.totals, signerName: o.signature.signerName, displayLabel: o.displayLabel };
  }
  unsyncedSigned(): number {
    return Object.values(this.state.value.journal).filter((j) => j.state !== 'synced').length;
  }

  // ---------- business, items, prefs ----------
  async setPrefs(p: Partial<Prefs>): Promise<void> {
    await this.put({ prefs: { ...this.state.value.prefs, ...p } });
  }

  /** First run only: a saved business is never set up again (a second Setup would add a second price book). */
  async setup(b: Omit<Business, 'schemaVersion' | 'createdAt' | 'updatedAt'>, withStarter: boolean): Promise<void> {
    if (this.business()) throw new BusinessExistsError();
    const at = this.iso();
    const business: Business = { schemaVersion: 1, ...b, createdAt: at, updatedAt: at };
    const items = withStarter ? this.itemsFrom(starter.items as PriceItem[], b.currency, false) : {};
    await this.put({ business, items, prefs: { ...this.state.value.prefs, setupDone: true } }, [['business', 'config']]);
  }

  async saveRates(b: Pick<Business, 'currency' | 'taxLabel' | 'taxBp' | 'markupBp' | 'tradeRates'>): Promise<void> {
    const cur = this.business();
    if (!cur) throw new Error('no business');
    await this.put({ business: { ...cur, ...b, updatedAt: this.iso() } }, [['business', 'config']]);
  }

  private itemsFrom(list: PriceItem[], currency: Currency, confirmed: boolean): Record<string, Item> {
    const out: Record<string, Item> = {};
    list.forEach((p, i) => {
      out[p.id] = { ...p, currency, confirmed: confirmed || p.confirmed === true, order: i };
    });
    return out;
  }

  async loadStarter(): Promise<void> {
    const b = this.business();
    if (!b) return;
    await this.put({ items: { ...this.itemsFrom(starter.items as PriceItem[], b.currency, false), ...this.state.value.items } });
  }

  async saveItem(it: Omit<Item, 'order' | 'currency'> & { order?: number; currency?: Currency }): Promise<Item> {
    const b = this.business()!;
    const prev = this.state.value.items[it.id];
    const item: Item = { ...it, currency: prev?.currency ?? it.currency ?? b.currency, order: prev?.order ?? it.order ?? this.items().length } as Item;
    await this.put({ items: { ...this.state.value.items, [item.id]: item } }, [['item', item.id]]);
    return item;
  }

  async deleteItem(id: string): Promise<void> {
    const items = { ...this.state.value.items };
    delete items[id];
    await this.put({ items }, [['item', id]]);
  }

  async confirmItem(id: string): Promise<void> {
    const it = this.item(id);
    if (!it) return;
    await this.saveItem({ ...it, confirmed: true });
    for (const o of Object.values(this.state.value.orders)) if (o.status === 'draft') await this.reprice(o.orderKey, false);
  }

  // ---------- the ready workspace (fixture W1) ----------
  async loadReadyWorkspace(): Promise<void> {
    if (this.business()) throw new BusinessExistsError();
    const at = this.iso();
    const b = w1.business as unknown as Omit<Business, 'createdAt' | 'updatedAt'>;
    const business: Business = { ...b, schemaVersion: 1, usedReadyWorkspace: true, createdAt: at, updatedAt: at };
    const items = this.itemsFrom(w1.priceBook as PriceItem[], business.currency, true);
    const jobKey = key20();
    const job: Job = {
      schemaVersion: 1, jobKey, currency: 'CAD', name: w1.job.name, clientName: w1.job.clientName, siteAddress: w1.job.siteAddress,
      clientContact: w1.job.clientContact, contractCents: w1.job.contractCents, status: 'open', draftRevision: 0, nextNumber: w1.job.nextNumber,
      createdAt: at, updatedAt: at,
    };
    const rates = ratesFromBusiness(business) as Rates;
    const orders: Record<string, Order> = {};
    const journal: Record<string, JournalEntry> = {};
    for (const src of w1.orders as Array<Record<string, any>>) {
      const orderKey = key20();
      const priced = priceOrder(src.lines as Line[], rates, new Set());
      const intro = (src.noteIntro as string | undefined) ?? CODE_INTRO;
      const o: Order = {
        schemaVersion: 1, jobKey, orderKey, number: src.number, displayLabel: `Change order ${src.number}`, status: src.status,
        ask: src.ask, askScrubbed: src.ask, askedOn: src.askedOn, draftSource: 'ON_DEVICE', draftRevision: 1, detailsApprovedRevision: 1,
        lines: priced.lines, rates, totals: priced.totals, daysAdded: src.daysAdded ?? 0,
        note: { intro, introSource: 'APP', text: buildNote(intro, priced.totals.totalCents, src.daysAdded ?? 0, 'CAD', priced.totals.complete) },
        secondReader: { status: 'off', forRevision: 1 },
        createdAt: at, updatedAt: at,
      };
      if (src.status === 'declined') o.declinedAtDevice = src.declinedAtDevice;
      if (src.status === 'signed') {
        const snap = buildSnapshot({ job, order: { ...o, noteText: o.note!.text }, rates, businessName: business.businessName, revisionKey: key20() });
        const r = await signRecord(snap, { signerName: src.signerName, strokes: src.strokes, signedAtDevice: src.signedAtDevice, offsetMinutes: src.signedZoneOffsetMinutes });
        o.signature = {
          signerName: src.signerName, method: 'drawn', strokes: src.strokes, aspectMilli: 3000, signedAtDevice: src.signedAtDevice,
          signedZoneOffsetMinutes: src.signedZoneOffsetMinutes, signal: 'online', platform: 'web', strokesDigest: r.strokesDigest, recordHash: r.recordHash,
        };
        o.signedCoreJson = r.signedCoreJson;
        o.evidenceVersion = 2;
        journal[orderKey] = await this.journalEntry('sign', o, 'local');
      }
      orders[orderKey] = o;
    }
    job.rollup = this.rollupOf(Object.values(orders));
    await this.put(
      { business, items, jobs: { [jobKey]: job }, orders, journal, prefs: { ...this.state.value.prefs, setupDone: true } },
      [['business', 'config'], ['job', jobKey], ...Object.keys(orders).map((k) => ['order', k] as ['order', string])],
    );
  }

  private rollupOf(orders: Order[]): Job['rollup'] {
    // A signed copy in conflict (spec 6.8 step 9) is kept on the device but never counted: the cloud refused it (V59).
    const s = orders.filter((o) => o.status === 'signed' && this.state.value.journal[o.orderKey]?.state !== 'conflict');
    return {
      signedCount: s.length,
      signedTotalCents: sum(s.map((o) => o.totals.totalCents)),
      signedDays: sum(s.map((o) => o.daysAdded)),
      draftCount: orders.filter((o) => o.status === 'draft').length,
    };
  }

  private async journalEntry(kind: JournalEntry['kind'], o: Order, state: JournalEntry['state']): Promise<JournalEntry> {
    const write = JSON.parse(JSON.stringify({ ...o, _runs: undefined })) as Record<string, unknown>;
    return { schemaVersion: 1, opId: key20(), kind, orderKey: o.orderKey, jobKey: o.jobKey, write, digest: await sha256Hex(canonicalJson(write)), state, createdAt: this.iso() };
  }

  // ---------- jobs ----------
  async saveJob(j: Partial<Job> & { name: string }): Promise<Job> {
    const at = this.iso();
    const prev = j.jobKey ? this.job(j.jobKey) : undefined;
    const job: Job = prev
      ? { ...prev, ...j, updatedAt: at }
      : { schemaVersion: 1, jobKey: key20(), currency: this.business()!.currency, status: 'open', draftRevision: 0, nextNumber: 1, createdAt: at, updatedAt: at, ...j } as Job;
    for (const k of ['clientName', 'siteAddress', 'clientContact'] as const) if (job[k] === '') delete job[k];
    if (job.contractCents === undefined || Number.isNaN(job.contractCents)) delete job.contractCents;
    job.rollup = this.rollupOf(this.ordersFor(job.jobKey));
    await this.put({ jobs: { ...this.state.value.jobs, [job.jobKey]: job } }, [['job', job.jobKey]]);
    return job;
  }

  async setJobStatus(jobKey: string, status: Job['status']): Promise<void> {
    const job = this.job(jobKey);
    if (job) await this.saveJob({ ...job, status });
  }

  async deleteJob(jobKey: string): Promise<void> {
    if (!this.canDeleteJob(jobKey)) throw new Error('job has records');
    const orders = { ...this.state.value.orders };
    for (const o of this.ordersFor(jobKey)) delete orders[o.orderKey];
    await this.put({ orders });
    await this.setJobStatus(jobKey, 'deleted');
  }

  async setSummary(jobKey: string, s: NonNullable<Job['summary']>): Promise<void> {
    const job = this.job(jobKey);
    if (job) await this.saveJob({ ...job, summary: s });
  }

  // ---------- drafts ----------
  private draft(orderKey: string): Order {
    const o = this.order(orderKey);
    if (!o) throw new Error('no order');
    if (o.status !== 'draft') throw new Error('only a draft can change');
    return o;
  }

  private async saveOrder(o: Order, bump = true): Promise<Order> {
    const next: Order = { ...o, draftRevision: bump ? o.draftRevision + 1 : o.draftRevision, updatedAt: this.iso() };
    const orders = { ...this.state.value.orders, [o.orderKey]: next };
    const job = this.job(o.jobKey);
    const jobs = job ? { ...this.state.value.jobs, [job.jobKey]: { ...job, updatedAt: next.updatedAt, rollup: this.rollupOf(Object.values(orders).filter((x) => x.jobKey === job.jobKey)) } } : this.state.value.jobs;
    await this.put({ orders, jobs }, [['order', o.orderKey], ['job', o.jobKey]]);
    return next;
  }

  private withDraftNote(o: Order): Order {
    let note: Note = o.note ?? { introSource: 'APP', intro: CODE_INTRO, text: '' };
    if (note.introSource === 'ON_DEVICE' && !checkIntro(note.intro, o.lines.map((l) => l.work)).ok) {
      note = { introSource: 'APP', intro: CODE_INTRO, text: '' };
    }
    const text = buildNote(note.intro, o.totals.totalCents, o.daysAdded, o.rates.currency, o.totals.complete, o.lines);
    return note === o.note && note.text === text ? o : { ...o, note: { ...note, text } };
  }

  /** Recalculates the price and the fixed words in the client note. */
  private priced(o: Order): Order {
    const p = priceOrder(o.lines, o.rates, this.unconfirmed());
    return this.withDraftNote({ ...o, lines: p.lines, totals: p.totals });
  }

  async reprice(orderKey: string, bump = true): Promise<Order> {
    return this.saveOrder(this.priced(this.draft(orderKey)), bump);
  }

  async newDraft(jobKey: string, ask: string, revisionOf?: Order): Promise<Order> {
    const job = this.job(jobKey);
    if (!job) throw new Error('no job');
    const at = this.iso();
    const orderKey = key20();
    const others = this.ordersFor(jobKey);
    const number = job.nextNumber;
    const clash = others.some((x) => x.number === number);
    const rates = job.currency === this.business()!.currency ? this.rates() : { ...this.rates(), currency: job.currency };
    let o: Order = {
      schemaVersion: 1, jobKey, orderKey, number, displayLabel: draftLabel(number, orderKey, clash), status: 'draft', ask: ask.slice(0, 600),
      askedOn: this.today(), draftSource: 'HAND', draftRevision: 0, detailsApprovedRevision: -1, lines: revisionOf ? revisionOf.lines.map((l) => ({ ...l })) : [],
      rates, totals: { complete: false, labourCents: 0, materialsCents: 0, markupCents: 0, subtotalCents: 0, taxCents: 0, totalCents: 0 },
      daysAdded: revisionOf?.daysAdded ?? 0, note: { intro: CODE_INTRO, introSource: 'APP', text: '' }, secondReader: { status: 'off' },
      createdAt: at, updatedAt: at,
    };
    if (revisionOf) o.revisionOf = revisionOf.orderKey;
    o = this.priced(o);
    const orders = { ...this.state.value.orders, [orderKey]: o };
    const nextJob: Job = { ...job, nextNumber: number + 1, updatedAt: at, rollup: this.rollupOf(Object.values(orders).filter((x) => x.jobKey === jobKey)) };
    await this.put({ orders, jobs: { ...this.state.value.jobs, [jobKey]: nextJob } }, [['order', orderKey], ['job', jobKey]]);
    return o;
  }

  async setAsk(orderKey: string, ask: string, askScrubbed: string, source: Source): Promise<Order> {
    return this.saveOrder({ ...this.draft(orderKey), ask, askScrubbed, draftSource: source });
  }

  async recordDroppedLines(orderKey: string, fromRevision: number, names: string[]): Promise<void> {
    const o = this.order(orderKey);
    if (o?.status === 'draft' && o.draftRevision === fromRevision && names.length) {
      await this.saveOrder({ ...o, droppedLines: names.slice(0, 6) }, false);
    }
  }

  /** Applies a checked A1 answer, unless the draft changed since the call started (R V26). */
  async applyDraft(orderKey: string, fromRevision: number, r: ScopeResult, source: Source, model: string | null, meta?: RunMeta, append = false): Promise<boolean> {
    const o = this.draft(orderKey);
    if (o.draftRevision !== fromRevision) return false;
    const base = append ? o.lines : [];
    const lines = [...base, ...r.lines.map((l, i) => ({ ...l, id: `l${base.length + i + 1}` }))].slice(0, 12);
    const next: Order = {
      ...o, lines, daysAdded: append ? Math.min(60, o.daysAdded + r.daysAdded) : r.daysAdded, draftSource: source,
      droppedLines: r.droppedLines.slice(0, 6), leftOut: r.leftOut.slice(0, 6), _runs: { ...o._runs, ...(meta ? { draft: meta } : {}) },
    };
    if (model) next.draftModel = model;
    else delete next.draftModel;
    await this.saveOrder(this.priced(next));
    return true;
  }

  async addLine(orderKey: string, l: NewLine): Promise<Order> {
    const o = this.draft(orderKey);
    const line = this.fillFromBook({ id: `l${o.lines.length + 1}`, source: '', bundledUnitCents: 0, materials: [], needs: [], ...l });
    return this.saveOrder(this.priced({ ...o, lines: [...o.lines, line] }));
  }

  /** A usual job fills the hours (unless typed or stated) and the bundled materials price. */
  fillFromBook(line: Line): Line {
    const it = line.taskItemId ? this.item(line.taskItemId) : undefined;
    if (!it) return { ...line, bundledUnitCents: line.taskItemId ? line.bundledUnitCents : 0 };
    const out = { ...line, bundledUnitCents: it.unitPriceCents };
    if (out.minutesFrom !== 'typed' && out.minutesFrom !== 'stated' && it.minutesPerUnit !== undefined) {
      out.minutes = roundHalfAway(mul(it.minutesPerUnit, line.qtyMilli), 1000);
      out.minutesFrom = 'book';
    }
    return out;
  }

  async updateLine(orderKey: string, line: Line): Promise<Order> {
    const o = this.draft(orderKey);
    return this.saveOrder(this.priced({ ...o, lines: o.lines.map((l) => (l.id === line.id ? { ...line } : l)) }));
  }

  async deleteLine(orderKey: string, lineId: string): Promise<Order> {
    const o = this.draft(orderKey);
    return this.saveOrder(this.priced({ ...o, lines: o.lines.filter((l) => l.id !== lineId) }));
  }

  async setDays(orderKey: string, days: number): Promise<Order> {
    return this.saveOrder(this.priced({ ...this.draft(orderKey), daysAdded: Math.max(0, Math.min(60, Math.round(days))) }));
  }

  async setAskedOn(orderKey: string, askedOn: string): Promise<Order> {
    return this.saveOrder({ ...this.draft(orderKey), askedOn });
  }

  async setIntro(orderKey: string, intro: string, introSource: Note['introSource'], model?: string, meta?: RunMeta): Promise<Order> {
    const o = this.draft(orderKey);
    const note: Note = { intro, introSource, text: '' };
    if (model) note.model = model;
    // The note's words are not the draft's facts: a new intro does not raise the revision.
    return this.saveOrder(this.priced({ ...o, note, _runs: { ...o._runs, ...(meta ? { note: meta } : {}) } }), false);
  }

  async setSecondReader(orderKey: string, sr: SecondReader, meta?: RunMeta): Promise<void> {
    const o = this.order(orderKey);
    if (!o) return;
    await this.saveOrder({ ...o, secondReader: sr, _runs: { ...o._runs, ...(meta ? { reader: meta } : {}) } }, false);
  }

  async setClauseCheck(orderKey: string, cc: Order['clauseCheck']): Promise<void> {
    const o = this.order(orderKey);
    if (o && o.status === 'draft') await this.saveOrder({ ...o, clauseCheck: cc }, false);
  }

  async approveDetails(orderKey: string): Promise<void> {
    const o = this.draft(orderKey);
    await this.saveOrder({ ...o, detailsApprovedRevision: o.draftRevision }, false);
  }

  async applyNewRates(orderKey: string): Promise<Order> {
    const o = this.draft(orderKey);
    return this.saveOrder(this.priced({ ...o, rates: { ...this.rates(), currency: o.rates.currency } }));
  }

  async deleteDraft(orderKey: string): Promise<void> {
    const o = this.draft(orderKey);
    const orders = { ...this.state.value.orders };
    delete orders[orderKey];
    const job = this.job(o.jobKey)!;
    await this.put({ orders, jobs: { ...this.state.value.jobs, [job.jobKey]: { ...job, rollup: this.rollupOf(Object.values(orders).filter((x) => x.jobKey === job.jobKey)) } } }, [['order', orderKey]]);
  }

  async decline(orderKey: string): Promise<Order> {
    const o = this.draft(orderKey);
    if (hasBlankQuantity(o.lines)) throw new Error(NOT_READY_SENTENCE);
    return this.saveOrder({ ...o, status: 'declined', declinedAtDevice: this.iso() }, false);
  }

  async voidOrder(orderKey: string, reason: string, replacedBy?: string): Promise<Order> {
    const o = this.order(orderKey);
    if (!o || o.status === 'draft' || o.status === 'void') throw new Error('cannot void');
    const next: Order = { ...o, status: 'void', voidReason: reason.slice(0, 120), voidedAtDevice: this.iso() };
    if (replacedBy) next.replacedBy = replacedBy;
    const saved = await this.saveOrder(next, false);
    const journal = { ...this.state.value.journal, [`${orderKey}:void`]: await this.journalEntry('void', saved, 'local') };
    await this.kv.set('journal', journal);
    this.state.value = { ...this.state.value, journal };
    return saved;
  }

  snapshot(orderKey: string): Snapshot | null {
    const o = this.order(orderKey);
    const job = o && this.job(o.jobKey);
    const b = this.business();
    if (!o || !job || !b || hasBlankQuantity(o.lines)) return null;
    return buildSnapshot({ job, order: { ...o, noteText: o.note?.text ?? '' }, rates: o.rates, businessName: b.businessName, revisionKey: key20() });
  }

  /** Spec 6.8 steps 1 to 6: all on the device. The journal is written before anything else changes. */
  async sign(orderKey: string, snap: Snapshot, s: { signerName: string; strokes: Stroke[]; aspectMilli: number; online: boolean }): Promise<Order> {
    const o = this.draft(orderKey);
    if (hasBlankQuantity(o.lines) || hasBlankQuantity(snap.lines)) throw new Error(NOT_READY_SENTENCE);
    const offset = this.clock.offsetMinutes();
    const signedAtDevice = localIso(this.clock.now(), offset);
    const r = await signRecord(snap, { signerName: s.signerName, strokes: s.strokes, signedAtDevice, offsetMinutes: offset });
    const signed: Order = {
      ...o, status: 'signed', displayLabel: snap.displayLabel, lines: snap.lines, totals: snap.totals, daysAdded: snap.daysAdded,
      note: { ...(o.note as Note), text: snap.noteText }, signedCoreJson: r.signedCoreJson, evidenceVersion: 2,
      signature: {
        signerName: s.signerName.trim(), method: 'drawn', strokes: s.strokes, aspectMilli: s.aspectMilli, signedAtDevice, signedZoneOffsetMinutes: offset,
        signal: s.online ? 'online' : 'offline', platform: 'web', strokesDigest: r.strokesDigest, recordHash: r.recordHash,
      },
      updatedAt: signedAtDevice,
    };
    // A second replacement of an order that is already void can never sync: it is kept as a conflict at once (V59).
    const replacedGone = !!o.revisionOf && this.order(o.revisionOf)?.status === 'void';
    const entry = await this.journalEntry(o.revisionOf ? 'replace' : 'sign', signed, replacedGone ? 'conflict' : 'local');
    const journal = { ...this.state.value.journal, [orderKey]: entry };
    await this.kv.set('journal', journal);
    this.state.value = { ...this.state.value, journal };
    const saved = await this.saveOrder(signed, false);
    if (o.revisionOf && !replacedGone) await this.voidOrder(o.revisionOf, `Replaced by ${snap.displayLabel}`, orderKey);
    return saved;
  }

  async setJournalState(orderKey: string, state: JournalEntry['state']): Promise<void> {
    const j = this.journal(orderKey);
    if (!j) return;
    await this.put({ journal: { ...this.state.value.journal, [orderKey]: { ...j, state } } });
    const job = this.job(j.jobKey);
    if (job && state === 'conflict') await this.put({ jobs: { ...this.state.value.jobs, [job.jobKey]: { ...job, rollup: this.rollupOf(this.ordersFor(job.jobKey)) } } }, [['job', job.jobKey]]);
  }

  // ---------- clause ----------
  async setClause(c: Partial<ClauseState>): Promise<void> {
    await this.put({ clause: { ...this.state.value.clause, ...c } }, [['clause', 'clause']]);
  }

  // ---------- delete my data ----------
  async wipe(): Promise<void> {
    // Every key, not only the workspace: the preview log of words sent, the ledger, left out counts, sync links, ids.
    for (const k of await this.kv.keys()) await this.kv.delete(k);
    this.state.value = { items: {}, jobs: {}, orders: {}, journal: {}, clause: EMPTY_CLAUSE, prefs: {} };
  }
}
