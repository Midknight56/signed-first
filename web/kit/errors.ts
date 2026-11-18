// One error type for every model call failure, and the map from SDK and browser errors to it.
import type { FailureKind, QuotaWindow, Source } from './types';

export class HybridError extends Error {
  readonly kind: FailureKind;
  readonly status?: number;
  readonly quotaWindow: QuotaWindow;
  readonly retryAfterMs: number | null;
  /** A 429 on an input tokens per minute quota: its value (250000 on the free tier). Null for any other error. */
  readonly inputTokenLimit: number | null;
  source?: Exclude<Source, 'app'>;
  modelName?: string;

  constructor(
    kind: FailureKind,
    message: string,
    extra: { status?: number; quotaWindow?: QuotaWindow; retryAfterMs?: number | null; inputTokenLimit?: number | null; cause?: unknown } = {},
  ) {
    super(message);
    this.name = 'HybridError';
    this.kind = kind;
    if (extra.status !== undefined) this.status = extra.status;
    this.quotaWindow = extra.quotaWindow ?? 'unknown';
    this.retryAfterMs = extra.retryAfterMs ?? null;
    this.inputTokenLimit = extra.inputTokenLimit ?? null;
    if (extra.cause !== undefined) (this as { cause?: unknown }).cause = extra.cause;
  }
}

interface ErrorLike {
  name?: string;
  message?: string;
  code?: string;
  customErrorData?: { status?: number; errorDetails?: unknown[] };
}

function quotaInfo(details: unknown[] | undefined, message: string): { window: QuotaWindow; retryAfterMs: number | null; inputTokenLimit: number | null } {
  let window: QuotaWindow = 'unknown';
  let retryAfterMs: number | null = null;
  let inputTokenLimit: number | null = null;
  for (const d of details ?? []) {
    if (typeof d !== 'object' || d === null) continue;
    const rec = d as Record<string, unknown>;
    const type = String(rec['@type'] ?? '');
    if (type.endsWith('QuotaFailure') && Array.isArray(rec.violations)) {
      for (const v of rec.violations as Array<Record<string, unknown>>) {
        const id = String(v.quotaId ?? '') + String(v.quotaMetric ?? '');
        const value = Number(v.quotaValue);
        if (/InputTokensPer/i.test(String(v.quotaId ?? '')) && Number.isFinite(value) && value > 0) inputTokenLimit = value;
        if (/PerDay/i.test(id)) window = 'day';
        else if (/PerMinute/i.test(id) && window !== 'day') window = 'minute';
      }
    }
    if (type.endsWith('RetryInfo') && typeof rec.retryDelay === 'string') {
      const m = /^([\d.]+)s$/.exec(rec.retryDelay);
      if (m) retryAfterMs = Math.round(parseFloat(m[1]!) * 1000);
    }
  }
  if (retryAfterMs === null) {
    // "Please retry in 11h24m11.89s." when the error carries no RetryInfo.
    const m = /retry in (?:(\d+)h)?(?:(\d+)m(?!s))?(?:([\d.]+)s)?/i.exec(message);
    if (m && (m[1] || m[2] || m[3])) retryAfterMs = Math.round(((Number(m[1] ?? 0) * 60 + Number(m[2] ?? 0)) * 60 + parseFloat(m[3] ?? '0')) * 1000);
  }
  if (window === 'unknown') {
    if (/per ?day/i.test(message)) window = 'day';
    else if (/per ?minute/i.test(message)) window = 'minute';
  }
  return { window, retryAfterMs, inputTokenLimit };
}

/**
 * Spec C R15. On the free tier a single prompt over the input tokens per minute quota (250,000) gets a 429, never the
 * context window 400 (receipt in INTERFACE.md). Retrying cannot help when this payload alone could pass the limit, so it
 * is too_big (fail at once, manual path). bytes / 3 >= limit is generous: real text runs about 6 bytes a token. A
 * smaller payload on the same quota stays rate_limited: several calls added up inside the minute.
 */
export function tooBigForQuota(err: HybridError, bytes: number): HybridError {
  if (err.kind !== 'rate_limited' || err.inputTokenLimit === null || bytes / 3 < err.inputTokenLimit) return err;
  return new HybridError('too_big', err.message, { ...(err.status !== undefined ? { status: err.status } : {}), inputTokenLimit: err.inputTokenLimit, cause: err });
}

/** Finish and block reasons that mean the content was refused (@firebase/ai FinishReason, BlockReason). */
export const REFUSAL_REASONS = new Set([
  'SAFETY', 'PROHIBITED_CONTENT', 'BLOCKLIST', 'SPII', 'RECITATION', 'LANGUAGE',
  'IMAGE_SAFETY', 'IMAGE_PROHIBITED_CONTENT', 'IMAGE_RECITATION', 'OTHER',
]);

/** Maps any thrown value to a HybridError. Never throws. */
export function classifyError(e: unknown, ctx: { online?: boolean } = {}): HybridError {
  if (e instanceof HybridError) return e;
  const err = (typeof e === 'object' && e !== null ? e : { message: String(e) }) as ErrorLike;
  const message = String(err.message ?? '');
  const name = String(err.name ?? '');
  const status = err.customErrorData?.status;
  const make = (kind: FailureKind, extra: { quotaWindow?: QuotaWindow; retryAfterMs?: number | null; inputTokenLimit?: number | null } = {}) =>
    new HybridError(kind, message || kind, { ...extra, ...(status !== undefined ? { status } : {}), cause: e });

  if (typeof status === 'number') {
    if (status === 429) {
      const q = quotaInfo(err.customErrorData?.errorDetails, message);
      return make('rate_limited', { quotaWindow: q.window, retryAfterMs: q.retryAfterMs, inputTokenLimit: q.inputTokenLimit });
    }
    if (status === 500 || status === 502 || status === 503 || status === 504) return make('server_busy');
    if (status === 401 || status === 403) {
      if (/app ?check/i.test(message)) return make('app_check');
      return make(status === 401 ? 'unauthenticated' : 'forbidden');
    }
    if (status === 413) return make('too_big');
    if (status >= 400 && status < 500) return make('bad_request');
    return make('other');
  }

  // A stopped or blocked answer (@firebase/ai RESPONSE_ERROR). A refusal is its own kind and is never asked again (spec
  // C 3815, and A and B); any other stop (MALFORMED_RESPONSE and the rest) is a bad answer.
  if (/response-error$/.test(String(err.code ?? '')) || /was blocked due to/.test(message)) {
    const reason = /was blocked due to ([A-Z_]+)/.exec(message)?.[1];
    return make(reason && REFUSAL_REASONS.has(reason) ? 'guardrail' : 'bad_output');
  }

  // Device and browser errors (Chrome's Prompt API throws DOMExceptions).
  if (name === 'AbortError') return make(/timeout/i.test(message) ? 'timeout' : 'other');
  if (name === 'TimeoutError') return make('timeout');
  if (name === 'InvalidStateError') return make('background');
  if (name === 'QuotaExceededError') return make('too_big');
  if (name === 'NotSupportedError' || name === 'NotAllowedError') return make('device_missing');
  if (err.code === 'unsupported' && /on-?device/i.test(message)) return make('device_missing');
  if (err.code === 'api-not-enabled' && /LanguageModel/i.test(message)) return make('device_missing');

  if (ctx.online === false) return make('offline');
  if (/failed to fetch|networkerror|network request failed|load failed|ERR_INTERNET_DISCONNECTED/i.test(message)) return make('offline');
  return make('other');
}
