// The scrub and the quote test (spec 6.4). The context never reaches the model interface.

export interface ScrubContext {
  clientName?: string;
  siteAddress?: string;
  clientContact?: string;
  businessName?: string;
}

const EMAIL = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
const PHONE_A = /(?<![\d.])(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]?\d{3}[\s.-]?\d{4}(?!\d)/g;
const PHONE_B = /\+\d{8,15}/g;
const ADDRESS =
  /\b\d{1,5}\s+[A-Za-z][A-Za-z']*(?:\s+[A-Za-z][A-Za-z']*){0,2}\s+(?:street|st|avenue|ave|road|rd|drive|lane|ln|crescent|cres|boulevard|blvd)\b\.?/gi;
const TITLE = '(?:(?:Mr|Mrs|Ms|Miss|Dr)\\.?\\s+)?';
const EDGE_BEFORE = '(?<![\\p{L}\\p{N}])';
const EDGE_AFTER = '(?![\\p{L}\\p{N}])';

export function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\/-]/g, '\\$&');
}

function replacePhrase(text: string, phrase: string | undefined, to: string, opts: { title?: boolean; whole?: boolean } = {}): string {
  const p = (phrase ?? '').trim();
  if (p.length === 0) return text;
  const core = escapeRegExp(p).replace(/\s+/g, '\\s+');
  const body = opts.whole ? `${EDGE_BEFORE}${core}${EDGE_AFTER}` : core;
  const re = new RegExp(`${opts.title ? EDGE_BEFORE + TITLE : ''}${body}`, 'giu');
  return text.replace(re, to);
}

export function scrub(text: string, ctx: ScrubContext): string {
  let out = text.replace(EMAIL, '[email]');
  out = out.replace(PHONE_A, '[phone]').replace(PHONE_B, '[phone]');
  out = out.replace(ADDRESS, '[address]');
  const site = (ctx.siteAddress ?? '').trim();
  if (site.length >= 6) out = replacePhrase(out, site, '[address]');
  const contact = (ctx.clientContact ?? '').trim();
  if (contact.length >= 6) out = replacePhrase(out, contact, contact.includes('@') ? '[email]' : '[phone]');
  const name = (ctx.clientName ?? '').trim();
  if (name.length > 0) {
    out = replacePhrase(out, name, 'the client', { title: true, whole: true });
    for (const word of name.split(/\s+/)) {
      if ([...word].length >= 3) out = replacePhrase(out, word, 'the client', { title: true, whole: true });
    }
    out = out.replace(/the client(?:\s+the client)+/gi, 'the client');
  }
  const business = (ctx.businessName ?? '').trim();
  if (business.length > 0) {
    out = replacePhrase(out, business, 'the contractor');
    // Decision 17 Nov: the first two or more words of the business name count too ("Tall Thistle").
    const bw = business.split(/\s+/);
    for (let k = bw.length - 1; k >= 2; k--) {
      out = replacePhrase(out, bw.slice(0, k).join(' '), 'the contractor', { whole: true });
    }
  }
  return out;
}

export function normQuote(text: string): string {
  return text
    .normalize('NFKC')
    .toLowerCase()
    .replace(/[‘’‚‛]/g, "'")
    .replace(/[“”„‟]/g, '"')
    .replace(/\s+/g, ' ')
    .trim();
}

const EDGE_PUNCT = /^[.,;:!?"'\s]+|[.,;:!?"'\s]+$/g;

/** True when the quote, trimmed of edge punctuation, is in the haystack after normQuote on both. */
export function quotePasses(haystack: string, quote: string): boolean {
  const q = normQuote(normQuote(quote).replace(EDGE_PUNCT, ''));
  if (q.length === 0) return false;
  return normQuote(haystack).includes(q);
}
