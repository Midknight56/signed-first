// Analytics events (spec 4.9): every start has exactly one end, and every end carries its outcome.
import type { Telemetry } from '../../kit/interfaces';

export type Outcome = 'success' | 'failed' | 'cancelled';
type Params = Record<string, string | number>;

export interface Span {
  /** Logs `{name}_done` once; later calls do nothing. */
  end(outcome: Outcome, params?: Params): void;
  readonly open: boolean;
}

/** Logs `{name}_start` and returns the span that ends it. */
export function begin(t: Telemetry, name: string, params?: Params): Span {
  t.log(`${name}_start`, params);
  let open = true;
  return {
    end(outcome, more = {}) {
      if (!open) return;
      open = false;
      t.log(`${name}_done`, { ...more, outcome });
    },
    get open() { return open; },
  };
}

/** Runs `work` inside a span: success when it resolves to something other than the cancel or fail words, failed when it throws. */
export async function within<T>(t: Telemetry, name: string, work: () => Promise<T>, outcomeOf: (v: T) => Outcome = () => 'success', params: (v: T) => Params = () => ({})): Promise<T> {
  const span = begin(t, name);
  try {
    const v = await work();
    span.end(outcomeOf(v), params(v));
    return v;
  } catch (e) {
    span.end('failed');
    throw e;
  }
}

/** Spec 4.9 time buckets. */
export function msBucket(ms: number): 'lt2s' | '2to10s' | '10to30s' | 'gt30s' {
  if (ms < 2000) return 'lt2s';
  if (ms < 10000) return '2to10s';
  if (ms <= 30000) return '10to30s';
  return 'gt30s';
}

/** A whole number for a count parameter, never above 999. */
export const count = (n: number) => Math.min(999, Math.max(0, Math.round(n)));
