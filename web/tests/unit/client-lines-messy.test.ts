// @vitest-environment jsdom
import { expect, it, vi } from 'vitest';
import fixtures from '../../../shared/fixtures/messy-reads.json';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';

it.each(fixtures.filter((row) => row.expected))('$id reads only supported client details', async ({ input, raw, expected, leftOut }) => {
  history.replaceState(null, '', '/?fake=1&seed=ready&device=available&cloud=0');
  const world = await makeWorld();
  world.queue.stop();
  world.gateState.value = { kind: 'available' };
  const reply = async () => ({ text: raw, source: 'device' as const });
  const model = vi.spyOn(world.backend, 'model').mockReturnValue({
    generate: reply,
    stream: reply,
  });
  const app = new Ai(world, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  try {
    const result = await app.splitClient(input);
    expect(model).toHaveBeenCalled();
    expect(result).toEqual({ fields: expected, leftOut, nothingFilled: !Object.values(expected!).some(Boolean) });
  } finally {
    model.mockRestore();
  }
});
