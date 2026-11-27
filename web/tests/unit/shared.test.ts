import { describe, it, expect } from 'vitest';
import { readdirSync, readFileSync } from 'node:fs';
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

  it('keeps the model defaults on the allow list', () => {
    const allow: string[] = loadShared('rules/allow-list.json');
    const d = loadShared('rules/model-defaults.json');
    expect(allow).toContain(d.cloud_model_primary);
    expect(allow).toContain(d.second_reader_model);
    expect(d.second_reader_model).not.toBe(d.cloud_model_primary);
    for (const m of d.cloud_model_list) expect(allow).toContain(m);
  });

  it('keeps all 196 cloud regions named and in sync with Remote Config', () => {
    const { codes } = loadShared<{ codes: string[] }>('rules/cloud-regions.json');
    const strings = loadShared<Record<string, string>>('strings/en.json');
    const template = JSON.parse(readFileSync(join(sharedDir, '..', 'remoteconfig.template.json'), 'utf8'));
    const excluded = [
      'at', 'be', 'bg', 'hr', 'cy', 'cz', 'dk', 'ee', 'fi', 'fr', 'de', 'gr', 'hu', 'ie',
      'it', 'lv', 'lt', 'lu', 'mt', 'nl', 'pl', 'pt', 'ro', 'sk', 'si', 'es', 'se',
      'is', 'li', 'no', 'ch', 'gb', 'gf', 're', 'ax',
    ];

    expect(codes).toHaveLength(196);
    expect(new Set(codes).size).toBe(196);
    expect(codes.slice(0, 5)).toEqual(['us', 'ca', 'au', 'nz', 'jm']);
    expect(codes).toEqual(expect.arrayContaining(['in', 'jp', 'br', 'ng', 'kr']));
    expect(codes.filter((code) => excluded.includes(code))).toEqual([]);
    for (const code of codes) {
      expect(code).toMatch(/^[a-z]{2}$/);
      expect(strings[`country.${code}`], code).toMatch(/\S/);
    }
    expect(template.conditions).toContainEqual(expect.objectContaining({
      name: 'cloud_allow_region',
      expression: `device.country in [${codes.map((code) => `'${code}'`).join(', ')}]`,
    }));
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
    const draftLineCheck = ajv.compile({ $schema: 'https://json-schema.org/draft/2020-12/schema', $defs: order.$defs, $ref: '#/$defs/draftLine' });
    const W1 = loadShared('fixtures/workspace.w1.json');
    const A = loadShared('fixtures/asks.json');
    const lines = [...W1.orders.flatMap((o: any) => o.lines), ...A.asks.flatMap((a: any) => a.lines)];
    for (const l of lines) expect(lineCheck(l), JSON.stringify(lineCheck.errors)).toBe(true);
    const material = { name: 'Fixtures', qtyMilli: 0, unit: 'each', clientSupplies: true, priceFrom: 'client' };
    const withMaterial = { ...lines[0], materials: [material] };
    expect(lineCheck(withMaterial), JSON.stringify(lineCheck.errors)).toBe(true);
    expect(lineCheck({ ...withMaterial, materials: [{ ...material, clientSupplies: false }] })).toBe(false);
    expect(lineCheck({ ...withMaterial, qtyMilli: 0 })).toBe(false);
    expect(lineCheck({ ...withMaterial, qtyMilli: 0, needs: ['qty', 'hours'] })).toBe(false);
    expect(draftLineCheck({ ...withMaterial, qtyMilli: 0 })).toBe(false);
    expect(draftLineCheck({ ...withMaterial, qtyMilli: 0, needs: ['qty', 'hours'] })).toBe(true);
  });
});

describe('signed core fixture', () => {
  it('E1 signed core passes signed-core.schema.json (K1)', () => {
    const X = loadShared('fixtures/hash.cases.json');
    const check = ajv.getSchema('signed-core.schema.json')!;
    expect(check(X.e1.core), JSON.stringify(check.errors)).toBe(true);
  });
});

