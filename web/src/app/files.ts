// The PDF and the ledger files (spec 6.9). One layout function, a thin renderer.
import { PDFDocument, rgb, type PDFFont, type PDFPage } from 'pdf-lib';
import fontkit from '@pdf-lib/fontkit';
import { parseCanonical } from '../domain/canonical';
import { csvCell } from '../domain/signing';
import { fmtDate, fmtDelta, fmtHours, fmtMoney, fmtOffset, fmtPercent, fmtQty, fmtTime, recordCode, daysPhrase } from '../domain/format';
import { sum } from '../domain/numbers';
import type { Currency, Line, Rates, Totals } from '../domain/types';
import type { Stroke } from '../domain/signing';
import { APPROVAL_TEXT } from './record';
import { app } from '../ui/core';
import { within } from './track';
import type { Order } from './db';

export interface PdfSource {
  label: string;
  orderKey: string;
  businessName: string;
  jobName: string;
  clientName: string;
  siteAddress: string;
  currency: Currency;
  askedOn: string;
  lines: Line[];
  rates: Rates;
  totals: Totals;
  daysAdded: number;
  noteText: string;
  kind: 'signed' | 'void' | 'draft' | 'refused';
  voidReason?: string;
  refusedAt?: { iso: string; offset: number };
  signer?: { name: string; iso: string; offset: number; strokes: Stroke[]; hash: string };
}

/** A signed or void order reads only its signedCoreJson (V31). */
export function pdfSource(o: Order): PdfSource {
  const db = app.w.db;
  if ((o.status === 'signed' || o.status === 'void') && o.signedCoreJson && o.signature) {
    const c = parseCanonical(o.signedCoreJson) as Record<string, any>;
    return {
      label: c.displayLabel, orderKey: c.orderKey, businessName: c.businessName, jobName: c.jobName, clientName: c.clientName, siteAddress: c.siteAddress,
      currency: c.currency, askedOn: c.askedOn, lines: c.lines, rates: c.rates, totals: c.totals, daysAdded: c.daysAdded, noteText: c.noteText,
      kind: o.status === 'void' ? 'void' : 'signed', ...(o.voidReason ? { voidReason: o.voidReason } : {}),
      signer: { name: c.signerName, iso: c.signedAtDevice, offset: c.signedZoneOffsetMinutes, strokes: o.signature.strokes, hash: o.signature.recordHash },
    };
  }
  const job = db.job(o.jobKey)!;
  return {
    label: o.displayLabel, orderKey: o.orderKey, businessName: db.business()?.businessName ?? '', jobName: job.name, clientName: job.clientName ?? '', siteAddress: job.siteAddress ?? '',
    currency: o.rates.currency, askedOn: o.askedOn, lines: o.lines, rates: o.rates, totals: o.totals, daysAdded: o.daysAdded, noteText: o.note?.text ?? '',
    kind: o.status === 'declined' ? 'refused' : 'draft',
    ...(o.declinedAtDevice ? { refusedAt: { iso: o.declinedAtDevice, offset: offsetOf(o.declinedAtDevice) } } : {}),
  };
}

function offsetOf(iso: string): number {
  const m = /([+-])(\d{2}):(\d{2})$/.exec(iso);
  return m ? (m[1] === '-' ? -1 : 1) * (Number(m[2]) * 60 + Number(m[3])) : 0;
}

export type PdfItem =
  | { k: 'text'; text: string; size: number; bold?: boolean; align?: 'left' | 'right'; col?: [number, number]; indent?: number; keep?: string }
  | { k: 'row'; cells: [string, string, string, string]; header?: boolean; indent?: boolean }
  | { k: 'rule' }
  | { k: 'gap'; h: number }
  | { k: 'signature'; strokes: Stroke[]; keep: string }
  | { k: 'banner'; text: string };

