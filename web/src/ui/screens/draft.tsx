// 3.7 Ask, 3.8 Price card, 3.9 Line edit.
import { useEffect, useState } from 'preact/hooks';
import { signal } from '@preact/signals';
import { waitMessageKey } from '../waitMessage';
import { ReadModelNotice, app, t, go, TopBar, SourceChip, sourceKind, openSheet, confirmSheet, Stepper, Field, parseMoney, moneyText, showToast, useSpan, BottomBar, Ic, Select } from '../core';
import { begin } from '../../app/track';
import { fmtDelta, fmtMoney, fmtHours, fmtQty, fmtPercent, daysPhrase, fmtDate } from '../../domain/format';
import { CODE_INTRO, moneySentence, noteParts, signBlocker } from '../../domain/signing';
import { bundledCents, hasBlankQuantity, needsQuantity, priceOrder } from '../../domain/pricing';
import { checkClause } from '../../domain/clause';
import { canonicalJson } from '../../domain/canonical';
import { parseMaterialQtyMilli, parseQtyMilli } from '../../domain/numbers';
import { matchItem } from '../../domain/matcher';
import type { Line, Material, Trade, Unit } from '../../domain/types';
import type { Order } from '../../app/db';

export function materialText(m: Material, cur: Order['rates']['currency'], unknownPrice = '?'): string {
  if (m.clientSupplies && m.qtyMilli === 0) return t('card.materialClientUncounted', { name: m.name });
  const qty = fmtQty(m.qtyMilli, m.unit);
  return m.clientSupplies
    ? t('card.materialClient', { name: m.name, qty })
    : t('card.materialPriced', { name: m.name, qty, money: m.unitPriceCents !== undefined ? fmtMoney(m.unitPriceCents, cur) : unknownPrice });
}

type DraftUi = { state: 'running'; route: 'device' | 'cloud'; started: number; abort: AbortController; retrying?: boolean; steppedDown?: boolean } | { state: 'done'; result: string };
export const drafting = signal<Record<string, DraftUi>>({});
const setDraft = (k: string, v: DraftUi | null) => {
  const n = { ...drafting.value };
  if (v) n[k] = v;
  else delete n[k];
  drafting.value = n;
};

/** Runs A1 for a draft, then the note and the second reader (spec 3.8 automatic work). */
export async function runDraft(orderKey: string, opts: { forceCloud?: boolean; quote?: string } = {}): Promise<void> {
  const abort = new AbortController();
  setDraft(orderKey, { state: 'running', route: app.ai.deviceReady() && !opts.forceCloud ? 'device' : 'cloud', started: Date.now(), abort });
  let result: string;
  try {
    result = await app.ai.draft(orderKey, {
      ...opts,
      signal: abort.signal,
      onRoute: (r) => { const cur = drafting.value[orderKey]; if (cur?.state === 'running') setDraft(orderKey, { ...cur, route: r }); },
      onRetry: () => { const cur = drafting.value[orderKey]; if (cur?.state === 'running') setDraft(orderKey, { ...cur, retrying: true, started: Date.now() }); },
      onStepDown: () => { const cur = drafting.value[orderKey]; if (cur?.state === 'running') setDraft(orderKey, { ...cur, steppedDown: true }); },
    });
  } catch {
    result = abort.signal.aborted ? 'cancelled' : 'failed';
  }
  setDraft(orderKey, { state: 'done', result });
  if (result === 'applied' || result === 'nothing') {
    await app.ai.writeIntro(orderKey);
    await app.ai.queueReader(orderKey);
  }
}

