import strings from '../../../shared/strings/en.json';
import { fill } from '../domain/sentences';

const S = strings as Record<string, string>;

/**
 * The sync chip's words (spec B top bar, lead 18 Nov): with signal, what the account has not taken yet is "not saved to
 * your account yet"; "waiting for signal" only with no signal; "No signal" when nothing waits.
 */
export function syncLabel(online: boolean, waiting: number): string {
  const say = (key: string) => S[key] ?? key;
  if (waiting > 0) return fill(say(online ? 'sync.sending' : 'sync.waiting'), { n: waiting });
  return say(online ? 'sync.saved' : 'sync.noSignal');
}
