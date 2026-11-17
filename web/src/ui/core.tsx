// Shared screen parts: words, routes, sheets, chips and the top bar.
import { signal, type Signal } from '@preact/signals';
import { useEffect, useRef } from 'preact/hooks';
import type { ComponentChildren, JSX } from 'preact';
import strings from '../../../shared/strings/en.json';
import type { World } from '../app/world';
import type { Ai } from '../app/ai';
import type { RunMeta } from '../app/db';
import { fmtHours } from '../domain/format';

const S = strings as Record<string, string>;

/** The exact words from shared/strings/en.json, with {placeholders} filled. */
export function t(key: string, vars: Record<string, string | number> = {}): string {
  const s = S[key];
  if (s === undefined) throw new Error(`no string ${key}`);
  return s.replace(/\{(\w+)\}/g, (_, k: string) => (k in vars ? String(vars[k]) : `{${k}}`));
}

// ---------- app handles (set once at start) ----------
export const app = {} as { w: World; ai: Ai };

// ---------- routes ----------
export const route = signal<string>(location.hash.slice(1) || '/');
addEventListener('hashchange', () => (route.value = location.hash.slice(1) || '/'));
export function go(path: string, replace = false): void {
  if (replace) history.replaceState(null, '', `${location.pathname}${location.search}#${path}`);
  else history.pushState(null, '', `${location.pathname}${location.search}#${path}`);
  route.value = path;
  scrollTo(0, 0);
}
export function parts(): string[] {
  return route.value.split('?')[0]!.split('/').filter(Boolean);
}

// ---------- sheets ----------
type SheetRender = (close: (v?: unknown) => void) => JSX.Element;
export const sheet = signal<{ render: SheetRender; resolve: (v: unknown) => void } | null>(null);
export function openSheet<T = unknown>(render: SheetRender): Promise<T | undefined> {
  return new Promise((resolve) => {
    sheet.value = { render, resolve: resolve as (v: unknown) => void };
  });
}
export function closeSheet(v?: unknown): void {
  const s = sheet.value;
  sheet.value = null;
  s?.resolve(v);
}
export function confirmSheet(text: string, yes: string, no: string, danger = false): Promise<boolean> {
  return openSheet<boolean>((close) => (
    <div class="stack">
      <h2 id="sheet-title">{text}</h2>
      <div class="row end">
        <button onClick={() => close(false)}>{no}</button>
        <button class={danger ? 'primary danger' : 'primary'} onClick={() => close(true)}>{yes}</button>
      </div>
    </div>
  )).then((v) => v === true);
}

export function SheetHost() {
  const s = sheet.value;
  const ref = useRef<HTMLDivElement>(null);
  const back = useRef<Element | null>(null);
  useEffect(() => {
    if (s) {
      back.current = document.activeElement;
      const first = ref.current?.querySelector<HTMLElement>('button, input, textarea, select, [tabindex]');
      (first ?? ref.current)?.focus();
    } else if (back.current instanceof HTMLElement) {
      back.current.focus();
    }
  }, [s]);
  if (!s) return null;
  return (
    <div class="scrim" onClick={(e) => { if (e.target === e.currentTarget) closeSheet(undefined); }} onKeyDown={(e) => { if (e.key === 'Escape') closeSheet(undefined); }}>
      <div class="sheet" role="dialog" aria-modal="true" aria-labelledby="sheet-title" ref={ref} tabIndex={-1}>
        {s.render(closeSheet)}
      </div>
    </div>
  );
}

export const toast = signal<string | null>(null);
export function showToast(text: string, ms = 4000): void {
  toast.value = text;
  setTimeout(() => { if (toast.value === text) toast.value = null; }, ms);
}

// ---------- chips ----------
export function SyncChip() {
  const w = app.w;
  const waiting = waitingCount.value;
  const label = !w.online.value ? t('sync.noSignal') : waiting > 0 ? t('sync.waiting', { n: waiting }) : t('sync.saved');
  const icon = !w.online.value ? '⊘' : waiting > 0 ? '◷' : '✓';
  return (
    <a class="chip btn" href="#/wgu" style="min-height:48px" aria-label={label}>
      <span aria-hidden="true">{icon}</span> {label}
    </a>
  );
}
export const waitingCount = signal(0);

export type ChipKind = 'device' | 'cloud' | 'app' | 'typed';
export function SourceChip(p: { kind: ChipKind; meta?: RunMeta | undefined }) {
  const label = p.kind === 'device' ? t('chip.onDevice') : p.kind === 'cloud' ? t('chip.inCloud') : p.kind === 'typed' ? t('chip.typed') : t('chip.byApp');
  const cls = p.kind === 'device' ? 'chip solid' : p.kind === 'cloud' ? 'chip cloud' : 'chip';
  const open = () =>
    openSheet((close) => (
      <div class="stack">
        <h2 id="sheet-title">{label}</h2>
        <table class="grid">
          <tbody>
            <tr><th>{t('chipSheet.model')}</th><td>{p.meta?.model ?? (p.kind === 'device' ? t('gate.title') : p.kind === 'app' ? t('chip.byApp') : label)}</td></tr>
            <tr><th>{t('chipSheet.time')}</th><td>{p.meta ? `${(p.meta.ms / 1000).toFixed(1)} s` : '0 s'}</td></tr>
            <tr><th>{t('chipSheet.checks')}</th><td>{p.meta?.kept ?? 0}</td></tr>
            <tr><th>{t('chipSheet.dropped')}</th><td>{p.meta?.dropped ?? 0}</td></tr>
          </tbody>
        </table>
        <div class="row end"><button class="primary" onClick={() => close()}>{t('common.ok')}</button></div>
      </div>
    ));
  return (
    <button class={cls} data-testid="source-chip" onClick={open}>
      {p.kind === 'cloud' ? <span aria-hidden="true">☁</span> : null}
      {label}
    </button>
  );
}

