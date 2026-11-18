// Spec 4.9: one start, exactly one end with its outcome; only listed names and values get through.
import { describe, it, expect } from 'vitest';
import { createTelemetry } from '../../kit/telemetry';
import { begin, within, msBucket } from '../../src/app/track';
import { loadShared } from './fixtures';

const table = loadShared<Record<string, Record<string, 'int' | string[]>>>('tables/events.json');
const make = () => {
  const out: Array<[string, Record<string, string | number>]> = [];
  return { out, t: createTelemetry({ events: table, sink: (n, p) => out.push([n, p]), strict: true }) };
};

describe('analytics events (spec 4.9)', () => {
  it('every start event in the table has a done event, and every done event has an outcome', () => {
    // delete_data_start alone has no end: Delete my data clears the ring and writes nothing after it.
    for (const name of Object.keys(table).filter((n) => n.endsWith('_start') && n !== 'delete_data_start')) {
      const done = table[name.replace(/_start$/, '_done')];
      expect(done, name).toBeDefined();
      expect(done!.outcome, name).toEqual(['success', 'failed', 'cancelled']);
    }
  });

  it('a span ends once; a second end is ignored', () => {
    const { out, t } = make();
    const s = begin(t, 'sign');
    s.end('success', { signal: 'offline' });
    s.end('cancelled');
    expect(out).toEqual([['sign_start', {}], ['sign_done', { signal: 'offline', outcome: 'success' }]]);
    expect(s.open).toBe(false);
  });

  it('a thrown error ends the span as failed', async () => {
    const { out, t } = make();
    await expect(within(t, 'pdf', async () => { throw new Error('x'); })).rejects.toThrow();
    expect(out.map((e) => e[0])).toEqual(['pdf_start', 'pdf_done']);
    expect(out[1]![1].outcome).toBe('failed');
  });

  it('a value that is not listed is refused in a test build', () => {
    const { t } = make();
    expect(() => t.log('sign_done', { signal: 'somewhere', outcome: 'success' })).toThrow();
    expect(() => t.log('draft_done', { lines: 'two', outcome: 'success' })).toThrow();
  });

  it('time buckets', () => {
    expect([msBucket(0), msBucket(1999), msBucket(2000), msBucket(29999), msBucket(30000), msBucket(30001)]).toEqual(['lt2s', 'lt2s', '2to10s', '10to30s', '10to30s', 'gt30s']);
  });
});
