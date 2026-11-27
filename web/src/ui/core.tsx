// Shared screen parts: words, routes, sheets, chips and the top bar.
import { signal, type Signal } from '@preact/signals';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import type { ComponentChildren, JSX, SelectHTMLAttributes } from 'preact';
import strings from '../../../shared/strings/en.json';
import type { World } from '../app/world';
import type { Ai } from '../app/ai';
import type { RunMeta } from '../app/db';
import { afterCommas, fmtHours } from '../domain/format';
import { fill } from '../domain/sentences';
import { syncLabel } from './syncLabel';
import { fitWord } from './fit';
import { Icon, NAV_ICON, EmptyArt, SYNC_ICON, type IconName } from '../theme/theme';
import { begin, type Span } from '../app/track';

const S = strings as Record<string, string>;

/** The exact words from shared/strings/en.json, with {placeholders} filled. */
export function t(key: string, vars: Record<string, string | number> = {}): string {
  const s = S[key];
  if (s === undefined) throw new Error(`no string ${key}`);
  return fill(s, vars);
}

export function callFailureWords(failure?: string | null, rejected?: string | null): string {
  const key = 'ledger.failure.' + (failure ?? (rejected ? 'bad_output' : 'other'));
  return t(Object.hasOwn(S, key) ? key : 'ledger.failure.other');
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
// The control that opened the first sheet. It is kept here, before the page behind goes inert (inert takes focus
// off it), and focus goes back to it when the last sheet closes.
let opener: Element | null = null;
export function openSheet<T = unknown>(render: SheetRender): Promise<T | undefined> {
  // A sheet that opens from a button in another sheet (a menu, then Void) keeps the first opener.
  const at = document.activeElement;
  // The page body is no opener (a press that turned its own button off): then focus goes to the screen heading.
  if (!sheet.value && !at?.closest('.sheet')) opener = at === document.body ? null : at;
  return new Promise((resolve) => {
    // A sheet that replaces an open one answers that one with nothing, so whoever waits on it goes on (it hung).
    const old = sheet.value;
    sheet.value = { render, resolve: resolve as (v: unknown) => void };
    old?.resolve(undefined);
  });
}

let asks: Promise<unknown> = Promise.resolve();
/** Asks the app makes by itself (What goes up, the age question) go one at a time: the next shows when this one is answered. */
export function queueSheet<T = unknown>(render: SheetRender): Promise<T | undefined> {
  const run = asks.then(() => openSheet<T>(render));
  asks = run.catch(() => undefined);
  return run;
}
export function closeSheet(v?: unknown): void {
  const s = sheet.value;
  sheet.value = null;
  s?.resolve(v);
}
export function confirmSheet(text: string, yes: string, no: string, danger = false, queued = false): Promise<boolean> {
  return (queued ? queueSheet<boolean> : openSheet<boolean>)((close) => (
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
  const wasOpen = useRef(false);
  useEffect(() => {
    const closing = wasOpen.current && !s;
    wasOpen.current = !!s;
    if (s) {
      // The first control takes the focus when it shows as the sheet opens. A long sheet keeps its top instead and takes
      // the focus itself, so the title and the words are read before the controls under them.
      const box = ref.current;
      const first = box?.querySelector<HTMLElement>('button, input, textarea, select, [tabindex]');
      if (box && first && first.getBoundingClientRect().bottom <= Math.min(window.innerHeight, box.getBoundingClientRect().bottom)) first.focus();
      else box?.focus({ preventScroll: true });
    } else if (!closing) {
      // No sheet was open: nothing to give focus back.
    } else if (opener instanceof HTMLElement && opener.isConnected) {
      opener.focus();
    } else {
      // The opener is gone (the press moved to a new screen): focus goes to that screen's heading, not the page.
      const h = document.querySelector<HTMLElement>('.shellbody h1, .shellbody h2');
      if (h) { h.tabIndex = -1; h.focus(); }
    }
  }, [s]);
  // The sheet's title keeps every word whole.
  useEffect(() => {
    const el = s ? ref.current?.querySelector<HTMLElement>('#sheet-title') : null;
    return el ? fitWord(el) : undefined;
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

/** The short message on screen. */
export function Toast({ text }: { text: string }) {
  // A message belongs to the screen it speaks on: another screen takes it away, so it never sits over that screen's
  // controls. A message made on the way to a screen is first drawn there, so it stays.
  useEffect(() => {
    const screen = () => location.hash.split('?')[0];
    const shownOn = screen();
    const check = () => { if (screen() !== shownOn) toast.value = null; };
    window.addEventListener('hashchange', check);
    return () => window.removeEventListener('hashchange', check);
  }, [text]);
  // On a phone it sits above whatever is pinned at the bottom (the tabs, a next step), never on it.
  const box = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const bars = '.nav, .bottombar, .dock, .signdock';
    const place = () => {
      const el = box.current;
      if (!el) return;
      el.style.removeProperty('--toast-bottom');
      const tops = [...document.querySelectorAll(bars)]
        .filter((bar) => ['fixed', 'sticky'].includes(getComputedStyle(bar).position))
        .map((bar) => bar.getBoundingClientRect())
        .filter((r) => r.height > 0 && r.top < window.innerHeight && r.bottom > window.innerHeight / 2)
        .map((r) => r.top);
      // A variable, not the bottom itself: on a wide screen, and above an open sheet, styles.css still puts it at the top.
      if (tops.length) el.style.setProperty('--toast-bottom', `${Math.ceil(window.innerHeight - Math.min(...tops)) + 8}px`);
    };
    place();
    const next = requestAnimationFrame(place);
    // A bar that grows (the phone's text size) moves the message with it.
    const grown = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(place);
    document.querySelectorAll(bars).forEach((bar) => grown?.observe(bar));
    window.addEventListener('resize', place);
    window.addEventListener('scroll', place, { passive: true });
    return () => { cancelAnimationFrame(next); grown?.disconnect(); window.removeEventListener('resize', place); window.removeEventListener('scroll', place); };
  });
  return <div class="toast" role="status" ref={box}>{text}</div>;
}

// ---------- chips ----------
export function SyncChip() {
  const w = app.w;
  const waiting = waitingCount.value;
  const label = syncLabel(w.online.value, waiting);
  const state = !w.online.value ? 'offline' : waiting > 0 ? 'waiting' : 'saved';
  // A 44 high hit area; the visible pill inside it is smaller (the board's header chip).
  return (
    <a class="chiphit" href="#/wgu" aria-label={label} data-sync={state}>
      <span class={`chip headchip ${state}`}><Icon name={SYNC_ICON[state]} class="lead" />{label}</span>
    </a>
  );
}
export const waitingCount = signal(0);
/** The offline shell's state (web/kit/serviceWorker.ts) and its Update tap. */
export const swState = signal<{ noShell: boolean; updateReady: boolean }>({ noShell: false, updateReady: false });
export const swApply = { run: () => undefined as void };

export type ChipKind = 'device' | 'cloud' | 'app' | 'typed' | 'unknown';

/** The chip words; unknown (no side reported, R40) is never said as cloud or device. */
export function chipLabel(kind: ChipKind): string {
  return kind === 'device' ? t('chip.onDevice') : kind === 'cloud' ? t('chip.inCloud') : kind === 'typed' ? t('chip.typed') : kind === 'unknown' ? t('chip.unknown') : t('chip.byApp');
}
export function SourceChip(p: { kind: ChipKind; meta?: RunMeta | undefined }) {
  const label = chipLabel(p.kind);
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
      {p.kind === 'cloud' ? <Icon name="cloud" /> : p.kind === 'device' ? <Icon name="mobile" /> : null}
      {label}
    </button>
  );
}

export function sourceKind(s?: string): ChipKind {
  if (s === 'ON_DEVICE' || s === 'device') return 'device';
  if (s === 'IN_CLOUD' || s === 'cloud') return 'cloud';
  if (s === 'TYPED') return 'typed';
  if (s === 'UNKNOWN') return 'unknown';
  return 'app';
}

/** A big amount that may break after a thousands comma, never inside a group of digits (R-44). */
export function Breaks(p: { text: string }) {
  return <>{afterCommas(p.text).map((part, i) => (i ? [<wbr key={`w${i}`} />, part] : part))}</>;
}

// ---------- layout ----------
/** The header in two rows: Back (or a lead line, such as the business name on Home) with the status chips, then the
    large title. Row 1 stays at the top while the page scrolls; the title scrolls with the page. */
export function TopBar(p: { title: string; back?: string | (() => void); right?: ComponentChildren; noSync?: boolean; lead?: string | undefined; kicker?: string }) {
  const title = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    const el = title.current;
    if (!el) return;
    const stop = fitWord(el);
    return () => { stop(); el.style.removeProperty('font-size'); };
  }, [p.title]);
  // The business name that leads the header fits too. It keeps every word and wraps at spaces, never cut short.
  const lead = useRef<HTMLSpanElement>(null);
  useEffect(() => {
    const el = lead.current;
    if (!el) return;
    const stop = fitWord(el);
    return () => { stop(); el.style.removeProperty('font-size'); };
  }, [p.lead, !!p.back]);
  return (
    <>
      <header class="topbar">
        {p.back ? (
          <button class="back" aria-label={t('common.back')} onClick={() => (typeof p.back === 'function' ? p.back() : go(p.back!))}>
            <Icon name="arrow_back" />{t('common.back')}
          </button>
        ) : p.lead ? <span class="lead muted small" ref={lead}>{p.lead}</span> : <span class="lead" />}
        <div class="headchips">{p.right}{p.noSync ? null : <SyncChip />}</div>
      </header>
      {p.kicker ? <p class="kicker muted small">{p.kicker}</p> : null}
      <h1 class="pagetitle" ref={title}>{p.title}</h1>
    </>
  );
}

/** Keeps the page clear of a bar fixed at the bottom: writes its measured height to a token (0 when it is not fixed). */
export function useBarHeight<T extends HTMLElement>(token: string, none: string) {
  const ref = useRef<T>(null);
  useEffect(() => {
    const el = ref.current;
    const root = document.documentElement;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const put = () => {
      // A bar taller than a third of the screen (large text on a small phone) goes back into the page, at its end.
      el.classList.toggle('loose', false);
      if (getComputedStyle(el).position === 'fixed' && el.offsetHeight > innerHeight / 3) el.classList.add('loose');
      const cs = getComputedStyle(el);
      if (cs.display === 'none' || cs.position !== 'fixed') root.style.setProperty(token, `var(${none})`);
      else root.style.setProperty(token, `${el.offsetHeight}px`);
    };
    const ro = new ResizeObserver(put);
    ro.observe(el);
    addEventListener('resize', put);
    put();
    return () => { ro.disconnect(); removeEventListener('resize', put); root.style.removeProperty(token); };
  }, []);
  return ref;
}

/** A task screen's next step, pinned at the bottom (the tab bar is hidden there). */
export function BottomBar(p: { children: ComponentChildren }) {
  const ref = useBarHeight<HTMLDivElement>('--act-h', '--nav-h-none');
  return <div class="bottombar" ref={ref} data-bottom-action>{p.children}</div>;
}

/** An icon from the theme, for screens. */
export function Ic(p: { name: IconName; fill?: boolean }) {
  return <Icon name={p.name} {...(p.fill ? { fill: true } : {})} />;
}

export function Nav() {
  const top = parts()[0] ?? '';
  const items: Array<[string, string, string]> = [
    ['home', '/home', t('nav.home')],
    ['book', '/book', t('nav.priceBook')],
    ['ledger', '/ledger', t('nav.ledger')],
    ['settings', '/settings', t('nav.settings')],
  ];
  const ref = useRef<HTMLElement>(null);
  // The page keeps room under the bar for its real height (R-44: large text wraps it to two rows; on a short screen it sits at the page end).
  useEffect(() => {
    const el = ref.current;
    const root = document.documentElement;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const put = () => {
      const cs = getComputedStyle(el);
      if (cs.display === 'none' || cs.position === 'static') root.style.setProperty('--nav-h', 'var(--nav-h-none)');
      else if (cs.position === 'fixed') root.style.setProperty('--nav-h', `${el.offsetHeight}px`);
      else root.style.removeProperty('--nav-h');
    };
    const ro = new ResizeObserver(put);
    ro.observe(el);
    put();
    return () => { ro.disconnect(); root.style.removeProperty('--nav-h'); };
  }, []);
  const current = (k: string) => (k === 'home' ? ['home', 'job', 'ask', 'card', 'extra', 'line', 'signed'].includes(top) : k === 'book' ? top === 'book' : k === 'ledger' ? top === 'ledger' : !['home', 'job', 'ask', 'card', 'extra', 'line', 'signed', 'book', 'ledger'].includes(top));
  return (
    <nav class="nav" aria-label="Main" ref={ref}>
      {items.map(([k, href, label]) => (
        <a href={`#${href}`} aria-current={current(k) ? 'page' : undefined} key={k}>
          <Icon name={NAV_ICON[k]!} {...(current(k) ? { fill: true } : {})} />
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

/** The chosen words of the drop down beside it, shown in full under it when its box is too narrow for them (a native
 *  list never wraps). Hidden while they fit. */
function WholeChoice() {
  const own = useRef<HTMLSpanElement>(null);
  const [cut, setCut] = useState('');
  const select = () => own.current?.parentElement?.querySelector('select') ?? null;
  const fit = () => {
    const el = select();
    const ctx = el && document.createElement('canvas').getContext('2d');
    if (!el || !ctx) return;
    const cs = getComputedStyle(el);
    const words = el.selectedOptions[0]?.text.trim() ?? '';
    ctx.font = `${cs.fontWeight} ${cs.fontSize} ${cs.fontFamily}`;
    const room = el.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
    setCut(room > 0 && ctx.measureText(words).width > room + 1 ? words : '');
  };
  // After every draw (the choice or its list may have changed), and whenever the box or the text size changes.
  useLayoutEffect(fit);
  useEffect(() => {
    const el = select();
    if (!el) return;
    const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fit);
    ro?.observe(el);
    el.addEventListener('change', fit);
    window.addEventListener('resize', fit);
    void document.fonts?.ready.then(fit);
    return () => { ro?.disconnect(); el.removeEventListener('change', fit); window.removeEventListener('resize', fit); };
  }, []);
  return <span ref={own} class="select-whole" aria-hidden="true" hidden={!cut} {...(cut ? { 'data-select-whole': true } : {})}>{cut}</span>;
}

/** A select with the kit's down arrow in place of the browser's; it takes every attribute a select takes. A choice too
 *  long for the box shows in full under it, at the person's own text size. */
export function Select({ children, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <span class="select-wrap">
      <select {...props}>{children}</select>
      <Icon name="keyboard_arrow_down" />
      <WholeChoice />
    </span>
  );
}

export function Stepper(p: { label: string; value: number; min: number; max: number; onChange: (n: number) => void }) {
  return (
    <div class="row between">
      <span class="mid" id={`st-${p.label}`}>{p.label}</span>
      <div class="stepper" role="group" aria-labelledby={`st-${p.label}`}>
        <button class="iconbtn" aria-label={`${p.label} -1`} disabled={p.value <= p.min} onClick={() => p.onChange(p.value - 1)}><Icon name="remove" /></button>
        <output aria-live="polite">{p.value}</output>
        <button class="iconbtn" aria-label={`${p.label} +1`} disabled={p.value >= p.max} onClick={() => p.onChange(p.value + 1)}><Icon name="add" /></button>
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
      <EmptyArt />
      <p class="muted">{p.text}</p>
      {p.children}
    </div>
  );
}

/** Logs `{name}_start` when the screen opens and ends it as cancelled when the screen closes first (spec 4.9). */
export function useSpan(name: string, on = true): Span | null {
  const ref = useRef<Span | null | undefined>(undefined);
  if (ref.current === undefined) ref.current = on ? begin(app.w.telemetry, name) : null;
  useEffect(() => () => ref.current?.end('cancelled'), []);
  return ref.current;
}

/** Logs a view event once when the screen opens. */
export function useView(name: string, params?: Record<string, string | number>): void {
  useEffect(() => { app.w.telemetry.log(name, params); }, []);
}

export function ReadModelNotice() {
  const { gateState, gate, online } = app.w;
  const state = gateState.value;
  if (state.kind === 'available') return null;
  if (state.kind === 'error' && state.reason === 'check_failed') return <div class="stack tight">
    <p class="why" role="status">{t('gate.check_failed')}</p>
    <button onClick={() => void gate.refresh()}>{t('common.tryAgain')}</button>
  </div>;
  const key = state.kind === 'downloadable' ? 'gate.canDownload.web'
    : state.kind === 'downloading' ? 'gate.readDownloading'
      : state.kind === 'error' ? 'gate.failed' : 'gate.readMissing';
  return <div class="stack tight">
    <p class="why" role="status">{t(key)}</p>
    {(state.kind === 'downloadable' || state.kind === 'error') && <>
      <button disabled={!online.value} onClick={() => void gate.get()}>
        {t(state.kind === 'error' ? 'common.tryAgain' : 'gate.download')}
      </button>
      {!online.value && <p class="why">{t('gate.noSignal')}</p>}
    </>}
  </div>;
}
