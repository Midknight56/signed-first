// Contract clause kinds and their checks (spec 6.5). Never shows a pass count.

export type ClauseKind = 'written_order' | 'signed_before_work' | 'price_stated' | 'time_stated' | 'notice_within_days' | 'other';
export type Met = 'yes' | 'no' | 'check';

export interface ClauseCard {
  kind: ClauseKind;
  quote: string;
  days?: number;
}

export interface ClauseResult extends ClauseCard {
  met: Met;
  label: string;
  shownAs: string;
}

export interface ClauseOrderFacts {
  status: 'draft' | 'signed' | 'declined' | 'void';
  askedOn: string;
  /** Local date of signing, YYYY-MM-DD. */
  signedOn?: string;
}

const LABELS: Record<ClauseKind, string> = {
  written_order: 'In writing',
  price_stated: 'States the price change',
  time_stated: 'States the time change',
  signed_before_work: 'Signed before the work starts',
  notice_within_days: 'Notice within {days} days',
  other: 'Check this yourself',
};

const DATE_WORDS = /\b(?:date|completion|complete by)\b/i;
const YMD = /^(\d{4})-(\d{2})-(\d{2})$/;

function dayNumber(ymd: string): number | null {
  const m = YMD.exec(ymd);
  if (!m) return null;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = Date.UTC(y, mo - 1, d);
  const back = new Date(t);
  if (back.getUTCFullYear() !== y || back.getUTCMonth() !== mo - 1 || back.getUTCDate() !== d) return null;
  return t / 86400000;
}

/** Whole calendar days from one local date to another; never elapsed hours divided by 24. */
export function daysApart(from: string, to: string): number {
  const a = dayNumber(from);
  const b = dayNumber(to);
  if (a === null || b === null) throw new RangeError('not a real date');
  return b - a;
}

export function validAskedOn(askedOn: string, today: string): boolean {
  const a = dayNumber(askedOn);
  const t = dayNumber(today);
  return a !== null && t !== null && a <= t;
}

function judge(card: ClauseCard, o: ClauseOrderFacts): { met: Met; shownAs: string } {
  const signed = o.status === 'signed';
  switch (card.kind) {
    case 'written_order':
      return { met: 'yes', shownAs: 'Written record saved' };
    case 'price_stated':
      return signed ? { met: 'yes', shownAs: 'Price change recorded' } : { met: 'check', shownAs: 'Check the price' };
    case 'time_stated':
      return signed && !DATE_WORDS.test(card.quote)
        ? { met: 'yes', shownAs: 'Days recorded' }
        : { met: 'check', shownAs: 'Check the completion date' };
    case 'signed_before_work':
      return { met: 'check', shownAs: 'Check signatures and work start' };
    case 'notice_within_days':
      return { met: 'check', shownAs: 'Check notice delivery and the start date' };
    default:
      return { met: 'check', shownAs: 'Check this requirement' };
  }
}

export function checkClause(
  cards: readonly ClauseCard[],
  order: ClauseOrderFacts,
  today: string,
): { results: ClauseResult[]; noticeDaysApart: number | null } {
  const results = cards.map((c) => ({
    ...c,
    label: LABELS[c.kind].replace('{days}', String(c.days ?? '')),
    ...judge(c, order),
  }));
  const hasNotice = cards.some((c) => c.kind === 'notice_within_days');
  const end = order.status === 'signed' && order.signedOn ? order.signedOn : today;
  const noticeDaysApart = hasNotice && validAskedOn(order.askedOn, end) ? daysApart(order.askedOn, end) : null;
  return { results, noticeDaysApart };
}
