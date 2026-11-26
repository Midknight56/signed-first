// Firestore rules (spec 4.5) on the emulator. Run with `npm run rules` at the repo root.
import { readFileSync } from 'node:fs';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteDoc, doc, getDoc, serverTimestamp, setDoc, updateDoc, writeBatch, type Firestore } from 'firebase/firestore';

const UID = 'ownerA';
const J = 'J'.repeat(20);
const O1 = '1'.repeat(20);
const O3 = '3'.repeat(20);
const AT = '2026-11-17T14:14:09-05:00';

let env: RulesTestEnvironment;
const me = (): Firestore => env.authenticatedContext(UID).firestore() as unknown as Firestore;
const other = (): Firestore => env.authenticatedContext('ownerB').firestore() as unknown as Firestore;
const nobody = (): Firestore => env.unauthenticatedContext().firestore() as unknown as Firestore;
const p = (rest: string) => `users/${UID}/${rest}`;

const business = {
  schemaVersion: 1, businessName: 'Birch Line Builds', currency: 'CAD', taxLabel: 'HST', taxBp: 1500, markupBp: 2000,
  tradeRates: { carpentry: 7200, electrical: 9600 }, usedReadyWorkspace: false, createdAt: AT, updatedAt: AT,
};
const task = { schemaVersion: 1, kind: 'task', name: 'Pot light, install', unit: 'each', currency: 'CAD', unitPriceCents: 1500, confirmed: true, trade: 'electrical', minutesPerUnit: 90 };
const job = { schemaVersion: 1, jobKey: J, currency: 'CAD', name: 'Whitfield basement', status: 'open', nextNumber: 4, draftRevision: 0, clientName: 'Dana Whitfield' };
const draft = {
  schemaVersion: 1, orderKey: O3, number: 3, displayLabel: 'Change order 3', status: 'draft', ask: 'add two pot lights in the hall',
  lines: [], rates: { currency: 'CAD' }, totals: { complete: true, totalCents: 37260 }, daysAdded: 1, draftRevision: 4, detailsApprovedRevision: 3,
};
const signature = { method: 'drawn', signerName: 'Dana Whitfield', strokes: [{ p: [100, 500, 0, 300, 400, 20] }], recordHash: 'a'.repeat(64), strokesDigest: 'b'.repeat(64) };
const frozen = { evidenceVersion: 2, signedCoreJson: '{"orderKey":"x"}', signature };
const signed1 = { ...draft, orderKey: O1, number: 1, displayLabel: 'Change order 1', status: 'signed', draftRevision: 1, detailsApprovedRevision: 1, ...frozen, signedAtServer: new Date('2026-11-12T19:14:09Z') };
const cloudJob = {
  schemaVersion: 1, feature: 'second_reader', targetKey: `${J}/${O3}`, targetRevision: 4, payload: '{"prompt":"words"}', payloadHash: 'c'.repeat(64),
  bytes: 120, status: 'waiting', attempts: 0, modelIndex: 0, originDeviceId: 'D'.repeat(20), logicalRunId: 'L'.repeat(20), revision: 0,
};
const run = { schemaVersion: 1, attemptId: 'A'.repeat(20), logicalRunId: 'L'.repeat(20), feature: 'scope_draft', source: 'ON_DEVICE', ms: 2100, ok: true };

async function seed(docs: Record<string, object>): Promise<void> {
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore() as unknown as Firestore;
    for (const [path, data] of Object.entries(docs)) await setDoc(doc(db, path), data);
  });
}

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-signed-first',
    firestore: { host: '127.0.0.1', port: 8082, rules: readFileSync(process.env.RULES_FILE ?? new URL('../../../firestore.rules', import.meta.url), 'utf8') },
  });
});
afterAll(async () => { await env?.cleanup(); });
beforeEach(async () => { await env.clearFirestore(); });

