// @vitest-environment jsdom
import { expect, it, vi } from 'vitest';
import { createMemoryStore } from '../../kit/store';
import { Ai } from '../../src/app/ai';
import type { Order } from '../../src/app/db';
import { makeWorld, type FeatureId } from '../../src/app/world';
import { TRADES } from '../../src/domain/types';
import { loadShared } from './fixtures';

interface Replay {
  id: string;
  read: FeatureId;
  input: string;
  raw: string[];
  appendTo?: { ask: string; work: string };
  orders?: { works: string[]; status?: Order['status']; days?: number }[];
  shown: { web: unknown };
}

const bank = loadShared<Replay[]>('fixtures/phone-replay-bank.json');

it.each(bank)('$id replays the saved answer through the device read', async (row) => {
  history.replaceState(null, '', '/?fake=1&device=available&cloud=0&net=0');
  const store = createMemoryStore();
  const world = await makeWorld({ store });
  world.queue.stop();
  world.gateState.value = { kind: 'available' };
  let attempts = 0;
  const reply = async () => {
    const text = row.raw[Math.min(attempts++, row.raw.length - 1)];
    if (text === undefined) throw new Error('No saved answer');
    return { text, source: 'device' as const };
  };
  const model = vi.spyOn(world.backend, 'model').mockReturnValue({ generate: reply, stream: reply });
  const app = new Ai(world, { askAdult: async () => false, preview: async () => ({ decision: 'cancel' }) });
  try {
    const actual = await readCase(world, app, row, store);
    if (row.raw.length) expect(attempts).toBeGreaterThan(0);
    expect(actual).toEqual(row.shown.web);
  } finally {
    model.mockRestore();
  }
});

async function readCase(
  { db }: Awaited<ReturnType<typeof makeWorld>>,
  app: Ai,
  row: Replay,
  store: ReturnType<typeof createMemoryStore>,
) {
  const { input } = row;
  if (row.read === 'client_line') return app.splitClient(input.slice(0, 200).trim());
  if (row.read === 'clause_cards') {
    await db.setClause({ text: input.slice(0, 6000), cards: [], status: 'none' });
    const result = await app.readClause();
    const { cards, dropped } = db.clause();
    return { result, cards, dropped: dropped ?? 0 };
  }

  await db.setup({
    businessName: 'Mallow Beam Works', currency: 'CAD', taxLabel: 'Tax', taxBp: 0, markupBp: 0,
    tradeRates: Object.fromEntries(TRADES.map((trade) => [trade, 10000])),
  }, false);
  const job = await db.saveJob({ name: 'Practice renovation', currency: 'CAD' });
  if (row.read === 'scope_draft') {
    const { orderKey } = await db.newDraft(job.jobKey, row.appendTo?.ask ?? input);
    if (row.appendTo) await db.addLine(orderKey, {
      work: row.appendTo.work, trade: 'drywall', qtyMilli: 1000, unit: 'each', credit: false,
    });
    const result = await app.draft(orderKey, row.appendTo ? { quote: input.slice(0, 600) } : {});
    const { lines, daysAdded, droppedLines, leftOut } = db.order(orderKey)!;
    return { result, lines, daysAdded, droppedLines: droppedLines ?? [], leftOut: leftOut ?? [] };
  }

  // Seed saved records so summary reads do not need to go through signing.
  const orders: Record<string, Order> = {};
  const isJob = row.read === 'job_summary';
  for (const group of row.orders ?? [{ works: [input] }]) {
    let order = await db.newDraft(job.jobKey, '');
    for (const work of group.works) {
      order = await db.addLine(order.orderKey, {
        work: work.slice(0, 120).trim(), trade: 'carpentry', qtyMilli: 1000, unit: 'each', credit: false,
      });
    }
    orders[order.orderKey] = { ...order, status: isJob ? group.status ?? 'signed' : 'draft', daysAdded: group.days ?? 0 };
  }
  await store.set('orders', orders);
  await db.load();
  if (isJob) {
    await app.jobSummary(job.jobKey);
    const summary = db.job(job.jobKey)!.summary;
    return summary ? { text: summary.text, source: summary.source } : null;
  }
  expect(row.read).toBe('client_summary');
  const key = Object.keys(orders)[0]!;
  await app.writeIntro(key);
  const { intro, introSource, text } = db.order(key)!.note!;
  return { intro, introSource, text };
}
