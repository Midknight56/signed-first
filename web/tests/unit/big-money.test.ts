// R-44: a big amount at 200% text on a 320 wide phone breaks after a thousands comma, never inside a group of digits.
import { describe, expect, it } from 'vitest';
import { afterCommas } from '../../src/domain/format';

describe('afterCommas', () => {
  it('splits a big amount after each comma and keeps every character', () => {
    expect(afterCommas('Now $48,626.96')).toEqual(['Now $48,', '626.96']);
    expect(afterCommas('+$1,234,567.00, +2 days')).toEqual(['+$1,', '234,', '567.00,', ' +2 days']);
    expect(afterCommas('+$126.96').join('')).toBe('+$126.96');
  });
});
