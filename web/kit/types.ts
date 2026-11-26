// Shared types of the web kit. Every other kit module imports from here.
// Stable after "kit interface ready": a change is announced to every app that uses the kit.

/** The four inference modes, named as in the Firebase docs and the specs. */
export type Mode = 'PREFER_ON_DEVICE' | 'ONLY_ON_DEVICE' | 'PREFER_IN_CLOUD' | 'ONLY_IN_CLOUD';

/** Which side answered a call. `app` = plain code made the answer (no model). */
export type Source = 'device' | 'cloud' | 'app';

/** Every way a model call can fail, in one word. Apps map these to their own sentences. */
export type FailureKind =
  | 'rate_limited' // HTTP 429, a quota is used up
  | 'server_busy' // HTTP 500 or 503, try again later
  | 'offline' // no network
  | 'app_check' // HTTP 401 or 403 that names App Check
  | 'unauthenticated' // HTTP 401 with no App Check words (authenticated users mode)
  | 'forbidden' // other HTTP 403
  | 'too_big' // HTTP 413
  | 'bad_request' // other HTTP 400 class answer
  | 'device_missing' // no on device model, or it is not downloaded yet
  | 'device_busy' // the on device model is busy
  | 'device_quota' // the on device model refused for battery or per app quota
  | 'background' // the page or app is not in front
  | 'guardrail' // the model or its safety filter refused the content (a SAFETY stop, a blocked prompt): never asked again
  | 'bad_output' // the answer is not JSON, or fails the schema or the app check
  | 'timeout' // the time limit for the side ran out
  | 'cloud_off' // the cloud switch is off, or the region rule turns it off
  | 'declined' // the person said "Not now" on the What goes up sheet
  | 'forbidden_mode' // the feature may never run in the asked mode (a device only feature)
  | 'other';

/** Which window a 429 quota counts in, when the answer says so. */
export type QuotaWindow = 'minute' | 'day' | 'unknown';

/** A JSON value. */
export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };

/** A JSON Schema document, as loaded from `shared/schemas/`. */
export type JsonSchema = { [key: string]: unknown };

/** Location in the parsed answer (JSON Pointer) and the untouched value before repair. */
export interface LeftOut {
  path: string;
  raw: unknown;
}

/** Return the same text in a typed or normalized form. Returning nothing leaves the text as written. */
export type DeviceValueReader = (path: string, text: string) => string | number | null | undefined;
export type DeviceRetype = (path: string, text: string, input: CallInput) => ReturnType<DeviceValueReader>;
export type DeviceLineLabels = Readonly<Record<string, readonly string[]>>;

/** One feature (one model call kind) of an app. Registered once with the router. */
export interface FeatureSpec {
  /** Stable id, used in the ledger, the queue and analytics, for example `f2_line`. */
  id: string;
  /** The mode the feature uses by default. */
  mode: Mode;
  /** Remote Config key of the ordered cloud model list, for example `cloud_models_light`. */
  modelListKey: string;
  /** `text` returns a string. `json` parses the answer and checks it with `schemaId`. */
  output: 'text' | 'json';
  /** Id of the output schema in the schema guard, for example `ai/f2_line_items.schema.json`. */
  schemaId?: string;
  /** Enable repair of on-device JSON answers in runChecked. Defaults to false. */
  deviceSalvage?: boolean;
  /** Optional reader for individual strings before repair. Quote fields are kept as written. */
  deviceRetype?: DeviceRetype;
  /** With deviceSalvage, accept lines with these extra labels. An empty map uses the field names. */
  deviceLineLabels?: DeviceLineLabels;
  /** True for a feature that must never reach the cloud (a personal page). Any mode but ONLY_ON_DEVICE throws. */
  deviceOnly?: boolean;
  /** Inputs the on device model must accept. Default `['text']`. */
  expectedInputs?: Array<'text' | 'image'>;
  /** The language the on device model answers in. Default `en`. A call may set its own (RunOptions.outputLanguage). */
  outputLanguage?: DeviceLanguage;
  /** Time limits in milliseconds. Defaults: device 90000, cloud 45000. */
  deviceTimeoutMs?: number;
  cloudTimeoutMs?: number;
  /** Show the What goes up sheet before a cloud send. Default true. */
  previewBeforeCloud?: boolean;
  /** Kind of payload for the preview: text, photo or pdf. Photo and pdf always ask. Default `text`. */
  payloadKind?: PayloadKind;
}

