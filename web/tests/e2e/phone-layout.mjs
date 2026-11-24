// Phone size for the judge walks, and a layout check for each screen.
// A judge often opens the link from the entry form on a phone: 390 x 844, touch, a phone browser name, no built in model.

export const PHONE = {
  viewport: { width: 390, height: 844 },
  deviceScaleFactor: 3,
  isMobile: true,
  hasTouch: true,
  userAgent: 'Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.0.0 Mobile Safari/537.36',
};

/** A phone browser has no built in model (Chrome's Prompt API is for computers), so the page must not see one. */
export async function noBuiltInModel(ctx) {
  await ctx.addInitScript(() => {
    for (const k of ['LanguageModel', 'ai']) {
      try { delete globalThis[k]; } catch { /* not configurable */ }
      try { Object.defineProperty(globalThis, k, { value: undefined, configurable: true }); } catch { /* ignore */ }
    }
  });
}

const GUTTER = 16; // every control 16 px inside the screen
const GAP = 12; // neighbours do not touch

/**
 * Measures what is on screen now. Returns lines like
 *   'page scrolls sideways: 412 px wide'
 *   'cut text: "Make the send file" (needs 240 px, has 200)'
 *   'past the edge: "Export" right 402 > 390'
 *   'inside the 16 px gutter: "Next" left 8'
 *   'overlap: "Yes" and "No"'
 */
export async function measure(page) {
  return page.evaluate(({ GUTTER, GAP }) => {
    const out = [];
    const doc = document.documentElement;
    // On a phone innerWidth grows with content that is too wide; clientWidth stays the screen width.
    const W = doc.clientWidth;
    const H = doc.clientHeight;
    if (doc.scrollWidth > W + 1) out.push(`page scrolls sideways: ${doc.scrollWidth} px wide`);
    const seen = (el) => {
      const s = getComputedStyle(el);
      if (s.visibility === 'hidden' || s.display === 'none' || Number(s.opacity) === 0) return false;
      const r = el.getBoundingClientRect();
      return r.width > 2 && r.height > 2;
    };
    const name = (el) => (el.innerText || el.getAttribute('aria-label') || el.value || '').trim().replace(/\s+/g, ' ').slice(0, 40);
    // Only what can be seen in the screen's height band of the page at this scroll (fixed or in the flow).
    const ctl = [...document.querySelectorAll('button, a[href], [role="button"], [role="tab"], input:not([type="hidden"]), select, textarea')]
      .filter(seen)
      .filter((el) => !el.closest('[aria-hidden="true"], [inert]'));
    const boxes = [];
    for (const el of ctl) {
      const r = el.getBoundingClientRect();
      const n = name(el) || el.tagName.toLowerCase();
      if (r.right > W + 0.5) out.push(`past the edge: "${n}" right ${Math.round(r.right)} > ${W}`);
      else if (r.left < -0.5) out.push(`past the edge: "${n}" left ${Math.round(r.left)}`);
      else if (r.left < GUTTER - 0.5 || W - r.right < GUTTER - 0.5) out.push(`inside the 16 px gutter: "${n}" left ${Math.round(r.left)}, right gap ${Math.round(W - r.right)}`);
      const tag = el.tagName;
      if (tag !== 'INPUT' && tag !== 'TEXTAREA' && tag !== 'SELECT') {
        if (el.scrollWidth > el.clientWidth + 1) out.push(`cut text: "${n}" (needs ${el.scrollWidth} px, has ${el.clientWidth})`);
        else if (el.scrollHeight > el.clientHeight + 2 && getComputedStyle(el).overflowY !== 'visible') out.push(`cut text: "${n}" (needs ${el.scrollHeight} px high, has ${el.clientHeight})`);
        for (const c of el.querySelectorAll('*')) {
          if (c.children.length === 0 && seen(c) && c.scrollWidth > c.clientWidth + 1 && getComputedStyle(c).overflow !== 'visible') { out.push(`cut text: "${name(c)}" inside "${n}"`); break; }
        }
      }
      if (r.bottom > 0 && r.top < H) boxes.push({ n, r, el });
    }
    const pinned = (el) => { for (let e = el; e; e = e.parentElement) { const p = getComputedStyle(e).position; if (p === 'fixed' || p === 'sticky') return true; } return false; };
    for (const b of boxes) b.pinned = pinned(b.el);
    // Content scrolls under fixed or sticky bars. A control is a fault only when no scroll position shows all of it
    // between the top bars and the bottom bars. Bars taller than half the screen are boxes or sheets, not bars.
    // Fixed bars sit in the layout viewport (innerHeight), which grows when content is too wide.
    const VH = window.innerHeight;
    let top = 0;
    let bottom = 0;
    for (const e of document.querySelectorAll('body *')) {
      const p = getComputedStyle(e).position;
      if ((p !== 'fixed' && p !== 'sticky') || !seen(e) || (e.parentElement && pinned(e.parentElement))) continue;
      if (e.closest('[role="status"], [role="alert"], [aria-live]')) continue; // a toast goes away by itself; it is not a bar
      const r = e.getBoundingClientRect();
      if (r.height > VH / 2 || r.width < W / 2) continue;
      if (r.top < VH / 2) top = Math.max(top, r.bottom); else bottom = Math.max(bottom, VH - r.top);
    }
    const max = Math.max(0, doc.scrollHeight - VH);
    for (const c of ctl) {
      if (pinned(c)) continue;
      const r = c.getBoundingClientRect();
      const y = r.top + window.scrollY;
      const lo = Math.max(0, y + r.height - (VH - bottom));
      const hi = Math.min(max, y - top);
      // In full view now and on top at its centre: nothing covers it, whatever the bar guess says.
      const free = r.top >= 0 && r.bottom <= VH && (() => { const h = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2); return h && (h === c || c.contains(h)); })();
      if (lo > hi + 1 && !free) out.push(`never fully in view between the bars: "${name(c) || c.tagName.toLowerCase()}" (top bar ${Math.round(top)} px, bottom bar ${Math.round(bottom)} px)`);
    }
    for (let i = 0; i < boxes.length; i++) {
      for (let j = i + 1; j < boxes.length; j++) {
        const a = boxes[i];
        const b = boxes[j];
        if (a.el.contains(b.el) || b.el.contains(a.el)) continue;
        if (a.pinned !== b.pinned) continue;
        const x = Math.min(a.r.right, b.r.right) - Math.max(a.r.left, b.r.left);
        const y = Math.min(a.r.bottom, b.r.bottom) - Math.max(a.r.top, b.r.top);
        if (x > 1 && y > 1) out.push(`overlap: "${a.n}" and "${b.n}"`);
        else if (x > 1 && y > -GAP + 0.5 && y <= 1 && (a.el.parentElement === b.el.parentElement)) out.push(`closer than 12 px: "${a.n}" and "${b.n}" (${Math.round(-y)} px)`);
        else if (y > 1 && x > -GAP + 0.5 && x <= 1 && (a.el.parentElement === b.el.parentElement)) out.push(`closer than 12 px: "${a.n}" and "${b.n}" (${Math.round(-x)} px)`);
      }
    }
    return [...new Set(out)];
  }, { GUTTER, GAP });
}

