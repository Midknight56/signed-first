// A long preview sheet opens at its top (kit sheet-opens-at-top), and the name in the top bar fits its box at 320 px
// with 200% text (kit topbar-name-fit; here the business name that leads the header).
import { expect, test } from '@playwright/test';

const WORDS = 'add two pot lights in the hall, client supplies fixtures, '.repeat(10).slice(0, 590);

test.beforeEach(({}, info) => { test.skip(info.project.name !== 'phone', 'Phone widths; set here.'); });

for (const width of [320, 390]) {
  test(`the words for the cloud, when long, open at their top at ${width} px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 640 });
    await page.goto('/?fake=1&device=unavailable&seed=ready#/home');
    await page.getByRole('button', { name: 'New extra' }).first().click();
    await page.locator('textarea').first().fill(WORDS);
    await page.getByRole('button', { name: 'Draft the extra' }).first().click();
    await page.locator('.sheet').getByRole('button', { name: 'Yes' }).click();
    const sheet = page.locator('[role=dialog]');
    await expect(sheet.getByRole('button', { name: 'Edit words' })).toBeAttached();
    await page.waitForTimeout(300);
    const where = await sheet.evaluate((el) => {
      const title = el.querySelector('h2')!.getBoundingClientRect();
      const scrolled = [el, ...el.querySelectorAll<HTMLElement>('*')].reduce((n, e) => n + (e as HTMLElement).scrollTop, 0);
      return { titleTop: title.top, titleBottom: title.bottom, innerHeight, scrolled, focus: document.activeElement?.textContent?.trim().slice(0, 20) };
    });
    expect(where.titleTop, JSON.stringify(where)).toBeGreaterThanOrEqual(0);
    expect(where.titleBottom, JSON.stringify(where)).toBeLessThanOrEqual(where.innerHeight);
    expect(where.scrolled, JSON.stringify(where)).toBe(0);
  });
}

test('a long business name in the top bar fits at 320 px and 200% text', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.goto('/?fake=1&seed=ready#/home');
  const name = page.locator('.topbar span.lead');
  await expect(name).toBeVisible();
  await name.evaluate((el) => {
    el.textContent = 'Counterrevolutionaries Renovations';
    const elements = [...document.querySelectorAll('body *')] as HTMLElement[];
    const sizes = elements.map((item) => parseFloat(getComputedStyle(item).fontSize));
    elements.forEach((item, i) => { if (sizes[i]) item.style.setProperty('font-size', `${sizes[i]! * 2}px`, 'important'); });
    window.dispatchEvent(new Event('resize'));
  });
  await page.waitForTimeout(300);
  const m = await name.evaluate((el) => {
    const r = el.getBoundingClientRect();
    // Each word on one line, and nothing drawn past the box.
    const broken: string[] = [];
    const text = el.firstChild as Text;
    for (const w of text.textContent!.matchAll(/\S+/g)) {
      const range = document.createRange();
      range.setStart(text, w.index!);
      range.setEnd(text, w.index! + w[0].length);
      if (new Set([...range.getClientRects()].map((q) => Math.round(q.top))).size > 1) broken.push(w[0]);
    }
    return { right: r.right, edge: innerWidth - 16, scroll: el.scrollWidth, client: el.clientWidth, broken };
  });
  expect(m.right, JSON.stringify(m)).toBeLessThanOrEqual(m.edge + 0.5);
  expect(m.scroll, `past its box: ${JSON.stringify(m)}`).toBeLessThanOrEqual(m.client);
  expect(m.broken, JSON.stringify(m)).toEqual([]);
});