export type PayloadKind = 'text' | 'photo' | 'pdf';

/**
 * Languages Chrome's on device model takes as expectedOutputs: "The Prompt API accepts "en", "ja", "es", "de", and
 * "fr"" (developer.chrome.com/docs/ai/prompt-api). Others throw NotSupportedError when the session is made.
 */
export type DeviceLanguage = 'en' | 'ja' | 'es' | 'de' | 'fr';

/** One image or file part of a call. */
export interface Attachment {
  /** `image/jpeg`, `image/png` or `application/pdf`. */
  mimeType: string;
  /** Base64 data, no `data:` prefix. */
  base64: string;
  /** Size of the raw bytes, for the preview and the byte totals. */
  bytes: number;
  /** Optional label shown in the preview, for example "Page 3". */
  label?: string;
}

/** What the app hands to the router for one call. The prompt is the full string: instructions, a blank line, the input. */
export interface CallInput {
  prompt: string;
  attachments?: Attachment[];
}

/** Options for one call. */
export interface RunOptions {
  /** Use this mode for this call instead of the feature's mode. A device only feature refuses any other mode. */
  mode?: Mode;
  /** Start at this place in the cloud model list (the queue passes its `modelIndex`). Default 0. */
  modelIndex?: number;
  /** On a 429, try the next model on the list in the same call. Default true. */
  stepDown?: boolean;
  /** For PREFER_IN_CLOUD: when every cloud model is spent, ask the device model. Default true. */
  deviceAfterCloud?: boolean;
  /** Skip the What goes up sheet (the person already said yes, for example in the queue). */
  consentGiven?: boolean;
  /** The on device model answers in this language for this call (Chalk C7: es, fr). Default the feature's, else `en`. */
  outputLanguage?: DeviceLanguage;
  /** Called with each piece of text as it streams. Turns on streaming. */
  onText?: (soFar: string, chunk: string) => void;
  /** Abort the call. */
  signal?: AbortSignal;
}

/** A successful call. */
export interface RunResult<T = unknown> {
  text: string;
  /** Parsed and schema checked value when the feature's output is `json`. */
  value?: T;
  source: Exclude<Source, 'app'>;
  /** The cloud model name when the cloud answered, else null. */
  modelName: string | null;
  /** Place in the model list that answered (cloud), else null. */
  modelIndex: number | null;
  ms: number;
  /** The mode that was asked of the SDK. */
  mode: Mode;
  /** Payload bytes that went up (0 when the device answered). */
  bytesUp: number;
  /** False when the SDK gave no source: `source` is then 'cloud' and the app shows an unknown source (R40). */
  sourceReported: boolean;
}

/** The answer of an app's plain code check. */
export type CheckResult = { ok: true } | { ok: false; reason: string; rule?: string };

/** Result of `runChecked`: either a checked answer, or the reason the app should take its plain code path. */
export type CheckedResult<T = unknown> =
  | ({ ok: true; tries: number; leftOut?: LeftOut[] } & RunResult<T>)
  | {
      ok: false;
      tries: number;
      /** `schema`, `not_json`, an app reason, or a FailureKind when the call itself failed. */
      reason: string;
      rule?: string;
      failure?: FailureKind;
      source?: Exclude<Source, 'app'>;
    };

/** State of the on device model, the same words on every platform. */
export type GateState =
  | { kind: 'no_api' } // this browser has no on device model API
  | { kind: 'unavailable'; /** Legacy timeout from a custom gate. */ timedOut?: true }
  | { kind: 'downloadable' }
  | { kind: 'downloading'; progress: number } // 0 to 1
  | { kind: 'available' }
  | { kind: 'error'; message: string; reason?: 'check_failed'; timedOut?: true };

