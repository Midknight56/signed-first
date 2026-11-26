import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { HybridError, type AiBackend, type AiModel, type BackendResponse, type InstanceParams } from '../../kit';
import { deviceReady, signedInFirst } from '../../src/app/signedInFirst';

const input = { prompt: 'Say hello.' };
const answer: BackendResponse = { text: 'Hello.', source: 'device' };
const hang = () => new Promise<never>(() => {});

function setup(mode: InstanceParams['mode'], method: keyof AiModel) {
  const params: InstanceParams = { mode, cloudModel: null, expectedInputs: ['text'], cloudTimeoutMs: 45000 };
  const model = { generate: vi.fn<AiModel['generate']>().mockResolvedValue(answer), stream: vi.fn<AiModel['stream']>().mockResolvedValue(answer) };
  const backend: AiBackend = { model: () => model, initializeDeviceModel: async () => {} };
  const deps = {
    hasUser: vi.fn(() => false),
    isOnline: vi.fn(() => true),
    startSignIn: vi.fn<() => Promise<unknown>>(hang),
    deviceReady: vi.fn<(p: InstanceParams) => Promise<boolean>>().mockResolvedValue(true),
    waitingMessage: () => 'Still waiting for sign in.',
  };
  const wrapped = signedInFirst(backend, deps).model(params);
  const onChunk = vi.fn();
  const call = (signal?: AbortSignal) => method === 'generate'
    ? wrapped.generate(input, signal)
    : wrapped.stream(input, onChunk, signal);
  return { params, model, deps, wrapped, call, onChunk, called: model[method] };
}

// Attach a rejection handler before advancing the clock, and leave hung calls observable.
function watch(call: Promise<BackendResponse>) {
  const done = vi.fn<(result: BackendResponse) => void>();
  const failed = vi.fn<(error: unknown) => void>();
  void call.then(done, failed);
  return { done, failed };
}

const modes = ['ONLY_ON_DEVICE', 'PREFER_ON_DEVICE', 'ONLY_IN_CLOUD', 'PREFER_IN_CLOUD'] as const;

