// Every shared schema, loaded once into the kit's schema guard.
import { createSchemaGuard } from '../../kit/schemaGuard';
import type { SchemaGuard } from '../../kit/interfaces';
import type { JsonSchema } from '../../kit/types';
import { timeOnlyRow } from './scopeTime';

const files = import.meta.glob('../../../shared/schemas/*.schema.json', { eager: true, import: 'default' }) as Record<string, JsonSchema>;

export const SCHEMA_FILES: Record<string, JsonSchema> = Object.fromEntries(
  Object.entries(files).map(([path, s]) => [path.split('/').pop()!, s]),
);

let guard: SchemaGuard | null = null;

export function schemaGuard(): SchemaGuard {
  guard ??= createSchemaGuard(SCHEMA_FILES);
  return guard;
}

/** A scope draft with the model's own hours and days taken out. The app never uses them as given (spec, plain code
 *  check steps 2, 7 and 9), so a bad value there must not cost the answer. */
export function withoutModelTime(v: unknown): unknown {
  if (!v || typeof v !== 'object' || !Array.isArray((v as { lines?: unknown }).lines)) return v;
  const original = (v as { lines: unknown[] }).lines;
  // Keep the original row limit even when some rows are only time.
  const lines = (original.length <= 6 ? original.filter((row) => !timeOnlyRow(row)) : original).map((l) =>
    l && typeof l === 'object' && !Array.isArray(l) ? Object.fromEntries(Object.entries(l).filter(([k]) => k !== 'hours' && k !== 'days')) : l);
  return { ...(v as object), lines };
}

let forRouter: SchemaGuard | null = null;

/** The guard the router checks answers with: the same schemas, but a scope draft is checked without the model's hours
 *  and days, as the app's own check does (step 2). The model still gets the full schema as its answer shape. */
export function routerGuard(): SchemaGuard {
  const g = schemaGuard();
  forRouter ??= { ...g, check: (id, value) => g.check(id, id === 'scope-draft.schema.json' ? withoutModelTime(value) : value) };
  return forRouter;
}