// ---------- 3.7 Ask ----------
export function Ask(p: { jobKey: string; fill?: string }) {
  const w = app.w;
  const db = w.db;
  const job = db.job(p.jobKey);
  const [text, setText] = useState(p.fill ?? new URLSearchParams(location.hash.split('?')[1] ?? '').get('fill') ?? '');
  const seen = db.prefs().examplesSeen ?? 0;
  useEffect(() => { void db.setPrefs({ examplesSeen: seen + 1 }); }, []);
  const span = useSpan('extra');
  if (!job) return null;
  const go1 = async (hand: boolean) => {
    if (!hand) app.ai.ensureDeviceModel();
    const o = await db.newDraft(job.jobKey, text.trim());
    span?.end('success');
    go(`/card/${o.orderKey}`, true);
    if (hand) return;
    const device = app.ai.deviceReady();
    const block = app.ai.cloudBlock();
    if (!device && block !== 'none') {
      const quota = block === 'quota';
      const gate = w.gateState.value;
      const checkFailed = gate.kind === 'error' && gate.reason === 'check_failed';
      const pick = await openSheet<string>((close) => (
        <div class="stack">
          <h2 id="sheet-title">{quota ? t('cloud.quota') : block === 'noSignal' && !checkFailed ? t('ask.noSignalNoModel') : cloudWords(block)}</h2>
          <ReadModelNotice />
          <button class="primary full" onClick={() => close('hand')}>{t('ask.byHand')}</button>
          {block === 'noSignal' || quota ? <button class="full" onClick={() => close('later')}>{quota ? t('ask.draftCloudBack') : t('ask.draftLater')}</button> : null}
        </div>
      ));
      if (pick === 'later') await app.ai.queueDraft(o.orderKey);
      return;
    }
    await runDraft(o.orderKey);
  };
  return (
    <div class="main">
      <TopBar title={t('ask.title')} back={`/job/${job.jobKey}`} />
      <main class="content">
        <p class="muted small">{job.name}</p>
        <label class="field">
          <span class="sr">{t('ask.placeholder')}</span>
          <textarea autoFocus maxLength={600} placeholder={t('ask.placeholder')} value={text} onInput={(e) => setText((e.target as HTMLTextAreaElement).value)}
            onKeyDown={(e) => { if (e.key === 'Enter' && e.ctrlKey && text.trim().length >= 8) void go1(false); }} />
        </label>
        <div class="row between"><p class="hint">{t('ask.hint')}</p><span class="hint" aria-live="polite">{t('ask.counter', { n: text.length })}</span></div>
        {seen < 3 ? (
          <div class="chips">
            <button class="chip" onClick={() => setText(t('ask.example1'))}>{t('ask.example1')}</button>
            <button class="chip" onClick={() => setText(t('ask.example2'))}>{t('ask.example2')}</button>
          </div>
        ) : null}
        <ReadModelNotice />
        <button class="primary full" disabled={text.trim().length < 8} onClick={() => go1(false)}>{t('ask.draft')}</button>
        {text.trim().length < 8 ? <p class="why">{t('ask.offReason')}</p> : null}
        <button class="text" onClick={() => go1(true)}>{t('ask.byHand')}</button>
      </main>
    </div>
  );
}

export function cloudWords(block: string): string {
  if (block === 'quota') return t('cloud.quota');
  if (block === 'offByUser') return t('cloud.offByUser');
  if (block === 'region' || block === 'notFetched') return t('cloud.region');
  if (block === 'access') return t('cloud.access');
  if (block === 'app_check') return t('cloud.access_web');
  return t('sync.noSignal');
}

// ---------- 3.8 Price card ----------
function needLabel(n: string): string {
  if (n === 'qty') return t('line.qty');
  if (n === 'hours') return t('card.needs.hours');
  if (n === 'trade') return t('card.needs.trade');
  if (n === 'credit') return t('card.needs.credit');
  if (n === 'confirm') return t('card.needs.confirm');
  return t('card.needs.price');
}

function lineSubText(line: Line): string {
  const hours = line.minutes !== undefined ? fmtHours(line.minutes) : '?';
  const trade = t(`trade.${line.trade}`);
  return line.qtyMilli === 0 || needsQuantity(line) ? `${hours}, ${trade}` : t('card.lineSub', { qty: fmtQty(line.qtyMilli, line.unit), hours, trade });
}

function Seconds(p: { from: number }) {
  const [, tick] = useState(0);
  useEffect(() => { const i = setInterval(() => tick((x) => x + 1), 1000); return () => clearInterval(i); }, []);
  return <span class="hint">{t('card.seconds', { n: Math.floor((Date.now() - p.from) / 1000) })}</span>;
}

export function ReaderChip(p: { o: Order }) {
  const w = app.w;
  const saved = p.o.secondReader;
  const sr: NonNullable<Order['secondReader']> = !saved || (saved.status === 'agrees' && !saved.missed && !saved.at) ? { status: 'off' } : saved;
  const stale = sr.forRevision !== undefined && sr.forRevision !== p.o.draftRevision && sr.status !== 'waiting';
  if (sr.status === 'missed' && !stale && sr.missed?.length) {
    return (
      <>
        {sr.missed.map((m) => (
          <button class="chip warn" key={m.quote} onClick={async () => {
            const pick = await openSheet<string>((close) => (
              <div class="stack">
                <h2 id="sheet-title">{t('reader.missed', { item: m.item })}</h2>
                <blockquote>"{m.quote}"</blockquote>
                <div class="row end">
                  <button onClick={() => close('no')}>{t('reader.notNeeded')}</button>
                  <button class="primary" onClick={() => close('add')}>{p.o.status === 'draft' ? t('reader.addIt') : t('reader.startNew')}</button>
                </div>
              </div>
            ));
            if (pick === 'no') await w.db.setSecondReader(p.o.orderKey, { ...sr, status: 'seen' });
            if (pick === 'add') {
              if (p.o.status === 'draft') { await runDraft(p.o.orderKey, { quote: m.quote }); }
              else go(`/ask/${p.o.jobKey}?fill=${encodeURIComponent(m.quote)}`);
            }
          }}>{t('reader.missed', { item: m.item })}</button>
        ))}
      </>
    );
  }
  let label: string;
  if (sr.status === 'waiting') {
    label = w.readerQuotaOut.value ? t('cloud.quota') : !w.online.value ? t('reader.waiting')
      : t('reader.waitStatus', { status: t(waitMessageKey(true, w.auth.kind !== 'none')) });
  }
  else if (sr.status === 'agrees' && !stale) label = t('reader.agrees');
  else if (sr.status === 'seen') label = t('reader.seen');
  else if (sr.status === 'failed') label = t('reader.failed');
  else if (sr.status === 'unavailable') label = t('reader.unavailable');
  else label = t('reader.off');
  const canRun = p.o.status === 'draft' && (sr.status === 'off' || stale || sr.status === 'failed') && p.o.lines.length > 0;
  return canRun
    ? <button class="chip" onClick={() => app.ai.queueReader(p.o.orderKey, true)}>{label}</button>
    : <span class={sr.status === 'agrees' ? 'chip ok' : 'chip'}>{label}</span>;
}

