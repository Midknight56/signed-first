import { beforeAll, describe, expect, it } from 'vitest';

// Two asks at once (the What goes up sheet): the second must not overwrite the first, which then waited forever.
// Asks go one at a time; the second shows when the first is answered.
beforeAll(() => { const g = globalThis as Record<string, unknown>; g.document = { activeElement: null, body: {} }; g.location = { hash: '', pathname: '/', search: '' }; g.addEventListener = () => {}; g.history = { replaceState: () => {}, pushState: () => {} }; });

const blank = (() => null) as never;
const tick = () => new Promise((r) => setTimeout(r, 0));

describe('two asks at once', () => {
  it('shows the second ask only after the first is answered, and both get their answer', async () => {
    const core = await import('../../src/ui/core');
    const a = core.queueSheet<string>(blank);
    const b = core.queueSheet<string>(blank);
    await tick();
    const first = core.sheet.value;
    expect(first).not.toBeNull();
    core.closeSheet('one');
    expect(await a).toBe('one');
    await tick();
    expect(core.sheet.value).not.toBeNull();
    expect(core.sheet.value).not.toBe(first);
    core.closeSheet('two');
    expect(await b).toBe('two');
  });

  it('a sheet that replaces an open one answers the first with nothing, so it never hangs', async () => {
    const core = await import('../../src/ui/core');
    const a = core.openSheet<string>(blank);
    const b = core.openSheet<string>(blank);
    expect(await Promise.race([a, new Promise((r) => setTimeout(() => r('hung'), 200))])).toBeUndefined();
    core.closeSheet('b');
    expect(await b).toBe('b');
  });
});
