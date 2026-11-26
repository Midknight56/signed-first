// 3.4 Home, 3.5 Job edit, 3.6 Job.
import { ReadModelNotice } from '../core';
import { useState } from 'preact/hooks';
import { app, t, go, Field, TopBar, SourceChip, sourceKind, openSheet, confirmSheet, parseMoney, moneyText, EmptyBook, showToast, useSpan, Breaks, Ic } from '../core';
import type { IconName } from '../../theme/theme';
import { within } from '../../app/track';
import type { ClientFieldKey } from '../../domain/checks';
import { fmtDelta, fmtMoney, daysPhrase, fmtTime, fmtDate, workWithUncountedMaterials } from '../../domain/format';
import { exportLedgerCsv, exportLedgerPdf } from '../../app/files';
import type { Job, Order } from '../../app/db';
import { WIDE } from '../../theme/theme';
import { hasBlankQuantity } from '../../domain/pricing';

export function orderChip(o: Order): { label: string; cls: string; icon: IconName } {
  if (o.status === 'draft') return { label: t('job.status.draft'), cls: 'pill draft', icon: 'edit' };
  if (o.status === 'declined') return { label: t('job.status.declined'), cls: 'pill declined', icon: 'block' };
  if (o.status === 'void') return { label: t('job.status.void'), cls: 'pill void', icon: 'close' };
  const s = o.signature!;
  return { label: t('job.status.signed', { time: fmtTime(s.signedAtDevice, s.signedZoneOffsetMinutes), date: fmtDate(s.signedAtDevice).replace(/ \d{4}$/, '') }), cls: 'pill signed', icon: 'check' };
}

/** A status pill: a word and an icon, never colour alone. */
export function StatusPill(p: { o: Order }) {
  const c = orderChip(p.o);
  return <span class={c.cls}><Ic name={c.icon} />{c.label}</span>;
}

/** "New extra" from Home (spec 3.4). */
export async function newExtra(): Promise<void> {
  const open = app.w.db.openJobs();
  if (open.length === 0) return go('/job/new?then=ask');
  if (open.length === 1) return go(`/ask/${open[0]!.jobKey}`);
  const pick = await openSheet<string>((close) => (
    <div class="stack">
      <h2 id="sheet-title">{t('home.pickJob')}</h2>
      {open.map((j) => <button key={j.jobKey} class="full" onClick={() => close(j.jobKey)}>{j.name}</button>)}
      <button class="text" onClick={() => close('new')}>{t('home.newJob')}</button>
    </div>
  ));
  if (pick === 'new') go('/job/new?then=ask');
  else if (pick) go(`/ask/${pick}`);
}

function JobRow(p: { job: Job; current: boolean }) {
  const db = app.w.db;
  const st = db.signedTotal(p.job.jobKey);
  const drafts = db.ordersFor(p.job.jobKey).filter((o) => o.status === 'draft').length;
  return (
    <button class="rowcard jobcard" aria-current={p.current ? 'true' : undefined} onClick={() => go(`/job/${p.job.jobKey}`)}>
      <span class="rowtop"><span class="rowname">{p.job.name}</span><span class="amt-r">{fmtDelta(st.cents, p.job.currency)}</span></span>
      {p.job.clientName ? <span class="muted small">{p.job.clientName}</span> : null}
      <span class="rowfoot">
        <span class="chips">
          {st.count ? <span class="chip ok"><Ic name="check" />{t('home.signedCount', { n: st.count })}</span> : null}
          {drafts ? <span class="chip warn"><Ic name="edit" />{t('home.draftCount', { n: drafts })}</span> : null}
          {p.job.status === 'closed' ? <span class="chip">{t('job.closed')}</span> : null}
        </span>
        <span class="chev"><Ic name="chevron_right" /></span>
      </span>
    </button>
  );
}

