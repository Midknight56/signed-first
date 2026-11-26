/** Read a decimal with optional thousands separators and one allowed unit. */
export function number(text: string, allowedUnits: readonly string[]): number | undefined {
  const match = /^([+-]?)(\$?)([+-]?)((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]+)?)(?![0-9.,])(.*)$/.exec(spaces(text));
  if (!match) return;
  const [, firstSign, currency, secondSign, digits, suffix] = match;
  const unit = suffix!.trim();
  if ((secondSign && (!currency || firstSign)) || (currency && unit)) return;
  if (/^[-+−–—]/.test(unit)) return;
  if ((currency || unit) && !allowedUnits.some((word) => word.toLowerCase() === (currency || unit).toLowerCase())) return;
  const value = Number((firstSign || secondSign) + digits!.replaceAll(',', ''));
  if (Number.isFinite(value)) return value;
}

const months = [
  'jan(?:uary)?', 'feb(?:ruary)?', 'mar(?:ch)?', 'apr(?:il)?', 'may', 'jun(?:e)?',
  'jul(?:y)?', 'aug(?:ust)?', 'sep(?:t(?:ember)?)?', 'oct(?:ober)?', 'nov(?:ember)?', 'dec(?:ember)?',
];
const monthWord = `(?:${months.join('|')})`;
const iso = '[0-9]{4}-[0-9]{2}-[0-9]{2}';
const monthFirst = `(${monthWord})\\.? ([0-9]{1,2}),? ([0-9]{4})`;
const dayFirst = `([0-9]{1,2}) (${monthWord})\\.?,? ([0-9]{4})`;
const yearLast = '([0-9]{1,2})([/.-])([0-9]{1,2})\\2([0-9]{4})';
const yearFirst = '([0-9]{4})([/.-])([0-9]{1,2})\\2([0-9]{1,2})';
const dateSource = [iso, monthFirst, dayFirst, yearLast, yearFirst].map((pattern) =>
  `(?<![A-Za-z0-9])(?:${pattern})(?![A-Za-z0-9])`);
const whole = (pattern: string) => new RegExp(`^(?:${pattern})$`, 'i');
const isoDate = whole(iso);
const monthFirstDate = whole(monthFirst);
const dayFirstDate = whole(dayFirst);
const yearLastDate = whole(yearLast);
const yearFirstDate = whole(yearFirst);
const monthNames = months.map(whole);

function spaces(text: string): string {
  return text.trim().replace(/\s+/g, ' ');
}

function ymd(year: string, month: string | number, day: string): string | undefined {
  const y = Number(year), m = Number(month), d = Number(day);
  const leap = y % 4 === 0 && (y % 100 !== 0 || y % 400 === 0);
  const days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  if (y > 0 && d >= 1 && d <= (days[m - 1] ?? 0)) return `${year}-${String(m).padStart(2, '0')}-${day.padStart(2, '0')}`;
}

function dateChoices(text: string): { dates: string[]; needsSource: boolean } {
  const single = (date: string | undefined) => ({ dates: date === undefined ? [] : [date], needsSource: false });
  if (isoDate.test(text)) return single(ymd(text.slice(0, 4), text.slice(5, 7), text.slice(8)));
  const named = monthFirstDate.exec(text);
  if (named) return single(ymd(named[3]!, monthNames.findIndex((pattern) => pattern.test(named[1]!)) + 1, named[2]!));
  const reversed = dayFirstDate.exec(text);
  if (reversed) return single(ymd(reversed[3]!, monthNames.findIndex((pattern) => pattern.test(reversed[2]!)) + 1, reversed[1]!));
  const last = yearLastDate.exec(text);
  if (last) return numericDates(last[4]!, last[1]!, last[3]!);
  const first = yearFirstDate.exec(text);
  return first ? numericDates(first[1]!, first[3]!, first[4]!) : single(undefined);
}

function numericDates(year: string, a: string, b: string) {
  const dates = [ymd(year, a, b), ymd(year, b, a)].filter((value): value is string => value !== undefined);
  return { dates: [...new Set(dates)], needsSource: Number(a) <= 12 && Number(b) <= 12 };
}

/** Read a calendar date with a year. A numeric date with two possible orders needs source evidence. */
export function date(text: string, sourceText: string): string | undefined {
  const { dates, needsSource } = dateChoices(spaces(text));
  if (!needsSource || dates.length === 0) return dates[0];
  const matches = new Set<string>();
  const source = spaces(sourceText);
  for (const pattern of dateSource) {
    for (const match of source.matchAll(new RegExp(pattern, 'gi'))) {
      const evidence = dateChoices(match[0]);
      const day = evidence.dates[0];
      if (!evidence.needsSource && day !== undefined && dates.includes(day)) matches.add(day);
    }
  }
  if (matches.size === 1) return matches.values().next().value;
}

/** Read a clock time without guessing what a bare hour means. */
export function time(text: string): string | undefined {
  const value = spaces(text).toLowerCase();
  if (value === 'midnight') return '00:00';
  if (value === '12 noon' || value === 'noon') return '12:00';
  const meridiem = /^([0-9]{1,2})(?::([0-9]{2}))? ?(am|pm)$/.exec(value);
  const clock = /^([0-9]{1,2}):([0-9]{2})$/.exec(value) ?? /^([0-9]{2})([0-9]{2})$/.exec(value);
  if (!meridiem && !clock) return;
  const [, hours, minutes = '00'] = (meridiem ?? clock)!;
  let hour = Number(hours);
  if (Number(minutes) > 59) return;
  if (meridiem) {
    if (hour < 1 || hour > 12) return;
    hour = hour % 12 + (meridiem[3] === 'pm' ? 12 : 0);
  } else {
    if (hour > 24 || (hour === 24 && minutes !== '00')) return;
    hour %= 24;
  }
  return `${String(hour).padStart(2, '0')}:${minutes}`;
}
