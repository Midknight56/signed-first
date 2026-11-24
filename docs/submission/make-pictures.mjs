// Devpost thumbnail (3:2) and gallery pictures, made from the live app.
// 1. Walks the live site with the app's own judge walk at phone size (PHONE=1), pictures into a fresh folder.
// 2. Opens the live site again and reads its own colours and fonts from the page, so the pictures use today's look.
// 3. Builds, inside that page, a 1800 x 1200 thumbnail (app name, the answer as large type, three phone screens)
//    and one 1800 x 1200 gallery picture per chosen step (caption beside the phone screen), in judge walk order.
// Redo after a redesign: from the repo root, `node docs/submission/make-pictures.mjs`
// (SHOTS=<folder> reuses the pictures of an earlier walk instead of walking again).
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, '..', '..');
const cfg = JSON.parse(readFileSync(join(HERE, 'pictures.json'), 'utf8'));
// Playwright from this repo's web/node_modules; PLAYWRIGHT_DIR points elsewhere (a worktree with no install).
const pwDir = process.env.PLAYWRIGHT_DIR ?? join(ROOT, 'web', 'node_modules', 'playwright');
const { chromium } = await import(pathToFileURL(join(pwDir, 'index.mjs')).href);

let shots = process.env.SHOTS;
if (!shots) {
  shots = mkdtempSync(join(tmpdir(), 'walk-pictures-'));
  const r = spawnSync(process.execPath, [cfg.walk], {
    cwd: join(ROOT, 'web'), stdio: 'inherit', timeout: 900_000,
    env: { ...process.env, BASE: cfg.base, OUT: shots, PHONE: '1', GAME_GUARD_ALLOW: process.env.GAME_GUARD_ALLOW ?? '1' },
  });
  if (r.status !== 0) console.log(`walk exit ${r.status}: pictures may be missing; each one is checked below`);
}

const VIEW_H = cfg.phoneHeight ?? 844; // CSS px of the phone screen the walk used
const screen = (file) => {
  const p = join(shots, file);
  return `data:image/png;base64,${readFileSync(p).toString('base64')}`;
};
const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;');

const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
const page = await browser.newPage({ viewport: { width: 1800, height: 1200 }, deviceScaleFactor: 1 });
await page.goto(cfg.base, { waitUntil: 'load' });
await page.waitForTimeout(4000);
const look = await page.evaluate((accentText) => {
  const cs = (el) => (el ? getComputedStyle(el) : null);
  const body = cs(document.body);
  const title = cs(document.querySelector('h1, h2, .title')) ?? body;
  let accent = null;
  for (const b of document.querySelectorAll('button, a')) {
    const bg = cs(b).backgroundColor;
    if ((accentText && b.textContent.trim() === accentText) || (!accentText && bg && !/rgba?\(0, 0, 0, 0\)|transparent/.test(bg) && bg !== body.backgroundColor)) { accent = bg; break; }
  }
  return { bg: body.backgroundColor, text: body.color, font: body.fontFamily, titleFont: title.fontFamily, accent };
}, cfg.accentButton ?? null);
if (cfg.colors) Object.assign(look, cfg.colors);
console.log('look read from the live page:', JSON.stringify(look));

