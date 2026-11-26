// Interfaces of the web kit modules. The implementations live in the module files.
import type {
  CallInput,
  CheckResult,
  CheckedResult,
  DeviceLineLabels,
  DeviceValueReader,
  LeftOut,
  FeatureSpec,
  GateState,
  Job,
  Json,
  JsonSchema,
  LedgerCounts,
  LedgerEntry,
  Mode,
  PayloadDescription,
  PayloadKind,
  PreviewDecision,
  RunOptions,
  RunResult,
  DeviceLanguage,
} from './types';

// ---- storage ----

export interface KeyValueStore {
  get<T = unknown>(key: string): Promise<T | undefined>;
  set(key: string, value: unknown): Promise<void>;
  delete(key: string): Promise<void>;
  keys(): Promise<string[]>;
}

// ---- signal ----

export interface SignalWatcher {
  online(): boolean;
  /** Called with true when signal comes back, false when it goes. */
  subscribe(cb: (online: boolean) => void): () => void;
  /** True when the page is visible. */
  inFront(): boolean;
  onFront(cb: () => void): () => void;
}

// ---- backend seam ----

export interface InstanceParams {
  mode: Mode;
  /** Null for ONLY_ON_DEVICE. */
  cloudModel: string | null;
  expectedInputs: Array<'text' | 'image'>;
  /** The on device model's answer language. Default `en`. The cloud model follows the prompt. */
  outputLanguage?: DeviceLanguage;
  /** Reduced schema for structured output, given to both sides. */
  jsonSchema?: JsonSchema;
  cloudTimeoutMs: number;
}

export interface BackendResponse {
  text: string;
  source: 'device' | 'cloud';
  /** False when the SDK gave no source. Missing means true. */
  sourceReported?: boolean;
}

export interface AiModel {
  generate(input: CallInput, signal?: AbortSignal): Promise<BackendResponse>;
  stream(input: CallInput, onChunk: (chunk: string, source?: BackendResponse['source']) => void, signal?: AbortSignal): Promise<BackendResponse>;
}

export interface AiBackend {
  model(params: InstanceParams): AiModel;
  /** Must be called from a tap. Progress 0 to 1. */
  initializeDeviceModel(onProgress: (p: number) => void): Promise<void>;
}

// ---- model gate ----

export interface ModelGate {
  current(): GateState;
  refresh(): Promise<GateState>;
  /** From a tap only. */
  get(onProgress?: (p: number) => void): Promise<GateState>;
  /** State for one set of inputs (a photo feature needs image input). Updates `current()` only for the default set. */
  check(expectedInputs: Array<'text' | 'image'>, signal?: AbortSignal): Promise<GateState>;
  subscribe(cb: (s: GateState) => void): () => void;
}

// ---- schema guard ----

export interface GuardError {
  /** JSON pointer of the bad value, for example `/items/0/name`. */
  path: string;
  /** The keyword that failed, for example `required` or `maxLength`. */
  rule: string;
  message: string;
}

export interface GuardResult {
  ok: boolean;
  errors: GuardError[];
}

export type SalvageResult = { ok: true; value: unknown; leftOut: LeftOut[] } | { ok: false; errors: GuardError[] };

export interface SchemaGuard {
  check(id: string, value: unknown): GuardResult;
  /** Checks a device answer after optional retyping and repair. Custom guards can supply this to support opt-in repair. */
  salvageDeviceAnswer?(id: string, value: unknown, retype?: DeviceValueReader): SalvageResult;
  /** Repairs lines from a device answer. Returns undefined when no eligible line is found. */
  salvageDeviceLines?(id: string, text: string, labels: DeviceLineLabels, retype?: DeviceValueReader): SalvageResult | undefined;
  /** Splits an array into rows that pass and rows that do not. Use check or salvageDeviceAnswer for the full answer.
   *  It is fine for an app's content check from its spec (for example a
   *  quote that is not in the user's words) when the caller shows each dropped row to the user with the spec's words. */
  checkEach(id: string, value: unknown, arrayKey: string): { kept: unknown[]; dropped: Array<{ index: number; errors: GuardError[] }> };
  /** The schema the model is given. It carries no length, number or item bounds (the cloud model answered a bounded
   *  schema with HTTP 400 "too many states for serving"); each bound is written into the field's description instead.
   *  The answer is then checked against the FULL schema with check(), bounds included.
   *  (1) An invalid answer is refused whole if it still fails the full check after any enabled device repair.
   *  Cloud and non-opted-in answers go straight to the full check. runChecked retries a refused answer on the same side.
   *  (2) A row that passes the schema but fails an app's content check from its spec may be dropped only when it is
   *  shown to the user with the spec's words, never silently. */
  modelSchema(id: string): JsonSchema;
  openApiSchema(id: string): JsonSchema;
  retryLine(rule: string): string;
  has(id: string): boolean;
}

// ---- preview ----