export function Home(p: { pick?: string }) {
  const w = app.w;
  const db = w.db;
  const jobs = db.jobs();
  const wide = matchMedia(WIDE).matches;
  const picked = p.pick ?? (wide ? jobs[0]?.jobKey : undefined);
  const s = w.gateState.value;
  const prefs = db.prefs();
  const coach = (prefs.coachSeen ?? 0) < 3 && jobs.length <= 1;
  const list = (
    <section class="stack">
      <div class="row between"><h2>{t('home.jobs')}</h2><button class="text" onClick={() => go('/job/new')}><Ic name="add" />{t('home.newJob')}</button></div>
      {db.loadError.value ? <div class="banner bad" role="alert"><p>{t('err.load')}</p><button onClick={() => void db.load()}>{t('common.tryAgain')}</button></div> : null}
      {!db.loaded.value && !db.loadError.value ? [0, 1, 2].map((i) => <div class="skeleton" key={i} />) : null}
      {db.loaded.value && jobs.length === 0 ? <EmptyBook text={t('home.empty')} /> : null}
      <div class="list">{jobs.map((j) => <JobRow key={j.jobKey} job={j} current={j.jobKey === picked} />)}</div>
    </section>
  );
  return (
    <div class="main">
      <TopBar title={t('home.title')} lead={db.business()?.businessName} />
      {s.kind === 'downloading' ? <div class="progress" title={t('home.downloading', { pct: Math.round(s.progress * 100) })}><div style={`width:${Math.round(s.progress * 100)}%`} /></div> : null}
      {s.kind === 'downloading' ? <p class="hint padded">{t('home.downloading', { pct: Math.round(s.progress * 100) })}</p> : null}
      <main class="content">
        {wide && picked ? <div class="panes">{list}<JobView jobKey={picked} embedded /></div> : list}
        {wide && picked ? null : (
          <div class="dock">
            <button class="primary full" onClick={() => { if (coach) void db.setPrefs({ coachSeen: (prefs.coachSeen ?? 0) + 1 }); void newExtra(); }}><Ic name="add" />{t('home.newExtra')}</button>
          </div>
        )}
      </main>
    </div>
  );
}

