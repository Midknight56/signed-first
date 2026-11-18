// @vitest-environment jsdom
// V48 (spec 9.8, kit 2b48d07): a job stopped by App Check or sign in after the one refresh says Blocked, and the
// queue counts it as blocked, not failed and not waiting for signal.
import { it, expect } from 'vitest';
import type { Job } from '../../kit/types';

const job = (status: Job['status'], lastError: string | null): Job => ({
  id: 'j1', kind: 'clause_cards', feature: 'clause_cards', status, attempts: 0, modelIndex: 0, quotaHits: 0, nextTryAt: null,
  claimedBy: null, claimUntil: null, deviceId: 'd', payload: null, payloadRef: null, bytes: 0, approved: true, lastError,
  result: null, createdAt: 1, updatedAt: 1,
} as Job);

it('a blocked job says Blocked, online or not', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  const { jobState } = await import('../../src/ui/screens/more');
  const { t } = await import('../../src/ui/core');
  expect(jobState(job('blocked', 'app_check'), false)).toBe(t('wgu.state.blocked'));
  expect(jobState(job('blocked', 'unauthenticated'), true)).toBe(t('wgu.state.blocked'));
  expect(jobState(job('failed', 'bad_request'), true)).toBe(t('wgu.state.failed'));
});
