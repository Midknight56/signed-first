import timeOnly from '../../../shared/rules/time-only.json';
import hoursWords from '../../../shared/rules/hours-words.json';
import stopwords from '../../../shared/rules/stopwords.json';
import { plainAnswer } from '../../kit/plainAnswer';

export const TIME_WORDS = new Set(timeOnly.timeWords);
export const TIME_FILLER = new Set([...timeOnly.fillerWords, ...Object.keys(hoursWords.numberWords), ...stopwords]);

export function isTimeOnly(work: string): boolean {
  const words = work.toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
  return words.some((word) => TIME_WORDS.has(word)) &&
    words.every((word) => TIME_WORDS.has(word) || TIME_FILLER.has(word) || /^\d+$/.test(word));
}

export function timeOnlyRow(value: unknown): value is { work: string; source?: unknown } {
  if (!value || typeof value !== 'object' || !('work' in value) || typeof value.work !== 'string') return false;
  const work = plainAnswer(value.work).trim() || value.work;
  return isTimeOnly(work.replace(/\s+(?:labou?r\s+total|total\s+labou?r)$/i, ''));
}
