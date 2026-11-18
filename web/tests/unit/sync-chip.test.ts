import { describe, expect, it } from 'vitest';
import { syncLabel } from '../../src/ui/syncLabel';

// Spec B top bar (lead 18 Nov): with signal, records the account has not taken yet are "not saved to your account yet";
// "waiting for signal" is only for no signal; no signal and nothing waiting says "No signal".
describe('sync chip words', () => {
  it('online with records not taken says not saved to your account yet', () => {
    expect(syncLabel(true, 20)).toBe('20 not saved to your account yet');
  });
  it('offline with records waiting says waiting for signal', () => {
    expect(syncLabel(false, 3)).toBe('3 waiting for signal');
  });
  it('offline with nothing waiting says No signal, online with nothing says Saved', () => {
    expect(syncLabel(false, 0)).toBe('No signal');
    expect(syncLabel(true, 0)).toBe('Saved');
  });
});
