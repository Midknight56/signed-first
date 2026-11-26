// Whole number arithmetic for money, minutes and thousandths (spec 6.1).

function assertSafe(n: number, what: string): number {
  if (!Number.isSafeInteger(n)) throw new RangeError(`${what} is not a safe whole number: ${n}`);
  return n;
}

export function mul(a: number, b: number): number {
  assertSafe(a, 'factor');
  assertSafe(b, 'factor');
  return assertSafe(a * b, 'product');
}

export function add(a: number, b: number): number {
  assertSafe(a, 'term');
  assertSafe(b, 'term');
  return assertSafe(a + b, 'sum');
}

export function sum(values: readonly number[]): number {
  return values.reduce((s, v) => add(s, v), 0);
}

/** n / d rounded to the nearest whole number, halves away from zero. */
export function roundHalfAway(n: number, d: number): number {
  assertSafe(n, 'numerator');
  assertSafe(d, 'divisor');
  if (d <= 0) throw new RangeError('divisor must be above 0');
  const abs = Math.abs(n);
  const out = Math.floor(add(mul(2, abs), d) / mul(2, d));
  return n < 0 && out !== 0 ? -out : out;
}

/** A quantity to thousandths from its decimal digits; null when it is not exact or not above 0. */
export function parseQtyMilli(v: string | number): number | null {
  const s = typeof v === 'number' ? numberToPlain(v) : v.trim();
  if (s === null) return null;
  const m = /^(\d{1,7})(?:\.(\d{1,3}))?$/.exec(s);
  if (!m) return null;
  const whole = Number(m[1]);
  const frac = Number(((m[2] ?? '') + '000').slice(0, 3));
  const out = whole * 1000 + frac;
  return out > 0 && Number.isSafeInteger(out) ? out : null;
}

export function parseMaterialQtyMilli(v: string, clientSupplies: boolean): number | null {
  return clientSupplies && !v.trim() ? 0 : parseQtyMilli(v);
}

function numberToPlain(n: number): string | null {
  if (!Number.isFinite(n) || n <= 0) return null;
  const s = String(n);
  return /e/i.test(s) ? null : s;
}