// Crop each walk picture to the phone screen the person saw (the walk saves the whole page).
async function phoneShot(file) {
  const meta = await page.evaluate(async (src) => { const i = new Image(); i.src = src; await i.decode(); return { w: i.naturalWidth, h: i.naturalHeight }; }, screen(file));
  const scale = meta.w / 390;
  return { src: screen(file), w: meta.w, h: Math.min(meta.h, Math.round(VIEW_H * scale)) };
}
const phone = (s, height) => {
  const w = Math.round(s.w * height / s.h);
  return `<div class="phone" style="width:${w}px;height:${height}px"><img src="${s.src}" style="width:${w}px"></div>`;
};
const css = `
  * { box-sizing: border-box; margin: 0; }
  html, body { margin: 0 !important; padding: 0 !important; max-width: none !important; width: 1800px; height: 1200px; overflow: hidden; background: ${look.bg}; color: ${look.text}; font-family: ${look.font}; }
  .wrap { position: absolute; inset: 0; padding: 64px 80px; }
  h1 { font-family: ${look.titleFont}; font-size: 92px; line-height: 1; font-weight: 700; }
  .answer { font-family: ${look.titleFont}; font-size: 54px; font-weight: 700; margin-top: 22px; color: ${look.accent ?? look.text}; }
  .sub { font-size: 34px; margin-top: 14px; opacity: .85; }
  .phones { position: absolute; left: 0; right: 0; bottom: 0; display: flex; justify-content: center; gap: 64px; align-items: flex-start; }
  .phone { overflow: hidden; border-radius: 40px; border: 8px solid ${look.accent ?? look.text}; background: ${look.bg}; flex: none; }
  .phone img { display: block; }
  .g { display: flex; align-items: center; gap: 90px; height: 100%; }
  .g .cap { flex: 1; }
  .g .n { font-family: ${look.titleFont}; font-size: 40px; font-weight: 700; color: ${look.accent ?? look.text}; }
  .g .t { font-family: ${look.titleFont}; font-size: 72px; line-height: 1.08; font-weight: 700; margin-top: 18px; }
  .g .d { font-size: 36px; line-height: 1.35; margin-top: 26px; opacity: .88; }
  .g .app { font-family: ${look.titleFont}; font-size: 34px; font-weight: 700; margin-bottom: 40px; opacity: .8; }
`;
async function render(html, out) {
  // Keep the live page's head (its font files and rules); replace only the body, so the app's own fonts draw it.
  await page.evaluate(({ css, html }) => {
    let s = document.getElementById('pictures-style');
    if (!s) { s = document.createElement('style'); s.id = 'pictures-style'; document.head.appendChild(s); }
    s.textContent = css;
    document.body.replaceWith(Object.assign(document.createElement('body'), { innerHTML: html }));
  }, { css, html });
  await page.evaluate(async () => { for (const f of document.fonts) if (f.status !== 'loaded') await f.load().catch(() => {}); });
  await page.evaluate(() => Promise.all([...document.images].map((i) => i.decode())));
  await page.evaluate(() => document.fonts.ready);
  await page.screenshot({ path: out, type: 'png' });
  console.log('wrote', out);
}

const outDir = join(ROOT, cfg.out ?? 'docs/submission');
mkdirSync(outDir, { recursive: true });
const thumbs = [];
for (const f of cfg.thumbnail.screens) thumbs.push(await phoneShot(f));
await render(`<div class="wrap"><h1>${esc(cfg.app)}</h1><div class="answer">${esc(cfg.thumbnail.answer)}</div>`
  + (cfg.thumbnail.sub ? `<div class="sub">${esc(cfg.thumbnail.sub)}</div>` : '')
  + `</div><div class="phones" style="top:${cfg.thumbnail.sub ? 330 : 270}px">${thumbs.map((s) => phone(s, 1000)).join('')}</div>`, join(outDir, 'thumbnail-3x2.png'));

const list = [];
for (const [i, g] of cfg.gallery.entries()) {
  const s = await phoneShot(g.screen);
  const name = `gallery-${String(i + 1).padStart(2, '0')}.png`;
  await render(`<div class="wrap"><div class="g"><div class="cap"><div class="app">${esc(cfg.app)}</div><div class="n">${i + 1} of ${cfg.gallery.length}</div>`
    + `<div class="t">${esc(g.title)}</div>${g.detail ? `<div class="d">${esc(g.detail)}</div>` : ''}</div>${phone(s, 1072)}</div></div>`, join(outDir, name));
  list.push({ file: name, from: g.screen, title: g.title });
}
writeFileSync(join(outDir, 'pictures.made.json'), JSON.stringify({ base: cfg.base, colors: { bg: look.bg, text: look.text, accent: look.accent }, thumbnail: cfg.thumbnail.screens, gallery: list }, null, 2) + '\n');
await browser.close();