describe('strings and events', () => {
  const S = loadShared<Record<string, string>>('strings/en.json');
  const E = loadShared<Record<string, Record<string, unknown>>>('tables/events.json');
  it('has no dash between words and no banned words', () => {
    const namesWithHyphens: Record<string, string> = {
      'country.gw': 'Guinea-Bissau',
      'country.tl': 'Timor-Leste',
    };
    for (const [k, v] of Object.entries(S)) {
      if (v !== namesWithHyphens[k]) expect(v, k).not.toMatch(/[\u2013\u2014]|\p{L}-\p{L}/u);
      expect(v, k).not.toMatch(/\b(sandbox|fake|sample|simulated|for this demo|on-device)\b/i);
      expect(v, k).not.toMatch(/\d+ of \d+/);
    }
  });
  it('keeps the honest notes and the blocker messages exact', () => {
    const G = loadShared('fixtures/gate.cases.json');
    const blocks = Object.entries(S).filter(([k]) => k.startsWith('block.')).map(([, v]) => v).sort();
    expect(blocks).toEqual([...G.blockerMessages].sort());
    expect(S['cloud.quota']).toBe("Waiting for the cloud. Today's free limit is used up.");
  });
  it('lists every event of section 4.9 with a start for each done', () => {
    for (const name of Object.keys(E)) if (name.endsWith('_done')) expect(E, name).toHaveProperty(name.replace(/_done$/, '_start'));
    expect(Object.keys(E).length).toBe(52);
  });
  it('starter book has 16 items, none checked', () => {
    const b = loadShared('fixtures/starter-book.json');
    expect(b.items.length).toBe(16);
    expect(b.items.every((i: any) => i.confirmed === false)).toBe(true);
  });
});

describe('answer shape in the prompt', () => {
  // Every prompt whose answer is JSON shows that JSON's shape, keys exactly as its schema has them. Android and iPhone
  // send no schema with the call; without the shape the cloud model made up its own keys (fixture cloud-own-shape).
  type S = { type?: string; properties?: Record<string, S>; required?: string[]; items?: S };
  const problems = (schema: S, shape: unknown, at: string): string[] => {
    if (schema.type === 'object') {
      if (!shape || typeof shape !== 'object' || Array.isArray(shape)) return [`${at}: not an object`];
      const o = shape as Record<string, unknown>;
      return [
        ...(schema.required ?? []).filter((k) => !(k in o)).map((k) => `${at}: missing "${k}"`),
        ...Object.entries(o).flatMap(([k, v]) => (schema.properties?.[k] ? problems(schema.properties[k]!, v, `${at}.${k}`) : [`${at}: "${k}" is not in the schema`])),
      ];
    }
    if (schema.type === 'array') {
      if (!Array.isArray(shape)) return [`${at}: not a list`];
      if (!shape.length) return [`${at}: show one item`];
      return shape.flatMap((x) => (schema.items ? problems(schema.items, x, `${at}[]`) : []));
    }
    return [];
  };
  it.each([['scope_draft', 'scope-draft'], ['second_reader', 'second-reader'], ['clause_cards', 'clause-cards']] as const)('%s shows its answer shape', async (feature, schema) => {
    const { buildPrompt } = await import('../../src/domain/prompts');
    const p = buildPrompt(feature, { ask: 'add two pot lights in the hall', trades: ['electrical'], works: ['Install pot lights'], lineRows: [{ work: 'Install pot lights', source: 'add two pot lights' }], clause: 'Changes must be in writing.' } as never);
    const line = p.instructions.split('\n').find((l) => l.trimStart().startsWith('{'));
    expect(line, `${feature}: the prompt shows no answer shape`).toBeTruthy();
    expect(problems(loadShared(`schemas/${schema}.schema.json`) as S, JSON.parse(line!), feature)).toEqual([]);
  });
});

describe('request envelope', () => {
  it('a built envelope passes request-envelope.schema.json and counts its bytes', async () => {
    const { buildPrompt, buildEnvelope, envelopeBytes } = await import('../../src/domain/prompts');
    const p = buildPrompt('scope_draft', { ask: 'add two pot lights in the hall', trades: ['electrical'] });
    const e = buildEnvelope(p, ['gemini-3.5-flash-lite', 'gemini-4-hydrogen'], 3);
    const check = ajv.getSchema('request-envelope.schema.json')!;
    expect(check(e), JSON.stringify(check.errors)).toBe(true);
    expect(envelopeBytes(e)).toBe(new TextEncoder().encode(p.text).length);
    expect(() => buildEnvelope(buildPrompt('client_line', { line: 'x' }), ['gemini-4-hydrogen'], 0)).toThrow();
  });
});
