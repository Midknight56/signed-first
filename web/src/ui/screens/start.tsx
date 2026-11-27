// 3.1 Tour, 3.2 Setup, 3.3 Model gate.
import { useState } from 'preact/hooks';
import { BusinessExistsError } from '../../app/db';
import { app, t, go, Field, parseMoney, parsePercent, TopBar, useSpan, useView, Select } from '../core';
import { begin } from '../../app/track';
import { TRADES, CURRENCIES, type Currency, type Trade } from '../../domain/types';
import { WIDE, TOUR_ART } from '../../theme/theme';

export function Tour() {
  const [i, setI] = useState(0);
  const wide = matchMedia(WIDE).matches;
  const cards = [1, 2, 3].map((n) => ({ title: t(`tour.c${n}.title`), body: t(`tour.c${n}.body`), art: TOUR_ART[n - 1] }));
  const done = async () => {
    await app.w.db.setPrefs({ tourDone: true });
    go('/setup', true);
  };
  let x0 = 0;
  const shown = wide ? cards : [cards[i]!];
  return (
    <main class="tour" onTouchStart={(e) => (x0 = e.touches[0]!.clientX)} onTouchEnd={(e) => {
      const dx = e.changedTouches[0]!.clientX - x0;
      if (dx < -40 && i < 2) setI(i + 1);
      if (dx > 40 && i > 0) setI(i - 1);
    }}>
      <h1 class="sr">{t('app.name')}</h1>
      <div class="tourcards">
        {shown.map((c) => (
          <section class="tourcard" key={c.title}>
            {c.art}
            <h2>{c.title}</h2>
            <p>{c.body}</p>
          </section>
        ))}
      </div>
      {wide ? null : (
        <div class="dots" aria-hidden="true">{[0, 1, 2].map((n) => <span key={n} aria-current={n === i ? 'true' : undefined} />)}</div>
      )}
      <div class="row between">
        {wide || i === 2 ? <span /> : <button class="text" onClick={done}>{t('tour.skip')}</button>}
        {wide || i === 2 ? <button class="primary" onClick={done}>{t('tour.setUp')}</button> : <button class="primary" onClick={() => setI(i + 1)}>{t('tour.next')}</button>}
      </div>
    </main>
  );
}

function localeCurrency(): Currency {
  const region = (navigator.language.split('-')[1] ?? '').toUpperCase();
  const map: Record<string, Currency> = { CA: 'CAD', US: 'USD', GB: 'GBP', AU: 'AUD', NZ: 'NZD' };
  const euro = ['AT', 'BE', 'CY', 'DE', 'EE', 'ES', 'FI', 'FR', 'GR', 'HR', 'IE', 'IT', 'LT', 'LU', 'LV', 'MT', 'NL', 'PT', 'SI', 'SK'];
  return map[region] ?? (euro.includes(region) ? 'EUR' : 'USD');
}

