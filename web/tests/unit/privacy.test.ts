// Analytics privacy (spec 4.9, PRIVACY.md): every event is listed in the privacy text, and no value can hold
// free text, an id, a name or a time.
import { describe, it, expect } from 'vitest';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import events from '../../../shared/tables/events.json';
import { guardCounts } from '../../src/app/world';
import { createTelemetry } from '../../kit/telemetry';

const table = events as unknown as Record<string, Record<string, 'int' | string[]> | null>;
const privacy = readFileSync(join(__dirname, '../../../PRIVACY.md'), 'utf8');

function walk(dir: string): string[] {
  return readdirSync(dir).flatMap((e) => {
    const p = join(dir, e);
    return statSync(p).isDirectory() ? walk(p) : /\.tsx?$/.test(e) ? [p] : [];
  });
}

/** Event names written in the app code: log('x'), begin(t, 'x'), within(t, 'x', ...). */
function namesInCode(): string[] {
  const out = new Set<string>();
  for (const f of walk(join(__dirname, '../../src'))) {
    const s = readFileSync(f, 'utf8');
    for (const m of s.matchAll(/telemetry\.log\('([a-z_]+)'/g)) out.add(m[1]!);
    for (const m of s.matchAll(/\b(?:begin|within|useSpan)\((?:[\w.]+, )?'([a-z_]+)'/g)) { out.add(`${m[1]}_start`); out.add(`${m[1]}_done`); }
    for (const m of s.matchAll(/useView\('([a-z_]+)'/g)) out.add(m[1]!);
  }
  return [...out].sort();
}

const BANNED_KEY = /(^|_)(id|ids|uid|name|text|words|ask|email|phone|address|time|date|at|ts|token|key|url|note|quote|amount|cents|price)$/;

describe('analytics privacy', () => {
  it('every event in the table is listed in PRIVACY.md', () => {
    const missing = Object.keys(table).filter((n) => !privacy.includes(`| \`${n}\` |`));
    expect(missing).toEqual([]);
  });

  it('every event the code logs is in the table, so it is also in PRIVACY.md', () => {
    const found = namesInCode();
    expect(found.length).toBeGreaterThan(40);
    expect(found.filter((n) => !(n in table))).toEqual([]);
  });

  it('no value can hold free text, an id or a time: every value is a count or one of a few fixed words', () => {
    const bad: string[] = [];
    for (const [name, spec] of Object.entries(table)) {
      for (const [k, rule] of Object.entries(spec ?? {})) {
        if (BANNED_KEY.test(k)) bad.push(`${name}.${k}: the name says it may hold personal data or an id`);
        if (rule === 'int') continue;
        if (!Array.isArray(rule)) { bad.push(`${name}.${k}: ${JSON.stringify(rule)} is not a fixed list`); continue; }
        if (rule.length === 0 || rule.length > 12) bad.push(`${name}.${k}: ${rule.length} words; a fixed list has 1 to 12`);
        for (const w of rule) if (!/^[A-Za-z0-9_]{1,24}$/.test(w)) bad.push(`${name}.${k}: "${w}" is not a short fixed word`);
      }
    }
    expect(bad).toEqual([]);
  });

  it('a number above 999, a negative or a fraction is refused in a test build and capped in a release', () => {
    const tbl = { draft_done: { outcome: ['success'], lines: 'int' } } as unknown as Record<string, Record<string, 'int' | string[]>>;
    const got: Array<Record<string, string | number> | undefined> = [];
    const mk = (strict: boolean) => guardCounts(createTelemetry({ events: tbl, sink: (_n, p) => got.push(p), strict }), strict);
    const test = mk(true);
    expect(() => test.log('draft_done', { outcome: 'success', lines: 1763412345678 })).toThrow(/0 to 999/);
    expect(() => test.log('draft_done', { outcome: 'success', lines: -1 })).toThrow(/0 to 999/);
    expect(() => test.log('draft_done', { outcome: 'success', lines: 2.5 })).toThrow(/0 to 999/);
    expect(test.log('draft_done', { outcome: 'success', lines: 3 })).toBe(true);
    mk(false).log('draft_done', { outcome: 'success', lines: 1763412345678 });
    expect(got.at(-1)).toEqual({ outcome: 'success', lines: 999 });
  });

  it('the event ring keeps no time: each entry is only a name and its values', async () => {
    (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&net=0&device=available', hash: '' };
    const { makeWorld } = await import('../../src/app/world');
    const w = await makeWorld();
    w.telemetry.log('ledger_view');
    expect(Object.keys(w.events[0]!).sort()).toEqual(['name', 'params']);
  });
});
