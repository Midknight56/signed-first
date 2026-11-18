import { expect, type Page } from '@playwright/test';

/** Fresh app with the test model. Options go in the query: device=available|downloadable|unavailable, cloud=0|1. */
export async function open(page: Page, query = 'device=available') {
  await page.goto(`/?fake=1&${query}`);
}

/** Phone: Skip. At 900 px and wider: the one Set up button (spec 3.1). */
export async function leaveTour(page: Page) {
  await page.getByRole('button', { name: /^(Skip|Set up)$/ }).first().click();
}

export async function readyWorkspace(page: Page, query?: string) {
  await open(page, query);
  await leaveTour(page);
  await page.getByRole('button', { name: 'Use a ready workspace' }).click();
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByText('Whitfield basement').first()).toBeVisible();
}

/** Draws a long zig zag in the signature box. */
export async function drawSignature(page: Page) {
  const box = page.getByLabel('Signature box. Draw your signature.');
  await box.scrollIntoViewIfNeeded();
  const b = (await box.boundingBox())!;
  await page.mouse.move(b.x + 20, b.y + b.height * 0.7);
  await page.mouse.down();
  for (let i = 1; i <= 12; i++) {
    await page.mouse.move(b.x + 20 + i * ((b.width - 40) / 12), b.y + (i % 2 ? b.height * 0.3 : b.height * 0.7), { steps: 3 });
  }
  await page.mouse.up();
}

export async function draft(page: Page, ask: string) {
  await page.getByRole('button', { name: 'New extra' }).first().click();
  await page.getByPlaceholder('What did the client ask for?').fill(ask);
  await page.getByRole('button', { name: 'Draft the extra' }).click();
}

/** Every visible control: 48 by 48 or more, 16 from the edge, no overlap with a neighbour (spec 3.0). */
export async function fitProblems(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const out: string[] = [];
    const vw = document.documentElement.clientWidth;
    const els = [...document.querySelectorAll<HTMLElement>('button, a[href], input, select, textarea, [role="button"], [role="tab"], [role="switch"]')]
      .filter((e) => {
        const r = e.getBoundingClientRect();
        const s = getComputedStyle(e);
        return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && !e.closest('[data-fit-skip]');
      });
    const name = (e: HTMLElement) => (e.getAttribute('aria-label') || e.textContent || e.getAttribute('placeholder') || e.tagName).trim().slice(0, 40);
    const rects = els.map((e) => ({ e, r: e.getBoundingClientRect() }));
    for (const { e, r } of rects) {
      const checkbox = e instanceof HTMLInputElement && (e.type === 'checkbox' || e.type === 'radio');
      if (!checkbox && (r.height < 47.5 || r.width < 47.5)) out.push(`${name(e)}: ${Math.round(r.width)}x${Math.round(r.height)} is under 48`);
      if (r.left < 15.5 || r.right > vw - 15.5) out.push(`${name(e)}: ${Math.round(r.left)} to ${Math.round(r.right)} is within 16 of the edge`);
      if (e.scrollWidth > e.clientWidth + 1 && !(e instanceof HTMLInputElement) && !(e instanceof HTMLTextAreaElement)) out.push(`${name(e)}: text overflows`);
    }
    for (let i = 0; i < rects.length; i++) {
      for (let j = i + 1; j < rects.length; j++) {
        const a = rects[i]!, b = rects[j]!;
        if (a.e.contains(b.e) || b.e.contains(a.e)) continue;
        if (a.e.closest('label') && a.e.closest('label') === b.e.closest('label')) continue;
        const ox = Math.min(a.r.right, b.r.right) - Math.max(a.r.left, b.r.left);
        const oy = Math.min(a.r.bottom, b.r.bottom) - Math.max(a.r.top, b.r.top);
        if (ox > 0.5 && oy > 0.5) out.push(`${name(a.e)} overlaps ${name(b.e)}`);
      }
    }
    return out;
  });
}

/** Spec 4.9: no event was refused, and every start has exactly one end (screens still open are left out). */
export async function expectEventsClosed(page: Page, stillOpen: string[] = []) {
  const ev = await page.evaluate(() => (globalThis as unknown as { __testEvents: () => { names: string[]; refused: number } }).__testEvents());
  expect(ev.refused).toBe(0);
  const open = new Map<string, number>();
  for (const n of ev.names) {
    const m = /^(.*)_(start|done)$/.exec(n);
    if (!m || m[1] === 'delete_data') continue;
    open.set(m[1]!, (open.get(m[1]!) ?? 0) + (m[2] === 'start' ? 1 : -1));
  }
  const bad = [...open.entries()].filter(([k, v]) => v !== 0 && !stillOpen.includes(k));
  expect(bad, ev.names.join(' ')).toEqual([]);
  return ev.names;
}