export function Setup() {
  const w = app.w;
  const span = useSpan('setup');
  const [name, setName] = useState('');
  const [currency, setCurrency] = useState<Currency>(localeCurrency());
  const [rates, setRates] = useState<Record<string, string>>({});
  const [markup, setMarkup] = useState('0');
  const [taxName, setTaxName] = useState('Tax');
  const [tax, setTax] = useState('0');
  const [starter, setStarter] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ ready: boolean; message: string } | null>(null);
  const online = w.online.value;
  const tradeRates: Partial<Record<Trade, number>> = {};
  let badRate = false;
  for (const tr of TRADES) {
    const v = rates[tr] ?? '';
    if (v.trim() === '') continue;
    const c = parseMoney(v);
    if (c === null) badRate = true;
    else if (c > 0) tradeRates[tr] = c;
  }
  const mk = parsePercent(markup);
  const tx = parsePercent(tax);
  const canSave = name.trim().length > 0 && Object.keys(tradeRates).length > 0 && !badRate && mk !== null && tx !== null && tx <= 3000 && !busy;

  const finish = async (ready: boolean) => {
    setBusy(true);
    setError(null);
    try {
      const signed = await w.auth.signIn();
      if (signed !== 'signed_in') {
        setError({ ready, message: t('setup.signInFailed') });
        return;
      }
      if (ready) await w.db.loadReadyWorkspace();
      else await w.db.setup({ businessName: name.trim(), currency, tradeRates, markupBp: mk!, taxLabel: taxName.trim() || 'Tax', taxBp: tx! }, starter);
      span?.end('success', { ready_workspace: String(ready) });
      go('/gate?first=1', true);
    } catch (e) {
      // Already set up (Back, an old link or a second tab): nothing was written; the saved business stays.
      if (e instanceof BusinessExistsError) { span?.end('cancelled'); go('/home', true); return; }
      setError({ ready, message: t('setup.error') });
    } finally {
      setBusy(false);
    }
  };
  const needsSignal = !online && w.auth.kind === 'none';
  return (
    <div class="main">
      <TopBar title={t('setup.title')} noSync />
      <main class="content">
        {needsSignal ? <div class="banner bad"><p>{t('setup.noSignal')}</p></div> : null}
        {error ? <div class="banner bad"><p>{error.message}</p><button disabled={busy || needsSignal} onClick={() => finish(error.ready)}>{t('common.tryAgain')}</button></div> : null}
        <div class="cols">
          <section class="card">
            <Field label={t('setup.businessName')} value={name} onInput={setName} max={80} />
            <label class="field">{t('setup.currency')}
              <Select value={currency} onChange={(e) => setCurrency((e.target as HTMLSelectElement).value as Currency)}>
                {CURRENCIES.map((c) => <option key={c} value={c}>{c}</option>)}
              </Select>
            </label>
            <Field label={t('setup.markup')} value={markup} onInput={setMarkup} inputMode="decimal" error={mk === null ? t('rates.err') : null} />
            <Field label={t('setup.taxName')} value={taxName} onInput={setTaxName} max={12} />
            <Field label={t('setup.tax')} value={tax} onInput={setTax} inputMode="decimal" />
          </section>
          <section class="card">
            <h2>{t('setup.rates')}</h2>
            {TRADES.map((tr) => (
              <Field key={tr} label={t(`trade.${tr}`)} value={rates[tr] ?? ''} inputMode="decimal" placeholder="0" onInput={(v) => setRates({ ...rates, [tr]: v })} />
            ))}
          </section>
        </div>
        <section class="card">
          <label class="check"><input type="checkbox" checked={starter} onChange={(e) => setStarter((e.target as HTMLInputElement).checked)} />{t('setup.starter')}</label>
          <p class="hint">{t('setup.starterHint')}</p>
          <button class="primary full" disabled={!canSave || needsSignal} onClick={() => finish(false)}>{busy ? t('setup.loading') : t('setup.save')}</button>
          <button class="text" disabled={busy || needsSignal} onClick={() => finish(true)}>{busy ? t('setup.loading') : t('setup.ready')}</button>
          <p class="hint">{t('setup.readyHint')}</p>
        </section>
      </main>
    </div>
  );
}

export function ModelGate() {
  const w = app.w;
  const s = w.gateState.value;
  const first = location.hash.includes('first=1');
  const [failed, setFailed] = useState(false);
  const [showNeed, setShowNeed] = useState(false);
  const online = w.online.value;
  useView('model_gate_view', { state: s.kind === 'available' ? 'ready' : s.kind === 'downloadable' ? 'can_download' : s.kind === 'downloading' ? 'downloading' : s.kind === 'error' ? 'failed' : 'missing' });
  const download = async () => {
    setFailed(false);
    const dl = begin(w.telemetry, 'model_download');
    try {
      const r = await w.gate.get();
      dl.end(r.kind === 'error' ? 'failed' : 'success');
      if (r.kind === 'error') setFailed(true);
    } catch {
      dl.end('failed');
      setFailed(true);
    }
  };
  const checkFailed = s.kind === 'error' && s.reason === 'check_failed';
  let body;
  if (checkFailed) body = <><p role="status">{t('gate.check_failed')}</p><button onClick={() => { setFailed(false); void w.gate.refresh(); }}>{t('common.tryAgain')}</button></>;
  else if (failed || s.kind === 'error') body = <><p>{t('gate.failed')}</p><button onClick={download} disabled={!online}>{t('common.tryAgain')}</button></>;
  else if (s.kind === 'available') body = <p>{t('gate.ready')}</p>;
  else if (s.kind === 'downloadable') body = <><p>{t('gate.canDownload.web')}</p><button class="primary" disabled={!online} onClick={download}>{t('gate.download')}</button>{online ? null : <p class="why">{t('gate.noSignal')}</p>}</>;
  else if (s.kind === 'downloading') body = <><div class="progress" role="progressbar" aria-valuenow={Math.round(s.progress * 100)} aria-valuemin={0} aria-valuemax={100}><div style={`width:${Math.round(s.progress * 100)}%`} /></div><p>{Math.round(s.progress * 100)}%</p><p>{t('gate.downloading')}</p></>;
  else body = <><p>{t('gate.missing.web')}</p><button class="text" onClick={() => setShowNeed(!showNeed)}>{t('gate.need')}</button>{showNeed ? <p class="hint">{t('gate.needBody')}</p> : null}</>;
  return (
    <div class="main">
      <TopBar title={t('gate.title')} back={first ? undefined : '/models'} noSync={first} />
      <main class="content">
        <section class="card">{body}</section>
        <button class="primary" onClick={() => go(first || checkFailed ? '/home' : '/models', true)}>{t(checkFailed ? 'gate.type_it' : 'common.continue')}</button>
      </main>
    </div>
  );
}