export interface Preview {
  describe(feature: string, kind: PayloadKind, input: CallInput, modelName: string | null): PayloadDescription;
  confirm(d: PayloadDescription): Promise<PreviewDecision>;
  /** Checks the current payload and personal values just before a call can send. */
  assertClean?(text: string): void | Promise<void>;
  setDontAsk(feature: string, on: boolean): Promise<void>;
  dontAsk(feature: string): boolean;
  /** False when the app declared that this feature's yes is given for each payload (no "do not ask again"). */
  canRemember(feature: string): boolean;
  /**
   * The receipt of a payload: SHA-256 hex of the account, the feature, the exact text and the files (not the model
   * name). A saved job carries it; the same payload sends again with its receipt, one changed character asks again.
   */
  receipt(d: PayloadDescription): Promise<string>;
  recordSent(d: PayloadDescription): Promise<void>;
  recordKept(bytes: number): Promise<void>;
  log(): PayloadDescription[];
  totals(): { sentBytes: number; keptBytes: number };
  /** Loads the tick marks, the log and the totals from the store. Call once at start. */
  load(): Promise<void>;
}

// ---- ledger ----

export interface LedgerStore {
  add(entry: LedgerEntry): Promise<void>;
  list(limit?: number): Promise<LedgerEntry[]>;
  clear(): Promise<void>;
}

export type LedgerRow = Omit<LedgerEntry, 'id' | 'at'> & { at?: number };

export interface Ledger {
  record(row: LedgerRow): Promise<LedgerEntry>;
  counts(jobs?: Job[]): Promise<Record<string, LedgerCounts>>;
  bytesUp(): Promise<number>;
  list(limit?: number): Promise<LedgerEntry[]>;
}

// ---- remote config ----

export interface RemoteSource {
  /** Fetch and activate. True when fresh values were activated. */
  fetchAndActivate(): Promise<boolean>;
  /** Raw string value, or undefined when the key has no fetched value. */
  getString(key: string): string | undefined;
  /** True after at least one good fetch on this device. */
  hasFetched(): boolean;
}

export interface KitConfig {
  modelList(key: string): string[];
  string(key: string): string;
  number(key: string): number;
  bool(key: string): boolean;
  cloudEnabled(): boolean;
  userCloudSwitch(): boolean;
  setUserCloudSwitch(on: boolean): void;
  fetch(): Promise<boolean>;
}

// ---- router ----

export interface RunCheckedOptions<T> {
  check?: (value: T, text: string) => CheckResult;
  opts?: RunOptions;
  /** After the same side failed twice, ask the cloud once when this returns true (device answers only). */
  escalateToCloud?: (ctx: { reason: string; input: CallInput }) => boolean;
}

export interface Router {
  run<T = unknown>(featureId: string, input: CallInput, opts?: RunOptions): Promise<RunResult<T>>;
  runChecked<T = unknown>(featureId: string, input: CallInput, o?: RunCheckedOptions<T>): Promise<CheckedResult<T>>;
  willUseCloud(featureId: string, input?: CallInput, opts?: RunOptions): Promise<boolean>;
  describe(featureId: string, input: CallInput, opts?: RunOptions): PayloadDescription;
  initializeDeviceModel(onProgress: (p: number) => void): Promise<void>;
  feature(id: string): FeatureSpec;
}

// ---- queue ----

export interface JobStore {
  add(job: Job): Promise<void>;
  get(id: string): Promise<Job | undefined>;
  list(): Promise<Job[]>;
  /** Transaction: set running with this device and lease when the job is free; else null. */
  claim(id: string, deviceId: string, now: number, leaseMs: number): Promise<Job | null>;
  update(id: string, patch: Partial<Job>): Promise<void>;
  subscribe(cb: (jobs: Job[]) => void): () => void;
  /** Empties the jobs held on this device ("Delete my data"). Firestore's local copy is its cache: Kit.clearLocalCache. */
  clearLocal?(): Promise<void>;
}

export interface JobContext {
  payload: Json | null;
  modelIndex: number;
}

/** A job handler runs the cloud call. It throws a HybridError on failure and returns the result on success. */
export type JobHandler = (job: Job, ctx: JobContext) => Promise<Json>;

export interface QueueStatus {
  waiting: number;
  running: number;
  waitingQuota: number;
  failed: number;
  /** Failed jobs held after a lapsed claim: the call may have reached the cloud. Shown with a Try now, never resent by itself (R10). */
  uncertain: number;
  /** Jobs stopped by sign in or App Check after the one refresh: the app asks the person to sign in again. */
  blocked: number;
  /** Jobs whose draft was edited or confirmed before the answer came back: listed apart, never applied (spec C). */
  superseded: number;
  /** Jobs whose private payload is on another device. */
  elsewhere: number;
  nextTryAt: number | null;
  /** The quota is out: show "waiting for the cloud". */
  waitingForCloud: boolean;
}

export interface CloudQueue {
  enqueue(kind: string, feature: string, payload: Json, o: { private?: boolean; bytes: number; approved?: boolean; sourceVersion?: string }): Promise<Job>;
  start(): void;
  stop(): void;
  tick(): Promise<void>;
  runNow(id: string): Promise<void>;
  remove(id: string): Promise<void>;
  edit(id: string, payload: Json, bytes: number): Promise<void>;
  /** The person edited or confirmed the draft by hand: the job stops for good and is listed as superseded. */
  supersede(id: string): Promise<void>;
  status(): Promise<QueueStatus>;
  subscribe(cb: (s: QueueStatus) => void): () => void;
}

// ---- telemetry ----

export type EventsTable = Record<string, Record<string, 'int' | 'feature' | string[]>>;

export interface Telemetry {
  log(name: string, params?: Record<string, string | number>): boolean;
  refused(): number;
}
