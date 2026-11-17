// The signing snapshot, the signed core, the record hash and Verify (spec 6.8).
import { canonicalJson, parseCanonical, sha256Hex } from '../domain/canonical';
import { schemaGuard } from '../domain/schemas';
import type { Currency, Line, Rates, Totals } from '../domain/types';
import type { Stroke } from '../domain/signing';

export const APPROVAL_TEXT = 'I approve the work, supplies, price change and days shown here.';

export interface Snapshot {
  jobKey: string;
  orderKey: string;
  revisionKey: string;
  displayLabel: string;
  businessName: string;
  jobName: string;
  clientName: string;
  siteAddress: string;
  currency: Currency;
  askedOn: string;
  approvalText: string;
  lines: Line[];
  rates: Rates;
  totals: Totals;
  daysAdded: number;
  noteText: string;
}

export function buildSnapshot(o: {
  job: { jobKey: string; name: string; clientName?: string; siteAddress?: string; currency: Currency };
  order: { orderKey: string; displayLabel: string; askedOn: string; lines: Line[]; totals: Totals; daysAdded: number; noteText: string };
  rates: Rates;
  businessName: string;
  revisionKey: string;
}): Snapshot {
  const used = new Set(o.order.lines.map((l) => l.trade));
  const tradeRates: Record<string, number> = {};
  for (const t of [...used].sort()) tradeRates[t] = o.rates.tradeRates[t] ?? 0;
  const copy = <T>(v: T): T => JSON.parse(JSON.stringify(v)) as T;
  return {
    jobKey: o.job.jobKey,
    orderKey: o.order.orderKey,
    revisionKey: o.revisionKey,
    displayLabel: o.order.displayLabel,
    businessName: o.businessName,
    jobName: o.job.name,
    clientName: o.job.clientName ?? '',
    siteAddress: o.job.siteAddress ?? '',
    currency: o.job.currency,
    askedOn: o.order.askedOn,
    approvalText: APPROVAL_TEXT,
    lines: copy(o.order.lines),
    rates: { currency: o.rates.currency, taxLabel: o.rates.taxLabel, taxBp: o.rates.taxBp, markupBp: o.rates.markupBp, tradeRates },
    totals: copy(o.order.totals),
    daysAdded: o.order.daysAdded,
    noteText: o.order.noteText,
  };
}

/** Local time with its offset, for example 2026-11-17T14:14:09-05:00. */
export function localIso(d: Date, offsetMinutes: number): string {
  const l = new Date(d.getTime() + offsetMinutes * 60000);
  const p = (n: number) => String(n).padStart(2, '0');
  const a = Math.abs(offsetMinutes);
  const off = `${offsetMinutes < 0 ? '-' : '+'}${p(Math.floor(a / 60))}:${p(a % 60)}`;
  return `${l.getUTCFullYear()}-${p(l.getUTCMonth() + 1)}-${p(l.getUTCDate())}T${p(l.getUTCHours())}:${p(l.getUTCMinutes())}:${p(l.getUTCSeconds())}${off}`;
}

export interface SignedRecord {
  core: Record<string, unknown>;
  signedCoreJson: string;
  strokesDigest: string;
  recordHash: string;
}

export async function signRecord(
  s: Snapshot,
  o: { signerName: string; strokes: Stroke[]; signedAtDevice: string; offsetMinutes: number },
): Promise<SignedRecord> {
  const strokesDigest = await sha256Hex(canonicalJson(o.strokes));
  const core = {
    version: 2,
    ...s,
    workNotStartedDeclared: true,
    signerName: o.signerName.trim(),
    signedAtDevice: o.signedAtDevice,
    signedZoneOffsetMinutes: o.offsetMinutes,
    strokesDigest,
  };
  const check = schemaGuard().check('signed-core.schema.json', core);
  if (!check.ok) throw new Error(`signed core: ${check.errors.map((e) => `${e.path} ${e.rule}`).join(', ')}`);
  const signedCoreJson = canonicalJson(core);
  return { core, signedCoreJson, strokesDigest, recordHash: await sha256Hex(signedCoreJson) };
}

export interface SavedRecord {
  signedCoreJson: string;
  recordHash: string;
  strokes: Stroke[];
  totals: Totals;
  signerName: string;
  displayLabel: string;
}

export async function verifyRecord(r: SavedRecord): Promise<boolean> {
  try {
    const core = parseCanonical(r.signedCoreJson) as Record<string, unknown>;
    if (!schemaGuard().check('signed-core.schema.json', core).ok) return false;
    if (canonicalJson(core) !== r.signedCoreJson) return false;
    if ((await sha256Hex(canonicalJson(r.strokes))) !== core.strokesDigest) return false;
    if ((await sha256Hex(r.signedCoreJson)) !== r.recordHash) return false;
    if (canonicalJson(core.totals) !== canonicalJson(r.totals)) return false;
    return core.signerName === r.signerName && core.displayLabel === r.displayLabel;
  } catch {
    return false;
  }
}
