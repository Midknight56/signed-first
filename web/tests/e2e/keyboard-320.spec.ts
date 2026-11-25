import { expect, test, type Locator, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';

// A 320 x 568 phone with all text at 200% and the keyboard open (260 px, as the reach check: 308 left). On every screen
// and sheet with a text field, each field with focus shows whole with nothing on top of it, and each main or delete
// button can be brought into view, whole and uncovered. The last test is the control: with the bars forced to stay on
// screen, the same check finds them over a field or a button.
const KEYBOARD = 260;
type Step = { click?: string; fill?: [string, string]; wait?: number; waitFor?: string; eval?: string };
type Route = { name: string; path: string; waitFor?: string; steps?: Step[] };
const cfg: { routes: Route[]; waitFor?: string } = JSON.parse(readFileSync(new URL('../../../layout.routes.json', import.meta.url), 'utf8'));
const TYPED = ':is(textarea, input:not([type=checkbox], [type=radio], [type=file], [type=hidden], [type=date], [type=range])):not([readonly], [disabled]):visible';
const BUTTONS = 'button.primary:visible, button.danger:visible, .btn.primary:visible, .btn.danger:visible';
/** Forced on for the control: the bars that a short screen lets scroll away are pinned again. */
const PINNED = '.topbar { position: sticky !important; top: 0 !important; } .nav { position: fixed !important; bottom: 0 !important; } .bottombar { position: fixed !important; bottom: 0 !important; }';

const bigText = (page: Page) => page.evaluate(() => {
  const els = [...document.querySelectorAll<HTMLElement>('body *')];
  const sizes = els.map((el) => parseFloat(getComputedStyle(el).fontSize));
  els.forEach((el, i) => { if (sizes[i]) el.style.setProperty('font-size', `${sizes[i]! * 2}px`, 'important'); });
});

/** Where an element is and what covers it: it shows whole when it fits the screen, and points near its edges give it. */
const seen = (el: Locator) => el.evaluate((node) => {
  const r = node.getBoundingClientRect();
  const x = Math.min(innerWidth - 2, Math.max(1, r.left + r.width / 2));
  const top = Math.max(r.top, 0), bottom = Math.min(r.bottom, innerHeight);
  const need = r.height <= innerHeight ? r.height : 44;
  const covered = bottom - top < need - 1 || r.left < -0.5 || r.right > innerWidth + 0.5
    ? [`only ${Math.round(bottom - top)} of its ${Math.round(r.height)} px on the screen (left ${Math.round(r.left)}, right ${Math.round(r.right)})`]
    : [top + 4, (top + bottom) / 2, bottom - 4].flatMap((y) => {
      const hit = document.elementFromPoint(x, y);
      return hit && (node === hit || node.contains(hit)) ? [] : [`${Math.round(y)}: ${hit ? hit.getAttribute('class') || hit.tagName : 'nothing'}`];
    });
  return { top: Math.round(r.top), bottom: Math.round(r.bottom), screen: innerHeight, covered };
});

const slug = (s: string) => s.replace(/\W+/g, '-');

async function open(page: Page, route: Route) {
  await page.setViewportSize({ width: 320, height: 568 });
  await page.goto(route.path);
  await page.waitForSelector(route.waitFor ?? cfg.waitFor ?? 'main');
  for (const step of route.steps ?? []) {
    if (step.click) await page.locator(step.click).first().click();
    else if (step.fill) await page.locator(step.fill[0]).first().fill(step.fill[1]);
    else if (step.eval) await page.evaluate(step.eval);
    else if (step.waitFor) await page.waitForSelector(step.waitFor);
    else if (step.wait) await page.waitForTimeout(step.wait);
    else throw new Error(`a step this test does not know: ${JSON.stringify(step)}`);
  }
  await page.waitForTimeout(500);
}

/** The check on the open screen; the sheet on top when there is one. */
async function check(page: Page, name: string, shot: boolean) {
  const sheet = page.locator('[role=dialog]:visible');
  const area = (await sheet.count()) ? sheet.last() : page.locator('body');
  const fields = area.locator(TYPED);
  const count = await fields.count();
  if (!count) return { count, mains: 0, faults: [] as string[] };
  await bigText(page);
  await page.waitForTimeout(300);
  const faults: string[] = [];
  for (let i = 0; i < count; i++) {
    const field = fields.nth(i);
    await page.setViewportSize({ width: 320, height: 568 });
    await field.focus();
    await page.setViewportSize({ width: 320, height: 568 - KEYBOARD });
    await page.waitForTimeout(250);
    // The browser brings the field with focus into view, no further than it must.
    await field.evaluate((el) => el.scrollIntoView({ block: 'nearest' }));
    await page.waitForTimeout(250);
    const label = await field.evaluate((el) => (el as HTMLInputElement).labels?.[0]?.textContent?.trim().slice(0, 40) || el.getAttribute('aria-label') || el.id || el.tagName);
    const f = await seen(field);
    if (f.covered.length) faults.push(`field "${label}" ${f.top} to ${f.bottom} of ${f.screen}: ${f.covered.join(', ')}`);
    if (shot && i === 0) await page.screenshot({ path: `${process.env.SHOT_DIR ?? 'test-results/keyboard'}/${slug(name)}.png` });
  }
  const buttons = area.locator(BUTTONS);
  const mains = await buttons.count();
  for (let i = 0; i < mains; i++) {
    const button = buttons.nth(i);
    await button.evaluate((el) => el.scrollIntoView({ block: 'nearest' }));
    await page.waitForTimeout(200);
    const b = await seen(button);
    if (b.covered.length) faults.push(`button "${(await button.textContent())?.trim()}" ${b.top} to ${b.bottom} of ${b.screen}: ${b.covered.join(', ')}`);
    if (shot && i === mains - 1) await page.screenshot({ path: `${process.env.SHOT_DIR ?? 'test-results/keyboard'}/${slug(name)}-button.png` });
  }
  return { count, mains, faults };
}

/** The screens known to have a text field: finding none on one of these is a fault in the walk, not a pass. */
const WITH_FIELDS: string[] = [
  'setup', 'setup no signal', 'new job', 'new job error', 'job edit', 'ask', 'preview sheet edit', 'card edit note', 'line edit', 'line new', 'line new with material', 'line errors', 'sign', 'sign ready', 'void sheet', 'price book', 'price book search', 'item new', 'item new material', 'item errors', 'item edit', 'rates', 'rates error', 'clause empty',
];

for (const route of cfg.routes) {
  test(`keyboard open at 320 x 568, 200% text: ${route.name}`, async ({ page }, info) => {
    test.skip(info.project.name !== 'phone');
    await open(page, route);
    const r = await check(page, route.name, true);
    if (WITH_FIELDS.includes(route.name)) expect(r.count, 'text fields found').toBeGreaterThan(0);
    test.skip(r.count === 0, 'no text field');
    console.log(`KB ${route.name}: ${r.count} fields, ${r.mains} main or delete buttons`);
    expect(r.faults).toEqual([]);
  });
}

const CONTROL = ['setup', 'new job', 'price book', 'item new', 'rates', 'clause empty'];

test('keyboard check control: bars forced to stay on screen are found', async ({ page }, info) => {
  test.skip(info.project.name !== 'phone');
  test.setTimeout(240_000);
  let found = 0, screens = 0;
  for (const route of cfg.routes.filter((r) => CONTROL.includes(r.name))) {
    // A fresh page each time: a change of the address alone would keep the pinned bars while the next screen opens.
    const fresh = await page.context().newPage();
    await open(fresh, route);
    await fresh.addStyleTag({ content: PINNED });
    const r = await check(fresh, route.name, false);
    screens++;
    if (r.faults.length) { found++; console.log(`KB control ${route.name}: ${r.faults[0]}`); }
    await fresh.close();
  }
  expect(screens, 'control screens').toBe(CONTROL.length);
  console.log(`KB control: ${found} of ${screens} screens with a field fail with the bars pinned`);
  expect(found).toBeGreaterThan(0);
});
