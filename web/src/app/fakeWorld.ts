// The kit's test model, fed from shared/fixtures/model (the same replies the phone apps test with).
import { createFakeBackend, type FakeDeviceState, type FakeStep } from '../../kit/fakeModel';
import type { RemoteSource, SignalWatcher } from '../../kit/interfaces';
import { escapeRegExp } from '../domain/scrub';
import guard from '../../../shared/fixtures/guard.cases.json';
import clientLinePrompt from '../../../shared/prompts/client_line.txt?raw';
import scopePrompt from '../../../shared/prompts/scope_draft.txt?raw';
import notePrompt from '../../../shared/prompts/client_summary.txt?raw';
import readerPrompt from '../../../shared/prompts/second_reader.txt?raw';
import clausePrompt from '../../../shared/prompts/clause_cards.txt?raw';
import summaryPrompt from '../../../shared/prompts/job_summary.txt?raw';

const replies = import.meta.glob('../../../shared/fixtures/model/*/*.json', { eager: true, import: 'default' }) as Record<string, { raw: string; source: 'ON_DEVICE' | 'IN_CLOUD' }>;
const reply = (path: string) => {
  const hit = Object.entries(replies).find(([k]) => k.endsWith(path));
  if (!hit) throw new Error(`no fake reply ${path}`);
  return hit[1].raw;
};

const first = (p: string) => escapeRegExp(p.split('\n')[0]!.trim());
const MANY = 200;
// ?unreported=1 (tests only): every answer comes back with no side reported, as an SDK reply with no inferenceSource (R40).
let unreported = false;
const steps = (text: string): FakeStep[] => Array.from({ length: MANY }, () => (unreported ? { text, sourceReported: false as const } : { text }));

export function makeFakeBackend(q: URLSearchParams, sig: SignalWatcher) {
  const fake = createFakeBackend();
  unreported = q.get('unreported') === '1';
  fake.useSignal(sig);
  fake.setDeviceState((q.get('device') as FakeDeviceState | null) ?? 'available');
  const slow = Number(q.get('slow') ?? '0');

  // Test mode: answer=... is what the model answers to a draft, as a phone's model might write it.
  const planted = q.get('answer');
  if (planted) fake.answer(new RegExp(first(scopePrompt)), steps(planted));

  // Test mode: scopeQuota=1 makes the first draft call answer 429 once (the per minute limit), so the router steps down
  // to the next cloud model and the card says "Trying another cloud model." (spec 3.8 quota, SF-PARITY W3).
  if (q.get('scopeQuota') === '1') {
    fake.answer(new RegExp(first(scopePrompt)), [{ error: { status: 429, code: 'resource-exhausted', quotaWindow: 'minute' as const } }]);
  }
  // A1: each fixture ask gets its fixture reply; anything else finds no work.
  for (const d of guard.drafts as Array<{ ask: string; reply: string }>) {
    fake.answer(new RegExp(`${first(scopePrompt)}[\\s\\S]*"""${escapeRegExp(d.ask)}"""`), steps(reply(d.reply.replace(/^model\//, ''))));
  }
  fake.answer(new RegExp(`${first(scopePrompt)}[\\s\\S]*"""also move the outlet by the door"""`), steps(JSON.stringify({ lines: [
    { work: 'Move the outlet by the door', source: 'also move the outlet by the door', trade: 'electrical', qty: 1, unit: 'each', credit: false, materials: [] },
  ] })));
  fake.answer(new RegExp(`${first(scopePrompt)}[\\s\\S]*"""move the outlet by the door"""`), steps(JSON.stringify({ lines: [
    { work: 'Move the outlet by the door', source: 'move the outlet by the door', trade: 'electrical', qty: 1, unit: 'each', credit: false, materials: [] },
  ] })));
  fake.answer(new RegExp(first(scopePrompt)), steps('{"lines":[]}'));

  // Test mode: readerQuota=1 makes the second reader's model answer 429 for the day (its free limit is used up).
  if (q.get('readerQuota') === '1') {
    fake.answer(new RegExp(first(readerPrompt)), Array.from({ length: MANY }, () => ({ error: { status: 429, code: 'resource-exhausted', quotaWindow: 'day' as const } })));
  }
  // A3: the E2 ask without the outlet line gets "also asked"; any other draft agrees.
  fake.answer(new RegExp(`${first(readerPrompt)}[\\s\\S]*also move the outlet by the door`), steps(reply('second_reader/g13.json')));
  fake.answer(new RegExp(first(readerPrompt)), steps('{"missed":[]}'));

  fake.answer(new RegExp(first(notePrompt)), steps(reply('client_summary/ok.json')));
  fake.answer(new RegExp(first(clausePrompt)), steps(reply('clause_cards/c1.json')));
  fake.answer(new RegExp(first(summaryPrompt)), steps(reply('job_summary/ok.json')));
  fake.answer(new RegExp(first(clientLinePrompt)), steps(reply('client_line/ok.json')));

  if (slow > 0) {
    const inner = fake.model.bind(fake);
    fake.model = (p) => {
      const m = inner(p);
      return {
        generate: async (i, s) => { await new Promise((r) => setTimeout(r, slow)); return m.generate(i, s); },
        stream: async (i, cb, s) => { await new Promise((r) => setTimeout(r, slow)); return m.stream(i, cb, s); },
      };
    };
  }
  return { backend: fake, languageModel: fake.languageModel, fake };
}

export function fakeRemote(defaults: Record<string, string>, cloudOn: boolean): RemoteSource {
  let fetched = false;
  return {
    fetchAndActivate: async () => { fetched = true; return true; },
    getString: (k) => (fetched ? (k === 'cloud_enabled' ? String(cloudOn) : defaults[k]) : undefined),
    hasFetched: () => fetched,
  };
}
