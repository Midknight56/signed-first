// 3.13 Price book, 3.14 Price book item edit, 3.15 Rate card.
import { useState } from 'preact/hooks';
import { app, t, go, TopBar, Field, Stepper, confirmSheet, parseMoney, moneyText, parsePercent, percentText, EmptyBook, useSpan, Select } from '../core';
import { fmtMoney, fmtHours } from '../../domain/format';
import { matchItem } from '../../domain/matcher';
import { TRADES, CURRENCIES, type Currency, type Trade, type Unit } from '../../domain/types';
import type { Item } from '../../app/db';
import { WIDE } from '../../theme/theme';

function rowText(i: Item): string {
  return i.kind === 'task'
    ? t('book.taskRow', { hours: fmtHours(i.minutesPerUnit ?? 0), money: fmtMoney(i.unitPriceCents, i.currency) })
    : t('book.materialRow', { money: fmtMoney(i.unitPriceCents, i.currency) });
}

export function PriceBook() {
  const db = app.w.db;
  const [q, setQ] = useState('');
  const all = db.items();
  const cur = db.business()?.currency ?? 'CAD';
  const filter = (kind: 'task' | 'material') => {
    const list = all.filter((i) => i.kind === kind);
    if (!q.trim()) return list;
    const r = matchItem(q, list, { kind, currency: cur, lookup: true });
    const ids = new Set([r.item?.id, ...(r.tied ?? []).map((x) => x.id), ...(r.suggestions ?? []).map((x) => x.id)].filter(Boolean));
    const words = q.toLowerCase();
    return list.filter((i) => ids.has(i.id) || i.name.toLowerCase().includes(words) || (i.aliases ?? []).some((a) => a.toLowerCase().includes(words)));
  };
  const wide = matchMedia(WIDE).matches;
  const group = (kind: 'task' | 'material', title: string) => {
    const list = filter(kind);
    return (
      <section class="stack">
        <h2>{title}</h2>
        {wide ? (
          <table class="grid">
            <thead><tr><th>{t('book.col.name')}</th><th>{t('book.col.kind')}</th><th>{t('book.col.trade')}</th><th>{t('book.col.time')}</th><th class="num">{t('book.col.price')}</th><th>{t('book.col.checked')}</th></tr></thead>
            <tbody>
              {list.map((i) => (
                <tr key={i.id}>
                  <td><a href={`#/book/${i.id}`} class="btn text linkcell">{i.name}</a></td>
                  <td>{i.kind === 'task' ? t('item.task') : t('item.material')}</td>
                  <td>{i.trade ? t(`trade.${i.trade}`) : ''}</td>
                  <td>{i.kind === 'task' ? fmtHours(i.minutesPerUnit ?? 0) : ''}</td>
                  <td class="num">{fmtMoney(i.unitPriceCents, i.currency)}</td>
                  <td>{i.confirmed ? '✓' : <span class="chip warn">{t('book.checkPrice')}</span>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <div class="list">
            {list.map((i) => (
              <button class="rowcard" key={i.id} onClick={() => go(`/book/${i.id}`)}>
                <span class="top"><span>{i.name}</span>{i.confirmed ? null : <span class="chip warn">● {t('book.checkPrice')}</span>}</span>
                <span class="muted small">{rowText(i)}{i.trade ? `, ${t(`trade.${i.trade}`)}` : ''}</span>
                {i.clientCanSupply ? <span class="muted small">{t('book.clientCan')}</span> : null}
              </button>
            ))}
          </div>
        )}
      </section>
    );
  };
  return (
    <div class="main">
      <TopBar title={t('book.title')} />
      <main class="content">
        {db.loadError.value ? (
          <div class="banner bad" role="alert"><p>{t('err.load')}</p><button onClick={() => void db.load()}>{t('common.tryAgain')}</button></div>
        ) : !db.loaded.value ? (
          [0, 1, 2].map((i) => <div class="skeleton" key={i} />)
        ) : all.length === 0 ? (
          <EmptyBook text={t('book.empty')}>
            <div class="row"><button class="primary" onClick={() => go('/book/new')}>{t('book.add')}</button><button onClick={() => db.loadStarter()}>{t('book.loadStarter')}</button></div>
          </EmptyBook>
        ) : (
          <>
            <div class="row"><div class="growwide"><Field label={t('book.search')} value={q} onInput={setQ} /></div><button class="primary selfend" onClick={() => go('/book/new')}>{t('book.add')}</button></div>
            {group('task', t('book.usualJobs'))}
            {group('material', t('book.materials'))}
          </>
        )}
      </main>
    </div>
  );
}

const UNITS: Unit[] = ['each', 'm', 'm2', 'hour', 'lot'];

export function ItemEdit(p: { id?: string }) {
  const db = app.w.db;
  const it = p.id ? db.item(p.id) : undefined;
  const span = useSpan('price_item_save');
  const [kind, setKind] = useState<'task' | 'material'>(it?.kind ?? 'task');
  const [name, setName] = useState(it?.name ?? '');
  const [aliases, setAliases] = useState((it?.aliases ?? []).join(', '));
  const [trade, setTrade] = useState<Trade>(it?.trade ?? 'carpentry');
  const [unit, setUnit] = useState<Unit>(it?.unit ?? 'each');
  const [h, setH] = useState(Math.floor((it?.minutesPerUnit ?? 60) / 60));
  const [m, setM] = useState((it?.minutesPerUnit ?? 60) % 60);
  const [price, setPrice] = useState(moneyText(it?.unitPriceCents ?? 0));
  const [clientCan, setClientCan] = useState(it?.clientCanSupply ?? false);
  const [confirmed, setConfirmed] = useState(it?.confirmed ?? true);
  const [errs, setErrs] = useState<Record<string, string>>({});
  const save = async () => {
    const e: Record<string, string> = {};
    const cents = parseMoney(price);
    if (!name.trim()) e.name = t('item.err.name');
    if (cents === null) e.price = t('item.err.price');
    if (kind === 'task' && h * 60 + m <= 0) e.time = t('item.err.time');
    setErrs(e);
    if (Object.keys(e).length) return;
    const al = aliases.split(',').map((a) => a.trim().slice(0, 40)).filter(Boolean).slice(0, 6);
    await db.saveItem({
      id: it?.id ?? `${kind === 'task' ? 't' : 'm'}-${Date.now().toString(36)}`, kind, name: name.trim().slice(0, 80), unit, unitPriceCents: cents!, confirmed,
      ...(al.length ? { aliases: al } : {}),
      ...(kind === 'task' ? { trade, minutesPerUnit: h * 60 + m } : { clientCanSupply: clientCan }),
    });
    for (const o of Object.values(db.state.value.orders)) if (o.status === 'draft') await db.reprice(o.orderKey, false);
    span?.end('success', { kind });
    history.length > 1 ? history.back() : go('/book', true);
  };
  const del = async () => {
    if (it && (await confirmSheet(t('item.deleteConfirm'), t('common.delete'), t('common.keep'), true))) {
      await db.deleteItem(it.id);
      go('/book', true);
    }
  };
  return (
    <div class="main">
      <TopBar title={it ? it.name : t('book.add')} back="/book" />
      <main class="content">
        <section class="card">
          <div class="stack tight"><span class="mid">{t('item.kind')}</span>
            <div class="seg" role="group"><button aria-pressed={kind === 'task'} onClick={() => setKind('task')}>{t('item.task')}</button><button aria-pressed={kind === 'material'} onClick={() => setKind('material')}>{t('item.material')}</button></div>
          </div>
          <Field label={t('item.name')} value={name} onInput={setName} max={80} error={errs.name ?? null} />
          <Field label={t('item.aliases')} value={aliases} onInput={setAliases} placeholder={t('item.aliasesHint')} />
          {kind === 'task' ? (
            <label class="field">{t('item.trade')}
              <Select value={trade} onChange={(e) => setTrade((e.target as HTMLSelectElement).value as Trade)}>{TRADES.map((x) => <option key={x} value={x}>{t(`trade.${x}`)}</option>)}</Select>
            </label>
          ) : null}
          <label class="field">{t('item.unit')}
            <Select value={unit} onChange={(e) => setUnit((e.target as HTMLSelectElement).value as Unit)}>{UNITS.map((u) => <option key={u} value={u}>{t(`unit.${u}`)}</option>)}</Select>
          </label>
          {kind === 'task' ? (
            <>
              <h3>{t('item.timeOne')}</h3>
              <Stepper label={t('line.hours')} value={h} min={0} max={100} onChange={setH} />
              <Stepper label={t('line.minutes')} value={m} min={0} max={59} onChange={setM} />
              {errs.time ? <p class="err">{errs.time}</p> : null}
            </>
          ) : null}
          <Field label={kind === 'task' ? t('item.materialsOne') : t('item.priceOne')} value={price} onInput={setPrice} inputMode="decimal" error={errs.price ?? null} />
          {kind === 'material' ? <label class="check"><input type="checkbox" checked={clientCan} onChange={(e) => setClientCan((e.target as HTMLInputElement).checked)} />{t('item.clientCan')}</label> : null}
          <label class="check"><input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed((e.target as HTMLInputElement).checked)} />{t('item.confirmed')}</label>
          <button class="primary full" onClick={save}>{t('common.save')}</button>
          {it ? <button class="danger" onClick={del}>{t('common.delete')}</button> : null}
        </section>
      </main>
    </div>
  );
}

export function Rates() {
  const db = app.w.db;
  const b = db.business();
  const span = useSpan('rate_card_save');
  const [rates, setRates] = useState<Record<string, string>>(() => Object.fromEntries(TRADES.map((x) => [x, b?.tradeRates[x] ? moneyText(b.tradeRates[x]) : ''])));
  const [markup, setMarkup] = useState(percentText(b?.markupBp ?? 0));
  const [taxName, setTaxName] = useState(b?.taxLabel ?? 'Tax');
  const [tax, setTax] = useState(percentText(b?.taxBp ?? 0));
  const [currency, setCurrency] = useState<Currency>(b?.currency ?? 'CAD');
  const [err, setErr] = useState<string | null>(null);
  if (!b) return <div class="main"><TopBar title={t('rates.title')} back="/settings" /><main class="content"><p>{t('rates.loading')}</p></main></div>;
  const save = async () => {
    const tr: Partial<Record<Trade, number>> = {};
    for (const x of TRADES) { const c = parseMoney(rates[x] ?? ''); if (c && c > 0) tr[x] = c; }
    const mk = parsePercent(markup), tx = parsePercent(tax);
    if (!Object.keys(tr).length || mk === null || tx === null || tx > 3000) return setErr(t('rates.err'));
    try {
      await db.saveRates({ tradeRates: tr, markupBp: mk, taxLabel: taxName.trim() || 'Tax', taxBp: tx, currency });
      span?.end('success');
      go('/settings', true);
    } catch { setErr(t('rates.saveFailed')); }
  };
  return (
    <div class="main">
      <TopBar title={t('rates.title')} back="/settings" />
      <main class="content">
        <div class="cols">
          <section class="card">{TRADES.map((x) => <Field key={x} label={t(`trade.${x}`)} value={rates[x] ?? ''} inputMode="decimal" placeholder="0" onInput={(v) => setRates({ ...rates, [x]: v })} />)}</section>
          <section class="card">
            <Field label={t('setup.markup')} value={markup} onInput={setMarkup} inputMode="decimal" />
            <Field label={t('setup.taxName')} value={taxName} onInput={setTaxName} max={12} />
            <Field label={t('setup.tax')} value={tax} onInput={setTax} inputMode="decimal" />
            <label class="field">{t('setup.currency')}
              <Select value={currency} onChange={(e) => setCurrency((e.target as HTMLSelectElement).value as Currency)}>{CURRENCIES.map((c) => <option key={c} value={c}>{c}</option>)}</Select>
            </label>
            <p class="hint">{t('rates.note')}</p>
            {err ? <p class="err">{err}</p> : null}
            <button class="primary full" onClick={save}>{t('common.save')}</button>
          </section>
        </div>
      </main>
    </div>
  );
}
