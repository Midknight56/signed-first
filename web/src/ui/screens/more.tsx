// 3.16 Contract clause, 3.17 Settings, 3.18 Models, 3.19 Account, 3.20 What goes up, 3.21 Ledger, 3.22 Delete my data, 3.23 About.
import { useEffect, useState } from 'preact/hooks';
import { ReadModelNotice, app, t, callFailureWords, go, TopBar, confirmSheet, openSheet, SourceChip, sourceKind, waitingCount, useView } from '../core';
import { signOutAsk } from '../../domain/account';
import { begin } from '../../app/track';
import { fmtTime } from '../../domain/format';
import { cloudWords } from './draft';
import { waitMessageKey } from '../waitMessage';
import type { Job as QJob, LedgerEntry, PayloadDescription } from '../../../kit/types';

const FEATURE_NAME: Record<string, string> = {
  client_line: 'feature.client_line', scope_draft: 'feature.draft', client_summary: 'feature.client_note',
  second_reader: 'feature.second_reader', clause_cards: 'feature.clause', job_summary: 'feature.job_summary',
};
const MODE_LINE: Record<string, string> = {
  client_line: 'ledger.mode.client_line', scope_draft: 'ledger.mode.draft', client_summary: 'ledger.mode.client_note',
  second_reader: 'ledger.mode.second_reader', clause_cards: 'ledger.mode.clause', job_summary: 'ledger.mode.job_summary',
};

// ---------- 3.16 ----------
export function Clause() {
  const w = app.w;
  const db = w.db;
  const c = db.clause();
  const [text, setText] = useState(c.text);
  const [busy, setBusy] = useState<null | 'device' | 'cloud'>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const read = async () => {
    app.ai.ensureDeviceModel();
    await db.setClause({ text: text.slice(0, 6000) });
    setMsg(null);
    setBusy(app.ai.cloudBlock() === 'none' ? 'cloud' : 'device');
    const r = await app.ai.readClause();
    setBusy(null);
    if (r === 'failed') setMsg(t('clause.error'));
    if (r === 'queued') setMsg(t('clause.queued'));
    if (r === 'quota') setMsg(t('cloud.quota'));
  };
  const clear = async () => {
    if (await confirmSheet(t('clause.clearConfirm'), t('common.remove'), t('common.keep'), true)) {
      setText('');
      await db.setClause({ text: '', cards: [], status: 'none', dropped: 0, removed: false, matchTicked: false });
    }
  };
  return (
    <div class="main">
      <TopBar title={t('clause.title')} back="/settings" />
      <main class="content">
        <div class="cols">
          <section class="card">
            <p class="hint">{t('clause.hint')}</p>
            <label class="field"><span class="sr">{t('clause.title')}</span>
              <textarea class="tall" maxLength={6000} value={text} onInput={(e) => setText((e.target as HTMLTextAreaElement).value)} />
            </label>
            <span class="hint">{t('clause.counter', { n: text.length })}</span>
            <button class="primary full" disabled={!text.trim() || !!busy} onClick={read}>{busy === 'cloud' ? t('clause.readingCloud') : busy === 'device' ? t('clause.readingDevice') : t('clause.read')}</button>
            <ReadModelNotice />
            {msg ? <p class="why" role="status">{msg}</p> : null}
            {c.text ? <button class="text" onClick={clear}>{t('clause.clear')}</button> : null}
          </section>
          <section class="stack">
            <div class="row between"><h2>{t('clause.heading')}</h2>{c.source ? <SourceChip kind={sourceKind(c.source)} /> : null}</div>
            {c.dropped ? <p class="hint">{c.dropped === 1 ? t('clause.droppedOne') : t('clause.dropped', { n: c.dropped })}</p> : null}
            {c.removed ? <p class="hint">{t('clause.removed')}</p> : null}
            {c.cards.map((card, i) => (
              <div class="card" key={i}>
                <strong>{t(`clause.kind.${card.kind}`, { days: card.days ?? '' })}</strong>
                <blockquote class="muted">"{card.quote}"</blockquote>
                <button class="danger" onClick={() => db.setClause({ cards: c.cards.filter((_, j) => j !== i), removed: true, matchTicked: false })}>{t('common.remove')}</button>
              </div>
            ))}
            {c.cards.length ? <label class="check"><input type="checkbox" checked={c.matchTicked} onChange={(e) => db.setClause({ matchTicked: (e.target as HTMLInputElement).checked })} />{t('clause.match')}</label> : null}
          </section>
        </div>
      </main>
    </div>
  );
}

