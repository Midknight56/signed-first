// Manual check: what the real Chrome on this PC says about its built-in model. Separate profile, side display, muted.
// Run from web/: node tests/real/device-probe.mjs <profile dir> [url]
import { chromium } from '@playwright/test';
import { holdIfGameUp } from './game-guard.mjs';

holdIfGameUp();

const profile = process.argv[2];
const url = process.argv[3] ?? 'http://127.0.0.1:4182/';
if (!profile) throw new Error('profile dir needed');
const ctx = await chromium.launchPersistentContext(profile, {
  channel: 'chrome',
  headless: false,
  viewport: null,
  ignoreDefaultArgs: ['--disable-component-update', '--disable-background-networking'],
  args: ['--window-position=-2048,0', '--window-size=900,1000', '--mute-audio', '--no-first-run'],
});
const page = ctx.pages()[0] ?? (await ctx.newPage());
await page.goto(url);
const info = await page.evaluate(async () => {
  const lm = globalThis.LanguageModel;
  const out = { ua: navigator.userAgent.match(/Chrome\/[\d.]+/)?.[0], hasLanguageModel: typeof lm, screenX: window.screenX };
  if (lm) {
    try { out.availability = await lm.availability(); } catch (e) { out.availabilityError = String(e); }
    try { out.availabilityText = await lm.availability({ expectedInputs: [{ type: 'text', languages: ['en'] }], expectedOutputs: [{ type: 'text', languages: ['en'] }] }); } catch (e) { out.availabilityTextError = String(e); }
  }
  return out;
});
console.log(JSON.stringify(info));
await ctx.close();
