// Delete my data on this device goes through the kit's deleteDeviceData (spec 4.8): every key value store key, the
// ledger, the jobs queued on this device, then the app state is empty.
import { it, expect } from 'vitest';

it('wipeDevice empties the key value store, the ledger and the queued jobs', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const w = await makeWorld();
  await w.kv.set('kit.skip_preview.scope_draft', true);
  await w.ledger.record({ feature: 'scope_draft', source: 'device', ok: true, ms: 10 } as never);
  await w.queue.enqueue('clause_cards', 'clause_cards', { prompt: 'p' } as never, { bytes: 1 });
  expect((await w.jobStore.list()).length).toBe(1);

  await w.wipeDevice();

  expect(await w.kv.keys()).toEqual([]);
  expect(await w.ledger.list()).toEqual([]);
  expect(await w.jobStore.list()).toEqual([]);
  expect(Object.keys(w.db.state.value.jobs)).toEqual([]);
});