export function ClauseChip(p: { o: Order }) {
  const db = app.w.db;
  const cl = db.clause();
  if (cl.status !== 'read' || cl.cards.length === 0) return null;
  const facts = { status: p.o.status, askedOn: p.o.askedOn, ...(p.o.signature ? { signedOn: p.o.signature.signedAtDevice.slice(0, 10) } : {}) } as const;
  const open = () => {
    const r = checkClause(cl.cards as never, facts, db.today());
    return openSheet((close) => (
      <div class="stack">
        <h2 id="sheet-title">{t('clauseChip', { n: cl.cards.length })}</h2>
        {r.results.map((c, i) => (
          <div class="card" key={i}>
            <strong>{c.label}</strong>
            <blockquote class="muted">"{c.quote}"</blockquote>
            <span class="chip">{c.shownAs}</span>
          </div>
        ))}
        {r.noticeDaysApart !== null ? (
          <div class="stack">
            <p>{t('card.askedOn', { date: fmtDate(p.o.askedOn) })}</p>
            {p.o.status === 'draft' ? (
              <label class="field">{t('common.change')}
                <input type="date" value={p.o.askedOn} max={db.today()} onChange={async (e) => { const v = (e.target as HTMLInputElement).value; if (v && v <= db.today()) { await db.setAskedOn(p.o.orderKey, v); close(); } }} />
              </label>
            ) : null}
            <p class="hint">{t('card.daysApart', { n: r.noticeDaysApart })}</p>
          </div>
        ) : null}
        <div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div>
      </div>
    ));
  };
  return <button class="chip" onClick={open}>{t('clauseChip', { n: cl.cards.length })}</button>;
}

async function detailsSheet(o: Order) {
  const db = app.w.db;
  const span = begin(app.w.telemetry, 'details_check');
  const ok = await openSheet<boolean>((close) => (
    <div class="sheetsplit keep">
      <div class="sbody">
      <h2 id="sheet-title">{t('card.checkDetails')}</h2>
      {o.lines.map((l, i) => (
        <div class="card" key={l.id}>
          <strong>{i + 1}. {l.work}</strong>
          <table class="grid small"><tbody>
            <tr><th>{t('card.details.qty')}</th><td>{needsQuantity(l) ? '' : fmtQty(l.qtyMilli, l.unit)}</td></tr>
            <tr><th>{t('card.details.addTake')}</th><td>{l.credit ? t('card.details.take') : t('card.details.add')}</td></tr>
            <tr><th>{t('card.details.hoursFrom')}</th><td>{l.minutes !== undefined ? `${fmtHours(l.minutes)}, ${t(`line.from.${l.minutesFrom ?? 'typed'}`)}` : t('card.needs.hours')}</td></tr>
            {l.materials.map((m) => <tr key={m.name}><th>{m.name}</th><td>{t('card.details.supplies')}: {m.clientSupplies ? t('card.details.client') : t('card.details.contractor')}</td></tr>)}
          </tbody></table>
        </div>
      ))}
      <p><strong>{t('card.days')}</strong>: {daysPhrase(o.daysAdded)}</p>
      </div>
      {/* Spec 9.6: the two buttons stay in a footer; only the lines scroll (the body holds no controls). */}
      <div class="sfoot row end">
        <button onClick={() => close(false)}>{t('common.back')}</button>
        <button class="primary" onClick={async () => { await db.approveDetails(o.orderKey); close(true); }}>{t('card.detailsRight')}</button>
      </div>
    </div>
  ));
  span.end(ok ? 'success' : 'cancelled');
  return ok;
}

