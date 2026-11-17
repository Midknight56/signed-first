// Every shared schema, loaded once into the kit's schema guard.
import { createSchemaGuard } from '../../kit/schemaGuard';
import type { SchemaGuard } from '../../kit/interfaces';
import type { JsonSchema } from '../../kit/types';

const files = import.meta.glob('../../../shared/schemas/*.schema.json', { eager: true, import: 'default' }) as Record<string, JsonSchema>;

export const SCHEMA_FILES: Record<string, JsonSchema> = Object.fromEntries(
  Object.entries(files).map(([path, s]) => [path.split('/').pop()!, s]),
);

let guard: SchemaGuard | null = null;

export function schemaGuard(): SchemaGuard {
  guard ??= createSchemaGuard(SCHEMA_FILES);
  return guard;
}
