// The app shell: routes, the first run order (Tour, Setup, Model gate) and the preview sheet.
import { useEffect, useRef, useState } from 'preact/hooks';
import { begin, type Span } from '../app/track';
import { app, t, go, route, parts, Nav, SheetHost, openSheet, queueSheet, toast, sheet, confirmSheet, swState, swApply } from './core';
import { Tour, Setup, ModelGate } from './screens/start';
import { Home, JobEdit, JobView } from './screens/jobs';
import { Ask, PriceCard, LineEdit } from './screens/draft';
import { Sign, Signed, SignedExtra } from './screens/sign';
import { PriceBook, ItemEdit, Rates } from './screens/book';
import { firstRunRoute } from './firstRun';
import { Clause, Settings, Models, Account, WhatGoesUp, LedgerScreen, DeleteData, About } from './screens/more';
import type { PreviewAsk, PreviewAnswer, Ui } from '../app/ai';

const FEATURE_TITLE: Record<string, string> = {
  scope_draft: 'feature.draft', second_reader: 'feature.second_reader', clause_cards: 'feature.clause', job_summary: 'feature.job_summary',
};

function PreviewBody(p: { ask: PreviewAsk; close: (v?: unknown) => void }) {
  const [words, setWords] = useState(p.ask.words);
  const [editing, setEditing] = useState(false);
  const edit = useRef<Span | null>(null);
  const feature = p.ask.feature === 'scope_draft' ? 'draft' : p.ask.feature === 'clause_cards' ? 'clause' : p.ask.feature === 'job_summary' ? 'job_summary' : 'second_reader';
  useEffect(() => () => edit.current?.end('cancelled', { feature }), []);
  const toggleEdit = () => {
    if (!editing && !edit.current) edit.current = begin(app.w.telemetry, 'payload_edit');
    setEditing(!editing);
  };
  const [always, setAlways] = useState(false);
  const input = editing || words === p.ask.words ? p.ask.envelope.input : p.ask.envelope.input.replace(p.ask.words, words);
  const bytes = new TextEncoder().encode(p.ask.envelope.instructions + input).length;
  const answer = (decision: PreviewAnswer['decision']): PreviewAnswer => {
    edit.current?.end(decision === 'send' && words !== p.ask.words ? 'success' : 'cancelled', { feature });
    return { decision, ...(words !== p.ask.words ? { words } : {}), ...(always ? { always: true } : {}) };
  };
  return (
    <div class="sheetsplit">
      <div class="sbody">
        <h2 id="sheet-title">{t('preview.title')}</h2>
        <p class="muted">{t(FEATURE_TITLE[p.ask.feature] ?? 'feature.draft')}</p>
        {p.ask.words ? (
          <>
            <h3>{t('preview.words')}</h3>
            {editing ? (
              <textarea maxLength={600} value={words} aria-label={t('preview.words')} onInput={(e) => setWords((e.target as HTMLTextAreaElement).value)} />
            ) : <pre data-testid="preview-words">{words}</pre>}
          </>
        ) : null}
        <details>
          <summary class="btn text start">{t('preview.instructions')}</summary>
          <pre>{p.ask.envelope.instructions}</pre>
          <pre>{input}</pre>
        </details>
        <p class="hint">{t('preview.shape')}: {p.ask.envelope.outputSchemaId}. {t('preview.bytes', { n: bytes })}</p>
      </div>
      <div class="sfoot">
        {/* Only a feature that may be remembered has the standing yes (spec 16 C2, lines 1683-1686, 3803, 3981). */}
        {app.w.sentLog.canRemember(p.ask.feature) ? <label class="check"><input type="checkbox" checked={always} onChange={(e) => setAlways((e.target as HTMLInputElement).checked)} />{t('preview.always')}</label> : null}
        <button class="primary full" disabled={words.trim().length === 0 && !!p.ask.words} onClick={() => p.close(answer('send'))}>{t('preview.send')}</button>
        <div class="row">
          {p.ask.words ? <button class="grow" onClick={toggleEdit}>{editing ? t('common.done') : t('preview.edit')}</button> : null}
          {p.ask.deviceReady ? <button class="grow" onClick={() => p.close(answer('device'))}>{t('preview.useDevice')}</button> : null}
        </div>
        <button class="text" onClick={() => p.close(answer('hand'))}>{t('preview.byHand')}</button>
      </div>
    </div>
  );
}