export function PriceCard(p: { orderKey: string }) {
  const w = app.w;
  const db = w.db;
  const o = db.order(p.orderKey);
  const [editIntro, setEditIntro] = useState<string | null>(null);
  if (!o) return <div class="main"><TopBar title={t('extra.error')} back="/home" /><main class="content"><p>{t('extra.error')}</p></main></div>;
  if (o.status !== 'draft') { go(`/extra/${o.orderKey}`, true); return null; }
  const job = db.job(o.jobKey)!;
  const cur = o.rates.currency;
  const blankQuantity = hasBlankQuantity(o.lines);
  const priceReady = o.totals.complete && !blankQuantity;
  const d = drafting.value[o.orderKey];
  const running = d?.state === 'running';
  const result = d?.state === 'done' ? d.result : null;
  const recalc = priceOrder(o.lines, o.rates, db.unconfirmed());
  const blocker = signBlocker({ status: o.status, lines: o.lines, complete: o.totals.complete, recalcEqual: canonicalJson(recalc.totals) === canonicalJson(o.totals), draftRevision: o.draftRevision, detailsApprovedRevision: o.detailsApprovedRevision, hasNote: !!o.note?.text });
  const ratesChanged = o.rates.currency === db.business()?.currency && canonicalJson({ ...db.rates(), currency: cur }) !== canonicalJson(o.rates);
  const note = noteParts(o.note?.intro ?? CODE_INTRO, o.totals.totalCents, o.daysAdded, cur, o.totals.complete, o.lines);
  const detailsOk = o.detailsApprovedRevision === o.draftRevision && o.lines.length > 0;
  const lineTap = async (l: Line) => {
    if (!needsQuantity(l) && l.needs.includes('confirm')) {
      const ids = [l.taskItemId, ...l.materials.map((m) => m.itemId)].filter((x): x is string => !!x && !db.item(x)?.confirmed);
      const it = ids[0] ? db.item(ids[0]) : undefined;
      if (it) {
        const pick = await openSheet<string>((close) => (
          <div class="stack">
            <h2 id="sheet-title">{t('card.confirmPrice', { money: fmtMoney(it.unitPriceCents, it.currency) })}</h2>
            <p class="muted">{it.name}</p>
            <div class="row end"><button onClick={() => close('change')}>{t('card.changeIt')}</button><button class="primary" onClick={() => close('yes')}>{t('common.yes')}</button></div>
          </div>
        ));
        if (pick === 'yes') return db.confirmItem(it.id);
        if (pick === 'change') return go(`/book/${it.id}`);
        return;
      }
    }
    go(`/line/${o.orderKey}/${l.id}`);
  };
  const dropped = o.droppedLines ?? [];
  const droppedSheet = async () => {
    const pick = await openSheet<string>((close) => (
      <div class="stack">
        <h2 id="sheet-title">{dropped.length === 1 ? t('card.dropped', { n: 1 }) : t('card.droppedMany', { n: dropped.length })}</h2>
        {dropped.map((x) => <p key={x}>"{x}"</p>)}
        <div class="row end"><button onClick={() => close('leave')}>{t('card.leaveOut')}</button><button class="primary" onClick={() => close('add')}>{t('card.addAnyway')}</button></div>
      </div>
    ));
    const trade = app.ai.trades()[0];
    if (pick === 'add' && trade) {
      let next = db.order(o.orderKey)!;
      for (const work of dropped) next = await db.addLine(o.orderKey, { work: work.slice(0, 120), trade, qtyMilli: 1000, unit: 'each', credit: false });
      await db.reprice(o.orderKey, false);
      void next;
    }
    if (pick) await db.applyDraft(o.orderKey, db.order(o.orderKey)!.draftRevision, { lines: [], dropped: 0, droppedLines: [], leftOut: o.leftOut ?? [], daysAdded: db.order(o.orderKey)!.daysAdded, failed: false }, o.draftSource ?? 'HAND', o.draftModel ?? null, undefined, true);
  };
  // Lines a content check left out, one chip per reason (repeats one chip each, since each names its line).
  const leftOut = o.leftOut ?? [];
  const leftGroups: Array<{ title: string; works: string[] }> = [];
  const time = leftOut.filter((x) => x.why === 'time').map((x) => x.work);
  const supplies = leftOut.filter((x) => x.why === 'supplies').map((x) => x.work);
  if (time.length) leftGroups.push({ title: t('card.droppedTime', { n: time.length }), works: time });
  if (supplies.length) leftGroups.push({ title: t('card.droppedSupplies', { n: supplies.length }), works: supplies });
  for (const x of leftOut) if (x.why === 'repeat') leftGroups.push({ title: t('card.droppedRepeat', { line: x.line ?? 1 }), works: [x.work] });
  const leftSheet = (g: { title: string; works: string[] }) => openSheet((close) => (
    <div class="stack">
      <h2 id="sheet-title">{g.title}</h2>
      {g.works.map((x) => <p key={x}>"{x}"</p>)}
      <div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div>
    </div>
  ));
  const more = () => openSheet((close) => (
    <div class="stack">
      <h2 id="sheet-title">{o.displayLabel}</h2>
      <button class="full" onClick={() => { close(); go(`/ask/${o.jobKey}?fill=${encodeURIComponent(o.ask)}`); }}>{t('card.startAgain')}</button>
      <button class="full danger" onClick={async () => { close(); if (await confirmSheet(t('card.deleteConfirm'), t('common.delete'), t('common.keep'), true)) { await db.deleteDraft(o.orderKey); if (o.revisionOf) app.w.telemetry.log('replace_done', { outcome: 'cancelled' }); go(`/job/${o.jobKey}`, true); } }}>{t('card.deleteDraft')}</button>
    </div>
  ));
  const decline = async () => {
    const span = begin(app.w.telemetry, 'decline');
    if (await confirmSheet(t('card.declineConfirm'), t('card.declineYes'), t('card.goBack'))) {
      await db.decline(o.orderKey);
      span.end('success');
      go(`/extra/${o.orderKey}`, true);
    } else span.end('cancelled');
  };
  const draftChip = o.draftSource === 'ON_DEVICE' ? 'device' : o.draftSource === 'IN_CLOUD' ? 'cloud' : o.draftSource === 'UNKNOWN' ? 'unknown' : o.draftSource === 'WAITING' ? null : 'typed';
  const loading = running ? (
    <div class="stack" aria-live="polite">
      <p>{d.route === 'device' ? t('card.draftingDevice') : t('card.draftingCloud')} <Seconds from={d.started} /></p>
      {d.retrying ? <p class="muted" data-retrying>{t('card.tryingAgain')}</p> : null}
      {d.steppedDown ? <p class="muted" data-stepped>{t('card.tryingAnother')}</p> : null}
      {[0, 1, 2].map((i) => <div class="skeleton" key={i} />)}
      <button onClick={() => d.abort.abort()}>{t('common.cancel')}</button>
    </div>
  ) : null;
  const lines = (
    <section class="page">
      <div class="cardhead">
        <div class="stack tight">
          <span class="chips"><span class="pill draft"><Ic name="edit" />{t('job.status.draft')}</span>{draftChip ? <SourceChip kind={draftChip} meta={o._runs?.draft} /> : <span class="chip">{t(waitMessageKey(w.online.value, w.auth.kind !== 'none'))}</span>}</span>
          <span class="muted small">{job.name}</span>
          <span class="muted small">{t('card.askedOn', { date: fmtDate(o.askedOn) })}</span>
        </div>
        <button class="iconbtn" aria-label={t('card.deleteDraft')} onClick={more}><Ic name="more_horiz" /></button>
      </div>
      {ratesChanged ? <button class="chip warn" onClick={() => db.applyNewRates(o.orderKey)}>{t('card.reviewRates')}</button> : null}
      {loading}
      {!running && result === 'failed' ? <div class="banner bad"><p>{t('card.failed')}</p><div class="row"><button onClick={() => runDraft(o.orderKey)}>{t('common.tryAgain')}</button><button onClick={() => setDraft(o.orderKey, null)}>{t('ask.byHand')}</button></div></div> : null}
      {!running && result === 'quota' ? <div class="banner bad"><p>{t('cloud.quota')}</p><div class="row"><button onClick={() => setDraft(o.orderKey, null)}>{t('ask.byHand')}</button><button onClick={async () => { if ((await app.ai.queueDraft(o.orderKey)) === 'queued') setDraft(o.orderKey, null); }}>{t('ask.draftCloudBack')}</button></div></div> : null}
      {!running && result === 'noPath' ? <div class="banner bad"><p>{cloudWords(app.ai.cloudBlock())}</p><ReadModelNotice /></div> : null}
      {!running && result === 'nothing' && o.lines.length === 0 ? (
        <div class="banner">
          <p>{t('card.nothingFound')}</p>
          <div class="row">
            <button onClick={() => go(`/ask/${o.jobKey}?fill=${encodeURIComponent(o.ask)}`)}>{t('card.changeAsk')}</button>
            {o.draftSource === 'ON_DEVICE' && app.ai.cloudBlock() === 'none' ? <button onClick={() => runDraft(o.orderKey, { forceCloud: true })}>{t('card.askCloud')}</button> : null}
          </div>
        </div>
      ) : null}
      {!running && o.lines.length === 0 ? <p class="muted">{t('card.empty')}</p> : null}
      {!running ? o.lines.map((l) => (
        <div class="lineitem" key={l.id}>
          <button class="text linebtn" onClick={() => lineTap(l)}>
            <span class="stack tight">
              <span class="work">{l.work}</span>
              <span class="muted small">{lineSubText(l)}</span>
              {l.materials.map((m) => <span class="muted small" key={m.name}>{materialText(m, cur)}</span>)}
              {l.bundledUnitCents > 0 && !needsQuantity(l) ? <span class="muted small">{t('card.bundled', { money: fmtMoney(bundledCents(l), cur) })}</span> : null}
            </span>
          </button>
          {needsQuantity(l) || l.needs.length ? <button class="chip warn" onClick={() => lineTap(l)}>{needLabel(needsQuantity(l) ? 'qty' : l.needs[0]!)}</button> : <span class="amt">{l.credit ? fmtDelta(-(Math.abs(l.calc?.lineCents ?? 0)), cur) : fmtMoney(l.calc?.lineCents ?? 0, cur)}</span>}
        </div>
      )) : null}
      {!running ? <button class="text addline" disabled={o.lines.length >= 12} onClick={() => go(`/line/${o.orderKey}/new`)}><Ic name="add" />{t('card.addLine')}</button> : null}
      {leftGroups.map((g) => <button key={g.title} class="chip" onClick={() => leftSheet(g)}>{g.title}</button>)}
      {dropped.length ? <button class="chip warn" onClick={droppedSheet}>{dropped.length === 1 ? t('card.dropped', { n: 1 }) : t('card.droppedMany', { n: dropped.length })}</button> : null}
    </section>
  );
  const totals = (
    <section class="stack">
      <div class="page">
        <div class="perf joinperf" aria-hidden="true" />
        {!blankQuantity ? <div class="pricerows">
          <div class="prow"><span>{t('card.labour')}</span><span class="amt-r">{fmtMoney(o.totals.labourCents, cur)}</span></div>
          <div class="prow"><span>{t('card.materials')}</span><span class="amt-r">{fmtMoney(o.totals.materialsCents, cur)}</span></div>
          <div class="prow"><span>{t('card.markup', { pct: fmtPercent(o.rates.markupBp) })}</span><span class="amt-r">{fmtMoney(o.totals.markupCents, cur)}</span></div>
          <div class="prow"><span>{t('card.subtotal')}</span><span class="amt-r">{fmtMoney(o.totals.subtotalCents, cur)}</span></div>
          <div class="prow"><span>{t('card.taxLine', { label: o.rates.taxLabel, pct: fmtPercent(o.rates.taxBp) })}</span><span class="amt-r">{fmtMoney(o.totals.taxCents, cur)}</span></div>
        </div> : null}
        <div class="perf" aria-hidden="true" />
        <p class="grand totalrow" data-testid="total" aria-label={priceReady ? `${t('card.total')} ${moneySentence(o.totals.totalCents, cur)}` : t('card.totalNotReady')}>
          {priceReady ? <><span>{t('card.total')}</span><span>{fmtDelta(o.totals.totalCents, cur)}</span></> : <span>{t('card.totalNotReady')}</span>}
        </p>
        <Stepper label={t('card.days')} value={o.daysAdded} min={0} max={60} onChange={(n) => db.setDays(o.orderKey, n)} />
      </div>
      <div class="card">
        <div class="row between"><h2>{t('card.forClient')}</h2><SourceChip kind={sourceKind(o.note?.introSource)} meta={o._runs?.note} /></div>
        {o.note?.introSource !== 'TYPED' && app.ai.introTimeouts.value.has(o.orderKey) ? <p class="err" role="status">{t('err.deviceReadTimeout')}</p> : null}
        {editIntro === null ? <p style={{ whiteSpace: 'pre-wrap' }}>{o.note?.intro}</p> : (
          <div class="stack">
            <textarea maxLength={240} value={editIntro} onInput={(e) => setEditIntro((e.target as HTMLTextAreaElement).value)} aria-label={t('card.forClient')} />
            <div class="row end">
              <button onClick={() => setEditIntro(null)}>{t('common.cancel')}</button>
              <button class="primary" disabled={!editIntro.trim()} onClick={async () => { await db.setIntro(o.orderKey, editIntro, 'TYPED'); app.ai.clearIntroTimeout(o.orderKey); setEditIntro(null); }}>{t('common.save')}</button>
            </div>
          </div>
        )}
        {note.supplies ? <p class="fixed-sentences">{note.supplies}</p> : null}
        <p class="fixed-sentences">{note.price}</p>
        <p class="fixed-sentences">{note.timing}</p>
        {editIntro === null ? (
          <div class="row">
            {o.lines.length > 0 && o.note?.introSource !== 'TYPED' && <ReadModelNotice />}
            <button disabled={!app.ai.deviceReady() || o.lines.length === 0 || o.note?.introSource === 'TYPED'} onClick={() => { app.ai.ensureDeviceModel(); void app.ai.writeIntro(o.orderKey); }}>{t('job.writeAgain')}</button>
            <button class="iconbtn tall" aria-label={`${t('common.change')} ${t('card.forClient')}`} onClick={() => setEditIntro(o.note?.intro ?? '')}><Ic name="edit" /></button>
          </div>
        ) : null}
      </div>
      <div class="chips checkchips">
        {detailsOk ? <span class="chip ok"><Ic name="check" />{t('card.detailsChecked')}</span> : <button class="chip" disabled={o.lines.length === 0} onClick={() => detailsSheet(db.order(o.orderKey)!)}><Ic name="fact_check" />{t('card.checkDetails')}</button>}
        <ReaderChip o={o} />
        <ClauseChip o={o} />
      </div>
      <BottomBar>
        <button class="primary full" disabled={blankQuantity || !!blocker || running} onClick={() => go(`/sign/${o.orderKey}`)}>{t('card.getSigned')}</button>
        {blocker ? <p class="why" aria-live="polite">{blocker}</p> : null}
        <button class="text" disabled={blankQuantity} onClick={decline}>{t('card.clientNo')}</button>
      </BottomBar>
    </section>
  );
  return (
    <div class={editIntro === null ? 'main' : 'main editing-client-note'}>
      <TopBar title={o.displayLabel} back={`/job/${o.jobKey}`} />
      <main class="content"><div class="cols">{lines}{totals}</div></main>
    </div>
  );
}

