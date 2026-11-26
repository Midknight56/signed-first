import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import type { Job, Order } from '../../src/app/db';
import { readyWorkspace } from './helpers';

const payloads = JSON.parse(readFileSync(new URL('../../../shared/fixtures/sync-payloads/web.json', import.meta.url), 'utf8')) as {
  writes: Array<{ data?: Partial<Order> }>;
};

test('an order received with a blank quantity stays pending until the quantity is entered', async ({ page }) => {
  await readyWorkspace(page, 'device=unavailable&store=idb');
  const draft = payloads.writes.find(({ data }) => data?.status === 'draft' && data.lines?.length)?.data as Order;
  const blank: Order = {
    ...draft,
    displayLabel: 'Change order 99',
    number: 99,
    lines: [{ ...draft.lines[0]!, qtyMilli: 0, needs: ['qty'] }],
    totals: { ...draft.totals, complete: false },
  };
  // Load the sync record through the same stored orders used after a restart.
  const jobKey = await page.evaluate(async (record) => {
    const db = await new Promise<IDBDatabase>((resolve, reject) => {
      const open = indexedDB.open('signed-first-test', 1);
      open.onsuccess = () => resolve(open.result);
      open.onerror = () => reject(open.error);
    });
    try {
      return await new Promise<string>((resolve, reject) => {
        const tx = db.transaction('kv', 'readwrite');
        const store = tx.objectStore('kv');
        let key = '';
        const jobs = store.get('jobs');
        jobs.onsuccess = () => {
          key = Object.values(jobs.result as Record<string, Job>)[0]!.jobKey;
          const orders = store.get('orders');
          orders.onsuccess = () => store.put({ ...orders.result, [record.orderKey]: { ...record, jobKey: key } }, 'orders');
        };
        tx.oncomplete = () => resolve(key);
        tx.onabort = () => reject(tx.error);
      });
    } finally {
      db.close();
    }
  }, blank);
  const start = '/?fake=1&device=unavailable&store=idb';
  await page.reload();
  await page.goto(`${start}#/job/${jobKey}`);
  await expect(page.getByText('Total not ready', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: /Change order 99/ }).click();
  await expect(page.getByTestId('total')).toHaveText('Total not ready');
  await expect(page.getByText('The price is not ready yet.', { exact: true })).toBeVisible();
  await expect(page.getByText('$0.00', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Get it signed' })).toBeDisabled();
  await page.goto(`${start}#/sign/${blank.orderKey}`);
  await expect(page.getByText('The price is not ready yet.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Back' }).click();
  await page.getByRole('button', { name: 'How many', exact: true }).click();
  const quantity = page.getByRole('textbox', { name: 'How many' });
  await expect(quantity).toHaveValue('');
  await quantity.fill('2');
  await page.getByRole('button', { name: 'Done', exact: true }).click();
  await expect(page.getByTestId('total')).not.toHaveText('Total not ready');
  await expect(page.getByText('The price is not ready yet.', { exact: true })).toHaveCount(0);
});
