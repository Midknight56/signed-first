// Analytics wrapper: only event names and parameters listed in the app's events table get through.
import type { EventsTable, Telemetry } from './interfaces';

export function createTelemetry(o: {
  events: EventsTable;
  /** Current app feature IDs. The built-in model_test is always allowed by the feature rule. */
  featureIds?: () => readonly string[];
  sink: (name: string, params: Record<string, string | number>) => void;
  /** Throw on a refused event (debug builds and tests). */
  strict: boolean;
}): Telemetry {
  let refused = 0;
  const refuse = (why: string): false => {
    refused++;
    if (o.strict) throw new Error(`telemetry: ${why}`);
    return false;
  };
  return {
    log(name, params = {}) {
      const spec = o.events[name];
      if (!spec) return refuse(`"${name}" is not in the events table`);
      for (const [k, v] of Object.entries(params)) {
        const rule = spec[k];
        if (rule === undefined) return refuse(`"${name}" has no parameter "${k}"`);
        if (rule === 'int') {
          if (typeof v !== 'number' || !Number.isInteger(v)) return refuse(`"${name}.${k}" must be a whole number`);
        } else if (rule === 'feature') {
          if (typeof v !== 'string' || (v !== 'model_test' && !o.featureIds?.().includes(v))) {
            return refuse(`"${name}.${k}" must be a registered feature`);
          }
        } else if (!rule.includes(String(v))) {
          return refuse(`"${name}.${k}" must be one of ${rule.join(', ')}`);
        }
      }
      o.sink(name, params);
      return true;
    },
    refused: () => refused,
  };
}

export function msBucket(ms: number): 'lt1s' | '1to5s' | '5to20s' | '20to60s' | 'gt60s' {
  if (ms < 1000) return 'lt1s';
  if (ms < 5000) return '1to5s';
  if (ms < 20000) return '5to20s';
  if (ms <= 60000) return '20to60s';
  return 'gt60s';
}

export const capCount = (n: number) => Math.min(999, Math.max(0, Math.round(n)));
