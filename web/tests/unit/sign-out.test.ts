// Spec 3.19 Sign out: unsynced signed records block an ordinary sign out; unsynced drafts or queued cloud jobs only
// ask "3 changes have not synced. Sign out anyway?"; nothing waiting signs out at once.
import { it, expect } from 'vitest';
import { signOutAsk } from '../../src/domain/account';

it('signed records come first, then other waiting changes, then nothing to ask', () => {
  expect(signOutAsk({ signed: 2, waiting: 3 })).toEqual({ kind: 'signed', n: 2 });
  expect(signOutAsk({ signed: 0, waiting: 3 })).toEqual({ kind: 'changes', n: 3 });
  expect(signOutAsk({ signed: 0, waiting: 0 })).toEqual({ kind: 'none', n: 0 });
});
