// 3.10 Sign, 3.11 Signed, 3.12 Signed extra.
import { ReaderChip, ClauseChip, materialText } from './draft';
import { useEffect, useRef, useState } from 'preact/hooks';
import { app, t, go, TopBar, openSheet, SourceChip, sourceKind, useSpan, Breaks, Ic } from '../core';
import { begin } from '../../app/track';
import { fmtDelta, fmtMoney, fmtQty, fmtHours, fmtTime, fmtDate, recordCode, daysPhrase, fmtDaysDelta } from '../../domain/format';
import { buildNote, CODE_INTRO, moneySentence, NOT_READY_SENTENCE, signOn, strokesPass, STROKE_CAPS, type Stroke } from '../../domain/signing';
import { hasBlankQuantity, needsQuantity } from '../../domain/pricing';
import { verifyRecord, APPROVAL_TEXT, type Snapshot } from '../../app/record';
import { missingGlyphs, shareOrderPdf } from '../../app/files';
import { StatusPill } from './jobs';
import type { Order } from '../../app/db';
import { SIGN_STROKE } from '../../theme/theme';

/** The customer copy tears off and then leaves no gap. */
function TornCopy(p: { label: string }) {
  const [gone, setGone] = useState(false);
  return gone ? null : <div class="copy" aria-hidden="true" onAnimationEnd={() => setGone(true)}>{p.label}</div>;
}

/** Pointer Events capture into 0 to 1000 units (spec 6.7). */
function SignatureBox(p: { strokes: Stroke[]; onChange: (s: Stroke[]) => void; readOnly?: boolean }) {
  const ref = useRef<HTMLCanvasElement>(null);
  const t0 = useRef<number | null>(null);
  const cur = useRef<number[] | null>(null);
  const redraw = (all: Stroke[]) => {
    const c = ref.current;
    if (!c) return;
    const r = c.getBoundingClientRect();
    const dpr = devicePixelRatio || 1;
    c.width = r.width * dpr;
    c.height = r.height * dpr;
    const g = c.getContext('2d')!;
    g.scale(dpr, dpr);
    g.lineCap = 'round';
    g.lineJoin = 'round';
    g.lineWidth = Math.max(SIGN_STROKE.min, SIGN_STROKE.perWidth * r.width);
    g.strokeStyle = getComputedStyle(c).color;
    for (const s of all) {
      g.beginPath();
      for (let i = 0; i < s.p.length; i += 3) {
        const x = (s.p[i]! / 1000) * r.width, y = (s.p[i + 1]! / 1000) * r.height;
        if (i === 0) g.moveTo(x, y); else g.lineTo(x, y);
      }
      g.stroke();
    }
  };
  useEffect(() => redraw(p.strokes), [p.strokes]);
  const total = () => p.strokes.reduce((n, s) => n + s.p.length / 3, 0) + (cur.current ? cur.current.length / 3 : 0);
  const point = (e: PointerEvent): [number, number, number] => {
    const r = ref.current!.getBoundingClientRect();
    if (t0.current === null) t0.current = e.timeStamp;
    const clamp = (v: number) => Math.max(0, Math.min(1000, Math.round(v)));
    return [clamp(((e.clientX - r.left) / r.width) * 1000), clamp(((e.clientY - r.top) / r.height) * 1000), Math.min(STROKE_CAPS.maxT, Math.max(0, Math.round(e.timeStamp - t0.current)))];
  };
  if (p.readOnly) return <div class="sigbox" role="img" aria-label={t('sign.boxLabel')}><canvas class="ink" ref={ref} /></div>;
  return (
    <div class="sigbox">
      <canvas class="ink"
        ref={ref}
        role="img"
        aria-label={t('sign.boxLabel')}
        onPointerDown={(e) => {
          if (p.strokes.length >= STROKE_CAPS.strokes || total() >= STROKE_CAPS.pointsTotal) return;
          try { (e.target as HTMLElement).setPointerCapture(e.pointerId); } catch { /* no capture for this pointer */ }
          cur.current = [...point(e)];
        }}
        onPointerMove={(e) => {
          const c = cur.current;
          if (!c) return;
          if (c.length / 3 >= STROKE_CAPS.pointsPerStroke || total() >= STROKE_CAPS.pointsTotal) return;
          const [x, y, tt] = point(e);
          const lx = c[c.length - 3]!, ly = c[c.length - 2]!, lt = c[c.length - 1]!;
          if (Math.hypot(x - lx, y - ly) < 2) return;
          c.push(x, y, Math.max(tt, lt));
          redraw([...p.strokes, { p: c }]);
        }}
        onPointerUp={() => {
          const c = cur.current;
          cur.current = null;
          if (c && c.length >= 3) p.onChange([...p.strokes, { p: c }]);
        }}
        onPointerCancel={() => { cur.current = null; redraw(p.strokes); }}
      />
      <div class="base" />
      {p.strokes.length === 0 ? <span class="here">{t('sign.here')}</span> : null}
    </div>
  );
}

