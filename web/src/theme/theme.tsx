// The theme's drawn parts: icons, art, the wide screen width and the signature pen. Colours and sizes are in tokens.css.
// Icons draw in the text colour (currentColor), so a colour change in tokens.css reaches them too.
import type { JSX } from 'preact';

/** The width where the app shows the side bar and two panes. Keep in step with the @media rules in styles.css. */
export const WIDE = '(min-width: 900px)';

/** Signature pen width: a share of the box width, never thinner than min (canvas pixels). */
export const SIGN_STROKE = { min: 2, perWidth: 4 / 1000 };

const NAV: Record<string, JSX.Element> = {
  home: <path d="M3 11 12 4l9 7v9h-6v-6H9v6H3z" />,
  book: <path d="M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h11" />,
  ledger: <path d="M4 5h16M4 10h16M4 15h16M4 20h10" />,
  settings: <path d="M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M5 19l2-2M17 7l2-2" />,
};

export function NavIcon(p: { name: string }) {
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true">{NAV[p.name]}</svg>;
}

/** The sync chip's glyph: no signal, waiting, saved. */
export const SYNC_GLYPH = { offline: '⊘', waiting: '◷', saved: '✓' };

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