// ---------- 3.9 Line edit ----------
const UNITS: Unit[] = ['each', 'm', 'm2', 'hour', 'lot'];

export function LineEdit(p: { orderKey: string; lineId: string }) {
  const db = app.w.db;
  const o = db.order(p.orderKey);
  const trades = app.ai.trades();
  const existing = o?.lines.find((l) => l.id === p.lineId);
  const span = useSpan('line_edit');
  const [work, setWork] = useState(existing?.work ?? '');
  const [credit, setCredit] = useState(existing?.credit ?? false);
  const [trade, setTrade] = useState<Trade>(existing?.trade ?? trades[0] ?? 'carpentry');
  const [task, setTask] = useState(existing?.taskItemId ?? '');
  const [qty, setQty] = useState(existing ? (existing.qtyMilli === 0 || needsQuantity(existing) ? '' : String(existing.qtyMilli / 1000)) : '1');
  const [unit, setUnit] = useState<Unit>(existing?.unit ?? 'each');
  const [h, setH] = useState(existing?.minutes !== undefined ? Math.floor(existing.minutes / 60) : 0);
  const [m, setM] = useState(existing?.minutes !== undefined ? existing.minutes % 60 : 0);
  const [from, setFrom] = useState<Line['minutesFrom'] | undefined>(existing?.minutesFrom);
  const [hoursSet, setHoursSet] = useState(existing?.minutes !== undefined);
  const [mats, setMats] = useState<Array<Material & { qtyText: string; priceText?: string; save?: boolean }>>(existing?.materials.map((x) => ({ ...x, qtyText: x.clientSupplies && x.qtyMilli === 0 ? '' : String(x.qtyMilli / 1000), priceText: moneyText(x.unitPriceCents) })) ?? []);
  const [errs, setErrs] = useState<Record<string, string>>({});
  if (!o || o.status !== 'draft') return null;
  const tasks = db.items().filter((i) => i.kind === 'task' && i.trade === trade);
  const pickTask = (id: string) => {
    setTask(id);
    const it = db.item(id);
    if (it?.minutesPerUnit !== undefined && from !== 'typed' && from !== 'stated') {
      if (it.unit) setUnit(it.unit);
      const q = parseQtyMilli(qty);
      if (q === null) return;
      const mins = Math.round((it.minutesPerUnit * q) / 1000);
      setH(Math.floor(mins / 60)); setM(mins % 60); setFrom('book'); setHoursSet(true);
    }
  };
  const typed = (hh: number, mm: number) => { setH(Math.max(0, Math.min(100, hh))); setM(Math.max(0, Math.min(59, mm))); setFrom('typed'); setHoursSet(true); };
  const done = async () => {
    const e: Record<string, string> = {};
    const q = parseQtyMilli(qty);
    if (!work.trim()) e.work = t('line.err.work');
    if (q === null) e.qty = t('line.err.qty');
    const mins = h * 60 + m;
    if (mins > 6000) e.hours = t('line.err.hours');
    const materials: Material[] = [];
    mats.forEach((x, i) => {
      const mq = parseMaterialQtyMilli(x.qtyText, x.clientSupplies);
      if (x.clientSupplies && mq === null) e[`qty${i}`] = t('line.err.qty');
      const price = x.clientSupplies || x.priceFrom === 'book' ? x.unitPriceCents : parseMoney(x.priceText ?? '');
      if (!x.clientSupplies && x.priceFrom !== 'book' && (x.priceText ?? '').trim() !== '' && price === null) e[`m${i}`] = t('line.err.price');
      const out: Material = { name: x.name.trim() || t('line.materialName'), qtyMilli: mq ?? (x.qtyMilli || 1000), unit: x.unit, clientSupplies: x.clientSupplies, priceFrom: x.clientSupplies ? 'client' : x.priceFrom === 'book' ? 'book' : price !== null && price !== undefined ? 'typed' : 'none' };
      if (x.itemId) out.itemId = x.itemId;
      if (!x.clientSupplies && price !== null && price !== undefined) out.unitPriceCents = price;
      materials.push(out);
    });
    setErrs(e);
    if (Object.keys(e).length) return;
    for (const x of mats) {
      if (x.save && !x.clientSupplies && x.priceFrom !== 'book') {
        const price = parseMoney(x.priceText ?? '');
        if (price !== null) await db.saveItem({ id: `m-${Date.now().toString(36)}`, kind: 'material', name: x.name.trim(), unit: x.unit, unitPriceCents: price, confirmed: true });
      }
    }
    const base: Line = {
      id: existing?.id ?? `l${o.lines.length + 1}`, work: work.trim().slice(0, 120), source: existing?.source ?? '', trade, qtyMilli: q!, unit, credit,
      bundledUnitCents: 0, materials, needs: [],
      ...(task ? { taskItemId: task } : {}),
      ...(hoursSet ? { minutes: h * 60 + m, minutesFrom: from ?? 'typed' } : {}),
    };
    const line = db.fillFromBook(base);
    if (existing) await db.updateLine(o.orderKey, line);
    else await db.addLine(o.orderKey, line);
    span?.end('success');
    go(`/card/${o.orderKey}`, true);
    void app.ai.writeIntro(o.orderKey).then(() => app.ai.queueReader(o.orderKey));
  };
  const del = async () => {
    if (existing && (await confirmSheet(t('line.deleteConfirm'), t('common.delete'), t('common.keep'), true))) {
      await db.deleteLine(o.orderKey, existing.id);
      go(`/card/${o.orderKey}`, true);
    }
  };
  const setMat = (i: number, patch: Partial<Material & { qtyText: string; priceText?: string; save?: boolean }>) => setMats(mats.map((x, j) => (j === i ? { ...x, ...patch } : x)));
  return (
    <div class="main">
      <TopBar title={t('line.title')} back={`/card/${o.orderKey}`} />
      <main class="content">
        <section class="card">
          <Field label={t('line.work')} value={work} onInput={setWork} max={120} error={errs.work ?? null} />
          {existing?.source ? <p class="hint">{t('line.fromWords')}: "{existing.source}"</p> : null}
          <div class="seg" role="group">
            <button aria-pressed={!credit} onClick={() => setCredit(false)}>{t('line.add')}</button>
            <button aria-pressed={credit} onClick={() => setCredit(true)}>{t('line.take')}</button>
          </div>
          <label class="field">{t('line.trade')}
            <Select value={trade} onChange={(e) => { setTrade((e.target as HTMLSelectElement).value as Trade); setTask(''); }}>
              {(trades.includes(trade) ? trades : [trade, ...trades]).map((x) => <option key={x} value={x}>{t(`trade.${x}`)}</option>)}
            </Select>
          </label>
          <label class="field">{t('line.usualJob')}
            <Select value={task} onChange={(e) => pickTask((e.target as HTMLSelectElement).value)}>
              <option value="">{t('line.none')}</option>
              {tasks.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
            </Select>
          </label>
          <div class="pair">
            <Field label={t('line.qty')} value={qty} onInput={setQty} inputMode="decimal" error={errs.qty ?? null} />
            <label class="field">{t('line.unit')}
              <Select value={unit} onChange={(e) => setUnit((e.target as HTMLSelectElement).value as Unit)}>
                {UNITS.map((u) => <option key={u} value={u}>{t(`unit.${u}`)}</option>)}
              </Select>
            </label>
          </div>
          <Stepper label={t('line.hours')} value={h} min={0} max={100} onChange={(n) => typed(n, m)} />
          <Stepper label={t('line.minutes')} value={m} min={0} max={59} onChange={(n) => typed(h, n)} />
          {hoursSet && from ? <p class="hint">{t(`line.from.${from}`)}</p> : null}
          {errs.hours ? <p class="err">{errs.hours}</p> : null}
        </section>
        <section class="card">
          <h3>{t('line.materials')}</h3>
          {mats.map((x, i) => (
            <div class="subcard" key={i}>
              <Field label={t('line.materialName')} value={x.name} max={80} onInput={(v) => {
                const hit = matchItem(v, db.items(), { kind: 'material', currency: o.rates.currency }).item;
                setMat(i, hit && hit.name.toLowerCase() === v.toLowerCase() ? { name: v, itemId: hit.id, unitPriceCents: hit.unitPriceCents, priceFrom: 'book', unit: hit.unit } : { name: v, priceFrom: x.priceFrom === 'book' ? 'none' : x.priceFrom });
              }} />
              <div class="pair">
                <Field label={t('line.qty')} value={x.qtyText} placeholder={x.clientSupplies ? undefined : '1'} inputMode="decimal" error={errs[`qty${i}`] ?? null} onInput={(v) => setMat(i, { qtyText: v })} />
                <label class="field">{t('line.unit')}
                  <Select value={x.unit} onChange={(e) => setMat(i, { unit: (e.target as HTMLSelectElement).value as Unit })}>
                    {UNITS.map((u) => <option key={u} value={u}>{t(`unit.${u}`)}</option>)}
                  </Select>
                </label>
              </div>
              <label class="check"><input type="checkbox" checked={x.clientSupplies} onChange={(e) => setMat(i, { clientSupplies: (e.target as HTMLInputElement).checked })} />{t('line.clientSupplies')}</label>
              {!x.clientSupplies && x.priceFrom === 'book' && x.unitPriceCents !== undefined ? <p class="hint">{t('line.priceBook', { money: fmtMoney(x.unitPriceCents, o.rates.currency) })}</p> : null}
              {!x.clientSupplies && x.priceFrom !== 'book' ? (
                <>
                  <Field label={t('line.priceOne')} value={x.priceText ?? ''} inputMode="decimal" onInput={(v) => setMat(i, { priceText: v })} error={errs[`m${i}`] ?? null} />
                  <label class="check"><input type="checkbox" checked={!!x.save} onChange={(e) => setMat(i, { save: (e.target as HTMLInputElement).checked })} />{t('line.saveToBook')}</label>
                </>
              ) : null}
              <button class="danger" onClick={() => setMats(mats.filter((_, j) => j !== i))}>{t('common.remove')}</button>
            </div>
          ))}
          <button disabled={mats.length >= 8} onClick={() => setMats([...mats, { name: '', qtyMilli: 1000, qtyText: '', unit: 'each', clientSupplies: false, priceFrom: 'none', priceText: '' }])}>{t('line.addMaterial')}</button>
        </section>
        <button class="primary full" onClick={done}>{t('common.done')}</button>
        {existing ? <button class="danger" onClick={del}>{t('line.delete')}</button> : null}
      </main>
    </div>
  );
}

export { showToast };