function LinesReadOnly(p: { o: { lines: Order['lines']; rates: Order['rates'] } }) {
  const cur = p.o.rates.currency;
  return (
    <div class="stack">
      {p.o.lines.map((l) => (
        <div class="lineitem" key={l.id}>
          <span class="stack tight">
            <span class="work">{l.work}</span>
            <span class="muted small">{needsQuantity(l) ? t('line.qty') : t('card.lineSub', { qty: fmtQty(l.qtyMilli, l.unit), hours: l.minutes !== undefined ? fmtHours(l.minutes) : '', trade: t(`trade.${l.trade}`) })}</span>
            {l.materials.map((m) => <span class="muted small" key={m.name}>{materialText(m, cur, '')}</span>)}
          </span>
          <span class="amt">{!needsQuantity(l) && l.calc ? (l.credit ? fmtDelta(-Math.abs(l.calc.lineCents), cur) : fmtMoney(l.calc.lineCents, cur)) : ''}</span>
        </div>
      ))}
    </div>
  );
}

// ---------- 3.10 Sign ----------
export function Sign(p: { orderKey: string }) {
  const w = app.w;
  const db = w.db;
  const o = db.order(p.orderKey);
  const [snap] = useState<Snapshot | null>(() => db.snapshot(p.orderKey));
  const [rev] = useState(o?.draftRevision ?? -1);
  const span = useSpan('sign');
  const job = o ? db.job(o.jobKey) : undefined;
  const [name, setName] = useState(job?.clientName ?? '');
  const [declared, setDeclared] = useState(false);
  const [strokes, setStrokes] = useState<Stroke[]>([]);
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const [glyphs, setGlyphs] = useState<string[]>([]);
  const once = useRef(false);
  useEffect(() => {
    if (!snap) return;
    void missingGlyphs([snap.businessName, snap.jobName, snap.clientName, ...snap.lines.flatMap((l) => [l.work, ...l.materials.map((m) => m.name)])]).then(setGlyphs).catch(() => setGlyphs([]));
  }, []);
  useEffect(() => { void missingGlyphs([name]).then((g) => setGlyphs((x) => [...new Set([...x.filter((c) => !name.includes(c) || g.includes(c)), ...g])])).catch(() => undefined); }, [name]);
  if (!o) return null;
  if (o.status !== 'draft') { go(`/extra/${o.orderKey}`, true); return null; }
  if (hasBlankQuantity(o.lines)) {
    return <main class="signcol"><p class="banner bad">{NOT_READY_SENTENCE}</p><button class="primary" onClick={() => go(`/card/${o.orderKey}`, true)}>{t('common.back')}</button></main>;
  }
  if (!snap) return null;
  if (o.draftRevision !== rev) {
    return (
      <main class="signcol">
        <p class="banner bad">{t('sign.edited')}</p>
        <button class="primary" onClick={() => go(`/card/${o.orderKey}`, true)}>{t('common.back')}</button>
      </main>
    );
  }
  const cur = snap.currency;
  const replaces = o.revisionOf ? db.order(o.revisionOf) : undefined;
  const ok = signOn(name, declared, strokesPass(strokes)) && glyphs.length === 0 && !saving;
  const sign = async () => {
    if (once.current || !ok) return;
    once.current = true;
    setSaving(true);
    setFailed(false);
    try {
      const r = await missingGlyphs([name]);
      if (r.length) { setGlyphs(r); throw new Error('glyph'); }
      await db.sign(o.orderKey, snap, { signerName: name, strokes, aspectMilli: 3000, online: w.online.value });
      span?.end('success', { signal: w.online.value ? 'online' : 'offline' });
      if (o.revisionOf) w.telemetry.log('replace_done', { outcome: 'success' });
      go(`/signed/${o.orderKey}`, true);
    } catch {
      setFailed(true);
      once.current = false;
    }
    setSaving(false);
  };
  // The header in two rows, as every screen: Back with the status chip, then the business name and the large title.
  return (
    <div class="main signmain">
      <TopBar title={snap.displayLabel} back={() => go(`/card/${o.orderKey}`, true)} kicker={snap.businessName} />
      <main class="signcol">
        {replaces ? <p class="banner">{t('sign.replaces', { label: replaces.displayLabel })}</p> : null}
        <p>{snap.noteText}</p>
        <p class="signtotal"><span class="big" aria-label={moneySentence(snap.totals.totalCents, cur)}><Breaks text={fmtDelta(snap.totals.totalCents, cur)} /></span><span class="days">{fmtDaysDelta(snap.daysAdded)}</span></p>
        <section class="page"><LinesReadOnly o={snap} /></section>
        <p class="approve">{APPROVAL_TEXT}</p>
        <label class="check"><input type="checkbox" checked={declared} onChange={(e) => setDeclared((e.target as HTMLInputElement).checked)} />{t('sign.notStarted')}</label>
        <label class="field">{t('sign.name')}
          <input value={name} maxLength={80} onInput={(e) => setName((e.target as HTMLInputElement).value)} />
        </label>
        {glyphs.length ? <p class="err">{t('pdf.cantPrint')} {glyphs.join(' ')}</p> : null}
        <span class="legal">{t('sign.boxLabel')}</span>
        <SignatureBox strokes={strokes} onChange={setStrokes} />
        <div class="signdock">
          {!w.online.value ? <p class="hint">{t('sign.noSignal')}</p> : null}
          {failed ? <p class="err">{t('sign.saveFailed')}</p> : null}
          <div class="signbtns">
            <button onClick={() => setStrokes([])}>{t('sign.clear')}</button>
            <button class="primary" disabled={!ok} onClick={sign}><Ic name="draw" />{saving ? '…' : t('sign.sign')}</button>
          </div>
          {!ok && !saving ? <p class="why">{t('sign.offReason')}</p> : null}
        </div>
      </main>
    </div>
  );
}

