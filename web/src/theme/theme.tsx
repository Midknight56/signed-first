// The theme's drawn parts: icons, art, the wide screen width and the signature pen. Colours and sizes are in tokens.css.
// Icons draw in the text colour (currentColor), so a colour change in tokens.css reaches them too.
import type { JSX } from 'preact';
import { ICONS, type IconName } from '../ui/icons.gen';
export type { IconName };

/** The width where the app shows the side bar and two panes. Keep in step with the @media rules in styles.css. */
export const WIDE = '(min-width: 900px)';

/** Signature pen width: a share of the box width, never thinner than min (canvas pixels). */
export const SIGN_STROKE = { min: 2, perWidth: 4 / 1000 };

/** Material Symbols Sharp 500 (Apache 2.0), path data from ui/icons.gen.ts (hybrid-kit tools/icons.mjs, shared/tables/icons.json).
    Drawn in the text colour; `fill` takes the filled cut (the active tab). Size: --icon in tokens.css. */
export function Icon(p: { name: IconName; fill?: boolean; class?: string }) {
  const d = (p.fill && ICONS[`${p.name}-fill` as keyof typeof ICONS]) || ICONS[p.name];
  return (
    <svg class={p.class ? `icon ${p.class}` : 'icon'} viewBox="0 -960 960 960" aria-hidden="true" focusable="false" data-icon={p.name}>
      <path d={d} fill="currentColor" />
    </svg>
  );
}

/** The tab icons, in tab order. */
export const NAV_ICON: Record<string, IconName> = { home: 'home', book: 'menu_book', ledger: 'receipt_long', settings: 'settings' };

/** The sync chip's icon: no signal, waiting, saved. */
export const SYNC_ICON: Record<'offline' | 'waiting' | 'saved', IconName> = { offline: 'wifi_off', waiting: 'hourglass_empty', saved: 'check' };

export function EmptyArt() {
  return (
    <svg viewBox="0 0 120 90" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
      <rect x="18" y="8" width="84" height="74" rx="3" />
      <path d="M18 44h84" stroke-dasharray="3 5" />
      <path d="M30 22h50M30 30h36M30 58h50M30 66h30" opacity="0.6" />
    </svg>
  );
}

export const TOUR_ART = [
  <svg viewBox="0 0 160 120" fill="none" stroke="currentColor" stroke-width="3" aria-hidden="true"><rect x="58" y="14" width="44" height="84" rx="6" /><path d="M66 32h28M66 42h20M66 52h24" /><path d="M20 108h120" stroke-dasharray="6 6" /></svg>,
  <svg viewBox="0 0 160 120" fill="none" stroke="currentColor" stroke-width="3" aria-hidden="true"><rect x="20" y="30" width="120" height="60" rx="4" /><path d="M34 74c12-22 20 8 30-10s14 16 26 2 12-6 18-4" /><path d="M34 80h92" stroke-dasharray="4 5" /></svg>,
  <svg viewBox="0 0 160 120" fill="none" stroke="currentColor" stroke-width="3" aria-hidden="true"><rect x="58" y="14" width="44" height="84" rx="6" /><path d="M68 62v10M78 54v18M88 46v26M64 44l32 32" /></svg>,
];