/** The shared layout: a list of items, top to bottom (the parity test compares the text). */
export function buildPdfModel(s: PdfSource): PdfItem[] {
  const cur = s.currency;
  const out: PdfItem[] = [];
  if (s.kind === 'void') out.push({ k: 'banner', text: `VOID: ${s.voidReason ?? ''}` });
  if (s.kind === 'draft') out.push({ k: 'banner', text: 'DRAFT, not signed' });
  out.push({ k: 'text', text: s.businessName, size: 18, bold: true }, { k: 'text', text: s.label, size: 18, bold: true, align: 'right' });
  for (const x of [s.jobName, s.clientName, s.siteAddress]) if (x) out.push({ k: 'text', text: x, size: 10 });
  out.push({ k: 'text', text: `Asked ${fmtDate(s.askedOn)}`, size: 10 }, { k: 'rule' });
  out.push({ k: 'row', header: true, cells: ['Work', 'How many', 'Hours', 'Amount'] });
  for (const l of s.lines) {
    const amt = l.calc ? (l.credit ? fmtDelta(-Math.abs(l.calc.lineCents), cur) : fmtMoney(l.calc.lineCents, cur)) : '';
    out.push({ k: 'row', cells: [l.work, fmtQty(l.qtyMilli, l.unit), l.minutes !== undefined ? fmtHours(l.minutes) : '', amt] });
    for (const m of l.materials) {
      out.push({ k: 'row', indent: true, cells: [m.clientSupplies ? `${m.name} x ${fmtQty(m.qtyMilli, m.unit)}, client supplies` : `${m.name} x ${fmtQty(m.qtyMilli, m.unit)}`, '', '', m.clientSupplies || m.unitPriceCents === undefined ? '' : fmtMoney(m.unitPriceCents * (m.qtyMilli / 1000), cur)] });
    }
    if (l.bundledUnitCents > 0) out.push({ k: 'row', indent: true, cells: ['Other materials supplied by contractor', '', '', ''] });
  }
  out.push({ k: 'gap', h: 8 });
  const tot: Array<[string, number, boolean?]> = [
    ['Labour', s.totals.labourCents], ['Materials', s.totals.materialsCents], [`Markup ${fmtPercent(s.rates.markupBp)}`, s.totals.markupCents],
    ['Subtotal', s.totals.subtotalCents], [`${s.rates.taxLabel} ${fmtPercent(s.rates.taxBp)}`, s.totals.taxCents], ['Total', s.totals.totalCents, true],
  ];
  for (const [label, cents, big] of tot) out.push({ k: 'text', text: `${label}   ${big ? fmtDelta(cents, cur) : fmtMoney(cents, cur)}`, size: big ? 14 : 10, bold: !!big, align: 'right', keep: 'totals' });
  out.push({ k: 'text', text: `Days added: ${s.daysAdded}`, size: 10 }, { k: 'gap', h: 8 });
  out.push({ k: 'text', text: 'For the client', size: 11, bold: true }, { k: 'text', text: s.noteText, size: 11 }, { k: 'gap', h: 8 });
  if (s.kind === 'refused' && s.refusedAt) {
    out.push({ k: 'text', text: `Refused by the client, ${fmtTime(s.refusedAt.iso, s.refusedAt.offset)}, ${fmtDate(s.refusedAt.iso)}`, size: 11, bold: true });
  } else if (s.signer) {
    out.push({ k: 'text', text: APPROVAL_TEXT, size: 11, keep: 'sign' }, { k: 'text', text: 'Declared: the work has not started.', size: 10, keep: 'sign' });
    out.push({ k: 'signature', strokes: s.signer.strokes, keep: 'sign' });
    out.push({ k: 'text', text: `Signed by ${s.signer.name}`, size: 11, keep: 'sign' });
    out.push({ k: 'text', text: `Signed ${fmtTime(s.signer.iso, s.signer.offset)}, ${fmtDate(s.signer.iso)} (${fmtOffset(s.signer.offset)})`, size: 10, keep: 'sign' });
  }
  return out;
}