export function JobEdit(p: { jobKey?: string }) {
  const w = app.w;
  const db = w.db;
  const job = p.jobKey ? db.job(p.jobKey) : undefined;
  const span = useSpan('job_create', !job);
  const then = location.hash.includes('then=ask') ? 'ask' : 'job';
  const [name, setName] = useState(job?.name ?? '');
  const [client, setClient] = useState(job?.clientName ?? '');
  const [site, setSite] = useState(job?.siteAddress ?? '');
  const [contact, setContact] = useState(job?.clientContact ?? '');
  const [contract, setContract] = useState(moneyText(job?.contractCents));
  const [paste, setPaste] = useState('');
  const [splitting, setSplitting] = useState(false);
  const [nothing, setNothing] = useState(false);
  const [leftOut, setLeftOut] = useState<ClientFieldKey[]>([]);
  const [filled, setFilled] = useState<string[]>([]);
  const [nameErr, setNameErr] = useState(false);
  const contractCents = parseMoney(contract);
  const helper = w.gateState.value.kind === 'available';
  const save = async () => {
    if (!name.trim()) return setNameErr(true);
    const j = await db.saveJob({ ...(job ?? {}), name: name.trim().slice(0, 60), clientName: client.trim(), siteAddress: site.trim(), clientContact: contact.trim(), ...(contractCents !== null ? { contractCents } : { contractCents: undefined as unknown as number }) });
    span?.end('success');
    go(then === 'ask' && !job ? `/ask/${j.jobKey}` : `/job/${j.jobKey}`, true);
  };
  const split = async () => {
    app.ai.ensureDeviceModel();
    setSplitting(true);
    setNothing(false);
    setLeftOut([]);
    const r = await app.ai.splitClient(paste);
    setSplitting(false);
    setPaste('');
    setLeftOut(r.leftOut);
    if (r.nothingFilled) { setNothing(true); setTimeout(() => setNothing(false), 4000); return; }
    const f: string[] = [];
    if (r.fields.name) { setClient(r.fields.name); f.push('client'); }
    if (r.fields.siteAddress) { setSite(r.fields.siteAddress); f.push('site'); }
    if (r.fields.phone || r.fields.email) { setContact(r.fields.phone || r.fields.email); f.push('contact'); }
    setFilled(f);
  };
  const del = async () => {
    if (!job) return;
    if (await confirmSheet(t('jobEdit.deleteConfirm'), t('common.delete'), t('common.keep'), true)) {
      await db.deleteJob(job.jobKey);
      go('/home', true);
    }
  };
  const chip = (k: string) => (filled.includes(k) ? <SourceChip kind="device" /> : null);
  return (
    <div class="main">
      <TopBar title={job ? t('jobEdit.title') : t('jobEdit.titleNew')} back={job ? `/job/${job.jobKey}` : '/home'} />
      <main class="content">
        <section class="card">
          <Field label={t('jobEdit.name')} value={name} onInput={(v) => { setName(v); setNameErr(false); }} max={60} placeholder={t('jobEdit.namePlaceholder')} error={nameErr ? t('jobEdit.nameError') : null} />
          {helper ? (
            <div class="stack">
              <Field label={t('jobEdit.paste')} value={paste} onInput={setPaste} max={200} />
              <button disabled={!paste.trim() || splitting} onClick={split}>{splitting ? t('jobEdit.splitting') : t('jobEdit.split')}</button>
              {nothing || leftOut.length > 0 ? (
                <div class="why" role="status">
                  {nothing ? <p>{t('jobEdit.nothingFilled')}</p> : null}
                  {leftOut.map((key) => <p key={key}>{t(`jobEdit.omitted.${key}`)}</p>)}
                </div>
              ) : null}
            </div>
          ) : <ReadModelNotice />}
          <div class="stack tight"><Field label={t('jobEdit.client')} value={client} onInput={setClient} max={80} />{chip('client')}</div>
          <div class="stack tight"><Field label={t('jobEdit.site')} value={site} onInput={setSite} max={120} />{chip('site')}</div>
          <div class="stack tight"><Field label={t('jobEdit.contact')} value={contact} onInput={setContact} max={80} />{chip('contact')}</div>
          <Field label={t('jobEdit.contract')} value={contract} onInput={setContract} inputMode="decimal" error={contract.trim() && contractCents === null ? t('item.err.price') : null} />
          {job && job.currency !== db.business()?.currency ? <p class="hint">{t('jobEdit.currency', { currency: job.currency })}</p> : null}
          <button class="primary full" onClick={save}>{t('common.save')}</button>
          {job && db.canDeleteJob(job.jobKey) ? <button class="danger" onClick={del}>{t('jobEdit.delete')}</button> : null}
        </section>
      </main>
    </div>
  );
}

