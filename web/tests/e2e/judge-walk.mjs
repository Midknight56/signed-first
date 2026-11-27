// Judge walk: docs/JUDGES.md "Test steps (web)" followed word for word on a deployed build, as a stranger would.
// Only the presses the text names. Anything else the screen needs is done so the walk can go on, and that step FAILS
// with what was missing. On every step, at both sizes, every enabled button must be the top element at its centre
// (covered check). PHONE=1 walks at 390 x 844 with touch and no built in model, stubs the share menu, and also
// measures each screen (phone-layout.mjs). Fresh headless profile through the kit's chrome_side (muted, never in
// front). Writes walk.json, layout.json and pictures to OUT.
//   BASE=<url> OUT=<folder> [PHONE=1] node tests/e2e/judge-walk.mjs
// UPDATE_JUDGE_SHOTS=1 (the kit picture maker): a phone walk of the site in docs/submission/pictures.json that also
// saves the screens the contest pictures use to docs/screens/judge, as the person sees them.
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from '@playwright/test';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';
import { startSideChrome } from '../../../tools/gates/chrome_side.mjs';
import { PHONE, measure, covered, noBuiltInModel } from './phone-layout.mjs';
import { priceTotal } from './walk-locators.mjs';
const PICTURES = process.env.UPDATE_JUDGE_SHOTS === '1';
const MOBILE = PICTURES || process.env.PHONE === '1'; // phone size: 390 x 844, touch, phone browser name
const layoutAll = [];
const wants = PICTURES ? JSON.parse(readFileSync(new URL('../../../docs/submission/pictures.json', import.meta.url), 'utf8')) : null;
const WANTED = new Set(wants ? [...wants.thumbnail.screens, ...wants.gallery.map((g) => g.screen)] : []);
const KEEP = fileURLToPath(new URL('../../../docs/screens/judge', import.meta.url));
if (PICTURES) mkdirSync(KEEP, { recursive: true });

holdIfGameUp('sf-walk');
const BASE = process.env.BASE ?? wants?.base ?? 'https://signed-first-mk--judges-ucne60km.web.app';
// Contest pictures show real answers: a build with the made-up model is refused before anything starts.
if (PICTURES && /[?&]fake=/.test(BASE)) {
  console.error('sf-walk: contest pictures need the real model. BASE must not be a made-up model address.');
  process.exit(2);
}
const OUT = process.env.OUT ?? mkdtempSync(join(tmpdir(), 'judge-walk-'));
const side = await startSideChrome({ profile: mkdtempSync(join(tmpdir(), 'sf-walk-profile-')), port: 4179, width: 1280, height: 900, name: 'sf-walk' });
const rows = [];
const errors = [];
let page;
const t0 = Date.now();
const secs = () => ((Date.now() - t0) / 1000).toFixed(1);
let firstAnswer = null;

const ROLES = ['button', 'link', 'tab', 'menuitem', 'radio', 'option', 'checkbox'];
async function find(name, ms = 8000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    for (const r of ROLES) {
      const l = page.getByRole(r, { name, exact: true });
      if (await l.count() && await l.first().isVisible()) return l.first();
    }
    await page.waitForTimeout(250);
  }
  return null;
}
const tap = async (name, ms) => { const l = await find(name, ms); if (!l) return false; await l.click({ timeout: 5000 }).catch(() => undefined); return true; };
const shown = (s, ms = 8000) => page.getByText(s, { exact: false }).first().waitFor({ state: 'visible', timeout: ms }).then(() => true).catch(() => false);
const mainText = async () => (await page.locator('body').innerText()).replace(/\s+/g, ' ');
const buttons = async () => (await page.getByRole('button').evaluateAll((els) => els.filter((e) => e.offsetParent !== null).map((e) => e.innerText.trim().replace(/\s+/g, ' ')))).filter(Boolean);
let shotN = 0;