async function fonts(doc: PDFDocument): Promise<{ regular: PDFFont; bold: PDFFont }> {
  doc.registerFontkit(fontkit);
  const get = async (f: string) => new Uint8Array(await (await fetch(`/fonts/${f}`)).arrayBuffer());
  return { regular: await doc.embedFont(await get('Barlow-Regular.ttf'), { subset: true }), bold: await doc.embedFont(await get('Barlow-SemiBold.ttf'), { subset: true }) };
}

function wrap(text: string, font: PDFFont, size: number, width: number): string[] {
  const out: string[] = [];
  for (const para of text.split('\n')) {
    let cur = '';
    for (const word of para.split(/\s+/)) {
      const next = cur ? `${cur} ${word}` : word;
      if (font.widthOfTextAtSize(next, size) <= width || !cur) cur = next;
      else { out.push(cur); cur = word; }
    }
    out.push(cur);
  }
  return out;
}

/** Characters the embedded font cannot draw (V57). */
export async function missingGlyphs(texts: string[]): Promise<string[]> {
  const doc = await PDFDocument.create();
  const f = await fonts(doc);
  const bad = new Set<string>();
  for (const s of texts) for (const ch of s) {
    try { f.regular.encodeText(ch); if (f.regular.widthOfTextAtSize(ch, 10) === 0 && ch.trim()) bad.add(ch); } catch { bad.add(ch); }
  }
  return [...bad];
}

export async function renderPdf(...a: Parameters<typeof renderPdfRun>): Promise<Uint8Array> {
  return within(app.w.telemetry, 'pdf', () => renderPdfRun(...a));
}

