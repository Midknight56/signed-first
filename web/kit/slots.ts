// Unfilled string slots: a "{language}" that reaches a screen means a string was shown before its value was put in.
// The same rule on every stack: web here and in layout_gate, Android a11y/UnfilledSlots.kt, iPhone
// HybridKitTesting/UnfilledSlots.swift.

/** A slot: a name of letters and underscores in braces. "{a: 1}", "{}" and "{1}" are not slots. */
export const UNFILLED_SLOT = /\{[a-zA-Z_]+\}/g;

/** Each distinct slot in the text, in order. */
export function unfilledSlots(text: string): string[] {
  return [...new Set([...text.matchAll(UNFILLED_SLOT)].map((m) => m[0]))];
}

/** The parts of a rendered screen a person sees or hears: its text, and the labels a screen reader reads. */
interface ScreenLike {
  textContent: string | null;
  querySelectorAll?: (selector: string) => ArrayLike<{ getAttribute(name: string): string | null }>;
}

const LABELS = ['aria-label', 'placeholder', 'title', 'alt', 'value'];

/** Throws when the screen (an element, a document body, or plain text) shows an unfilled slot. Call it on each screen
 *  a screen test renders: `assertNoUnfilledSlots(container, 'S18 copy')`. */
export function assertNoUnfilledSlots(screen: ScreenLike | string, where = 'the screen'): void {
  const parts = typeof screen === 'string' ? [screen] : [screen.textContent ?? ''];
  if (typeof screen !== 'string' && screen.querySelectorAll) {
    for (const el of Array.from(screen.querySelectorAll(LABELS.map((a) => `[${a}]`).join(', ')))) {
      for (const a of LABELS) parts.push(el.getAttribute(a) ?? '');
    }
  }
  const found = unfilledSlots(parts.join('\n'));
  if (found.length) throw new Error(`${where} shows the unfilled slot ${found.map((s) => `"${s}"`).join(', ')}: a string was shown before its value was put in`);
}