export const ui: Ui = {
  async preview(ask: PreviewAsk): Promise<PreviewAnswer> {
    const r = await queueSheet<PreviewAnswer>((close) => <PreviewBody ask={ask} close={close} />);
    return r ?? { decision: 'cancel' };
  },
  askAdult: () => confirmSheet(t('models.age'), t('common.yes'), t('common.no'), false, true),
};

function screen(): preact.JSX.Element | null {
  const db = app.w.db;
  const pr = db.prefs();
  const [a, b, c] = parts();
  // The cache could not be read: Home and Price book show the error with "Try again" (spec 3.4, 3.13). First run: Tour,
  // then Setup, then the Model gate (spec 3.1 to 3.3). A saved business closes Tour and Setup (firstRun.ts).
  const to = firstRunRoute({ loadError: !!db.loadError.value, tourDone: !!pr.tourDone, hasBusiness: !!db.business(), route: a });
  if (to) { go(to, true); return null; }
  switch (a) {
    case undefined: go('/home', true); return null;
    case 'tour': return <Tour />;
    case 'setup': return <Setup />;
    case 'gate': return <ModelGate />;
    case 'home': return <Home {...(b ? { pick: b } : {})} />;
    case 'job': return b === 'new' ? <JobEdit key="new" /> : c === 'edit' ? <JobEdit jobKey={b!} key={`e${b}`} /> : <JobView jobKey={b!} key={b} />;
    case 'ask': return <Ask jobKey={b!} key={b} />;
    case 'card': return <PriceCard orderKey={b!} key={b} />;
    case 'line': return <LineEdit orderKey={b!} lineId={c!} key={`${b}/${c}`} />;
    case 'sign': return <Sign orderKey={b!} key={b} />;
    case 'signed': return <Signed orderKey={b!} />;
    case 'extra': return <SignedExtra orderKey={b!} key={b} />;
    case 'book': return b === 'new' ? <ItemEdit key="new" /> : b ? <ItemEdit id={b} key={b} /> : <PriceBook />;
    case 'rates': return <Rates />;
    case 'clause': return <Clause />;
    case 'settings': return <Settings />;
    case 'models': return <Models />;
    case 'account': return <Account />;
    case 'wgu': return <WhatGoesUp />;
    case 'ledger': return <LedgerScreen />;
    case 'delete': return <DeleteData />;
    case 'about': return <About />;
    default: go('/home', true); return null;
  }
}

// Task screens have no tab bar: the price card pins its next step at the bottom instead, the sign screen ends with it.
const NO_NAV = new Set(['tour', 'setup', 'gate', 'sign', 'card']);

export function App() {
  void route.value;
  const top = parts()[0];
  const body = screen();
  const nav = top !== undefined && !NO_NAV.has(top);
  return (
    <div class={nav ? 'shell withnav' : 'shell'}>
      {/* While a sheet is open the page behind it cannot be reached (a modal). */}
      <div class="shellbody" inert={sheet.value ? true : undefined}>
        {nav ? <Nav /> : null}
        {body}
      </div>
      <SheetHost />
      {toast.value ? <div class="toast" role="status">{toast.value}</div> : null}
      {swState.value.noShell ? <div class="swbar" role="status">{t('app.noShell')}</div> : null}
      {swState.value.updateReady && !swState.value.noShell ? (
        <div class="swbar" role="status"><span>{t('app.updateReady')}</span><button class="primary" onClick={() => swApply.run()}>{t('app.update')}</button></div>
      ) : null}
    </div>
  );
}