export function JobView(p: { jobKey: string; embedded?: boolean }) {
  const w = app.w;
  const db = w.db;
  const job = db.job(p.jobKey);
  const [writing, setWriting] = useState(false);
  if (!job) return <div class="main"><TopBar title={t('job.error')} back="/home" /><main class="content"><p>{t('job.error')}</p><button onClick={() => location.reload()}>{t('common.tryAgain')}</button></main></div>;
  const orders = db.ordersFor(job.jobKey);
  const st = db.signedTotal(job.jobKey);
  const cur = job.currency;
  const summary = async () => {
    app.ai.ensureDeviceModel();
    setWriting(true);
    await app.ai.jobSummary(job.jobKey);
    setWriting(false);
  };
  const exportSheet = () =>
    openSheet((close) => (
      <div class="stack">
        <h2 id="sheet-title">{t('job.export')}</h2>
        <button class="full" onClick={async () => { close(); await within(app.w.telemetry, 'export', () => exportLedgerPdf(job.jobKey), () => 'success', () => ({ format: 'pdf' })); }}>{t('job.exportPdf')}</button>
        <button class="full" onClick={async () => { close(); await within(app.w.telemetry, 'export', () => exportLedgerCsv(job.jobKey), () => 'success', () => ({ format: 'csv' })); }}>{t('job.exportCsv')}</button>
      </div>
    ));
  const more = () =>
    openSheet((close) => (
      <div class="stack">
        <h2 id="sheet-title">{job.name}</h2>
        <button class="full" onClick={() => { close(); go(`/job/${job.jobKey}/edit`); }}>{t('job.editJob')}</button>
        {job.status === 'open'
          ? <button class="full" onClick={async () => { close(); await db.setJobStatus(job.jobKey, 'closed'); }}>{t('job.close')}</button>
          : <button class="full" onClick={async () => { close(); await db.setJobStatus(job.jobKey, 'open'); }}>{t('job.reopen')}</button>}
      </div>
    ));
  const body = (
    <section class="stack">
      <div class="page">
        <div class="cardhead">
          <div class="stack tight">
            {p.embedded ? <h2>{job.name}</h2> : null}
            {job.clientName ? <span class="rowname">{job.clientName}</span> : null}
            {job.contractCents !== undefined ? <span class="muted small">{t('job.contract', { money: fmtMoney(job.contractCents, cur) })}</span> : null}
          </div>
          <button class="iconbtn" aria-label={t('job.editJob')} onClick={more}><Ic name="more_horiz" /></button>
        </div>
        <div class="perf" aria-hidden="true" />
        {job.contractCents !== undefined
          ? (
            <div class="stack tight">
              <span class="muted small">{t('job.now', { money: '' }).trim()}</span>
              <p class="big"><Breaks text={fmtMoney(db.jobNowCents(job), cur)} /></p>
            </div>
          )
          : <p class="big"><Breaks text={`${t('job.signedExtras')} ${fmtDelta(st.cents, cur)}`} /></p>}
        {st.count ? <p class="small">{st.count === 1 ? t('job.summaryLineOne', { delta: fmtDelta(st.cents, cur), days: `+${daysPhrase(st.days)}` }) : t('job.summaryLine', { delta: fmtDelta(st.cents, cur), days: `+${daysPhrase(st.days)}`, n: st.count })}</p> : null}
        <div class="wrapbtns">
          <button class="primary wide" disabled={job.status !== 'open'} onClick={() => go(`/ask/${job.jobKey}`)}><Ic name="add" />{t('job.newExtra')}</button>
          {st.count > 0 && <ReadModelNotice />}
          <button disabled={st.count === 0 || writing} onClick={summary}>{t('job.jobSummary')}</button>
          <button onClick={exportSheet}><Ic name="ios_share" />{t('job.export')}</button>
        </div>
        {st.count === 0 ? <p class="hint">{t('job.empty')}</p> : null}
        {job.summary ? (
          <div class="stack">
            <p>{job.summary.text}</p>
            <div class="row">
              <SourceChip kind={sourceKind(job.summary.source)} />
              <button onClick={async () => { await navigator.clipboard?.writeText(job.summary!.text).catch(() => undefined); showToast(t('common.copy')); }}>{t('common.copy')}</button>
              <button onClick={summary} disabled={writing}>{t('job.writeAgain')}</button>
            </div>
          </div>
        ) : null}
      </div>
      {orders.length === 0 ? <EmptyBook text={t('job.empty')}><button class="primary" onClick={() => go(`/ask/${job.jobKey}`)}>{t('job.newExtra')}</button></EmptyBook> : null}
      {orders.length ? (
        <div class="listcard">
          {orders.map((o) => (
            <button class="listrow" key={o.orderKey} onClick={() => go(o.status === 'draft' ? `/card/${o.orderKey}` : `/extra/${o.orderKey}`)}>
              <span class="rowtop"><span class="rowname">{o.displayLabel}</span><span class="amt-r">{hasBlankQuantity(o.lines) ? t('card.totalNotReady') : o.totals.complete ? fmtDelta(o.totals.totalCents, cur) : ''}</span></span>
              <StatusPill o={o} />
              <span class="muted small">{o.lines[0] ? workWithUncountedMaterials(o.lines[0]) : o.ask}</span>
            </button>
          ))}
        </div>
      ) : null}
    </section>
  );
  if (p.embedded) return body;
  return (
    <div class="main">
      <TopBar title={job.name} back="/home" />
      <main class="content">{body}</main>
    </div>
  );
}
