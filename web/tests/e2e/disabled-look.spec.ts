import { test, expect, type Page } from '@playwright/test';
import { readyWorkspace } from './helpers';

// Lead's design rule, 18 Nov: a disabled button is never grey. It shows the primary colour at lower strength on the
// paper colour, its words at 4.5 to 1 or more, no see through fade, and a reason line under it says why it is off.

async function disabledLooks(page: Page) {
  return page.evaluate(() => {
    const ctx = document.createElement('canvas').getContext('2d')!;
    const rgb = (c: string) => { ctx.clearRect(0, 0, 1, 1); ctx.fillStyle = '#000'; ctx.fillStyle = c; ctx.fillRect(0, 0, 1, 1); const d = ctx.getImageData(0, 0, 1, 1).data; return [d[0]!, d[1]!, d[2]!, d[3]!]; };
    const lum = (c: number[]) => { const f = (v: number) => { const s = v / 255; return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c[0]!) + 0.7152 * f(c[1]!) + 0.0722 * f(c[2]!); };
    const behind = (el: Element | null): number[] => { while (el) { const c = rgb(getComputedStyle(el).backgroundColor); if (c[3]! > 0) return c; el = el.parentElement; } return [255, 255, 255, 255]; };
    return [...document.querySelectorAll('button:disabled')].filter((b) => (b as HTMLElement).offsetParent !== null).map((b) => {
      const st = getComputedStyle(b);
      const fg = rgb(st.color); const bg = behind(b);
      const hi = Math.max(lum(fg), lum(bg)); const lo = Math.min(lum(fg), lum(bg));
      const sat = Math.max(bg[0]!, bg[1]!, bg[2]!) - Math.min(bg[0]!, bg[1]!, bg[2]!);
      const next = b.nextElementSibling ?? b.parentElement?.nextElementSibling ?? null;
      return { text: (b.textContent ?? '').trim(), ratio: Math.round(((hi + 0.05) / (lo + 0.05)) * 100) / 100, opacity: Number(st.opacity), sat,
        reason: !!next && next.classList.contains('why') && (next.textContent ?? '').trim().length > 0 };
    });
  });
}

test('a disabled Draft the extra is not grey, reads at 4.5 to 1 and says why', async ({ page }) => {
  await readyWorkspace(page);
  await page.getByText('Whitfield basement').first().click();
  await page.getByRole('button', { name: 'New extra' }).first().click();
  const looks = await disabledLooks(page);
  const d = looks.find((l) => l.text === 'Draft the extra');
  expect(d, JSON.stringify(looks)).toBeTruthy();
  expect(d!.opacity).toBe(1);
  expect(d!.ratio).toBeGreaterThanOrEqual(4.5);
  expect(d!.sat, 'the fill carries the primary colour, not a grey').toBeGreaterThanOrEqual(12);
  expect(d!.reason, 'a reason line sits under it').toBe(true);
});