describe('owner and shape', () => {
  it('the owner writes a valid business; another user and no sign in cannot', async () => {
    await assertSucceeds(setDoc(doc(me(), p('config/business')), business));
    await assertFails(setDoc(doc(other(), p('config/business')), business));
    await assertFails(setDoc(doc(nobody(), p('config/business')), business));
    await assertSucceeds(getDoc(doc(me(), p('config/business'))));
    await assertFails(getDoc(doc(other(), p('config/business'))));
  });

  it('a business with a bad currency, an extra field or a tax over 30% is refused', async () => {
    await assertFails(setDoc(doc(me(), p('config/business')), { ...business, currency: 'JPY' }));
    await assertFails(setDoc(doc(me(), p('config/business')), { ...business, email: 'x' }));
    await assertFails(setDoc(doc(me(), p('config/business')), { ...business, taxBp: 3001 }));
    await assertFails(setDoc(doc(me(), p('config/business')), { ...business, tradeRates: { roofing: 9000 } }));
  });

  it('a task needs a trade and minutes; a material has no minutes', async () => {
    await assertSucceeds(setDoc(doc(me(), p('priceBook/t1')), task));
    const { trade: _t, ...noTrade } = task;
    await assertFails(setDoc(doc(me(), p('priceBook/t2')), noTrade));
    const { trade: _t2, ...material } = task;
    await assertFails(setDoc(doc(me(), p('priceBook/m1')), { ...material, kind: 'material' }));
    const { minutesPerUnit: _m, ...plain } = material;
    await assertSucceeds(setDoc(doc(me(), p('priceBook/m2')), { ...plain, kind: 'material' }));
  });

  it('nothing outside users/{uid} can be read or written', async () => {
    await assertFails(setDoc(doc(me(), 'public/x'), { a: 1 }));
    await assertFails(setDoc(doc(me(), `users/${UID}`), { a: 1 }));
  });
});