/**
 * Covered buttons, at any screen size: each enabled control is scrolled into view, and the element at its centre
 * must be that control (or inside it, or its own label). Every scroll is put back after. Returns lines like
 *   'covered: "Send" by "div.sheet-backdrop"'
 * and the number of controls it checked as `.checked`, so a run that checked nothing shows as 0, not as a pass.
 */
export async function covered(page) {
  return page.evaluate(() => {
    const out = [];
    const seen = (el) => {
      const s = getComputedStyle(el);
      if (s.visibility === 'hidden' || s.display === 'none' || Number(s.opacity) === 0) return false;
      const r = el.getBoundingClientRect();
      return r.width > 2 && r.height > 2;
    };
    const name = (el) => (el.innerText || el.getAttribute('aria-label') || el.value || '').trim().replace(/\s+/g, ' ').slice(0, 40);
    const tag = (el) => name(el) || `${el.tagName.toLowerCase()}${el.id ? '#' + el.id : ''}${typeof el.className === 'string' && el.className.trim() ? '.' + el.className.trim().split(/\s+/)[0] : ''}`;
    const ctl = [...document.querySelectorAll('button, a[href], [role="button"], [role="tab"], input:not([type="hidden"]), select, textarea')]
      .filter(seen)
      .filter((el) => !el.disabled && el.getAttribute('aria-disabled') !== 'true')
      .filter((el) => !el.closest('[aria-hidden="true"], [inert]'));
    const scrolled = [document.scrollingElement, ...document.querySelectorAll('body *')]
      .filter((e) => e && (e.scrollTop || e.scrollLeft || e.scrollHeight > e.clientHeight + 1))
      .map((e) => [e, e.scrollTop, e.scrollLeft]);
    const W = window.innerWidth;
    const H = window.innerHeight;
    for (const c of ctl) {
      c.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
      const r = c.getBoundingClientRect();
      const x = Math.min(Math.max(r.left + r.width / 2, 0), W - 1);
      const y = Math.min(Math.max(r.top + r.height / 2, 0), H - 1);
      const hit = document.elementFromPoint(x, y);
      if (!hit || hit === c || c.contains(hit) || hit.contains(c)) continue;
      const label = hit.closest('label');
      if (label && label.contains(c)) continue;
      out.push(`covered: "${tag(c)}" by "${tag(hit)}"`);
    }
    for (const [e, t, l] of scrolled) { e.scrollTop = t; e.scrollLeft = l; }
    return { faults: [...new Set(out)], checked: ctl.length };
  }).then(({ faults, checked }) => Object.assign(faults, { checked }));
}
