// @vitest-environment jsdom
import { expect, it, vi } from 'vitest';
import fixtures from '../../../shared/fixtures/messy-reads.json';
import bank from '../../../shared/fixtures/phone-replay-bank.json';
import { Ai } from '../../src/app/ai';
import { makeWorld } from '../../src/app/world';

const shownById = new Map(bank.map((row) => [row.id, row.shown.web]));

it.each(fixtures.filter((row) => row.expected))('$id reads only supported client details', async ({ id, input, raw }) => {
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
    expect(result).toEqual(shownById.get(id));
  } finally {
    model.mockRestore();
  }
});
