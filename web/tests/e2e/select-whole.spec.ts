// At 200% text the chosen value of a drop down list reads whole. A native list never wraps: at 320 px a usual job ran
// under the arrow. A list too narrow for its value shows the value in full under it, at the person's own text size
// (kit 33a9a79; the text is not shrunk).
import { expect, test, type Page } from '@playwright/test';

test.beforeEach(({}, info) => { test.skip(info.project.name !== 'phone', 'Phone widths; set here.'); });

/** Each element's own text size doubled, as Android's largest text does to px sizes (as reach-320). */
async function largest(page: Page) {
  await page.evaluate(() => {
    const els = [...document.querySelectorAll('body *')] as HTMLElement[];
    const sizes = els.map((el) => parseFloat(getComputedStyle(el).fontSize));
    els.forEach((el, i) => { if (sizes[i]) el.style.setProperty('font-size', `${sizes[i]! * 2}px`, 'important'); });
    window.dispatchEvent(new Event('resize'));
  });
  await page.waitForTimeout(250);
}

/** Each drop down on screen whose chosen words show whole nowhere: not in its box and not under it. */
const unread = (page: Page) => page.locator('select').evaluateAll((all) => (all as HTMLSelectElement[]).flatMap((el) => {
  if (!el.getClientRects().length) return [];
  const words = el.selectedOptions[0]?.text.trim() ?? '';
  const cs = getComputedStyle(el);
  const ctx = document.createElement('canvas').getContext('2d')!;
  ctx.font = `${cs.fontWeight} ${cs.fontSize} ${cs.fontFamily}`;
  const room = el.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
  if (ctx.measureText(words).width <= room + 1) return [];
  const under = el.closest('.select-wrap')?.querySelector('[data-select-whole]') as HTMLElement | null;
  if (under && under.textContent === words && under.getClientRects().length && under.scrollWidth <= under.clientWidth + 1
    && under.getBoundingClientRect().right <= document.documentElement.clientWidth + 1) return [];
  return [`"${words}": ${Math.round(ctx.measureText(words).width)} px in ${Math.round(room)}`];
}));

/** Every arrow stays inside its own list's box when a line under it shows. */
const arrowsOutside = (page: Page) => page.locator('.select-wrap').evaluateAll((all) => all.filter((wrap) => {
  const box = wrap.querySelector('select')!.getBoundingClientRect();
  const arrow = wrap.querySelector('.icon')!.getBoundingClientRect();
  return arrow.top < box.top - 1 || arrow.bottom > box.bottom + 1;
}).length);

async function lineEditor(page: Page, width: number) {
  await page.setViewportSize({ width, height: 700 });
  await page.goto('/?fake=1&seed=ready#/home');
  await page.getByRole('button', { name: 'New extra' }).first().click();
  await page.getByRole('button', { name: 'Add lines by hand' }).click();
  await page.getByRole('button', { name: 'Add a line' }).click();
  await expect(page.getByRole('combobox').first()).toBeVisible();
}

for (const width of [320, 390]) {
  test(`the lists of a line read whole at ${width} px and 200% text`, async ({ page }) => {
    await lineEditor(page, width);
    const job = page.getByLabel('Usual job');
    const longest = await job.evaluate((el) => [...(el as HTMLSelectElement).options].map((o) => o.text).sort((a, b) => b.length - a.length)[0]!);
    await job.selectOption({ label: longest });
    await largest(page);
    expect(await unread(page)).toEqual([]);
    expect(await arrowsOutside(page)).toBe(0);
    await page.locator('.field', { has: job }).evaluate((el) => el.scrollIntoView({ block: 'center' }));
    await page.screenshot({ path: `test-results/select-whole/line-${width}.png` });
    // Another choice, with the large text already on.
    await job.selectOption({ index: 0 });
    await page.waitForTimeout(150);
    expect(await unread(page)).toEqual([]);
    expect(await arrowsOutside(page)).toBe(0);
  });
}

test('a list that fits shows its words once', async ({ page }) => {
  await lineEditor(page, 390);
  await expect(page.locator('[data-select-whole]')).toHaveCount(0);
});