export function sourceKind(s?: string): ChipKind {
  if (s === 'ON_DEVICE' || s === 'device') return 'device';
  if (s === 'IN_CLOUD' || s === 'cloud') return 'cloud';
  if (s === 'TYPED') return 'typed';
  return 'app';
}

// ---------- layout ----------
export function TopBar(p: { title: string; back?: string | (() => void); right?: ComponentChildren; noSync?: boolean }) {
  return (
    <header class="topbar">
      <div class="left">
        {p.back ? (
          <button class="text" aria-label={t('common.back')} onClick={() => (typeof p.back === 'function' ? p.back() : go(p.back!))}>
            ‹ {t('common.back')}
          </button>
        ) : null}
        <h1>{p.title}</h1>
      </div>
      <div class="row">{p.right}{p.noSync ? null : <SyncChip />}</div>
    </header>
  );
}

const ICONS: Record<string, JSX.Element> = {
  home: <path d="M3 11 12 4l9 7v9h-6v-6H9v6H3z" />,
  book: <path d="M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h11" />,
  ledger: <path d="M4 5h16M4 10h16M4 15h16M4 20h10" />,
  settings: <path d="M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M5 19l2-2M17 7l2-2" />,
};
export function Nav() {
  const top = parts()[0] ?? '';
  const items: Array<[string, string, string]> = [
    ['home', '/home', t('nav.home')],
    ['book', '/book', t('nav.priceBook')],
    ['ledger', '/ledger', t('nav.ledger')],
    ['settings', '/settings', t('nav.settings')],
  ];
  const current = (k: string) => (k === 'home' ? ['home', 'job', 'ask', 'card', 'extra', 'line', 'signed'].includes(top) : k === 'book' ? top === 'book' : k === 'ledger' ? top === 'ledger' : !['home', 'job', 'ask', 'card', 'extra', 'line', 'signed', 'book', 'ledger'].includes(top));
  return (
    <nav class="nav" aria-label="Main">
      {items.map(([k, href, label]) => (
        <a href={`#${href}`} aria-current={current(k) ? 'page' : undefined} key={k}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true">{ICONS[k]}</svg>
          {label}
        </a>
      ))}
    </nav>
  );
}

export function Field(p: { label: string; value: string; onInput: (v: string) => void; type?: string; max?: number; placeholder?: string; error?: string | null; inputMode?: 'decimal' | 'numeric' | 'text' | 'email' | 'tel'; id?: string }) {
  return (
    <label class="field">
      {p.label}
      <input
        type={(p.type ?? 'text') as 'text'}
        value={p.value}
        maxLength={p.max}
        placeholder={p.placeholder}
        inputMode={p.inputMode}
        aria-invalid={p.error ? 'true' : undefined}
        onInput={(e) => p.onInput((e.target as HTMLInputElement).value)}
      />
      {p.error ? <span class="err">{p.error}</span> : null}
    </label>
  );
}

export function Stepper(p: { label: string; value: number; min: number; max: number; onChange: (n: number) => void }) {
  return (
    <div class="row between">
      <span id={`st-${p.label}`} style="font-weight:500">{p.label}</span>
      <div class="stepper" role="group" aria-labelledby={`st-${p.label}`}>
        <button aria-label={`${p.label} -1`} disabled={p.value <= p.min} onClick={() => p.onChange(p.value - 1)}>-</button>
        <output aria-live="polite">{p.value}</output>
        <button aria-label={`${p.label} +1`} disabled={p.value >= p.max} onClick={() => p.onChange(p.value + 1)}>+</button>
      </div>
    </div>
  );
}

/** Money as typed: "48,500.00" to 4850000 cents; null when not a number. */
export function parseMoney(s: string): number | null {
  const v = s.replace(/[$,\s£€]/g, '').trim();
  if (v === '') return null;
  if (!/^\d{1,7}(\.\d{0,2})?$/.test(v)) return null;
  const [a, b = ''] = v.split('.');
  return Number(a) * 100 + Number((b + '00').slice(0, 2));
}
export function moneyText(cents: number | undefined): string {
  if (cents === undefined) return '';
  return `${Math.floor(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
}
export function percentText(bp: number): string {
  return bp % 100 === 0 ? String(bp / 100) : (bp / 100).toFixed(2).replace(/0+$/, '');
}
export function parsePercent(s: string): number | null {
  const v = s.replace('%', '').trim();
  if (v === '') return 0;
  if (!/^\d{1,3}(\.\d{1,2})?$/.test(v)) return null;
  return Math.round(Number(v) * 100);
}
export { fmtHours };

export function useSignalValue<T>(s: Signal<T>): T {
  return s.value;
}

export function EmptyBook(p: { text: string; children?: ComponentChildren }) {
  return (
    <div class="empty">
      <svg viewBox="0 0 120 90" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
        <rect x="18" y="8" width="84" height="74" rx="3" />
        <path d="M18 44h84" stroke-dasharray="3 5" />
        <path d="M30 22h50M30 30h36M30 58h50M30 66h30" opacity="0.6" />
      </svg>
      <p class="muted">{p.text}</p>
      {p.children}
    </div>
  );
}