// ---------- 3.17 ----------
export function Settings() {
  const items: Array<[string, string]> = [
    ['/rates', 'settings.rates'], ['/book', 'settings.book'], ['/clause', 'settings.clause'], ['/models', 'settings.models'], ['/account', 'settings.account'],
    ['/wgu', 'settings.whatGoesUp'], ['/ledger', 'settings.ledger'], ['/delete', 'settings.delete'], ['/about', 'settings.about'],
  ];
  return (
    <div class="main">
      <TopBar title={t('settings.title')} />
      <main class="content">
        <div class="list">
          {items.map(([href, key]) => <a class="rowcard btn center" key={href} href={`#${href}`}>{t(key)}</a>)}
          <a class="rowcard btn center" href="/privacy" target="_blank" rel="noopener">{t('settings.privacy')}</a>
        </div>
      </main>
    </div>
  );
}

// ---------- 3.18 ----------
function ModelNames(p: { label: string; names: string[] }) {
  return (
    <p class="scrollx">
      {p.label}{' '}
      {p.names.map((name, i) => (
        <span key={i}><span class="model-name">{name}{i < p.names.length - 1 ? ',' : ''}</span>{' '}</span>
      ))}
    </p>
  );
}

export function Models() {
  const w = app.w;
  const db = w.db;
  const [, bump] = useState(0);
  const [checkMsg, setCheckMsg] = useState<string | null>(null);
  const [checking, setChecking] = useState(false);
  const s = w.gateState.value;
  const checkFailed = s.kind === 'error' && s.reason === 'check_failed';
  const state = checkFailed ? t('gate.check_failed') : s.kind === 'available' ? t('models.state.ready') : s.kind === 'downloading' ? t('models.state.downloading') : s.kind === 'downloadable' ? t('gate.download') : t('models.state.missing');
  const list = w.config.modelList('cloud_model_list');
  const fetched = w.configFetchedAt.value;
  const regionOn = fetched !== null && w.config.bool('cloud_enabled');
  const block = app.ai.cloudBlock();
  const userOn = w.config.userCloudSwitch();
  const toggle = async (on: boolean) => {
    if (on && !db.prefs().adult) {
      const yes = await confirmSheet(t('models.age'), t('common.yes'), t('common.no'));
      if (!yes) return bump((x) => x + 1);
      await db.setPrefs({ adult: true });
    }
    w.config.setUserCloudSwitch(on);
    w.telemetry.log('cloud_switch', { on: String(on) });
    await db.setPrefs({ cloudSwitch: on });
    bump((x) => x + 1);
  };
  const check = async () => {
    if (!w.online.value) return setCheckMsg(t('models.checkNoSignal'));
    setCheckMsg(null);
    setChecking(true);
    try {
      const checked = await w.checkConfig();
      setCheckMsg(t(checked ? 'models.checked' : w.online.value ? 'models.checkFailed' : 'models.checkNoSignal'));
      bump((x) => x + 1);
    } finally {
      setChecking(false);
    }
  };
  return (
    <div class="main">
      <TopBar title={t('settings.models')} back="/settings" />
      <main class="content">
        <section class="card">
          <div class="row between"><span>{t('models.device')}: <strong>{state}</strong></span><button onClick={() => go('/gate')}>{t('models.open')}</button></div>
          {checkFailed && <div class="row"><button onClick={() => void w.gate.refresh()}>{t('common.tryAgain')}</button><button onClick={() => go('/home')}>{t('gate.type_it')}</button></div>}
          <ModelNames label={t('models.cloud', { model: '' }).trimEnd()} names={list.slice(0, 1)} />
          <ModelNames label={t('models.reader', { model: '' }).trimEnd()} names={w.config.modelList('second_reader_model').slice(0, 1)} />
          <ModelNames label={t('models.busy', { models: '' }).trimEnd()} names={list.slice(1)} />
          <p>{t('models.region', { state: regionOn ? t('models.on') : t('models.off') })}</p>
          {w.quotaOut.value ? <p>{t('models.today')}</p> : null}
          {block !== 'none' && block !== 'notFetched' ? <p class="hint">{cloudWords(block)}</p> : null}
          <label class="check"><input type="checkbox" role="switch" checked={userOn} onChange={(e) => toggle((e.target as HTMLInputElement).checked)} />{t('models.switch')}</label>
          <p class="hint">{fetched ? t('models.fetched', { time: fmtTime(new Date(fetched).toISOString(), -new Date().getTimezoneOffset()) }) : t('models.builtIn')}</p>
          <button disabled={checking} onClick={check}>{t(checking ? 'models.checking' : 'models.checkNow')}</button>
          {checkMsg ? <p class="why" role="status">{checkMsg}</p> : null}
        </section>
        {app.ai.standingYeses().length ? (
          <section class="card">
            <h2>{t('models.standing')}</h2>
            {app.ai.standingYeses().map((f) => (
              <label class="check" key={f}><input type="checkbox" role="switch" checked onChange={() => void app.ai.takeBackConsent(f).then(() => bump((x) => x + 1))} />{t(FEATURE_NAME[f] ?? 'feature.request')}</label>
            ))}
          </section>
        ) : null}
      </main>
    </div>
  );
}