async function renderPdfRun(items: PdfItem[], footer: { label: string; orderKey: string; hash?: string } | null, currency: Currency, title: string): Promise<Uint8Array> {
  const doc = await PDFDocument.create();
  doc.setTitle(title);
  doc.setProducer('Signed First');
  doc.setCreator('Signed First');
  const f = await fonts(doc);
  const [W, H] = currency === 'CAD' || currency === 'USD' ? [612, 792] : [595, 842];
  const M = 48;
  const TW = W - 2 * M;
  const colW = [0.52, 0.14, 0.14, 0.2].map((x) => x * TW);
  const ink = rgb(0.086, 0.196, 0.31);
  let page: PDFPage = doc.addPage([W, H]);
  let y = H - M;
  const bottom = M + 40;
  const pages: PDFPage[] = [page];
  let header: PdfItem | null = null;
  const newPage = () => {
    page = doc.addPage([W, H]);
    pages.push(page);
    y = H - M;
    if (header) draw(header, true);
  };
  const heightOf = (it: PdfItem): number => {
    if (it.k === 'text') return wrap(it.text, it.bold ? f.bold : f.regular, it.size, TW).length * it.size * 1.25;
    if (it.k === 'row') return Math.max(...it.cells.map((c, i) => wrap(c, it.header ? f.bold : f.regular, 10, colW[i]! - 6 - (i === 0 && it.indent ? 12 : 0)).length)) * 12.5 + 4;
    if (it.k === 'signature') return 84;
    if (it.k === 'banner') return 24;
    if (it.k === 'gap') return it.h;
    return 8;
  };
  function draw(it: PdfItem, repeat = false): void {
    if (it.k === 'row' && it.header && !repeat) header = it;
    const h = heightOf(it);
    if (y - h < bottom && !repeat) newPage();
    if (it.k === 'text') {
      const font = it.bold ? f.bold : f.regular;
      for (const line of wrap(it.text, font, it.size, TW)) {
        const w = font.widthOfTextAtSize(line, it.size);
        page.drawText(line, { x: it.align === 'right' ? W - M - w : M, y: y - it.size, size: it.size, font, color: ink });
        y -= it.size * 1.25;
      }
      return;
    }
    if (it.k === 'row') {
      let x = M;
      let maxLines = 1;
      it.cells.forEach((c, i) => {
        const font = it.header ? f.bold : f.regular;
        const ind = i === 0 && it.indent ? 12 : 0;
        const lines = wrap(c, font, 10, colW[i]! - 6 - ind);
        maxLines = Math.max(maxLines, lines.length);
        lines.forEach((ln, j) => {
          const w = font.widthOfTextAtSize(ln, 10);
          page.drawText(ln, { x: i === 3 ? x + colW[i]! - w : x + ind, y: y - 10 - j * 12.5, size: 10, font, color: ink });
        });
        x += colW[i]!;
      });
      y -= maxLines * 12.5 + 4;
      return;
    }
    if (it.k === 'rule') { page.drawLine({ start: { x: M, y: y - 4 }, end: { x: W - M, y: y - 4 }, thickness: 1, color: rgb(0.62, 0.72, 0.84) }); y -= 8; return; }
    if (it.k === 'gap') { y -= it.h; return; }
    if (it.k === 'banner') { page.drawText(it.text, { x: M, y: y - 16, size: 16, font: f.bold, color: rgb(0.78, 0.22, 0.18) }); y -= 24; return; }
    if (it.k === 'signature') {
      const bx = M, by = y - 80, bw = 240, bh = 80;
      page.drawRectangle({ x: bx, y: by, width: bw, height: bh, borderColor: rgb(0.62, 0.72, 0.84), borderWidth: 1 });
      for (const s of it.strokes) {
        for (let i = 3; i < s.p.length; i += 3) {
          page.drawLine({ start: { x: bx + (s.p[i - 3]! / 1000) * bw, y: by + bh - (s.p[i - 2]! / 1000) * bh }, end: { x: bx + (s.p[i]! / 1000) * bw, y: by + bh - (s.p[i + 1]! / 1000) * bh }, thickness: 1.5, color: ink });
        }
      }
      y -= 84;
    }
  }
  // Keep groups together: measure a group before its first item.
  for (let i = 0; i < items.length; i++) {
    const it = items[i]!;
    const keep = 'keep' in it ? it.keep : undefined;
    if (keep && (i === 0 || !('keep' in items[i - 1]!) || (items[i - 1] as { keep?: string }).keep !== keep)) {
      let h = 0;
      for (let j = i; j < items.length && (items[j] as { keep?: string }).keep === keep; j++) h += heightOf(items[j]!);
      if (y - h < bottom) newPage();
    }
    // Two text items on one baseline: the business name left and the label right.
    if (it.k === 'text' && it.align === 'right' && it.size === 18) { const yy = y; y += 18 * 1.25; draw(it); y = Math.min(y, yy); continue; }
    draw(it);
  }
  pages.forEach((p, i) => {
    const parts = footer ? [footer.label, footer.orderKey, footer.hash ? `Record code ${recordCode(footer.hash)}` : '', `Page ${i + 1} of ${pages.length}`].filter(Boolean).join('   ') : `Page ${i + 1} of ${pages.length}`;
    p.drawText(parts, { x: M, y: M - 6, size: 10, font: f.regular, color: ink });
    if (footer?.hash) p.drawText(footer.hash, { x: M, y: M - 18, size: 7, font: f.regular, color: ink });
  });
  return doc.save();
}

async function deliver(bytes: Uint8Array | string, name: string, type: string): Promise<'shared' | 'downloaded'> {
  const blob = new Blob([bytes as BlobPart], { type });
  const file = new File([blob], name, { type });
  const nav = navigator as Navigator & { canShare?: (d: unknown) => boolean };
  if (nav.share && nav.canShare?.({ files: [file] }) && matchMedia('(pointer: coarse)').matches) {
    if (type === 'application/pdf') app.w.telemetry.log('pdf_share');
    try { await nav.share({ files: [file], title: name }); return 'shared'; } catch { /* fall back to a download */ }
  }
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 10000);
  return 'downloaded';
}

