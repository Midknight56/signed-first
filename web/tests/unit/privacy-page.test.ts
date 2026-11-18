/// <reference types="node" />
// The public privacy page (/privacy): built from PRIVACY.md at build time, served with no cache, linked from Settings.
import { describe, it, expect } from 'vitest';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { privacyPage } from '../../privacy-page.mjs';

const here = (p: string) => fileURLToPath(new URL(p, import.meta.url));
const read = (p: string) => readFileSync(here(p), 'utf8');
const md = read('../../../PRIVACY.md');
const events = JSON.parse(read('../../../shared/tables/events.json')) as Record<string, unknown>;
const strings = JSON.parse(read('../../../shared/strings/en.json')) as Record<string, string>;
const hosting = JSON.parse(read('../../../firebase.json')).hosting as {
  rewrites: Array<{ source: string; destination: string }>; headers: Array<{ source: string; headers: Array<{ key: string; value: string }> }>;
};

describe('the privacy page', () => {
  it('is built from PRIVACY.md and lists every event name and every heading', () => {
    const html = privacyPage(md, strings['app.name']!);
    expect(Object.keys(events).filter((n) => !html.includes(`<code>${n}</code>`))).toEqual([]);
    for (const h of md.match(/^## .*$/gm) ?? []) expect(html).toContain(`<h2>${h.slice(3).replace(/&/g, '&amp;')}</h2>`);
    expect(html).toContain('<title>Signed First privacy</title>');
  });

  it('the build writes it: vite.config.ts uses the privacy plugin on PRIVACY.md', () => {
    expect(read('../../vite.config.ts')).toMatch(/privacyPlugin\(\{[^}]*PRIVACY\.md/);
  });

  it('hosting serves /privacy before the app catch all, with no cache like "/"', () => {
    const at = hosting.rewrites.findIndex((r) => r.source === '/privacy' && r.destination === '/privacy.html');
    expect(at).toBeGreaterThanOrEqual(0);
    expect(at).toBeLessThan(hosting.rewrites.findIndex((r) => r.source === '**'));
    for (const src of ['/privacy', '/privacy.html']) {
      expect(hosting.headers.find((h) => h.source === src)?.headers).toContainEqual({ key: 'Cache-Control', value: 'no-cache' });
    }
  });

  it('has the one new shared key for the row', () => {
    expect(strings['settings.privacy']).toBe('Privacy');
  });
});
