// Hybrid router: one model instance per feature, mode and cloud model; reports the side from the SDK answer.
import { HybridError, classifyError, tooBigForQuota } from './errors';
import { answerJson, closeJsonObjects } from './answerJson';
import type {
  AiBackend,
  AiModel,
  BackendResponse,
  KitConfig,
  Ledger,
  ModelGate,
  Preview,
  Router,
  RunCheckedOptions,
  SchemaGuard,
  SignalWatcher,
} from './interfaces';
import type { CallInput, CheckedResult, FeatureSpec, LeftOut, Mode, PayloadDescription, RunOptions, RunResult, DeviceLanguage } from './types';

const DEVICE_TIMEOUT_MS = 90_000;
const CLOUD_TIMEOUT_MS = 45_000;
const DEVICE_JSON_BLANK_LIMIT = 200;
const DEVICE_IMAGE_TYPES = new Set(['image/jpeg', 'image/png']);
const utf8Bytes = (s: string) => new TextEncoder().encode(s).length;

interface Parsed<T> { value?: T; reason?: string; rule?: string; leftOut?: LeftOut[] }
interface CallOutcome<T> extends RunResult<T> { leftOut?: LeftOut[] }

export function createRouter(o: {
  backend: AiBackend;
  config: KitConfig;
  gate: ModelGate;
  features: FeatureSpec[];
  guard?: SchemaGuard;
  preview?: Preview;
  ledger?: Ledger;
  signal?: SignalWatcher;
  now?: () => number;
}): Router {
  const now = o.now ?? (() => Date.now());
  const features = new Map(o.features.map((f) => [f.id, f]));
  const instances = new Map<string, AiModel>();
  const online = () => o.signal?.online() ?? true;

  for (const f of o.features) {
    if (f.deviceOnly && f.mode !== 'ONLY_ON_DEVICE') throw new Error(`router: ${f.id} is device only, so its mode must be ONLY_ON_DEVICE`);
    if (f.output === 'json' && (!f.schemaId || !o.guard?.has(f.schemaId))) throw new Error(`router: ${f.id} needs a schema the guard has`);
    if (f.output === 'json' && f.deviceSalvage && !o.guard?.salvageDeviceAnswer) throw new Error(`router: ${f.id} needs a guard that supports device repair`);
    if (f.output === 'json' && f.deviceSalvage && f.deviceLineLabels && !o.guard?.salvageDeviceLines) throw new Error(`router: ${f.id} needs a guard that supports line repair`);
  }

  function feature(id: string): FeatureSpec {
    const f = features.get(id);
    if (!f) throw new Error(`router: no feature "${id}"`);
    return f;
  }

  /** The mode the SDK gets after the device only rule and the cloud switch. */
  function effectiveMode(f: FeatureSpec, opts: RunOptions): Mode {
    const asked = opts.mode ?? f.mode;
    if (f.deviceOnly && asked !== 'ONLY_ON_DEVICE') throw new HybridError('forbidden_mode', `${f.id} may only run on this device`);
    if (!o.config.cloudEnabled()) {
      if (asked === 'ONLY_IN_CLOUD') throw new HybridError('cloud_off', 'the cloud is off');
      return 'ONLY_ON_DEVICE';
    }
    return asked;
  }

  function deviceCanTake(f: FeatureSpec, input: CallInput | undefined): boolean {
    const atts = input?.attachments ?? [];
    if (atts.length === 0) return true;
    const takesImages = (f.expectedInputs ?? ['text']).includes('image');
    return takesImages && atts.every((a) => DEVICE_IMAGE_TYPES.has(a.mimeType));
  }

  async function deviceReady(f: FeatureSpec): Promise<boolean> {
    const s = await o.gate.check(f.expectedInputs ?? ['text']);
    return s.kind === 'available';
  }

  function predictCloud(mode: Mode, ready: boolean, canTake: boolean): boolean {
    switch (mode) {
      case 'ONLY_IN_CLOUD': return true;
      case 'ONLY_ON_DEVICE': return false;
      case 'PREFER_ON_DEVICE': return !(ready && canTake);
      case 'PREFER_IN_CLOUD': return online() || !(ready && canTake);
    }
  }

  function models(f: FeatureSpec): string[] {
    return o.config.modelList(f.modelListKey);
  }

  function describeFor(f: FeatureSpec, input: CallInput, modelName: string | null): PayloadDescription {
    if (o.preview) return o.preview.describe(f.id, f.payloadKind ?? 'text', input, modelName);
    const attachments = (input.attachments ?? []).map((a) => ({ mimeType: a.mimeType, bytes: a.bytes, ...(a.label ? { label: a.label } : {}) }));
    return { feature: f.id, kind: f.payloadKind ?? 'text', text: input.prompt, attachments, bytes: utf8Bytes(input.prompt) + attachments.reduce((n, a) => n + a.bytes, 0), modelName };
  }

  function instance(f: FeatureSpec, mode: Mode, cloudModel: string | null, outputLanguage: DeviceLanguage): AiModel {
    const key = `${f.id}|${mode}|${cloudModel ?? '-'}|${outputLanguage}`;
    let m = instances.get(key);
    if (!m) {
      m = o.backend.model({
        mode,
        cloudModel,
        expectedInputs: f.expectedInputs ?? ['text'],
        outputLanguage,
        cloudTimeoutMs: f.cloudTimeoutMs ?? CLOUD_TIMEOUT_MS,
        ...(f.output === 'json' && f.schemaId && o.guard ? { jsonSchema: o.guard.modelSchema(f.schemaId) } : {}),
      });
      instances.set(key, m);
    }
    return m;
  }

  async function withTimeout<T>(ms: number, outer: AbortSignal | undefined, fn: (s: AbortSignal) => Promise<T>): Promise<T> {
    const expired = () => new HybridError('timeout', 'the model did not answer in time');
    outer?.throwIfAborted();
    if (ms <= 0) throw expired();
    const ctl = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let onOuter: () => void;
    const timeout = new Promise<never>((_r, rej) => {
      onOuter = () => {
        rej(outer?.reason);
        ctl.abort(outer?.reason);
      };
      outer?.addEventListener('abort', onOuter);
      timer = setTimeout(() => {
        const err = expired();
        rej(err);
        ctl.abort(err);
      }, ms);
    });
    try {
      return await Promise.race([fn(ctl.signal), timeout]);
    } finally {
      clearTimeout(timer);
      outer?.removeEventListener('abort', onOuter!);
    }
  }

  function parse<T>(f: FeatureSpec, text: string, salvageInput?: CallInput): Parsed<T> {
    if (f.output !== 'json') return {};
    const guard = o.guard!;
    const id = f.schemaId!;
    // A fence anywhere and a bare list for a one list schema are read (answerJson); the guard still checks the value.
    const value = answerJson(text, guard.modelSchema(id));
    const read = f.deviceRetype;
    const retype = read && salvageInput ? (path: string, text: string) => read(path, text, salvageInput) : undefined;
    let repaired;
    if (salvageInput) {
      if (value !== undefined) repaired = guard.salvageDeviceAnswer!(id, value, retype);
      else if (f.deviceLineLabels) repaired = guard.salvageDeviceLines!(id, text, f.deviceLineLabels, retype);
    }
    if (repaired && repaired.ok) return { value: repaired.value as T, leftOut: repaired.leftOut };
    if (!repaired && value === undefined) return { reason: 'not_json', rule: 'answer with JSON only' };
    const g = repaired ?? guard.check(id, value);
    if (!g.ok) {
      const e = g.errors[0]!;
      return { reason: 'schema', rule: `${e.path || 'the answer'} ${e.message}` };
    }
    return { value: value as T };
  }

  /** One SDK call path with consent, step down and the device after cloud step. Does not write the ledger for a success. */
  async function call<T>(f: FeatureSpec, input: CallInput, opts: RunOptions, salvageInput?: CallInput): Promise<CallOutcome<T>> {
    const deviceLimit = f.deviceTimeoutMs ?? DEVICE_TIMEOUT_MS;
    const deviceDeadline = performance.now() + deviceLimit;
    const deviceTimeLeft = () => deviceDeadline - performance.now();
    let mode = effectiveMode(f, opts);
    const canTake = deviceCanTake(f, input);
    let ready = false;
    let readyTimedOut = false;
    if (mode !== 'ONLY_IN_CLOUD') {
      try {
        const state = await withTimeout(deviceTimeLeft(), opts.signal, (s) => o.gate.check(f.expectedInputs ?? ['text'], s));
        ready = state.kind === 'available';
        readyTimedOut = (state.kind === 'unavailable' || (state.kind === 'error' && state.reason === 'check_failed')) && state.timedOut === true;
        if (mode === 'ONLY_ON_DEVICE' && readyTimedOut) {
          throw new HybridError('timeout', 'the on device model did not report its status in time');
        }
      } catch (e) {
        const err = classifyError(e, { online: online() });
        err.source ??= 'device';
        await o.ledger?.record({ feature: f.id, source: err.source, ok: false, failure: err.kind, modelName: null, ms: 0, bytesUp: 0 });
        throw err;
      }
    }
    if (mode === 'ONLY_ON_DEVICE' && !(ready && canTake)) throw new HybridError('device_missing', 'the on device model is not ready');

    const list = models(f);
    const start = Math.min(Math.max(0, opts.modelIndex ?? 0), Math.max(0, list.length - 1));
    let cloud = predictCloud(mode, ready, canTake);
    const desc = describeFor(f, input, cloud ? list[start] ?? null : null);

    // Planned on the device with no yes for the cloud (no preview shown, no standing yes): pin the call to the device,
    // so the SDK cannot fall back to the cloud inside it if the device goes at the call (Signed First V20). A device
    // that fails then is a device failure; the app asks again, with a preview this time.
    if (!cloud && mode === 'PREFER_ON_DEVICE' && f.previewBeforeCloud !== false && !opts.consentGiven && o.preview && !o.preview.dontAsk(f.id)) {
      mode = 'ONLY_ON_DEVICE';
    }

    if (cloud && f.previewBeforeCloud !== false && !opts.consentGiven && o.preview) {
      const decision = await o.preview.confirm(desc);
      if (decision === 'not_now') throw new HybridError('declined', 'kept for later');
      if (decision === 'private') {
        if (!(ready && canTake)) throw new HybridError('declined', 'kept on this device, and no model is here');
        mode = 'ONLY_ON_DEVICE';
        cloud = false;
      }
    }

    // Use only the cloud for this call if the device check times out.
    if (readyTimedOut) mode = 'ONLY_IN_CLOUD';

    const stepDown = opts.stepDown ?? true;
    const startsOnDevice = !cloud;

    const once = async (m: Mode, idx: number | null): Promise<CallOutcome<T>> => {
      const cloudModel = m === 'ONLY_ON_DEVICE' ? null : list[idx ?? 0] ?? null;
      const t0 = now();
      let soFar = '';
      let earlyParsed: Parsed<T> | undefined;
      const limit = m === 'ONLY_ON_DEVICE' || startsOnDevice ? deviceTimeLeft() : f.cloudTimeoutMs ?? CLOUD_TIMEOUT_MS;
      const res = await withTimeout(limit, opts.signal, async (s) => {
        const check = m !== 'ONLY_ON_DEVICE' ? o.preview?.assertClean?.(input.prompt) : undefined;
        if (check) {
          await check;
          s.throwIfAborted();
        }
        const inst = instance(f, m, cloudModel, opts.outputLanguage ?? f.outputLanguage ?? 'en');
        const watchTail = f.output === 'json' && (m === 'ONLY_ON_DEVICE' || (m !== 'ONLY_IN_CLOUD' && startsOnDevice));
        if (!watchTail) {
          return opts.onText
            ? inst.stream(input, (chunk) => {
              if (!s.aborted) { soFar += chunk; opts.onText!(soFar, chunk); }
            }, s)
            : inst.generate(input, s);
        }

        const stop = new AbortController();
        const streamSignal = AbortSignal.any([s, stop.signal]);
        let trailingBlanks = 0;
        let checkedTail = false;
        let reportedSource: BackendResponse['source'] | undefined;
        return new Promise<BackendResponse>((resolve, reject) => {
          void inst.stream(input, (chunk, source) => {
            if (streamSignal.aborted) return;
            soFar += chunk;
            opts.onText?.(soFar, chunk);
            if (streamSignal.aborted) return;

            let end = chunk.length;
            while (end > 0 && ' \t\r\n'.includes(chunk[end - 1]!)) end--;
            if (end > 0) {
              trailingBlanks = 0;
              checkedTail = false;
            }
            trailingBlanks += chunk.length - end;
            reportedSource = source ?? reportedSource;
            if (reportedSource === 'cloud' || (m !== 'ONLY_ON_DEVICE' && reportedSource !== 'device')) return;
            if (checkedTail || trailingBlanks < DEVICE_JSON_BLANK_LIMIT) return;
            checkedTail = true;

            const closed = closeJsonObjects(soFar.slice(0, -trailingBlanks));
            if (closed === undefined) return;
            const candidate = parse<T>(f, closed, reportedSource === 'device' ? salvageInput : undefined);
            if (candidate.reason) return;
            earlyParsed = candidate;
            // Resolve before aborting, so the SDK's abort rejection cannot replace the checked answer.
            resolve({ text: closed, source: 'device', sourceReported: reportedSource === 'device' });
            stop.abort();
          }, streamSignal).then(resolve, reject);
        });
      });
      const isCloud = res.source === 'cloud';
      const parsed = earlyParsed ?? parse<T>(f, res.text, res.source === 'device' && res.sourceReported !== false ? salvageInput : undefined);
      return {
        text: res.text,
        ...(parsed.value !== undefined ? { value: parsed.value } : {}),
        ...(parsed.leftOut ? { leftOut: parsed.leftOut } : {}),
        source: res.source,
        sourceReported: res.sourceReported !== false,
        modelName: isCloud ? cloudModel : null,
        modelIndex: isCloud ? idx : null,
        ms: now() - t0,
        mode: m,
        bytesUp: isCloud ? desc.bytes : 0,
        ...(parsed.reason ? { __reject: parsed } : {}),
      } as CallOutcome<T>;
    };

    let idx = start;
    for (;;) {
      try {
        const r = await once(mode, mode === 'ONLY_ON_DEVICE' ? null : idx);
        if (r.source === 'cloud') await o.preview?.recordSent({ ...desc, modelName: r.modelName });
        else await o.preview?.recordKept(desc.bytes);
        return r;
      } catch (e) {
        const err = tooBigForQuota(classifyError(e, { online: online() }), cloud && mode !== 'ONLY_ON_DEVICE' ? desc.bytes : 0);
        err.source ??= cloud && mode !== 'ONLY_ON_DEVICE' ? 'cloud' : 'device';
        const modelName = mode === 'ONLY_ON_DEVICE' ? undefined : list[idx];
        if (modelName && err.source === 'cloud') err.modelName = modelName;
        await o.ledger?.record({ feature: f.id, source: err.source, ok: false, failure: err.kind, modelName: err.modelName ?? null, ms: 0, bytesUp: 0 });
        // A busy or slow cloud model is skipped like a spent one: the next model in the config's order answers in the
        // same call. Before, the call threw at the first model, and every new call began there again.
        const busyOrSlow = (err.kind === 'server_busy' || err.kind === 'timeout') && err.source === 'cloud';
        if (busyOrSlow && mode !== 'ONLY_ON_DEVICE' && stepDown && idx + 1 < list.length) { idx++; continue; }
        if (err.kind === 'rate_limited' && mode !== 'ONLY_ON_DEVICE') {
          if (stepDown && idx + 1 < list.length) { idx++; continue; }
          if (mode === 'PREFER_IN_CLOUD' && (opts.deviceAfterCloud ?? true) && ready && canTake) {
            mode = 'ONLY_ON_DEVICE';
            continue;
          }
        }
        throw err;
      }
    }
  }

  const rejectOf = (r: RunResult): { reason: string; rule?: string } | undefined =>
    (r as RunResult & { __reject?: { reason: string; rule?: string } }).__reject;
  const strip = <T>(r: CallOutcome<T>): CallOutcome<T> => {
    const { __reject: _x, ...rest } = r as CallOutcome<T> & { __reject?: unknown };
    return rest;
  };
  const okRow = (f: FeatureSpec, r: RunResult) =>
    o.ledger?.record({ feature: f.id, source: r.source, ok: true, modelName: r.modelName, ms: r.ms, bytesUp: r.bytesUp });
  const rejectRow = (f: FeatureSpec, r: RunResult, reason: string) =>
    o.ledger?.record({ feature: f.id, source: r.source, ok: false, rejectReason: reason, failure: 'bad_output', modelName: r.modelName, ms: r.ms, bytesUp: r.bytesUp });

  return {
    feature,

    async run<T>(featureId: string, input: CallInput, opts: RunOptions = {}): Promise<RunResult<T>> {
      const f = feature(featureId);
      const r = await call<T>(f, input, opts);
      const rej = rejectOf(r);
      if (rej) {
        await rejectRow(f, r, rej.reason);
        const err = new HybridError('bad_output', `${rej.reason}: ${rej.rule ?? ''}`);
        err.source = r.source;
        if (r.modelName) err.modelName = r.modelName;
        throw err;
      }
      await okRow(f, r);
      return strip(r);
    },

    async runChecked<T>(featureId: string, input: CallInput, c: RunCheckedOptions<T> = {}): Promise<CheckedResult<T>> {
      const f = feature(featureId);
      let tries = 0;
      type Rejection = { reason: string; rule?: string };
      type Attempt =
        | { tag: 'good'; good: CallOutcome<T> }
        | { tag: 'failed'; failed: HybridError }
        | { tag: 'rejected'; rejected: Rejection; r: RunResult<T> };
      const attempt = async (inp: CallInput, opts: RunOptions): Promise<Attempt> => {
        tries++;
        let r: CallOutcome<T>;
        try {
          r = await call<T>(f, inp, opts, f.deviceSalvage ? input : undefined);
        } catch (e) {
          const err = classifyError(e);
          return { tag: 'failed', failed: err };
        }
        let rej: Rejection | undefined = rejectOf(r);
        if (!rej && c.check) {
          const v = c.check((r.leftOut ? r.value : r.value ?? r.text) as T, r.text);
          if (!v.ok) rej = { reason: v.reason, ...(v.rule ? { rule: v.rule } : {}) };
        }
        if (rej) {
          await rejectRow(f, r, rej.reason);
          return { tag: 'rejected', rejected: rej, r };
        }
        await okRow(f, r);
        return { tag: 'good', good: strip(r) };
      };

      const first = await attempt(input, c.opts ?? {});
      if (first.tag === 'good') return { ok: true, tries, ...first.good };
      if (first.tag === 'failed') {
        return { ok: false, tries, reason: first.failed.kind, failure: first.failed.kind, ...(first.failed.source ? { source: first.failed.source } : {}) };
      }

      // Same side once more, with the broken rule named at the top so the input stays last.
      const side = first.r.source;
      const line = o.guard ? o.guard.retryLine(first.rejected.rule ?? first.rejected.reason) : `Your last answer broke this rule: ${first.rejected.rule ?? first.rejected.reason}. Follow every rule.`;
      const retryOpts: RunOptions = {
        ...(c.opts ?? {}),
        mode: side === 'device' ? 'ONLY_ON_DEVICE' : 'ONLY_IN_CLOUD',
        consentGiven: true,
        ...(first.r.modelIndex !== null ? { modelIndex: first.r.modelIndex } : {}),
      };
      const second = await attempt({ ...input, prompt: `${line}\n\n${input.prompt}` }, retryOpts);
      if (second.tag === 'good') return { ok: true, tries, ...second.good };
      let last: Rejection = second.tag === 'rejected' ? second.rejected : { reason: second.failed.kind };

      if (side === 'device' && !f.deviceOnly && c.escalateToCloud?.({ reason: last.reason, input }) && o.config.cloudEnabled() && online()) {
        const third = await attempt(input, { ...(c.opts ?? {}), mode: 'ONLY_IN_CLOUD', consentGiven: false });
        if (third.tag === 'good') return { ok: true, tries, ...third.good };
        last = third.tag === 'rejected' ? third.rejected : { reason: third.failed.kind };
      }
      return { ok: false, tries, reason: last.reason, ...(last.rule ? { rule: last.rule } : {}), source: side };
    },

    async willUseCloud(featureId, input, opts = {}) {
      const f = feature(featureId);
      let mode: Mode;
      try {
        mode = effectiveMode(f, opts);
      } catch {
        return false;
      }
      if (mode === 'ONLY_ON_DEVICE') return false;
      const ready = mode === 'ONLY_IN_CLOUD' ? false : await deviceReady(f);
      return predictCloud(mode, ready, deviceCanTake(f, input));
    },

    describe(featureId, input, opts = {}) {
      const f = feature(featureId);
      const list = models(f);
      return describeFor(f, input, list[opts.modelIndex ?? 0] ?? null);
    },

    initializeDeviceModel: (cb) => o.backend.initializeDeviceModel(cb),
  };
}
