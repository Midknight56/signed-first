// @vitest-environment jsdom
// A select draws the kit's down arrow (keyboard_arrow_down) in place of the browser's: every select on a screen is the
// Select part from ui/core.tsx, never a bare <select>.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { ICONS } from '../../src/ui/icons.gen';

const screens = join(__dirname, '..', '..', 'src', 'ui', 'screens');

describe('Select part', () => {
  it('no screen holds a bare <select>', () => {
    const bare = readdirSync(screens)
      .filter((f) => f.endsWith('.tsx'))
      .flatMap((f) => readFileSync(join(screens, f), 'utf8').split(/\r?\n/).map((line, i) => ({ f, line, n: i + 1 })))
      .filter((l) => /<select[\s>]/.test(l.line))
      .map((l) => `${l.f}:${l.n}`);
    expect(bare).toEqual([]);
  });

  it('the icon table has the down arrow', () => {
    expect(Object.keys(ICONS)).toContain('keyboard_arrow_down');
  });

  it('Select wraps a select with the arrow and keeps every attribute', async () => {
    const { Select } = await import('../../src/ui/core');
    const node = Select({ value: 'a', id: 'x', children: [] } as Parameters<typeof Select>[0]) as unknown as { props: { class: string; children: Array<{ type: unknown; props: Record<string, unknown> }> } };
    expect(node.props.class).toBe('select-wrap');
    const [select, arrow] = node.props.children;
    expect(select!.type).toBe('select');
    expect(select!.props.id).toBe('x');
    expect(select!.props.value).toBe('a');
    expect((arrow!.props as { name?: string }).name).toBe('keyboard_arrow_down');
  });
});
