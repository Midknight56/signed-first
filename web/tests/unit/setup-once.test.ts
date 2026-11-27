// A business is set up once. On 20 Nov the Highwater preview showed its setup again over a saved list and made a second
// one; Signed First had the same path: Setup could run again and add a second ready job or a second starter price book.
import { describe, it, expect, beforeEach } from 'vitest';
import { createMemoryStore } from '../../kit/store';
import { Db, BusinessExistsError } from '../../src/app/db';
import { firstRunRoute } from '../../src/ui/firstRun';

const now = () => new Date(Date.UTC(2026, 10, 20, 14, 0, 0));
const biz = { businessName: 'Birch Line Builds', currency: 'CAD' as const, tradeRates: { carpentry: 7200 }, markupBp: 0, taxLabel: 'Tax', taxBp: 0 };
let db: Db;
beforeEach(async () => {
  db = new Db(createMemoryStore(), { now, offsetMinutes: () => -300 });
  await db.load();
});

describe('setup runs once', () => {
  it('a second setup is refused and the price book stays as it was', async () => {
    await db.setup(biz, true);
    await expect(db.setup({ ...biz, businessName: 'Other' }, true)).rejects.toBeInstanceOf(BusinessExistsError);
    expect(db.business()!.businessName).toBe('Birch Line Builds');
    expect(db.items()).toHaveLength(16);
  });
  it('the ready workspace after a setup is refused and adds no job', async () => {
    await db.setup(biz, false);
    await expect(db.loadReadyWorkspace()).rejects.toBeInstanceOf(BusinessExistsError);
    expect(db.jobs()).toHaveLength(0);
  });
  it('does not give example orders a reader result', async () => {
    await db.loadReadyWorkspace();
    const orders = Object.values(db.state.value.orders);
    expect(orders.length).toBeGreaterThan(0);
    expect(orders.every(o => o.secondReader?.status === 'off')).toBe(true);
  });
  it('the ready workspace twice is refused the second time and keeps one job', async () => {
    await db.loadReadyWorkspace();
    await expect(db.loadReadyWorkspace()).rejects.toBeInstanceOf(BusinessExistsError);
    expect(db.jobs()).toHaveLength(1);
  });
});

describe('the first run screens close once a business is saved', () => {
  it('Tour and Setup go home when a business is saved', () => {
    expect(firstRunRoute({ loadError: false, tourDone: true, hasBusiness: true, route: 'setup' })).toBe('/home');
    expect(firstRunRoute({ loadError: false, tourDone: true, hasBusiness: true, route: 'tour' })).toBe('/home');
    expect(firstRunRoute({ loadError: false, tourDone: false, hasBusiness: true, route: 'tour' })).toBe('/home');
  });
  it('a first run still goes Tour, then Setup', () => {
    expect(firstRunRoute({ loadError: false, tourDone: false, hasBusiness: false, route: 'home' })).toBe('/tour');
    expect(firstRunRoute({ loadError: false, tourDone: false, hasBusiness: false, route: 'tour' })).toBeNull();
    expect(firstRunRoute({ loadError: false, tourDone: true, hasBusiness: false, route: 'home' })).toBe('/setup');
    expect(firstRunRoute({ loadError: false, tourDone: true, hasBusiness: false, route: 'setup' })).toBeNull();
  });
  it('a cache that could not be read waits on Home or the Price book', () => {
    expect(firstRunRoute({ loadError: true, tourDone: false, hasBusiness: false, route: 'job' })).toBe('/home');
    expect(firstRunRoute({ loadError: true, tourDone: false, hasBusiness: false, route: 'book' })).toBeNull();
  });
  it('a saved business leaves the other screens where they are', () => {
    for (const r of ['home', 'job', 'account', 'gate']) expect(firstRunRoute({ loadError: false, tourDone: true, hasBusiness: true, route: r })).toBeNull();
  });
});