describe('orders', () => {
  beforeEach(async () => { await seed({ [p(`jobs/${J}`)]: job }); });

  it('a material without a count syncs and stays in the signed record', async () => {
    const db = me();
    const ref = doc(db, p(`jobs/${J}/orders/${O3}`));
    const lines = [{
      id: 'l1', work: 'Install pot lights', source: 'add two pot lights', trade: 'electrical',
      qtyMilli: 2000, unit: 'each', credit: false, bundledUnitCents: 0, needs: [],
      materials: [{ name: 'Fixtures', qtyMilli: 0, unit: 'each', clientSupplies: true, priceFrom: 'client' }],
    }];
    await assertSucceeds(setDoc(ref, { ...draft, lines, detailsApprovedRevision: draft.draftRevision }));
    await assertSucceeds(updateDoc(ref, { status: 'signed', ...frozen, signedCoreJson: JSON.stringify({ lines }), signedAtServer: serverTimestamp() }));
    const saved = (await assertSucceeds(getDoc(ref))).data();
    expect(saved?.lines).toEqual(lines);
    expect(saved?.signedCoreJson).toBe(JSON.stringify({ lines }));
  });

  it('a draft edit raises the revision by exactly one', async () => {
    await assertSucceeds(setDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), draft));
    await assertSucceeds(updateDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { daysAdded: 2, draftRevision: 5 }));
    await assertFails(updateDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { daysAdded: 3, draftRevision: 7 }));
    await assertFails(updateDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { daysAdded: 3 }));
  });

  it('"These details are right" approves only the current revision', async () => {
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: draft });
    await assertFails(updateDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { detailsApprovedRevision: 9 }));
    await assertSucceeds(updateDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { detailsApprovedRevision: 4 }));
  });

  it('signing needs the approved revision and the server time', async () => {
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: draft });
    const ref = doc(me(), p(`jobs/${J}/orders/${O3}`));
    // Revision 4 is not approved yet (approved 3).
    await assertFails(updateDoc(ref, { status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: { ...draft, detailsApprovedRevision: 4 } });
    await assertFails(updateDoc(ref, { status: 'signed', ...frozen, detailsApprovedRevision: 4, signedAtServer: new Date() }));
    await assertFails(updateDoc(ref, { status: 'signed', ...frozen, signature: { ...signature, strokes: [] }, signedAtServer: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
  });

  it('a signed order is frozen: lines cannot change and it cannot be deleted', async () => {
    await seed({ [p(`jobs/${J}/orders/${O1}`)]: signed1 });
    const ref = doc(me(), p(`jobs/${J}/orders/${O1}`));
    await assertFails(updateDoc(ref, { daysAdded: 5 }));
    await assertFails(updateDoc(ref, { totals: { complete: true, totalCents: 1 } }));
    await assertFails(deleteDoc(ref));
    await assertSucceeds(updateDoc(ref, { secondReader: { status: 'agrees' }, updatedAt: AT }));
  });

  it('a void needs a reason, keeps every frozen field, and never changes again', async () => {
    await seed({ [p(`jobs/${J}/orders/${O1}`)]: signed1 });
    const ref = doc(me(), p(`jobs/${J}/orders/${O1}`));
    await assertFails(updateDoc(ref, { status: 'void', voidReason: '', voidedAtDevice: AT }));
    await assertFails(updateDoc(ref, { status: 'void', voidReason: 'Client changed plans', voidedAtDevice: AT, daysAdded: 0 }));
    await assertSucceeds(updateDoc(ref, { status: 'void', voidReason: 'Client changed plans', voidedAtDevice: AT }));
    await assertFails(updateDoc(ref, { secondReader: { status: 'agrees' } }));
    await assertFails(updateDoc(ref, { status: 'signed' }));
  });

  it('replace: signing the new order and voiding the old one in one batch', async () => {
    await seed({ [p(`jobs/${J}/orders/${O1}`)]: signed1, [p(`jobs/${J}/orders/${O3}`)]: { ...draft, detailsApprovedRevision: 4, revisionOf: O1 } });
    const db = me();
    const b = writeBatch(db);
    b.update(doc(db, p(`jobs/${J}/orders/${O3}`)), { status: 'signed', ...frozen, signedAtServer: serverTimestamp() });
    b.update(doc(db, p(`jobs/${J}/orders/${O1}`)), { status: 'void', voidReason: 'Replaced by Change order 3', voidedAtDevice: AT, replacedBy: O3 });
    await assertSucceeds(b.commit());
  });

  it('a refused order is frozen; only a draft can be deleted', async () => {
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: draft });
    const ref = doc(me(), p(`jobs/${J}/orders/${O3}`));
    await assertSucceeds(updateDoc(ref, { status: 'declined', declinedAtDevice: AT }));
    await assertFails(updateDoc(ref, { daysAdded: 4 }));
    await assertFails(deleteDoc(ref));
    await seed({ [p(`jobs/${J}/orders/${'4'.repeat(20)}`)]: { ...draft, orderKey: '4'.repeat(20) } });
    await assertSucceeds(deleteDoc(doc(me(), p(`jobs/${J}/orders/${'4'.repeat(20)}`))));
  });

  it('an order signed offline may be created signed, with the server time', async () => {
    const ref = doc(me(), p(`jobs/${J}/orders/${O3}`));
    await assertFails(setDoc(ref, { ...draft, status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
    await assertSucceeds(setDoc(ref, { ...draft, detailsApprovedRevision: 4, status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
  });

  it('a job is never deleted outside Delete my data', async () => {
    await assertFails(deleteDoc(doc(me(), p(`jobs/${J}`))));
  });
});

describe('cloud jobs and runs', () => {
  it('a cloud job never holds client details', async () => {
    await assertSucceeds(setDoc(doc(me(), p('cloudJobs/c1')), cloudJob));
    await assertFails(setDoc(doc(me(), p('cloudJobs/c2')), { ...cloudJob, clientName: 'Dana Whitfield' }));
    await assertFails(setDoc(doc(me(), p('cloudJobs/c3')), { ...cloudJob, feature: 'client_line' }));
    // Kit 882ee5a writes approved only when true (the person pressed Send for that job).
    await assertSucceeds(setDoc(doc(me(), p('cloudJobs/c4')), { ...cloudJob, approved: true }));
    await assertFails(setDoc(doc(me(), p('cloudJobs/c5')), { ...cloudJob, approved: 'yes' }));
    await assertFails(setDoc(doc(me(), p('cloudJobs/c6')), { ...cloudJob, approved: false }));
  });

  it('a run record is written once and never changed', async () => {
    await assertSucceeds(setDoc(doc(me(), p('aiRuns/r1')), run));
    await assertFails(updateDoc(doc(me(), p('aiRuns/r1')), { ok: false }));
  });
});

describe('Delete my data (spec 4.8)', () => {
  it('the erase marker is stamped by the server and then blocks every write', async () => {
    await seed({ [p(`jobs/${J}`)]: job, [p(`jobs/${J}/orders/${O1}`)]: signed1, [p('config/business')]: business });
    const marker = doc(me(), p('config/erase'));
    await assertFails(setDoc(marker, { schemaVersion: 1, startedAt: new Date() }));
    await assertSucceeds(setDoc(marker, { schemaVersion: 1, startedAt: serverTimestamp() }));
    await assertFails(setDoc(doc(me(), p('config/business')), { ...business, taxBp: 1300 }));
    await assertFails(setDoc(doc(me(), p('priceBook/t1')), task));
    // Signed orders and the job can now be removed; the marker cannot.
    const db = me();
    const b = writeBatch(db);
    b.delete(doc(db, p(`jobs/${J}/orders/${O1}`)));
    b.delete(doc(db, p(`jobs/${J}`)));
    b.delete(doc(db, p('config/business')));
    await assertSucceeds(b.commit());
    await assertFails(deleteDoc(marker));
    await assertFails(setDoc(marker, { schemaVersion: 1, startedAt: serverTimestamp() }));
  });

  it('a write in the same batch as the marker is refused', async () => {
    const db = me();
    const b = writeBatch(db);
    b.set(doc(db, p('config/erase')), { schemaVersion: 1, startedAt: serverTimestamp() });
    b.set(doc(db, p('config/business')), business);
    await assertFails(b.commit());
  });
});

// Spec 9.4 rows that no test named before the acceptance audit (18 Nov). Each one has a passing control next to it.
describe('spec 9.4 limits', () => {
  beforeEach(async () => { await seed({ [p(`jobs/${J}`)]: job }); });
  const line = { lineId: 'x', kind: 'task' };

  it('U4: an order with 13 lines is refused; 12 lines pass', async () => {
    await assertSucceeds(setDoc(doc(me(), p(`jobs/${J}/orders/${O3}`)), { ...draft, lines: Array(12).fill(line) }));
    await assertFails(setDoc(doc(me(), p(`jobs/${J}/orders/${O1}`)), { ...draft, orderKey: O1, lines: Array(13).fill(line) }));
  });

  it('U7: signing with totals.complete false is refused', async () => {
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: { ...draft, detailsApprovedRevision: 4 } });
    const ref = doc(me(), p(`jobs/${J}/orders/${O3}`));
    await assertFails(updateDoc(ref, { status: 'signed', ...frozen, totals: { complete: false, totalCents: 37260 }, signedAtServer: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
  });

  it('U8: signing with a recordHash of 10 characters is refused', async () => {
    await seed({ [p(`jobs/${J}/orders/${O3}`)]: { ...draft, detailsApprovedRevision: 4 } });
    const ref = doc(me(), p(`jobs/${J}/orders/${O3}`));
    await assertFails(updateDoc(ref, { status: 'signed', ...frozen, signature: { ...signature, recordHash: 'a'.repeat(10) }, signedAtServer: serverTimestamp() }));
    await assertSucceeds(updateDoc(ref, { status: 'signed', ...frozen, signedAtServer: serverTimestamp() }));
  });

  it('U13: an order cannot be created as void (no import path)', async () => {
    const ref = doc(me(), p(`jobs/${J}/orders/${O1}`));
    await assertFails(setDoc(ref, { ...signed1, signedAtServer: serverTimestamp(), status: 'void', voidReason: 'Client changed plans', voidedAtDevice: AT }));
    await assertSucceeds(setDoc(ref, { ...signed1, detailsApprovedRevision: 1, signedAtServer: serverTimestamp() }));
  });

  it('U22: a write to config/other is refused; config/business passes', async () => {
    await assertFails(setDoc(doc(me(), p('config/other')), business));
    await assertSucceeds(setDoc(doc(me(), p('config/business')), business));
  });

  it('U23: a cloud job with a payload of 16,001 characters is refused; 16,000 passes', async () => {
    await assertFails(setDoc(doc(me(), p('cloudJobs/big')), { ...cloudJob, payload: 'x'.repeat(16001) }));
    await assertSucceeds(setDoc(doc(me(), p('cloudJobs/ok')), { ...cloudJob, payload: 'x'.repeat(16000) }));
  });
});
