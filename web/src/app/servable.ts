// The schema the model is given. The cloud model refuses a schema whose length and number bounds make too many states
// ("The specified schema produces a constraint that has too many states for serving", HTTP 400, 17 Nov 2026).
// So the model gets the same shape with each bound written into the field's description, and the full schema still
// checks every answer afterwards (shared/schemas, per item in world.ts).
type Json = Record<string, unknown>;

const BOUNDS = ['minLength', 'maxLength', 'minimum', 'maximum', 'exclusiveMinimum', 'exclusiveMaximum', 'minItems', 'maxItems'] as const;

function words(s: Json): string[] {
  const out: string[] = [];
  if (typeof s.maxLength === 'number') out.push(`at most ${s.maxLength} characters`);
  if (typeof s.minLength === 'number' && s.minLength > 0) out.push('not empty');
  if (typeof s.exclusiveMinimum === 'number') out.push(`more than ${s.exclusiveMinimum}`);
  if (typeof s.minimum === 'number') out.push(`at least ${s.minimum}`);
  if (typeof s.maximum === 'number') out.push(`at most ${s.maximum}`);
  if (typeof s.exclusiveMaximum === 'number') out.push(`less than ${s.exclusiveMaximum}`);
  if (typeof s.maxItems === 'number') out.push(`at most ${s.maxItems} items`);
  if (typeof s.minItems === 'number' && s.minItems > 0) out.push(`at least ${s.minItems} items`);
  return out;
}

export function servable<T>(schema: T): T {
  if (Array.isArray(schema)) return schema.map(servable) as T;
  if (!schema || typeof schema !== 'object') return schema;
  const s = schema as Json;
  const out: Json = {};
  for (const [k, v] of Object.entries(s)) {
    if ((BOUNDS as readonly string[]).includes(k)) continue;
    out[k] = k === 'enum' || k === 'const' || k === 'required' ? v : servable(v);
  }
  const w = words(s);
  if (w.length) out.description = [typeof s.description === 'string' ? s.description : '', w.join(', ')].filter(Boolean).join('; ');
  return out as T;
}