/** A What goes up description, shown before a cloud send. */
export interface PayloadDescription {
  feature: string;
  kind: PayloadKind;
  /** The exact prompt text that would go up. */
  text: string;
  attachments: Array<{ mimeType: string; bytes: number; label?: string }>;
  /** UTF-8 bytes of the text plus the raw bytes of the attachments. */
  bytes: number;
  /**
   * False for a feature whose yes must be given for each payload (spec C 16.A7): the app's sheet shows no
   * "do not ask again" box. Missing means true.
   */
  canRemember?: boolean;
  /** The cloud model that would get it first. */
  modelName: string | null;
}

/** The person's answer on the What goes up sheet. `private` = keep it on this device (run on device only). */
export type PreviewDecision = 'send' | 'not_now' | 'private';

/** One ledger row: one model call, or one plain code answer. */
export interface LedgerEntry {
  id: string;
  feature: string;
  source: Source;
  ok: boolean;
  rejectReason?: string | null;
  failure?: FailureKind | null;
  modelName?: string | null;
  ms: number;
  bytesUp: number;
  /** Epoch milliseconds. */
  at: number;
}

/** Counts for one feature on the ledger screen. */
export interface LedgerCounts {
  device: number;
  cloud: number;
  app: number;
  waiting: number;
  rejected: number;
}

/** Status of a cloud job. */
// blocked: sign in or App Check still refused after the one refresh (V48). It does not run by itself and steps no
// model; the app shows it and Try now runs it again once access is back.
export type JobStatus = 'waiting' | 'running' | 'waiting_quota' | 'done' | 'failed' | 'removed' | 'blocked' | 'superseded';

/** One cloud job. Stored in Firestore by the app's JobStore; a private payload stays on the device. */
export interface Job {
  id: string;
  kind: string;
  feature: string;
  status: JobStatus;
  attempts: number;
  /** Place in the cloud model list to try next. */
  modelIndex: number;
  /** 429 answers in a row on the current model. */
  quotaHits: number;
  /** Epoch ms; null = run when possible. */
  nextTryAt: number | null;
  claimedBy: string | null;
  /** Epoch ms; a running job whose claim has passed may be claimed again. */
  claimUntil: number | null;
  /** The device that made the job. */
  deviceId: string;
  /** Inline payload (small, never personal). */
  payload: Json | null;
  /** Key in the device payload store when the payload must not leave the device. */
  payloadRef: string | null;
  bytes: number;
  /** The person pressed Send on the What goes up sheet for this job. Without it the job needs a standing yes. */
  approved?: boolean;
  lastError: FailureKind | null;
  /**
   * True when a run lapsed with no saved answer (the app died after the call went out): the call may have reached the
   * cloud, so the job is held as failed and never sent again by itself. Cleared by an explicit retry (R10).
   */
  uncertain?: boolean;
  /**
   * The source draft's version when the job was queued. If the draft changed before the result came back, the job is
   * superseded: the result is kept for "Review returned lines" and never applied (spec C 3747). Old jobs have none.
   */
  sourceVersion?: string;
  result: Json | null;
  createdAt: number;
  updatedAt: number;
}

/** Queue numbers. Each app passes its own (the three specs differ). */
export interface QueuePolicy {
  /** Wait before the next try, by attempt number (1 is the first retry) and failure. */
  backoffMs: (attempt: number, failure: FailureKind) => number;
  /** Random extra wait, 0 to this many ms. */
  jitterMs: number;
  /** Move to the next model after this many 429 answers in a row on one model. */
  stepDownAfter: number;
  /** When the model list is spent: wrap to the first model, or wait for the quota. */
  onListSpent: 'wrap' | 'wait_quota';
  /** When to try again after the list is spent. */
  quotaRetryAt: (now: number, window: QuotaWindow, retryAfterMs: number | null) => number;
  /** After this many attempts the job is `failed`. */
  maxAttempts: number;
  /** Least time between two cloud calls from this device. */
  minGapMs: number;
  /** How long a claim lasts. */
  leaseMs: number;
  /**
   * A run whose claim lapsed with no answer saved. 'reclaim' (the default): another tick claims it again (spec B V45).
   * 'hold': it may have reached the cloud, so it is held as failed with uncertain: true until an explicit runNow (spec C R10).
   */
  onLapse?: 'reclaim' | 'hold';
  /** 503 retries inside one try, with these waits, before it counts as a failure. */
  busyRetriesMs: number[];
}
