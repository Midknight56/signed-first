import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { createCloudQueue, createManualSignal, createMemoryStore, type AiModel, type Job } from '../../kit';
import { createKvJobStore } from '../../src/app/jobStore';
import { QUEUE_POLICY } from '../../src/app/world';
import { signedInFirst } from '../../src/app/signedInFirst';

const signInDelayMs = 12_000;
const answerLimitMs = 3_000;
const prompt = 'Say hello.';
const answer = 'Hello.';

async function startQueue(signInDelay?: number) {
  let signedInAt: number | undefined;
  // The app shares the background sign in while it is pending.
  const signIn = new Promise<void>((resolve) => {
    if (signInDelay !== undefined) {
      setTimeout(() => {
        signedInAt = Date.now();
        resolve();
      }, signInDelay);
    }
  });
  const signal = createManualSignal(true);
  const cloudModel: AiModel = {
    generate: async () => ({ text: answer, source: 'cloud' }),
    stream: async () => ({ text: answer, source: 'cloud' }),
  };
  const model = signedInFirst({ model: () => cloudModel, initializeDeviceModel: async () => {} }, {
    hasUser: () => signedInAt !== undefined,
    isOnline: signal.online,
    startSignIn: () => signIn,
    deviceReady: async () => false,
    waitingMessage: () => 'Still waiting for sign in.',
  }).model({ mode: 'ONLY_IN_CLOUD', cloudModel: null, expectedInputs: ['text'], cloudTimeoutMs: 45_000 });

  const kv = createMemoryStore();
  const store = createKvJobStore(kv);
  let answeredAt: number | undefined;
  const queue = createCloudQueue({
    store, payloads: kv, deviceId: 'test-device', signal,
    policy: QUEUE_POLICY,
    isCloudOn: () => true, hasStandingYes: () => false, modelCount: () => 1,
    handlers: { hello: async () => (await model.generate({ prompt })).text },
    onFinished: () => { answeredAt = Date.now(); },
  });

  const history: Job[] = [];
  store.subscribe((jobs) => history.push(...jobs));
  queue.start();
  const job = await queue.enqueue('hello', 'hello', null, { private: false, bytes: 0, approved: true });
  return { queue, store, job, history, signedInAt: () => signedInAt, answeredAt: () => answeredAt };
}

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

it('answers a waiting cloud job within 3 seconds of background sign in', async () => {
  const startedAt = Date.now();
  const { queue, store, job, history, signedInAt, answeredAt } = await startQueue(signInDelayMs);
  try {
    await vi.advanceTimersByTimeAsync(8000);
    expect(history).toContainEqual(expect.objectContaining({
      status: 'waiting', lastError: 'offline', attempts: 0, nextTryAt: null, updatedAt: startedAt + 8000,
    }));
    expect(answeredAt()).toBeUndefined();

    // Observe far enough to measure a late answer as well as an on-time one.
    await vi.advanceTimersByTimeAsync(70_000);
    expect(signedInAt()).toBe(startedAt + signInDelayMs);
    expect(answeredAt(), 'The queue did not answer within the observation window').toBeDefined();
    const gapMs = answeredAt()! - signedInAt()!;
    console.info(`Sign in to queued answer: ${gapMs} ms`);
    expect(gapMs).toBeGreaterThanOrEqual(0);
    expect(gapMs).toBeLessThanOrEqual(answerLimitMs);
    expect(await store.get(job.id)).toMatchObject({ status: 'done', result: answer, attempts: 0 });
  } finally {
    queue.stop();
  }
});

it('returns a cloud job to waiting without counting attempts when sign in never finishes', async () => {
  const { queue, store, job, history, answeredAt } = await startQueue();
  try {
    await vi.advanceTimersByTimeAsync(8000);
    expect(await store.get(job.id)).toMatchObject({ status: 'waiting', lastError: 'offline', attempts: 0 });
    await vi.advanceTimersByTimeAsync(70_000);
    const offlineWaits = history.filter((job) => job.status === 'waiting' && job.lastError === 'offline');
    expect(offlineWaits.length).toBeGreaterThan(1);
    for (const job of offlineWaits) expect(job).toMatchObject({ nextTryAt: null, claimedBy: null });
    for (const job of history) {
      expect(['waiting', 'running']).toContain(job.status);
      expect(job.attempts).toBe(0);
    }
    expect(await queue.status()).toMatchObject({ failed: 0, blocked: 0 });
    expect(answeredAt()).toBeUndefined();
  } finally {
    queue.stop();
  }
});