// ---------- 3.19 ----------
export function Account() {
  const w = app.w;
  const db = w.db;
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<'blocked' | 'cancelled' | 'other' | null>(null);
  const [, bump] = useState(0);
  const linked = w.auth.kind === 'google';
  const link = async () => {
    setBusy(true); setErr(null);
    const span = begin(w.telemetry, 'link_google');
    const r = await w.auth.linkGoogle();
    // Outcomes are success, failed or cancelled for every span: a blocked window is a cancel there; the screen tells them apart.
    span.end(r === 'linked' ? 'success' : r === 'cancelled' || r === 'blocked' ? 'cancelled' : 'failed');
    setBusy(false);
    if (r === 'in_use') await openSheet((close) => <div class="stack"><h2 id="sheet-title">{t('account.used')}</h2><div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div></div>);
    else if (r === 'other' || r === 'cancelled' || r === 'blocked') setErr(r);
    bump((x) => x + 1);
  };
  const signOut = async () => {
    const ask = signOutAsk({ signed: db.unsyncedSigned(), waiting: await changesWaiting(w, waitingCount.value) });
    const signed = ask.n;
    if (ask.kind === 'changes' && !(await confirmSheet(t('account.unsynced', { n: ask.n }), t('account.signOut'), t('common.stay')))) return;
    if (ask.kind === 'signed') {
      const pick = await openSheet<string>((close) => (
        <div class="stack">
          <h2 id="sheet-title">{t('account.unsyncedSigned', { n: signed })}</h2>
          <button class="primary full" onClick={() => close('export')}>{t('account.exportSaved')}</button>
          <button class="full" onClick={() => close('stay')}>{t('common.stay')}</button>
          <button class="text danger" onClick={() => close('remove')}>{t('account.removeLocal')}</button>
        </div>
      ));
      if (pick === 'export') { for (const j of db.openJobs()) await (await import('../../app/files')).exportLedgerCsv(j.jobKey); return; }
      if (pick !== 'remove' || !(await confirmSheet(t('account.removeConfirm'), t('account.removeLocal'), t('common.stay'), true))) return;
      await w.wipeDevice();
      (await import('../../app/purge')).askPurge();
    }
    await w.auth.signOut();
    go('/', true);
    location.reload();
  };
  return (
    <div class="main">
      <TopBar title={t('account.title')} back="/settings" />
      <main class="content">
        <section class="card">
          {linked ? (
            <>
              <p>{t('account.linkedTo')} <strong>{w.auth.email}</strong></p>
              <button onClick={signOut}>{t('account.signOut')}</button>
            </>
          ) : (
            <>
              <p>{t('account.anon')}</p>
              <button class="primary" disabled={!w.online.value || busy} onClick={link}>{busy ? t('account.linking') : t('account.link')}</button>
              {!w.online.value ? <p class="why">{t('account.noSignal')}</p> : null}
              {err === 'other' ? <p class="err" role="alert">{t('account.error')}</p> : null}
              {err === 'cancelled' ? <p class="why" role="alert">{t('account.cancelled')}</p> : null}
              {err === 'blocked' ? <p class="err" role="alert">{t('account.blocked')}</p> : null}
            </>
          )}
        </section>
      </main>
    </div>
  );
}

