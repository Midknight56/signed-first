// A short message lies on no pinned control, leaves with its screen, and sits at the top above an open sheet.
import { expect, test, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';

type Step = { click?: string; fill?: [string, string]; wait?: number; waitFor?: string };
type Route = { name: string; path: string; waitFor?: string; steps?: Step[] };
const cfg: { routes: Route[]; waitFor?: string } = JSON.parse(readFileSync(new URL('../../../layout.routes.json', import.meta.url), 'utf8'));

async function open(page: Page, name: string) {
  const route = cfg.routes.find((r) => r.name === name)!;
  await page.goto(route.path);
  await page.waitForSelector(route.waitFor ?? cfg.waitFor ?? 'main');
  for (const step of route.steps ?? []) {
    if (step.click) await page.locator(step.click).first().click();
    else if (step.fill) await page.locator(step.fill[0]).first().fill(step.fill[1]);
    else if (step.waitFor) await page.waitForSelector(step.waitFor);
    else if (step.wait) await page.waitForTimeout(step.wait);
  }
  await page.waitForTimeout(400);
}

/** Shows a message as the app does (ui/core.tsx showToast), long enough to be looked at. */
const say = async (page: Page) => {
  await page.evaluate(async () => { const m = await import(/* @vite-ignore */ '/src/ui/core.tsx' as string); m.showToast('Summary copied', 60_000); });
  await expect(page.locator('.toast')).toBeVisible();
  await page.waitForTimeout(200);
};

const covered = (page: Page) => page.evaluate(() => {
  const box = document.querySelector('.toast')!.getBoundingClientRect();
  return [...document.querySelectorAll<HTMLElement>('.nav a, .bottombar button, .bottombar a, .dock button, .signdock button')].filter((b) => {
    const r = b.getBoundingClientRect();
    return r.height > 0 && r.left < box.right && r.right > box.left && r.top < box.bottom && r.bottom > box.top;
  }).map((b) => b.innerText.trim());
});

const bigText = (page: Page) => page.evaluate(() => {
  const els = [...document.querySelectorAll<HTMLElement>('body *')];
  const sizes = els.map((el) => parseFloat(getComputedStyle(el).fontSize));
  els.forEach((el, i) => { if (sizes[i]) el.style.setProperty('font-size', `${sizes[i]! * 2}px`, 'important'); });
});

test.beforeEach(({}, info) => { test.skip(info.project.name !== 'phone', 'The phone layout pins controls at the bottom.'); });

test('a message sits above the tab bar, never on its tabs', async ({ page }) => {
  await open(page, 'price book');
  await say(page);
  expect(await covered(page)).toEqual([]);
});

test('at 320 px with text at 200% the tab bar is two rows, and a message still sits above it', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 568 });
  await open(page, 'price book');
  await say(page);
  await bigText(page);
  await page.waitForTimeout(400);
  expect(await covered(page)).toEqual([]);
});

test('a message sits above a pinned next step, never on its buttons', async ({ page }) => {
  await open(page, 'card E1');
  await expect(page.locator('.bottombar button').first()).toBeVisible();
  await say(page);
  expect(await covered(page)).toEqual([]);
});

test('a message leaves with its screen', async ({ page }) => {
  await open(page, 'price book');
  await say(page);
  await page.locator('.nav a[href="#/settings"]').click();
  await expect(page.locator('.toast')).toHaveCount(0, { timeout: 2000 });
});

test('above an open sheet a message sits at the top at its own height', async ({ page }) => {
  await open(page, 'price book');
  await say(page);
  const before = (await page.locator('.toast').boundingBox())!;
  // A sheet opens while the message stays.
  await page.evaluate(async () => {
    const m = await import(/* @vite-ignore */ '/src/ui/core.tsx' as string);
    void m.confirmSheet('Delete this price?', 'Delete', 'Keep');
  });
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.waitForTimeout(300);
  const after = (await page.locator('.toast').boundingBox())!;
  expect(after.height, JSON.stringify({ before, after })).toBeLessThanOrEqual(before.height + 1);
  expect(after.y, JSON.stringify({ before, after })).toBeLessThan(40);
});
