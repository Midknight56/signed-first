import { describe, expect, it } from 'vitest';
import { fill } from '../../src/domain/sentences';
import strings from '../../../shared/strings/en.json';

const S = strings as Record<string, string>;

describe('plural forms {name|one|many}', () => {
  it('takes the middle word only for exactly 1', () => {
    const s = '{n} {n|line|lines} left out. {n|It was|They were} not in your words.';
    expect(fill(s, { n: 0 })).toBe('0 lines left out. They were not in your words.');
    expect(fill(s, { n: 1 })).toBe('1 line left out. It was not in your words.');
    expect(fill(s, { n: 2 })).toBe('2 lines left out. They were not in your words.');
  });

  it('leaves a form and a name with no value as they are', () => {
    expect(fill('{n} {n|day|days}', {})).toBe('{n} {n|day|days}');
  });

  it('fills the real strings', () => {
    expect(fill(S['preview.bytes']!, { n: 1 })).toBe('1 byte');
    expect(fill(S['preview.bytes']!, { n: 412 })).toBe('412 bytes');
    expect(fill(S['account.unsyncedSigned']!, { n: 1 })).toBe('1 signed change has not synced.');
    expect(fill(S['home.draftCount']!, { n: 2 })).toBe('2 drafts');
  });

  it('no count is followed by a plural word without a form', () => {
    const nouns = 'changes|lines|cards|days|extras|bytes|drafts|items|jobs|orders|tries|events|requirements|hours|minutes';
    const bare = new RegExp(`\\{(\\w+)\\} (?:\\w+ )?(?:${nouns})\\b`);
    const bad = Object.entries(S).filter(([, v]) => bare.test(v)).map(([k]) => k);
    expect(bad).toEqual([]);
  });
});