// ---------- 3.20 ----------
/**
 * Spec 3.19 (SF-PARITY W4): the changes not synced that make Sign out ask "Sign out anyway?": queued cloud jobs and
 * the drafts and other records Firestore still holds as pending writes. A failed count is not a reason to block.
 */
export async function changesWaiting(w: { cloud?: { pending(): Promise<number> } }, queuedJobs: number): Promise<number> {
  let drafts = 0;
  try { drafts = (await w.cloud?.pending()) ?? 0; } catch { drafts = 0; }
  return queuedJobs + drafts;
}

export function jobState(j: QJob, online: boolean, hasUser = true): string {
  if (j.status === 'removed') return t('wgu.state.removed');
  if (j.status === 'blocked') return t('wgu.state.blocked');
  if (j.status === 'failed') return t('wgu.state.failed');
  if (j.status === 'running') return t('wgu.state.running');
  if (j.status === 'waiting_quota') return t('wgu.state.cloud');
  if (j.status === 'done') return t('wgu.state.done');
  const wait = waitMessageKey(online, hasUser);
  if (wait !== 'wgu.state.cloud') return t(wait);
  if (j.nextTryAt && j.nextTryAt > Date.now()) return t('wgu.state.retry', { time: fmtTime(new Date(j.nextTryAt).toISOString(), -new Date().getTimezoneOffset()) });
  return t(wait);
}

export function WhatGoesUp() {
  const w = app.w;
  const db = w.db;
  const [tab, setTab] = useState<'req' | 'sync'>('req');
  useView('what_goes_up_view');
  const [jobs, setJobs] = useState<QJob[]>([]);
  const [editError, setEditError] = useState(false);
  const [fails, setFails] = useState<LedgerEntry[]>([]);
  useEffect(() => {
    void w.jobStore.list().then(setJobs);
    void w.ledger.list(200).then((r) => setFails(r.filter((x) => !x.ok && x.source === 'cloud')));
    return w.jobStore.subscribe(setJobs);
  }, []);
  const waiting = jobs.filter((j) => j.status !== 'done' && j.status !== 'removed');
  const sent: PayloadDescription[] = w.sentLog.log().slice(0, 50);
  const show = (title: string, text: string) => openSheet((close) => <div class="stack"><h2 id="sheet-title">{title}</h2><pre>{text}</pre><div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div></div>);
  const editWords = async (j: QJob) => {
    const p = j.payload as { prompt: string; words?: string } | null;
    if (!p) return;
    setEditError(false);
    let words = p.words ?? '';
    const span = begin(w.telemetry, 'payload_edit');
    const ok = await openSheet<boolean>((close) => (
      <div class="stack">
        <h2 id="sheet-title">{t('preview.edit')}</h2>
        <textarea aria-label={t('preview.words')} maxLength={600} value={words} onInput={(e) => (words = (e.target as HTMLTextAreaElement).value)} />
        <div class="row end"><button onClick={() => close(false)}>{t('common.cancel')}</button><button class="primary" onClick={() => close(true)}>{t('common.save')}</button></div>
      </div>
    ));
    if (!ok) {
      span.end('cancelled', { feature: 'draft' });
      return;
    }
    const saved = await app.ai.editQueuedDraft(j.id, j.payload, words);
    span.end(saved ? 'success' : 'failed', { feature: 'draft' });
    setEditError(!saved);
  };
  return (
    <div class="main">
      <TopBar title={t('wgu.title')} back="/settings" />
      <main class="content">
        <p>{t('wgu.header')}</p>
        <div class="seg" role="tablist">
          <button role="tab" aria-selected={tab === 'req'} onClick={() => setTab('req')}>{t('wgu.tab.requests')}</button>
          <button role="tab" aria-selected={tab === 'sync'} onClick={() => setTab('sync')}>{t('wgu.tab.sync')}</button>
        </div>
        {tab === 'req' ? (
          <>
            <h2>{t('wgu.waiting')}</h2>
            {editError ? <p role="status">{t('wgu.editFailed')}</p> : null}
            {waiting.length === 0 && sent.length === 0 && fails.length === 0 ? <p class="muted">{t('wgu.empty')}</p> : null}
            {!w.online.value && waiting.length ? <p class="hint">{t('wgu.openApp')}</p> : null}
            {waiting.map((j) => (
              <div class="card" key={j.id}>
                <div class="row between"><strong>{t(FEATURE_NAME[j.feature] ?? 'feature.request')}</strong><span class="chip">{jobState(j, w.online.value, w.auth.kind !== 'none')}</span></div>
                {(j.payload as { words?: string } | null)?.words ? <pre>{(j.payload as { words: string }).words}</pre> : null}
                {(j.payload as { prompt?: string } | null)?.prompt ? <details><summary>{t('preview.instructions')}</summary><pre>{(j.payload as { prompt: string }).prompt}</pre></details> : null}
                <p class="hint">{t('preview.bytes', { n: j.bytes })}</p>
                <div class="row">
                  {j.feature === 'scope_draft' && (j.status === 'waiting' || j.status === 'waiting_quota') ? <button onClick={() => editWords(j)}>{t('preview.edit')}</button> : null}
                  <button class="danger" onClick={() => app.ai.removeWaiting(j)}>{t('common.remove')}</button>
                </div>
              </div>
            ))}
            <h2>{t('wgu.sent')}</h2>
            <div class="list">
              {sent.map((d, i) => (
                <button class="rowcard" key={i} onClick={() => show(t(FEATURE_NAME[d.feature] ?? 'feature.request'), d.text)}>
                  <span class="top"><span>{t(FEATURE_NAME[d.feature] ?? 'feature.request')}</span><span class="small">{t('preview.bytes', { n: d.bytes })}</span></span>
                  <span class="muted small">{d.modelName ?? ''}</span>
                </button>
              ))}
              {fails.map((f) => (
                <div class="rowcard" key={f.id}>
                  <span class="top"><span>{t(FEATURE_NAME[f.feature] ?? 'feature.request')}</span><span class="chip">{t('wgu.state.failed')}</span></span>
                  <span class="muted small">{fmtTime(new Date(f.at).toISOString(), -new Date().getTimezoneOffset())} {f.modelName ?? ''} {callFailureWords(f.failure, f.rejectReason)}</span>
                </div>
              ))}
            </div>
          </>
        ) : (
          <section class="card">
            <ul>
              <li>{t('wgu.sync.jobs')}</li><li>{t('wgu.sync.client')}</li><li>{t('wgu.sync.signed')}</li><li>{t('wgu.sync.book')}</li>
            </ul>
            <p>{t('wgu.sync.contactNote')}</p>
            <p>{db.unsyncedSigned() ? t('wgu.sync.pending') : t('wgu.sync.local')}</p>
          </section>
        )}
      </main>
    </div>
  );
}