export async function orderPdf(o: Order): Promise<Uint8Array> {
  const s = pdfSource(o);
  return renderPdf(buildPdfModel(s), { label: s.label, orderKey: s.orderKey, ...(s.signer ? { hash: s.signer.hash } : {}) }, s.currency, s.label);
}

export async function shareOrderPdf(o: Order): Promise<void> {
  await deliver(await orderPdf(o), `change-order-${o.number}-${o.orderKey}.pdf`, 'application/pdf');
}

const dec = (c: number) => `${c < 0 ? '-' : ''}${Math.floor(Math.abs(c) / 100)}.${String(Math.abs(c) % 100).padStart(2, '0')}`;

export function ledgerCsv(jobKey: string): string {
  const db = app.w.db;
  const orders = db.ordersFor(jobKey).sort((a, b) => a.number - b.number);
  const head = ['number', 'display_label', 'order_key', 'status', 'currency', 'asked_on', 'signed_at', 'work', 'labour', 'materials', 'markup', 'subtotal', 'tax', 'total', 'days', 'record_code'];
  const rows = orders.map((o) => [
    String(o.number), o.displayLabel, o.orderKey, o.status, o.rates.currency, o.askedOn, o.signature?.signedAtDevice ?? '', o.lines.map((l) => l.work).join('; '),
    dec(o.totals.labourCents), dec(o.totals.materialsCents), dec(o.totals.markupCents), dec(o.totals.subtotalCents), dec(o.totals.taxCents), dec(o.totals.totalCents),
    String(o.daysAdded), o.signature ? recordCode(o.signature.recordHash) : '',
  ]);
  const signed = orders.filter((o) => o.status === 'signed');
  rows.push(['', 'Signed total', '', 'signed', orders[0]?.rates.currency ?? '', '', '', '', '', '', '', '', '', dec(sum(signed.map((o) => o.totals.totalCents))), String(sum(signed.map((o) => o.daysAdded))), '']);
  return [head, ...rows].map((r) => r.map(csvCell).join(',')).join('\r\n') + '\r\n';
}

export async function exportLedgerCsv(jobKey: string): Promise<void> {
  await deliver(ledgerCsv(jobKey), `ledger-${jobKey}.csv`, 'text/csv');
}

export async function exportLedgerPdf(jobKey: string): Promise<void> {
  const db = app.w.db;
  const job = db.job(jobKey)!;
  const cur = job.currency;
  const orders = db.ordersFor(jobKey).sort((a, b) => a.number - b.number);
  const st = db.signedTotal(jobKey);
  const items: PdfItem[] = [
    { k: 'text', text: db.business()?.businessName ?? '', size: 18, bold: true },
    { k: 'text', text: job.name, size: 14, bold: true },
    ...(job.clientName ? [{ k: 'text', text: job.clientName, size: 10 } as PdfItem] : []),
    { k: 'rule' },
    { k: 'row', header: true, cells: ['Change order', 'Status', 'Days', 'Total'] },
    ...orders.map((o) => ({ k: 'row', cells: [o.displayLabel, o.status === 'declined' ? 'Client said no' : o.status[0]!.toUpperCase() + o.status.slice(1), String(o.daysAdded), o.totals.complete ? fmtDelta(o.totals.totalCents, cur) : ''] }) as PdfItem),
    { k: 'gap', h: 8 },
    { k: 'text', text: `Signed extras ${fmtDelta(st.cents, cur)}, +${daysPhrase(st.days)}`, size: 12, bold: true, align: 'right' },
    ...(job.contractCents !== undefined ? [{ k: 'text', text: `Now ${fmtMoney(db.jobNowCents(job), cur)}`, size: 12, bold: true, align: 'right' } as PdfItem] : []),
    ...(job.summary ? [{ k: 'gap', h: 8 } as PdfItem, { k: 'text', text: job.summary.text, size: 11 } as PdfItem] : []),
  ];
  await deliver(await renderPdf(items, null, cur, job.name), `ledger-${jobKey}.pdf`, 'application/pdf');
}
