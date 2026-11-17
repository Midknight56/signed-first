import { describe, it, expect } from 'vitest';
import { readdirSync } from 'node:fs';
import { join } from 'node:path';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { loadShared, readShared, sharedDir } from './fixtures';

const schemaFiles = readdirSync(join(sharedDir, 'schemas')).filter((f) => f.endsWith('.schema.json'));
const ajv = new Ajv2020({ strict: true, strictRequired: false, allErrors: true });
addFormats(ajv);
for (const f of schemaFiles) ajv.addSchema(loadShared(`schemas/${f}`));

const NOW = '2026-11-17T16:00:00-05:00';

describe('shared folder', () => {
  it('holds all 16 schemas, and each compiles', () => {
    expect(schemaFiles.length).toBe(16);
    for (const f of schemaFiles) expect(ajv.getSchema(f), f).toBeTruthy();
  });

  it('holds the seven prompts, each with its fields', () => {
    const files = readdirSync(join(sharedDir, 'prompts')).sort();
    expect(files).toEqual([
      'clause_cards.txt', 'client_line.txt', 'client_summary.txt', 'job_summary.txt',
      'scope_draft.txt', 'scope_draft_tools.txt', 'second_reader.txt',
    ]);
    expect(readShared('prompts/client_line.txt')).toContain('{{LINE}}');
  });

  it('keeps the allow list, model defaults and regions in step', () => {
    const allow: string[] = loadShared('rules/allow-list.json');
    const d = loadShared('rules/model-defaults.json');
    expect(allow).toContain(d.cloud_model_primary);
    expect(allow).toContain(d.second_reader_model);
    expect(d.second_reader_model).not.toBe(d.cloud_model_primary);
    for (const m of d.cloud_model_list) expect(allow).toContain(m);
    expect(loadShared('rules/cloud-regions.json').codes).toEqual(['us', 'ca', 'au', 'nz', 'jm']);
  });

  it('W1 business and price book pass their schemas', () => {
    const W1 = loadShared('fixtures/workspace.w1.json');
    const check = ajv.getSchema('business.schema.json')!;
    expect(check({ ...W1.business, createdAt: NOW, updatedAt: NOW }), JSON.stringify(check.errors)).toBe(true);
    const item = ajv.getSchema('price-item.schema.json')!;
    W1.priceBook.forEach((p: any, i: number) => {
      const { id, ...rest } = p;
      const rec = { schemaVersion: 1, currency: 'CAD', confirmed: true, order: i, createdAt: NOW, updatedAt: NOW, ...rest };
      expect(item(rec), `${id} ${JSON.stringify(item.errors)}`).toBe(true);
    });
  });

  it('every fixture line passes the order line schema', () => {
    const order = loadShared('schemas/order.schema.json');
    const lineCheck = ajv.compile({ $schema: 'https://json-schema.org/draft/2020-12/schema', $defs: order.$defs, $ref: '#/$defs/line' });
    const W1 = loadShared('fixtures/workspace.w1.json');
    const A = loadShared('fixtures/asks.json');
    const lines = [...W1.orders.flatMap((o: any) => o.lines), ...A.asks.flatMap((a: any) => a.lines)];
    for (const l of lines) expect(lineCheck(l), JSON.stringify(lineCheck.errors)).toBe(true);
  });
});

describe('signed core fixture', () => {
  it('E1 signed core passes signed-core.schema.json (K1)', () => {
    const X = loadShared('fixtures/hash.cases.json');
    const check = ajv.getSchema('signed-core.schema.json')!;
    expect(check(X.e1.core), JSON.stringify(check.errors)).toBe(true);
  });
});
