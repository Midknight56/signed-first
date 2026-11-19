// @vitest-environment jsdom
// SF-PARITY W4 (spec 3.19 Sign out): drafts not synced count as changes, with queued cloud jobs. The count of drafts
// comes from Firestore's pending writes (src/app/sync.ts pendingChanges, emulator test tests/rules/sync.test.ts).
import { it, expect } from 'vitest';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

it('drafts waiting in the cloud cache ask "Sign out anyway?" even with no cloud job queued', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  const { changesWaiting } = await import('../../src/ui/screens/more');
  const { signOutAsk } = await import('../../src/domain/account');
  const { t } = await import('../../src/ui/core');
  const n = await changesWaiting({ cloud: { pending: async () => 3 } }, 0);
  expect(n).toBe(3);
  expect(signOutAsk({ signed: 0, waiting: n })).toEqual({ kind: 'changes', n: 3 });
  expect(t('account.unsynced', { n })).toBe('3 changes have not synced. Sign out anyway?');
  expect(await changesWaiting({ cloud: { pending: async () => 2 } }, 1)).toBe(3);
  expect(await changesWaiting({}, 1)).toBe(1);
  expect(await changesWaiting({ cloud: { pending: async () => { throw new Error('closed'); } } }, 1)).toBe(1);
});

it('Sign out asks with that count', () => {
  const src = readFileSync(join(process.cwd(), 'src/ui/screens/more.tsx'), 'utf8');
  expect(src).toContain('signOutAsk({ signed: db.unsyncedSigned(), waiting: await changesWaiting(w, waitingCount.value) })');
});
