import { add, mul, roundHalfAway, sum } from './numbers';
import type { Currency, Line, LineCalc, Material, Rates, Totals } from './types';

export const MAX_LINE_MINUTES = 6000;

/** Needs flags set outside pricing; pricing keeps them as they are. */
const KEPT_NEEDS = new Set(['credit']);
const NEED_ORDER = ['qty', 'hours', 'trade', 'credit', 'confirm'];

export function needsQuantity(line: Pick<Line, 'needs'>): boolean {
  return line.needs?.includes('qty') === true;
}

export function hasBlankQuantity(lines: readonly Line[]): boolean {
  return lines.some(needsQuantity);
}

export function ratesFromBusiness(b: {
  currency: Currency;
  taxLabel: string;
  taxBp: number;
  markupBp: number;
  tradeRates: Record<string, number>;
}): Rates {
  return { currency: b.currency, taxLabel: b.taxLabel, taxBp: b.taxBp, markupBp: b.markupBp, tradeRates: { ...b.tradeRates } };
}

export interface PricedLine {
  calc: LineCalc;
  needs: string[];
}

function rank(n: string): number {
  const i = NEED_ORDER.indexOf(n);
  return i === -1 ? NEED_ORDER.length : i;
}

function orderNeeds(needs: string[]): string[] {
  return [...new Set(needs)].sort((a, b) => rank(a) - rank(b) || a.localeCompare(b));
}

const signed = (sign: number, v: number): number => (v === 0 ? 0 : sign * v);

/**
 * Spec 6.2 step 3: the usual job's own bundled materials for the line, shown as "Other materials supplied by
 * contractor", apart from the named materials (never the line's whole materialsCents, which counts those too).
 */
export function bundledCents(line: Pick<Line, 'bundledUnitCents' | 'qtyMilli'>): number {
  return roundHalfAway(mul(line.bundledUnitCents, line.qtyMilli), 1000);
}

export function materialCents(m: Material): number | null {
  if (m.clientSupplies) return 0;
  if ((m.priceFrom === 'book' || m.priceFrom === 'typed') && m.unitPriceCents !== undefined) {
    return roundHalfAway(mul(m.unitPriceCents, m.qtyMilli), 1000);
  }
  return null;
}

export function priceLine(line: Line, rates: Rates, unconfirmed: ReadonlySet<string>): PricedLine {
  const needs: string[] = (line.needs ?? []).filter((n) => KEPT_NEEDS.has(n));
  if (line.qtyMilli === 0) needs.push('qty');
  const sign = line.credit ? -1 : 1;
  const rate = rates.tradeRates[line.trade] ?? 0;

  let labour = 0;
  const minutes = line.minutes;
  if (minutes === undefined || minutes < 0 || minutes > MAX_LINE_MINUTES) {
    needs.push('hours');
    if (rate <= 0) needs.push('trade');
  } else if (minutes > 0) {
    if (rate <= 0) needs.push('trade');
    else labour = roundHalfAway(mul(minutes, rate), 60);
  }

  let materials = bundledCents(line);
  line.materials.forEach((m, i) => {
    const cents = materialCents(m);
    if (cents === null) needs.push(`price:${i}`);
    else materials = add(materials, cents);
  });

  const markup = roundHalfAway(mul(materials, rates.markupBp), 10000);
  const usesUnconfirmed =
    (line.taskItemId !== undefined && unconfirmed.has(line.taskItemId)) ||
    line.materials.some((m) => !m.clientSupplies && m.itemId !== undefined && unconfirmed.has(m.itemId));
  if (usesUnconfirmed) needs.push('confirm');

  return {
    calc: {
      labourCents: signed(sign, labour),
      materialsCents: signed(sign, materials),
      markupCents: signed(sign, markup),
      lineCents: signed(sign, add(add(labour, materials), markup)),
    },
    needs: orderNeeds(needs),
  };
}

export interface PricedOrder {
  lines: Line[];
  totals: Totals;
}

/** Prices every line (unless reprice is false) and sums the order (spec 6.2). */
export function priceOrder(
  lines: readonly Line[],
  rates: Rates,
  unconfirmed: ReadonlySet<string>,
  opts: { reprice?: boolean } = {},
): PricedOrder {
  const reprice = opts.reprice !== false;
  const out: Line[] = lines.map((l) => {
    if (!reprice && l.calc && l.qtyMilli !== 0 && !needsQuantity(l)) return { ...l, needs: l.needs ?? [] };
    const p = priceLine(l, rates, unconfirmed);
    return { ...l, calc: p.calc, needs: p.needs };
  });
  const pick = (k: keyof LineCalc) => sum(out.map((l) => l.calc![k]));
  const subtotalCents = pick('lineCents');
  const taxCents = roundHalfAway(mul(subtotalCents, rates.taxBp), 10000);
  return {
    lines: out,
    totals: {
      complete: out.length > 0 && out.every((l) => l.needs.length === 0),
      labourCents: pick('labourCents'),
      materialsCents: pick('materialsCents'),
      markupCents: pick('markupCents'),
      subtotalCents,
      taxCents,
      totalCents: add(subtotalCents, taxCents),
    },
  };
}
