import type { Currency, Line, Material, Unit } from './types';

const SYMBOL: Record<Currency, string> = { CAD: '$', USD: '$', AUD: '$', NZD: '$', GBP: '£', EUR: '€' };
const UNIT_LABEL: Record<Unit, string> = { each: '', m: 'm', m2: 'm²', hour: 'hour', lot: 'lot' };
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function groupThousands(digits: string): string {
  let out = '';
  for (let i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 === 0) out += ',';
    out += digits[i];
  }
  return out;
}

export function fmtMoney(cents: number, currency: Currency): string {
  const abs = Math.abs(cents);
  const whole = Math.floor(abs / 100);
  const frac = String(abs % 100).padStart(2, '0');
  return `${cents < 0 ? '-' : ''}${SYMBOL[currency]}${groupThousands(String(whole))}.${frac}`;
}

export function fmtDelta(cents: number, currency: Currency): string {
  return (cents > 0 ? '+' : '') + fmtMoney(cents, currency);
}

export function daysPhrase(n: number): string {
  return `${n} ${n === 1 ? 'day' : 'days'}`;
}

export function fmtDaysDelta(n: number): string {
  return `+${daysPhrase(n)}`;
}

export function fmtHours(minutes: number): string {
  if (minutes === 0) return 'No labour';
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  if (h === 0) return `${m} min`;
  return m === 0 ? `${h} h` : `${h} h ${m} min`;
}

function trimZeros(s: string): string {
  let end = s.length;
  while (end > 0 && s[end - 1] === '0') end--;
  return s.slice(0, end);
}

export function milliText(qtyMilli: number): string {
  const whole = Math.floor(qtyMilli / 1000);
  const frac = trimZeros(String(qtyMilli % 1000).padStart(3, '0'));
  return frac ? `${whole}.${frac}` : String(whole);
}

export function fmtQty(qtyMilli: number, unit: Unit): string {
  if (qtyMilli === 0) return '';
  const n = milliText(qtyMilli);
  const label = UNIT_LABEL[unit];
  return label ? `${n} ${label}` : n;
}

export function materialName(m: Material): string {
  return m.clientSupplies && m.qtyMilli === 0 ? m.name : `${m.name} x ${fmtQty(m.qtyMilli, m.unit)}`;
}

/** Add client materials whose counts are unstated to a work list. */
export function workWithUncountedMaterials(line: Line): string {
  const names = (line.materials ?? []).filter((m) => m.clientSupplies && m.qtyMilli === 0).map((m) => m.name);
  return [line.work, ...names].join(', ');
}

export function fmtPercent(bp: number): string {
  const whole = Math.floor(bp / 100);
  const frac = trimZeros(String(bp % 100).padStart(2, '0'));
  return `${frac ? `${whole}.${frac}` : whole}%`;
}

export function recordCode(hash: string): string {
  const h = hash.slice(0, 8).toUpperCase();
  return `${h.slice(0, 4)} ${h.slice(4, 8)}`;
}

/** 12 hour time with AM and PM, read from an ISO time at the given offset. */
export function fmtTime(iso: string, offsetMinutes: number): string {
  const local = new Date(Date.parse(iso) + offsetMinutes * 60000);
  const h24 = local.getUTCHours();
  const m = String(local.getUTCMinutes()).padStart(2, '0');
  const h12 = h24 % 12 === 0 ? 12 : h24 % 12;
  return `${h12}:${m} ${h24 < 12 ? 'AM' : 'PM'}`;
}

export function fmtDate(date: string): string {
  const [y, mo, d] = date.slice(0, 10).split('-').map(Number);
  return `${d} ${MONTHS[(mo ?? 1) - 1]} ${y}`;
}

export function fmtOffset(offsetMinutes: number): string {
  const sign = offsetMinutes < 0 ? '-' : '+';
  const a = Math.abs(offsetMinutes);
  return `UTC ${sign}${String(Math.floor(a / 60)).padStart(2, '0')}:${String(a % 60).padStart(2, '0')}`;
}

/** The pieces of a shown amount, each ending after a comma, so a line can break there (R-44: 200% text at 320 wide). */
export function afterCommas(text: string): string[] {
  return text.split(/(?<=,)/);
}