function syncLine(o: Order): string {
  const w = app.w;
  const j = w.db.journal(o.orderKey);
  if (j?.state === 'synced') return t('signed.synced');
  if (j?.state === 'conflict' || j?.state === 'failed') return t('signed.conflict');
  if (!w.online.value) return t('signed.offline');
  if (w.fake) return t('signed.local');
  return t('signed.syncing');
}

// ---------- 3.11 Signed ----------
export function Signed(p: { orderKey: string }) {
  const db = app.w.db;
  const o = db.order(p.orderKey);
  const [making, setMaking] = useState(false);
  const [pdfFailed, setPdfFailed] = useState(false);
  if (!o || !o.signature) return null;
  const job = db.job(o.jobKey)!;
  const s = o.signature;
  const cur = o.rates.currency;
  const share = async () => {
    setMaking(true);
    setPdfFailed(false);
    try { await shareOrderPdf(o); } catch { setPdfFailed(true); }
    setMaking(false);
  };
  return (
    <div class="main">
      <TopBar title={o.displayLabel} back={`/job/${o.jobKey}`} />
      <main class="content signedcol">
        <section class="page centered">
          <div class="stamp" role="img" aria-label={`${t('signed.stamp')} ${fmtTime(s.signedAtDevice, s.signedZoneOffsetMinutes)}, ${fmtDate(s.signedAtDevice)}`}>
            <span aria-hidden="true">{t('signed.stamp')}</span>
            <small aria-hidden="true">{fmtTime(s.signedAtDevice, s.signedZoneOffsetMinutes)}, {fmtDate(s.signedAtDevice)}</small>
          </div>
          <p class="big"><Breaks text={`${fmtDelta(o.totals.totalCents, cur)}, ${fmtDaysDelta(o.daysAdded)}`} /></p>
          <p>{t('signed.by', { name: s.signerName })}</p>
          <div class="perf stretch" aria-hidden="true" />
          <TornCopy label={o.displayLabel} />
          <p role="status" class="withicon small"><Ic name={app.w.db.journal(o.orderKey)?.state === 'synced' ? 'cloud_done' : 'mobile'} />{syncLine(o)}</p>
          {job.contractCents !== undefined ? <p class="rowname">{t('signed.jobNow', { money: fmtMoney(db.jobNowCents(job), cur) })}</p> : null}
          <p class="muted small">{t('signed.recordCode', { code: recordCode(s.recordHash) })}</p>
        </section>
        <button class="primary full" disabled={making} onClick={share}><Ic name="ios_share" />{making ? t('signed.makingPdf') : t('signed.share')}</button>
        {pdfFailed ? <p class="err">{t('signed.pdfFailed')}</p> : null}
        <div class="row between">
          <button class="text" onClick={() => go(`/job/${o.jobKey}`, true)}>{t('signed.backToJob')}</button>
          <button class="text" onClick={() => go(`/ask/${o.jobKey}`, true)}>{t('signed.newExtra')}</button>
        </div>
      </main>
    </div>
  );
}

