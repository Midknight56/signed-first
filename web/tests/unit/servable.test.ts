import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { servable } from '../../src/app/servable';

const scope = JSON.parse(readFileSync(new URL('../../../shared/schemas/scope-draft.schema.json', import.meta.url), 'utf8'));
const BOUND = /"(minLength|maxLength|minimum|maximum|exclusiveMinimum|exclusiveMaximum|minItems|maxItems)"/;

describe('servable model schema', () => {
  it('has no length or number bounds', () => {
    expect(BOUND.test(JSON.stringify(scope))).toBe(true);
    expect(BOUND.test(JSON.stringify(servable(scope)))).toBe(false);
  });

  it('keeps the shape: types, enums, required fields, no extra fields', () => {
    const s = servable(scope);
    const line = s.properties.lines.items;
    expect(s.required).toEqual(['lines']);
    expect(line.required).toEqual(scope.properties.lines.items.required);
    expect(line.additionalProperties).toBe(false);
    expect(line.properties.trade.enum).toEqual(scope.properties.lines.items.properties.trade.enum);
    expect(line.properties.materials.items.properties.clientSupplies.type).toBe('boolean');
  });

  it('writes each bound into the description', () => {
    const line = servable(scope).properties.lines.items.properties;
    expect(line.work.description).toBe('the work in a few plain words; at most 120 characters, not empty');
    expect(line.qty.description).toBe('more than 0, at most 9999');
    expect(servable(scope).properties.lines.description).toBe('at most 6 items');
  });

  it('does not change the schema it was given', () => {
    const before = JSON.stringify(scope);
    servable(scope);
    expect(JSON.stringify(scope)).toBe(before);
  });
});