describe.each(['generate', 'stream'] as const)('%s sign in', (method) => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('answers on a ready device while sign in hangs', async () => {
    const { call, called, deps, params, onChunk } = setup('PREFER_ON_DEVICE', method);
    const signal = new AbortController().signal;
    const { done } = watch(call(signal));
    await vi.advanceTimersByTimeAsync(0);
    expect(done).toHaveBeenCalledWith(answer);
    expect(deps.startSignIn).toHaveBeenCalledOnce();
    expect(deps.deviceReady).toHaveBeenCalledWith(params);
    expect(called).toHaveBeenCalledWith(...(method === 'generate' ? [input, signal] : [input, onChunk, signal]));
  });

  it('returns the device-only model unchanged and skips sign in', async () => {
    const { call, wrapped, model, deps } = setup('ONLY_ON_DEVICE', method);
    expect(wrapped).toBe(model);
    await expect(call()).resolves.toBe(answer);
    expect(deps.startSignIn).not.toHaveBeenCalled();
    expect(deps.deviceReady).not.toHaveBeenCalled();
  });

  it('stops a cloud-only call after 8 seconds with an offline error', async () => {
    const { call, called } = setup('ONLY_IN_CLOUD', method);
    const { failed } = watch(call());
    await vi.advanceTimersByTimeAsync(7999);
    expect(called).not.toHaveBeenCalled();
    expect(failed).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(failed).toHaveBeenCalledWith(expect.any(HybridError));
    expect(failed).toHaveBeenCalledWith(expect.objectContaining({ kind: 'offline', message: 'Still waiting for sign in.' }));
    expect(called).not.toHaveBeenCalled();
  });

  it.each(['PREFER_IN_CLOUD', 'PREFER_ON_DEVICE'] as const)('calls %s after 8 seconds when the device is not ready', async (mode) => {
    const { call, called, deps } = setup(mode, method);
    deps.deviceReady.mockResolvedValue(false);
    const result = watch(call());
    await vi.advanceTimersByTimeAsync(7999);
    expect(called).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(called).toHaveBeenCalledOnce();
    expect(result.done).toHaveBeenCalledWith(answer);
  });

  it.each(['ONLY_IN_CLOUD', 'PREFER_ON_DEVICE'] as const)('calls %s as soon as sign in finishes', async (mode) => {
    const { call, called, deps } = setup(mode, method);
    deps.deviceReady.mockResolvedValue(false);
    deps.startSignIn.mockImplementation(() => new Promise((resolve) => setTimeout(resolve, 2000)));
    const { done } = watch(call());
    await vi.advanceTimersByTimeAsync(1999);
    expect(called).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(done).toHaveBeenCalledWith(answer);
    expect(vi.getTimerCount()).toBe(0);
  });

  it.each(modes)('calls %s at once offline', async (mode) => {
    const { call, deps } = setup(mode, method);
    deps.isOnline.mockReturnValue(false);
    const { done } = watch(call());
    await vi.advanceTimersByTimeAsync(0);
    expect(done).toHaveBeenCalledWith(answer);
    expect(deps.startSignIn).not.toHaveBeenCalled();
  });

  it('ends the wait on abort with the original reason', async () => {
    const { call, called } = setup('ONLY_IN_CLOUD', method);
    const controller = new AbortController();
    const reason = new Error('cancelled');
    const { failed } = watch(call(controller.signal));
    await vi.advanceTimersByTimeAsync(1000);
    controller.abort(reason);
    await vi.advanceTimersByTimeAsync(0);
    expect(failed).toHaveBeenCalledWith(reason);
    expect(called).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });

  it.each(['PREFER_ON_DEVICE', 'ONLY_IN_CLOUD'] as const)('handles a rejecting sign in in %s', async (mode) => {
    const { call, deps } = setup(mode, method);
    deps.startSignIn.mockRejectedValue(new Error('sign in blocked'));
    const { done, failed } = watch(call());
    await vi.advanceTimersByTimeAsync(0);
    expect(done).toHaveBeenCalledWith(answer);
    expect(failed).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });

  it('passes a cloud fallback auth error back without retrying', async () => {
    const { call, called, deps } = setup('PREFER_ON_DEVICE', method);
    const error = new Error('Request is missing required authentication credential');
    called.mockRejectedValue(error);
    const { failed } = watch(call());
    await vi.advanceTimersByTimeAsync(0);
    expect(failed).toHaveBeenCalledWith(error);
    expect(called).toHaveBeenCalledOnce();
    expect(deps.startSignIn).toHaveBeenCalledOnce();
  });

  it('calls the model at once when the user is signed in', async () => {
    const { call, deps } = setup('ONLY_IN_CLOUD', method);
    deps.hasUser.mockReturnValue(true);
    const { done } = watch(call());
    await vi.advanceTimersByTimeAsync(0);
    expect(done).toHaveBeenCalledWith(answer);
    expect(deps.startSignIn).not.toHaveBeenCalled();
  });
});

describe('device availability', () => {
  afterEach(() => vi.unstubAllGlobals());

  const params: InstanceParams = {
    mode: 'PREFER_ON_DEVICE', cloudModel: null, expectedInputs: ['text', 'image'], outputLanguage: 'es', cloudTimeoutMs: 45000,
  };

  it.each(['available', 'downloadable'] as const)('checks the kit options when availability is %s', async (state) => {
    const availability = vi.fn().mockResolvedValue(state);
    vi.stubGlobal('LanguageModel', { availability });
    await expect(deviceReady(params)).resolves.toBe(state === 'available');
    expect(availability).toHaveBeenCalledWith({
      expectedInputs: [{ type: 'text', languages: ['en', 'es'] }, { type: 'image' }],
      expectedOutputs: [{ type: 'text', languages: ['es'] }],
    });
  });

  it('reports no ready device when the browser API is missing', async () => {
    vi.stubGlobal('LanguageModel', undefined);
    await expect(deviceReady(params)).resolves.toBe(false);
  });

  it('reports no ready device when availability rejects', async () => {
    vi.stubGlobal('LanguageModel', { availability: vi.fn().mockRejectedValue(new Error('unsupported')) });
    await expect(deviceReady(params)).resolves.toBe(false);
  });
});
