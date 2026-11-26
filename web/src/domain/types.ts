export type Currency = 'CAD' | 'USD' | 'GBP' | 'AUD' | 'NZD' | 'EUR';
export type Unit = 'each' | 'm' | 'm2' | 'hour' | 'lot';
export type Trade = 'carpentry' | 'electrical' | 'plumbing' | 'drywall' | 'flooring' | 'demolition' | 'hvac' | 'exterior';
export const TRADES: readonly Trade[] = ['carpentry', 'electrical', 'plumbing', 'drywall', 'flooring', 'demolition', 'hvac', 'exterior'];
export const CURRENCIES: readonly Currency[] = ['CAD', 'USD', 'GBP', 'AUD', 'NZD', 'EUR'];

export interface Rates {
  currency: Currency;
  taxLabel: string;
  taxBp: number;
  markupBp: number;
  tradeRates: Partial<Record<string, number>>;
}

export interface Material {
  name: string;
  /** Zero means the count is unknown and is only valid for client supplies. */
  qtyMilli: number;
  unit: Unit;
  clientSupplies: boolean;
  itemId?: string;
  unitPriceCents?: number;
  priceFrom: 'book' | 'typed' | 'client' | 'none';
}

export interface LineCalc {
  labourCents: number;
  materialsCents: number;
  markupCents: number;
  lineCents: number;
}

export interface Line {
  id: string;
  work: string;
  source: string;
  trade: Trade;
  /** Zero means the quantity is blank and needs to be entered. */
  qtyMilli: number;
  unit: Unit;
  credit: boolean;
  taskItemId?: string;
  minutes?: number;
  minutesFrom?: 'stated' | 'book' | 'typed';
  bundledUnitCents: number;
  materials: Material[];
  calc?: LineCalc;
  needs: string[];
}

export interface Totals {
  complete: boolean;
  labourCents: number;
  materialsCents: number;
  markupCents: number;
  subtotalCents: number;
  taxCents: number;
  totalCents: number;
}

export interface PriceItem {
  id: string;
  kind: 'task' | 'material';
  name: string;
  aliases?: string[];
  trade?: Trade;
  unit: Unit;
  minutesPerUnit?: number;
  unitPriceCents: number;
  currency?: Currency;
  clientCanSupply?: boolean;
  confirmed?: boolean;
}
