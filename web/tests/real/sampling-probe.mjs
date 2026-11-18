// Probe: what a normal web page may set on Chrome's built-in model (temperature, topK, samplingMode). Headless, muted,
// through the shared launcher. Usage: node tests/real/sampling-probe.mjs <profile dir> <page url>
import { chromium } from '@playwright/test';
import { startSideChrome } from '../../../tools/gates/chrome_side.mjs';

const [profile, url] = process.argv.slice(2);
const chrome = await startSideChrome({ profile, port: 4186, name: 'sampling probe' });
let browser;
try {
  browser = await chromium.connectOverCDP(chrome.cdp);
  const page = browser.contexts()[0].pages()[0] ?? (await browser.contexts()[0].newPage());
  await page.goto(url);
  const out = await page.evaluate(async () => {
    const LM = globalThis.LanguageModel;
    const r = { chrome: navigator.userAgent.match(/Chrome\/[\d.]+/)?.[0], hasLanguageModel: !!LM, paramsType: typeof LM?.params };
    if (!LM) return r;
    r.availability = await LM.availability().catch((e) => `error: ${e.message}`);
    const tryCreate = async (opts) => {
      try {
        const s = await LM.create(opts);
        const got = { ok: true, temperature: s.temperature, topK: s.topK, samplingMode: s.samplingMode };
        s.destroy();
        return got;
      } catch (e) { return { ok: false, error: `${e.name}: ${e.message}` }; }
    };
    r.plain = await tryCreate({});
    r.temperature0topK1 = await tryCreate({ temperature: 0, topK: 1 });
    r.samplingModeDeterministic = await tryCreate({ samplingMode: 'deterministic' });
    r.samplingModeCreative = await tryCreate({ samplingMode: 'creative' });
    return r;
  });
  console.log(JSON.stringify(out, null, 2));
} finally {
  await browser?.close().catch(() => undefined);
  console.log('chrome stopped:', await chrome.stop());
}