/** Any box the text does not name: note its title and buttons, answer it so the walk goes on. */
async function boxes(m, named = []) {
  for (let i = 0; i < 4; i++) {
    const d = page.getByRole('dialog').last();
    if (!(await d.count()) || !(await d.isVisible().catch(() => false))) return;
    const title = ((await d.innerText({ timeout: 2000 }).catch(() => '')).split('\n')[0] ?? '').trim();
    const names = (await d.getByRole('button').allInnerTexts()).map((x) => x.trim()).filter(Boolean);
    // A box with no words and no buttons is one that is closing: count it only if it is still open a second later.
    if (!title && !names.length) {
      await page.waitForTimeout(1000);
      if (!(await d.count()) || !(await d.isVisible().catch(() => false))) return;
    }
    const shot = `sf-box-${++shotN}.png`;
    await page.screenshot({ path: join(OUT, shot), fullPage: true });
    const sel = d.getByRole('combobox').first();
    if (await sel.count()) await sel.selectOption({ label: 'Canada' }).catch(() => sel.selectOption({ index: 1 }).catch(() => undefined));
    const yes = d.getByRole('button', { name: 'Yes', exact: true });
    if (await yes.count()) await yes.click().catch(() => undefined);
    const go = names.find((x) => /^(send|continue|ok|allow|turn on|agree|next|done|save)$/i.test(x)) ?? names.find((x) => !/close|cancel|not now|^no$|^yes$/i.test(x));
    if (!named.some((n) => title.includes(n))) m.push(`a box "${title}" (buttons ${JSON.stringify(names)}) needs a press the text does not name; pressed ${go ?? 'nothing'} (${shot})`);
    if (!go) return;
    await d.getByRole('button', { name: go, exact: true }).click().catch(() => undefined);
    await page.waitForTimeout(800);
  }
}
async function need(m, name, ms = 8000) {
  if (await tap(name, ms)) return true;
  m.push(`no ${name} (buttons seen: ${JSON.stringify((await buttons()).slice(0, 14))})`);
  return false;
}

/**
 * A contest picture shows the top half of the phone screen large, so what it is about ([subject]) is scrolled to just
 * under the header. The page goes back to where it was, so the walk and its checks see it unchanged.
 */
async function contestPicture(name, subject) {
  if (!PICTURES || !WANTED.has(name)) return;
  const was = await page.evaluate(() => scrollY);
  if (subject) await subject.first().evaluate((el) => {
    document.body.style.paddingBottom = '100vh'; // room, so the last card of a screen reaches the top too
    el.scrollIntoView({ block: 'start' });
    scrollBy(0, -((document.querySelector('.topbar')?.getBoundingClientRect().height ?? 0) + 12));
  }, null, { timeout: 5000 });
  else await page.evaluate(() => scrollTo(0, 0));
  await page.screenshot({ path: join(KEEP, name), animations: 'disabled', style: '* { scrollbar-width: none !important; }' });
  await page.evaluate((y) => { document.body.style.paddingBottom = ''; scrollTo(0, y); }, was);
}
const subjects = {
  'sf-step-4.png': () => page.locator('.prow'), // the labour, materials, markup, tax and total rows
  'sf-step-7-signed.png': () => page.getByText('I approve the work, supplies, price change and days shown here.'),
};

async function step(n, says, run) {
  let happened = '';
  let missing = [];
  try { ({ happened, missing = [] } = await run()); } catch (e) { happened = `error: ${e.message.split('\n')[0]}`; missing.push('the step could not finish'); }
  const shot = `sf-step-${String(n).replace(/\W/g, '_')}.png`;
  await page.screenshot({ path: join(OUT, shot), fullPage: true }).catch(() => undefined);
  await contestPicture(shot, subjects[shot]?.()).catch((e) => missing.push(`contest picture ${shot}: ${e.message.split('\n')[0]}`));
  const layout = MOBILE ? await measure(page).catch((e) => [`measure failed: ${e.message}`]) : [];
  // At both sizes: every enabled button on the screen must be the top element at its centre, or a stranger cannot press it.
  const cover = await covered(page).catch((e) => [`covered check failed: ${e.message.split('\n')[0]}`]);
  missing.push(...cover);
  layoutAll.push({ step: n, shot, layout, covered: cover, buttonsChecked: cover.checked ?? 0 });
  writeFileSync(join(OUT, 'layout.json'), JSON.stringify(layoutAll, null, 2));
  if (layout.length) console.log(`  layout step ${n}: ${layout.join(' | ')}`);
  rows.push({ step: n, says, happened, pass: missing.length === 0, missing, shot, at: secs() });
  console.log(`${missing.length ? 'FAIL' : 'PASS'} step ${n} at ${secs()} s: ${happened}${missing.length ? ' | missing: ' + missing.join('; ') : ''}`);
}

