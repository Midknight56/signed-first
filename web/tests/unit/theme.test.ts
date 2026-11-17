// Every colour, size, radius, space and icon lives in src/theme. A screen or styles.css that writes a raw value fails here.
import { readFileSync, readdirSync, statSync } from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

const src = path.resolve(__dirname, '../../src');
const walk = (d: string): string[] => readdirSync(d).flatMap((f) => { const p = path.join(d, f); return statSync(p).isDirectory() ? walk(p) : [p]; });
const rel = (p: string) => path.relative(src, p).split(path.sep).join('/');

const COLOUR = /#[0-9a-fA-F]{3}(?:[0-9a-fA-F]{3})?(?:[0-9a-fA-F]{2})?\b|\b(?:rgba?|hsla?|hwb|oklch|lab)\(/;
const SIZE = /\b\d+(?:\.\d+)?(?:px|rem|em|pt|vh|vw|dvh)\b/;
const SCREEN_ONLY: Array<[RegExp, string]> = [
  [/\bstyle="/, 'fixed inline style'],
  [/<svg\b/, 'drawn icon or art'],
  [/matchMedia\(\s*['"`]\(/, 'raw screen width'],
];

function faults(file: string, text: string): string[] {
  const out: string[] = [];
  const screen = file.endsWith('.tsx') && !file.startsWith('theme/');
  const css = file.endsWith('.css') && !file.startsWith('theme/');
  text.split('\n').forEach((line, i) => {
    const at = `${file}:${i + 1}`;
    if (screen || css) {
      if (COLOUR.test(line)) out.push(`${at} raw colour: ${line.trim().slice(0, 80)}`);
      if (SIZE.test(line) && !(css && line.trim().startsWith('@media'))) out.push(`${at} raw size: ${line.trim().slice(0, 80)}`);
    }
    if (screen) for (const [re, what] of SCREEN_ONLY) if (re.test(line)) out.push(`${at} ${what}: ${line.trim().slice(0, 80)}`);
  });
  return out;
}

describe('theme', () => {
  it('no raw colour, size, inline style, icon or screen width outside src/theme', () => {
    const files = walk(src).filter((p) => /\.(tsx|css)$/.test(p));
    expect(files.length).toBeGreaterThan(5);
    const all = files.flatMap((p) => faults(rel(p), readFileSync(p, 'utf8')));
    expect(all).toEqual([]);
  });

  it('the check catches each kind of fault', () => {
    expect(faults('ui/screens/x.tsx', '<p style="font-weight:600">a</p>')).toHaveLength(1);
    expect(faults('ui/screens/x.tsx', 'const c = "#C8372D";')).toHaveLength(1);
    expect(faults('ui/screens/x.tsx', 'width: 12px')).toHaveLength(1);
    expect(faults('ui/screens/x.tsx', '<svg viewBox="0 0 1 1" />')).toHaveLength(1);
    expect(faults('ui/screens/x.tsx', "matchMedia('(min-width: 900px)')")).toHaveLength(2);
    expect(faults('styles.css', '.a { color: rgba(0, 0, 0, 0.5); }')).toHaveLength(1);
    expect(faults('styles.css', '@media (min-width: 900px) {')).toEqual([]);
    expect(faults('theme/tokens.css', '--bg: #FBF7EE; --tap: 48px;')).toEqual([]);
    expect(faults('ui/screens/x.tsx', "go('#/home'); <a href={`#${href}`}>")).toEqual([]);
  });
});
