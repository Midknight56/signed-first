// The ledger export (spec 6.9) as pure functions: no screen code, so unit tests and Android parity can run them.
import { csvCell, NOT_READY_SENTENCE } from '../domain/signing';
import { hasBlankQuantity } from '../domain/pricing';
import { daysPhrase, fmtDelta, fmtMoney, recordCode, workWithUncountedMaterials } from '../domain/format';
import { sum } from '../domain/numbers';
import type { Job, Order } from './db';
import type { PdfItem } from './files';

const dec = (c: number) => `${c < 0 ? '-' : ''}${Math.floor(Math.abs(c) / 100)}.${String(Math.abs(c) % 100).padStart(2, '0')}`;

/** The ledger CSV (spec 6.9) from a job's orders, oldest first. Android builds the same bytes (shared/fixtures/ledger.cases.json). */
export function ledgerCsvOf(all: Order[]): string {
  const orders = [...all].sort((a, b) => a.number - b.number);
  const head = ['number', 'display_label', 'order_key', 'status', 'currency', 'asked_on', 'signed_at', 'work', 'labour', 'materials', 'markup', 'subtotal', 'tax', 'total', 'days', 'record_code'];
  const rows = orders.map((o) => [
    String(o.number), o.displayLabel, o.orderKey, o.status, o.rates.currency, o.askedOn, o.signature?.signedAtDevice ?? '', o.lines.map(workWithUncountedMaterials).join('; '),
    ...orderPriceCells(o),
    String(o.daysAdded), o.signature ? recordCode(o.signature.recordHash) : '',
  ]);
  const signed = orders.filter((o) => o.status === 'signed');
  rows.push(['', 'Signed total', '', 'signed', orders[0]?.rates.currency ?? '', '', '', '', '', '', '', '', '', dec(sum(signed.map((o) => o.totals.totalCents))), String(sum(signed.map((o) => o.daysAdded))), '']);
  return [head, ...rows].map((r) => r.map(csvCell).join(',')).join('\r\n') + '\r\n';
}

function orderPriceCells(o: Order): string[] {
  const t = o.totals;
  return hasBlankQuantity(o.lines)
    ? ['', '', '', '', '', NOT_READY_SENTENCE]
    : [t.labourCents, t.materialsCents, t.markupCents, t.subtotalCents, t.taxCents, t.totalCents].map(dec);
}

/** The ledger PDF layout (spec 6.9) from the job and its orders. Android lays out the same text (ledger.cases.json). */
export function ledgerPdfModel(businessName: string, job: Pick<Job, 'name' | 'clientName' | 'currency' | 'contractCents' | 'summary'>, all: Order[]): PdfItem[] {
  const cur = job.currency;
  const orders = [...all].sort((a, b) => a.number - b.number);
  const signed = orders.filter((o) => o.status === 'signed');
  const st = { cents: sum(signed.map((o) => o.totals.totalCents)), days: sum(signed.map((o) => o.daysAdded)) };
  return [
    { k: 'text', text: businessName, size: 18, bold: true },
    { k: 'text', text: job.name, size: 14, bold: true },
    ...(job.clientName ? [{ k: 'text', text: job.clientName, size: 10 } as PdfItem] : []),
    { k: 'rule' },
    { k: 'row', header: true, cells: ['Change order', 'Status', 'Days', 'Total'] },
    ...orders.flatMap((o): PdfItem[] => [
      { k: 'row', cells: [o.displayLabel, o.status === 'declined' ? 'Client said no' : o.status[0]!.toUpperCase() + o.status.slice(1), String(o.daysAdded), hasBlankQuantity(o.lines) ? NOT_READY_SENTENCE : o.totals.complete ? fmtDelta(o.totals.totalCents, cur) : ''] },
      ...o.lines.flatMap((line): PdfItem[] => {
        const text = workWithUncountedMaterials(line);
        return text === line.work ? [] : [{ k: 'text', text, size: 10 }];
      }),
    ]),
    { k: 'gap', h: 8 },
    { k: 'text', text: `Signed extras ${fmtDelta(st.cents, cur)}, +${daysPhrase(st.days)}`, size: 12, bold: true, align: 'right' },
    ...(job.contractCents !== undefined ? [{ k: 'text', text: `Now ${fmtMoney(job.contractCents + st.cents, cur)}`, size: 12, bold: true, align: 'right' } as PdfItem] : []),
    ...(job.summary ? [{ k: 'gap', h: 8 } as PdfItem, { k: 'text', text: job.summary.text, size: 11 } as PdfItem] : []),
  ];
}