// ---------- 3.21 ----------
export function LedgerScreen() {
  const w = app.w;
  const db = w.db;
  useView('ledger_view');
  const [rows, setRows] = useState<LedgerEntry[] | null>(null);
  const [leftOut, setLeftOut] = useState(0);
  useEffect(() => {
    void w.ledger.list().then(setRows);
    void w.kv.get<number>('left_out').then((n) => setLeftOut(n ?? 0));
  }, []);
  const features = ['client_line', 'scope_draft', 'client_summary', 'second_reader', 'clause_cards', 'job_summary'];
  const orders = Object.values(db.state.value.orders);
  const waitingOf = (f: string) =>
    f === 'scope_draft' ? orders.filter((o) => o.draftSource === 'WAITING').length
      : f === 'second_reader' ? orders.filter((o) => o.secondReader?.status === 'waiting').length
        : f === 'clause_cards' ? (db.clause().status === 'waiting' ? 1 : 0) : 0;
  const count = (f: string, src: string) => (rows ?? []).filter((r) => r.feature === f && r.ok && r.source === src).length;
  const failed = (rows ?? []).filter((r) => !r.ok).length;
  const runs = (f: string) => {
    if (rows === null) return;
    const calls = rows.filter((r) => r.feature === f).slice(0, 20);
    return openSheet((close) => (
    <div class="stack">
      <h2 id="sheet-title">{t(FEATURE_NAME[f]!)}</h2>
      {calls.length === 0 ? <p>{t('ledger.emptyFeature')}</p> : <table class="grid small"><tbody>
        {calls.map((r) => (
          <tr key={r.id}><td>{fmtTime(new Date(r.at).toISOString(), -new Date().getTimezoneOffset())}</td><td>{r.source === 'device' ? t('chip.onDevice') : r.source === 'cloud' ? t('chip.inCloud') : t('chip.byApp')}</td><td>{r.modelName ?? ''}</td><td>{(r.ms / 1000).toFixed(1)} s</td><td>{r.ok ? '✓' : callFailureWords(r.failure, r.rejectReason)}</td></tr>
        ))}
      </tbody></table>}
      <div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div>
    </div>
    ));
  };
  return (
    <div class="main">
      <TopBar title={t('ledger.title')} />
      <main class="content">
        {rows === null ? <p>{t('ledger.counting')}</p> : null}
        {rows !== null && rows.length === 0 ? <p class="muted">{t('ledger.empty')}</p> : null}
        <div class="scrollx" data-fit-skip>
          <table class="grid">
            <thead><tr><th /><th class="num">{t('ledger.col.device')}</th><th class="num">{t('ledger.col.cloud')}</th><th class="num">{t('ledger.col.app')}</th><th class="num">{t('ledger.col.waiting')}</th></tr></thead>
            <tbody>
              {features.map((f) => (
                <tr class="clickable" key={f} onClick={() => runs(f)}>
                  <td>
                    {/* The row opens on a click anywhere; the name is the button a keyboard and a screen reader reach. */}
                    <button class="text linebtn" onClick={(e) => { e.stopPropagation(); runs(f); }}><strong>{t(FEATURE_NAME[f]!)}</strong></button>
                    <div class="hint">{t(MODE_LINE[f]!)}</div>
                  </td>
                  <td class="num">{count(f, 'device')}</td><td class="num">{count(f, 'cloud')}</td><td class="num">{count(f, 'app')}</td><td class="num">{waitingOf(f)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p>{t('ledger.leftOut', { n: leftOut })}</p>
        <p>{t('ledger.failed', { n: failed })}</p>
      </main>
    </div>
  );
}

// ---------- 3.22 ----------
export function DeleteData() {
  const w = app.w;
  const [state, setState] = useState<'idle' | 'deleting' | 'paused'>('idle');
  const online = w.online.value;
  const go1 = async () => {
    w.telemetry.log('delete_data_start');
    if (!(await confirmSheet(t('delete.confirm'), t('delete.go'), t('delete.keep'), true))) return;
    w.events.length = 0;
    setState('deleting');
    try {
      const { eraseCloud } = await import('../../app/erase');
      await eraseCloud(w);
      await w.wipeDevice();
      (await import('../../app/purge')).askPurge();
      location.hash = '#/';
      location.reload();
    } catch {
      setState('paused');
    }
  };
  return (
    <div class="main">
      <TopBar title={t('delete.title')} back="/settings" />
      <main class="content">
        <section class="card">
          <p>{t('delete.body')}</p>
          {state === 'deleting' ? <p role="status">{t('delete.deleting', { n: '' }).trim()}</p> : null}
          {state === 'paused' ? <div class="banner bad"><p>{t('delete.paused')}</p><button disabled={!online} onClick={go1}>{t('delete.retry')}</button></div> : null}
          <button class="primary danger" disabled={!online || state === 'deleting'} onClick={go1}>{t('delete.go')}</button>
          {!online ? <p class="why">{t('delete.noSignal')}</p> : null}
          <button onClick={() => go('/settings')}>{t('delete.keep')}</button>
        </section>
      </main>
    </div>
  );
}

// ---------- 3.23 ----------
export function About() {
  return (
    <div class="main">
      <TopBar title={t('about.title')} back="/settings" />
      <main class="content">
        <p>{t('about.version', { v: __APP_VERSION__ })}</p>
        <section class="card">
          <h2>{t('about.notes')}</h2>
          <ol>{[1, 2, 3, 4, 5, 6, 7, 8, 9].map((n) => <li key={n}>{t(`about.note${n}`)}</li>)}</ol>
        </section>
        <section class="card">
          <h2>{t('about.counts')}</h2>
          <p class="hint">{t('about.eventCount', { n: app.w.events.length })}</p>
          <p class="small">{t('about.eventKinds')}</p>
        </section>
        <section class="card">
          <h2>{t('about.licences')}</h2>
          <p>{t('about.licence.app')}</p>
          <p>{t('about.licence.font')}</p>
        </section>
      </main>
    </div>
  );
}

export { waitingCount };