// ---------- 3.12 Signed extra ----------
export function SignedExtra(p: { orderKey: string }) {
  const db = app.w.db;
  const o = db.order(p.orderKey);
  const [verified, setVerified] = useState<boolean | null>(null);
  const [making, setMaking] = useState(false);
  if (!o) return <div class="main"><TopBar title={t('extra.error')} back="/home" /><main class="content"><p>{t('extra.error')}</p><button onClick={() => location.reload()}>{t('common.tryAgain')}</button></main></div>;
  if (o.status === 'draft') { go(`/card/${o.orderKey}`, true); return null; }
  const cur = o.rates.currency;
  const blankQuantity = hasBlankQuantity(o.lines);
  const s = o.signature;
  const replacedBy = o.replacedBy ? db.order(o.replacedBy) : undefined;
  const verify = async () => setVerified(await verifyRecord(db.savedRecord(o)!));
  const share = async () => { setMaking(true); try { await shareOrderPdf(o); } finally { setMaking(false); } };
  const more = () => openSheet((close) => (
    <div class="stack">
      <h2 id="sheet-title">{o.displayLabel}</h2>
      {o.status === 'signed' ? (
        <>
          <button class="full" onClick={async () => { close(); app.w.telemetry.log('replace_start'); const d = await db.newDraft(o.jobKey, o.ask, o); go(`/card/${d.orderKey}`); }}>{t('extra.replace')}</button>
          <button class="full danger" onClick={async () => {
            close();
            const vs = begin(app.w.telemetry, 'void');
            let why = '';
            const yes = await openSheet<boolean>((c2) => (
              <div class="stack">
                <h2 id="sheet-title">{t('extra.void')}</h2>
                <label class="field">{t('extra.why')}<input maxLength={120} onInput={(e) => (why = (e.target as HTMLInputElement).value)} /></label>
                <div class="row end"><button onClick={() => c2(false)}>{t('extra.keepIt')}</button><button class="primary danger" onClick={() => { if (why.trim()) c2(true); }}>{t('extra.voidIt')}</button></div>
              </div>
            ));
            if (yes && why.trim()) { await db.voidOrder(o.orderKey, why.trim()); vs.end('success'); } else vs.end('cancelled');
          }}>{t('extra.void')}</button>
        </>
      ) : null}
      {o.status === 'declined' ? <button class="full" onClick={async () => { close(); const d = await db.newDraft(o.jobKey, o.ask, o); go(`/card/${d.orderKey}`); }}>{t('extra.newDraft')}</button> : null}
    </div>
  ));
  return (
    <div class="main">
      <TopBar title={o.displayLabel} back={`/job/${o.jobKey}`} />
      <main class="content">
        <div class="cols">
          <section class="page">
            <div class="row between"><StatusPill o={o} />{o.status !== 'void' ? <button class="iconbtn" aria-label={o.displayLabel} onClick={more}><Ic name="more_horiz" /></button> : null}</div>
            {o.status === 'void' ? <p class="banner bad">{t('extra.voidReason', { reason: o.voidReason ?? '' })}{replacedBy ? ` ${t('extra.replacedBy', { label: replacedBy.displayLabel })}` : ''}</p> : null}
            {o.status === 'declined' && o.declinedAtDevice ? <p class="banner bad">{t('extra.refusedAt', { time: fmtTime(o.declinedAtDevice, offsetOf(o.declinedAtDevice)), date: fmtDate(o.declinedAtDevice) })}</p> : null}
            {s ? (
              <>
                <div class="stamp still"><span>{t('signed.stamp')}</span><small>{fmtTime(s.signedAtDevice, s.signedZoneOffsetMinutes)}, {fmtDate(s.signedAtDevice)}</small></div>
                <p>{t('signed.by', { name: s.signerName })}</p>
                <div class="row between">
                  <span class="muted">{t('signed.recordCode', { code: recordCode(s.recordHash) })}</span>
                  <button class="text" onClick={verify}>{t('extra.verify')}</button>
                </div>
                {verified !== null ? <p class="bold" role="status">{verified ? t('extra.matches') : t('extra.noMatch')}</p> : null}
                {verified !== null ? <p class="hint">{t('extra.verifyNote')}</p> : null}
              </>
            ) : null}
            <LinesReadOnly o={o} />
            <p class="grand totals">{blankQuantity ? t('card.totalNotReady') : `${t('card.total')} ${fmtDelta(o.totals.totalCents, cur)}`}</p>
            <p>{t('pdf.daysAdded', { n: daysPhrase(o.daysAdded) })}</p>
          </section>
          <section class="stack">
            <div class="card">
              <div class="row between"><h3>{t('card.forClient')}</h3><SourceChip kind={sourceKind(o.note?.introSource)} meta={o._runs?.note} /></div>
              <p>{blankQuantity ? buildNote(o.note?.intro ?? CODE_INTRO, o.totals.totalCents, o.daysAdded, cur, false, o.lines) : o.note?.text}</p>
            </div>
            {s ? <div class="card"><SignatureBox strokes={s.strokes} onChange={() => undefined} readOnly /></div> : null}
            {/* Spec 3.12: the checks strip, second reader and contract, the same chips as the draft (draft.tsx). */}
            <div class="chips">
              <ReaderChip o={o} />
              <ClauseChip o={o} />
            </div>
            <button class="primary full" disabled={making} onClick={share}><Ic name="ios_share" />{making ? t('signed.makingPdf') : t('signed.share')}</button>
          </section>
        </div>
      </main>
    </div>
  );
}

function offsetOf(iso: string): number {
  const m = /([+-])(\d{2}):(\d{2})$/.exec(iso);
  return m ? (m[1] === '-' ? -1 : 1) * (Number(m[2]) * 60 + Number(m[3])) : 0;
}