try {
  let browser;
  for (let i = 0; i < 20 && !browser; i++) { try { browser = await chromium.connectOverCDP(side.cdp); } catch { await new Promise((r) => setTimeout(r, 500)); } }
  const ctx = MOBILE ? await browser.newContext(PHONE) : browser.contexts()[0];
  if (MOBILE) await noBuiltInModel(ctx);
  // Headless Chrome has no phone share sheet. This stand-in records what the app hands to it.
  if (MOBILE) await ctx.addInitScript(() => {
    globalThis.__shared = [];
    Object.defineProperty(navigator, 'canShare', { value: (d) => !!d, configurable: true });
    Object.defineProperty(navigator, 'share', { value: async (d) => { for (const f of d.files ?? []) globalThis.__shared.push(`${f.name} ${f.size} bytes ${f.type}`); }, configurable: true });
  });
  page = MOBILE ? await ctx.newPage() : (ctx.pages()[0] ?? await ctx.newPage());
  page.on('response', (r) => { if (r.status() >= 400) errors.push(`HTTP ${r.status()} ${r.request().method()} ${r.url().split('?')[0].slice(0, 140)}`); });
  page.on('console', (msg) => { if (msg.type() === 'error') errors.push(msg.text().replace(/[0-9a-f]{8}-[0-9a-f-]{27}/gi, '<masked>').slice(0, 200)); });
  await page.goto(`${BASE}/`);

  await step(1, 'Three short lines. On a computer side by side: press Set up. On a phone three cards: Next, Next, then Set up.', async () => {
    const m = [];
    if (!(await shown('Price the extra.', 15000))) m.push('no "Price the extra."');
    if (MOBILE || process.env.STEP1 === 'cards') {
      await need(m, 'Next', 5000);
      if (!(await shown('Get it signed.', 3000))) m.push('no "Get it signed." card');
      await need(m, 'Next', 5000);
      if (!(await shown('Works with no signal.', 3000))) m.push('no "Works with no signal." card');
    } else for (const l of ['Get it signed.', 'Works with no signal.']) if (!(await shown(l, 3000))) m.push(`no "${l}"`);
    await need(m, 'Set up', 5000);
    return { happened: MOBILE ? 'three cards: Next, Next, Set up' : 'three lines, Set up', missing: m };
  });
  await step(2, 'Press Use a ready workspace ("A price book and one job, ready to try.").', async () => {
    const m = [];
    if (!(await shown('A price book and one job, ready to try.', 5000))) m.push('the line "A price book and one job, ready to try." is not shown');
    await need(m, 'Use a ready workspace');
    await page.waitForTimeout(1500);
    await boxes(m);
    return { happened: `screen: "${(await mainText()).slice(0, 220)}"`, missing: m };
  });
  await step(3, 'The On device model screen opens. It says whether your Chrome can draft on the device. You can open it again from Settings, Models.', async () => {
    const m = [];
    if (!(await shown('On device model', 8000))) m.push('no "On device model" screen opened');
    const txt = (await mainText()).slice(0, 400);
    if (!/can|cannot|not|ready|download|has no on device model/i.test(txt)) m.push('it does not say whether this Chrome can draft on the device');
    await page.screenshot({ path: join(OUT, 'sf-step-3-model.png'), fullPage: true });
    await need(m, 'Continue', 5000);
    return { happened: `screen: "${txt.slice(0, 260)}"`, missing: m };
  });
  await step(4, 'On Home, press New extra. Type: add two pot lights in the hall, client supplies fixtures, adds one day. Press Draft the extra.', async () => {
    const m = [];
    if (!(await find('New extra', 3000))) await tap('Home', 2000);
    await need(m, 'New extra');
    await page.getByRole('textbox').first().fill('add two pot lights in the hall, client supplies fixtures, adds one day');
    await need(m, 'Draft the extra');
    await page.waitForTimeout(1500);
    // The text says the first time the app asks "Are you 18 or older?" before the Words for the cloud box: press Yes.
    const age = page.getByRole('dialog').filter({ hasText: 'Are you 18 or older?' });
    if (await age.waitFor({ state: 'visible', timeout: 4000 }).then(() => true).catch(() => false)) await age.getByRole('button', { name: 'Yes', exact: true }).click();
    const box = page.getByRole('dialog', { name: 'Words for the cloud' });
    if (await box.waitFor({ state: 'visible', timeout: 8000 }).then(() => true).catch(() => false)) await need(m, 'Send these words', 3000);
    else m.push('the text names a Words for the cloud box, and none showed');
    await boxes(m);
    const ok = await priceTotal(page).first().waitFor({ state: 'visible', timeout: 90000 }).then(() => true).catch(() => false);
    if (ok && firstAnswer === null) firstAnswer = secs();
    if (!ok) m.push('no price card with Days added in 90 s');
    return { happened: ok ? `price card at ${secs()} s` : 'no price card', missing: m };
  });
  await step(5, 'The price card shows each line, the labour, materials, markup and tax, the Total, and Days added. On 17 Nov: Total +$372.60, Days added 1.', async () => {
    const m = [];
    const txt = await mainText();
    for (const w of ['Total', 'Days added']) if (!txt.includes(w)) m.push(`no "${w}"`);
    for (const w of [/labou?r/i, /material/i, /markup/i, /tax/i]) if (!w.test(txt)) m.push(`no ${w.source}`);
    const total = /Total\s*([+-]?\s?\$[\d,]+\.\d\d)/.exec(txt)?.[1] ?? 'none';
    const days = /Days added\s*-?\s*\+?(\d+)/.exec(txt)?.[1] ?? 'none';
    const chip = /On this device|In the cloud|By the app|Typed by you/.exec(txt)?.[0] ?? 'none';
    const where = /Drafting (on this device|in the cloud)/.exec(txt)?.[0] ?? 'no Drafting line';
    if (total.replace(/\s/g, '') !== '+$372.60') m.push(`Total reads ${total}, the text says +$372.60`);
    if (days !== '1') m.push(`Days added reads ${days}, the text says 1`);
    return { happened: `Total ${total}; Days added ${days}; chip ${chip}; ${where}`, missing: m };
  });
  await step(6, 'On the price card, press Second reader is off. Press Yes if the age question shows. In Words for the cloud, press Send these words. Wait for No missing work found, or each Also asked line with Add it.', async () => {
    const m = [];
    await need(m, 'Second reader is off');
    const age = page.getByRole('dialog').filter({ hasText: 'Are you 18 or older?' });
    if (await age.waitFor({ state: 'visible', timeout: 4000 }).then(() => true).catch(() => false)) {
      const yes = age.getByRole('button', { name: 'Yes', exact: true });
      if (await yes.count()) await yes.click().catch(() => undefined);
      else m.push('the age question showed without a Yes button');
    }
    const box = page.getByRole('dialog', { name: 'Words for the cloud' });
    if (await box.waitFor({ state: 'visible', timeout: 8000 }).then(() => true).catch(() => false)) await need(m, 'Send these words', 3000);
    else m.push('the text names a Words for the cloud box, and none showed');

    let result = '';
    const end = Date.now() + 90000;
    while (Date.now() < end) {
      const txt = await mainText();
      if (txt.includes('Second reader unavailable')) { result = 'Second reader unavailable'; m.push(result); break; }
      if (txt.includes('Some checks could not be verified.')) { result = 'Some checks could not be verified.'; m.push(result); break; }
      if (txt.includes('No missing work found')) { result = 'No missing work found'; break; }
      const asked = [...txt.matchAll(/Also asked:\s*[^.\n]+/g)].map((x) => x[0].trim());
      if (asked.length) { result = asked.join(' | '); break; }
      await page.waitForTimeout(500);
    }
    if (!result) m.push('no second reader result appeared in 90 s');
    if (result && !/Second reader unavailable|Some checks could not be verified\./.test(result) && result !== 'No missing work found') {
      let index = 0;
      while (await tap('Add it', 1000)) {
        index++;
        if (index >= 20) break;
      }
      if (index < (result.match(/Also asked:/g) ?? []).length) m.push(`pressed Add it ${index} times for ${result.match(/Also asked:/g).length} missed items`);
    }
    return { happened: `result: ${result || 'none'}`, missing: m };
  });
  await step(7, 'Press Check the details, read the sheet, and press These details are right. Press Get it signed.', async () => {
    const m = [];
    await need(m, 'Check the details');
    await page.screenshot({ path: join(OUT, 'sf-step-7-sheet.png'), fullPage: true });
    await need(m, 'These details are right');
    await boxes(m, ['Check the details']);
    await need(m, 'Get it signed');
    await boxes(m);
    return { happened: `screen: "${(await mainText()).slice(0, 200)}"`, missing: m };
  });
  await step(8, 'Tick The work has not started. Sign with the mouse. Press Sign. Then press Share the PDF.', async () => {
    const m = [];
    const tick = page.getByRole('checkbox', { name: 'The work has not started.' });
    if (await tick.count()) await tick.check().catch(() => tick.click());
    else { const t = page.getByText('The work has not started.'); if (await t.count()) await t.first().click(); else m.push('no "The work has not started." tick'); }
    const pad = page.locator('canvas').first();
    if (await pad.count()) {
      const b = await pad.boundingBox();
      await page.mouse.move(b.x + b.width * 0.2, b.y + b.height * 0.6);
      await page.mouse.down();
      for (let i = 1; i <= 20; i++) await page.mouse.move(b.x + b.width * (0.2 + i * 0.03), b.y + b.height * (0.6 - 0.3 * Math.sin(i / 3)), { steps: 2 });
      await page.mouse.up();
    } else m.push('no signing pad');
    await page.screenshot({ path: join(OUT, 'sf-step-7-signed.png'), fullPage: true });
    await contestPicture('sf-step-7-signed.png', subjects['sf-step-7-signed.png']());
    await need(m, 'Sign');
    await boxes(m);
    const files = [];
    page.on('download', (d) => files.push(d.suggestedFilename()) && d.saveAs(join(OUT, d.suggestedFilename())).catch(() => undefined));
    page.context().on('page', (p) => files.push(`new tab ${p.url().slice(0, 80)}`));
    await need(m, 'Share the PDF', 8000);
    await page.waitForTimeout(8000);
    if (MOBILE) for (const f of await page.evaluate(() => globalThis.__shared ?? [])) files.push(`share sheet got ${f}`);
    if (!files.length) m.push('Share the PDF gave no file and no tab in 8 s (headless has no share sheet; check in a windowed Chrome)');
    return { happened: `PDF: ${files.join(', ') || 'none'}; screen "${(await mainText()).slice(0, 160)}"`, missing: m };
  });
  await step('More', 'Ledger (bottom bar, or Settings, Ledger): each model call and which side answered it. On the job, press Export: Ledger as CSV or Ledger as PDF. Settings, Delete my data.', async () => {
    const m = [];
    await page.keyboard.press('Escape');
    await need(m, 'Ledger');
    await page.waitForTimeout(4000);
    const led = (await mainText()).slice(0, 300);
    if (!/cloud|device/i.test(led)) m.push('the Ledger does not show which side answered');
    await page.screenshot({ path: join(OUT, 'sf-ledger.png'), fullPage: true });
    if (await tap('Home', 3000)) {
      const got = [];
      if (!(await find('Export', 2000))) { const job = page.getByText('Whitfield basement').first(); if (await job.isVisible().catch(() => false)) await job.click(); }
      await page.screenshot({ path: join(OUT, 'sf-job.png'), fullPage: true });
      await contestPicture('sf-job.png');
      page.on('download', (d) => { got.push(d.suggestedFilename()); d.saveAs(join(OUT, d.suggestedFilename())).catch(() => undefined); });
      for (const n of ['Ledger as CSV', 'Ledger as PDF']) { if (await tap('Export', 3000) && await tap(n, 3000)) await page.waitForTimeout(3000); else got.push('no ' + n); }
      if (MOBILE) for (const f of await page.evaluate(() => (globalThis.__shared ?? []).filter((x) => x.startsWith('ledger')))) got.push(`share sheet got ${f}`);
      console.log('  export files:', JSON.stringify(got)); for (const g of got) if (g.startsWith('no ')) m.push(g); if (got.filter((g) => !g.startsWith('no ')).length < 2) m.push('Export gave fewer than 2 files');
    }
    await need(m, 'Settings');
    const del = await find('Delete my data', 5000);
    if (!del) m.push('no Delete my data'); else { await del.click(); await page.waitForTimeout(1000); await page.screenshot({ path: join(OUT, 'sf-delete.png'), fullPage: true }); }
    return { happened: `ledger: "${led.slice(0, 160)}"`, missing: m };
  });
} finally {
  writeFileSync(join(OUT, 'sf-walk.json'), JSON.stringify({ base: BASE, firstAnswerSeconds: firstAnswer, errors: errors.slice(0, 10), rows }, null, 2));
  console.log(`first AI answer: ${firstAnswer ?? 'none'} s; errors ${errors.length}:`);
  for (const e of errors.slice(0, 8)) console.log('  ' + e);
  await side.stop();
  // The picture maker must not trust screens from a walk with a failed step.
  if (PICTURES && rows.some((r) => !r.pass)) process.exitCode = 1;
}
