// Schema guard: a small JSON Schema 2020-12 validator with a fixed keyword list, plus the reduced
// copy of each schema that the models take. The same keyword list is written for Kotlin and Swift.
import type { GuardError, GuardResult, SchemaGuard, SalvageResult } from './interfaces';
import type { DeviceLineLabels, DeviceValueReader, JsonSchema, LeftOut } from './types';

/** Keywords that hold a check. */
const CHECKS = [
  'type', 'properties', 'required', 'additionalProperties', 'enum', 'const', 'minimum', 'maximum',
  'exclusiveMinimum', 'exclusiveMaximum', 'minLength', 'maxLength', 'pattern', 'format', 'minItems', 'maxItems',
  'items', 'uniqueItems', 'oneOf', 'anyOf', 'allOf', 'not', 'if', 'then', 'else', '$ref', '$defs',
] as const;
/** Keywords kept only as notes. */
const NOTES = ['$schema', '$id', '$comment', 'title', 'description', 'default', 'examples'] as const;
export const KEYWORDS: readonly string[] = [...CHECKS, ...NOTES];
const KNOWN = new Set<string>(KEYWORDS);

const FORMATS: Record<string, RegExp> = {
  'date-time': /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$/,
  date: /^\d{4}-\d{2}-\d{2}$/,
  email: /^[^\s@]+@[^\s@]+\.[^\s@]+$/,
  uri: /^[a-zA-Z][a-zA-Z0-9+.-]*:[^\s]*$/,
  uuid: /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/,
};

// The format regex has already checked the shape, so the fields are at fixed positions.
function validDateFields(value: string, format: string): boolean {
  const year = Number(value.slice(0, 4));
  const month = Number(value.slice(5, 7));
  const day = Number(value.slice(8, 10));
  const leap = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
  const days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  if (day < 1 || day > (days[month - 1] ?? 0)) return false;
  if (format === 'date') return true;

  const hour = Number(value.slice(11, 13));
  const minute = Number(value.slice(14, 16));
  const second = Number(value.slice(17, 19));
  if (hour > 23 || minute > 59 || second > 59) return false;

  // Android's offset date time parser allows nine fractional digits and offsets up to 18 hours.
  const utc = value.endsWith('Z');
  const offsetLength = utc ? 1 : 6;
  const fraction = value.slice(19, -offsetLength);
  if (fraction.length > 1 + 9) return false; // Decimal point and digits.
  if (utc) return true;
  const offsetHour = Number(value.slice(-5, -3));
  const offsetMinute = Number(value.slice(-2));
  return offsetMinute <= 59 && offsetHour * 60 + offsetMinute <= 18 * 60;
}

/** Keywords removed from the copy the models get (the guard still checks them after the answer). */
const MODEL_DROP = new Set(['$schema', '$id', '$comment', '$defs', 'examples', 'default', 'title', 'format', 'pattern', 'uniqueItems', 'if', 'then', 'else', 'not']);

// Length, number and item bounds stay out of the schema the model sees, written into the description instead. The
// cloud model refused a bounded schema with HTTP 400 "The specified schema produces a constraint that has too many
// states for serving" (17 Nov 2026, test/fixtures/schemas/recorded/README.md). check() still applies every bound.
const MODEL_BOUNDS = new Set(['minLength', 'maxLength', 'minimum', 'maximum', 'exclusiveMinimum', 'exclusiveMaximum', 'minItems', 'maxItems']);

function boundWords(s: Record<string, unknown>): string[] {
  const n = (k: string) => (typeof s[k] === 'number' ? (s[k] as number) : undefined);
  const out: string[] = [];
  const minL = n('minLength'), maxL = n('maxLength'), minI = n('minItems'), maxI = n('maxItems');
  if (minL === 1) out.push('not empty');
  else if (minL !== undefined && minL > 1) out.push(`at least ${minL} characters`);
  if (maxL !== undefined) out.push(`at most ${maxL} characters`);
  if (n('exclusiveMinimum') !== undefined) out.push(`more than ${n('exclusiveMinimum')}`);
  if (n('minimum') !== undefined) out.push(`at least ${n('minimum')}`);
  if (n('maximum') !== undefined) out.push(`at most ${n('maximum')}`);
  if (n('exclusiveMaximum') !== undefined) out.push(`less than ${n('exclusiveMaximum')}`);
  if (minI !== undefined && minI > 0) out.push(minI === 1 ? 'at least 1 item' : `at least ${minI} items`);
  if (maxI !== undefined) out.push(maxI === 1 ? 'at most 1 item' : `at most ${maxI} items`);
  return out;
}

type Schema = JsonSchema | boolean;
interface Loc { file: string; schema: Schema }
interface Repair { value: unknown; leftOut: LeftOut[] }

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const childPath = (path: string, key: string | number) => `${path}/${String(key).replaceAll('~', '~0').replaceAll('/', '~1')}`;
const lineLabel = (label: string) => label.replace(/[ \t]/g, '').toLowerCase();

function retypeStrings(value: unknown, read: DeviceValueReader, path = ''): unknown {
  if (typeof value === 'string') {
    const typed = read(path, value);
    return typeof typed === 'string' || (typeof typed === 'number' && Number.isFinite(typed)) ? typed : value;
  }
  if (Array.isArray(value)) return value.map((item, i) => retypeStrings(item, read, childPath(path, i)));
  if (isObj(value)) return Object.fromEntries(Object.entries(value).map(([key, item]) => [
    key, key === 'quote' ? item : retypeStrings(item, read, childPath(path, key)),
  ]));
  return value;
}

function dirOf(file: string): string {
  const i = file.lastIndexOf('/');
  return i < 0 ? '' : file.slice(0, i + 1);
}

function joinPath(base: string, rel: string): string {
  const parts = (base + rel).split('/');
  const out: string[] = [];
  for (const p of parts) {
    if (p === '..') out.pop();
    else if (p !== '.' && p !== '') out.push(p);
  }
  return out.join('/');
}

function pointerGet(doc: unknown, pointer: string): unknown {
  if (pointer === '' || pointer === '/') return doc;
  let cur: unknown = doc;
  for (const raw of pointer.replace(/^\//, '').split('/')) {
    const key = raw.replace(/~1/g, '/').replace(/~0/g, '~');
    if (!isObj(cur) || !(key in cur)) return undefined;
    cur = cur[key];
  }
  return cur;
}

function canon(v: unknown): string {
  if (Array.isArray(v)) return `[${v.map(canon).join(',')}]`;
  if (isObj(v)) return `{${Object.keys(v).sort().map((k) => `${JSON.stringify(k)}:${canon(v[k])}`).join(',')}}`;
  return JSON.stringify(v);
}

function typeOk(t: string, v: unknown): boolean {
  switch (t) {
    case 'null': return v === null;
    case 'boolean': return typeof v === 'boolean';
    case 'integer': return typeof v === 'number' && Number.isInteger(v);
    case 'number': return typeof v === 'number' && Number.isFinite(v);
    case 'string': return typeof v === 'string';
    case 'array': return Array.isArray(v);
    case 'object': return isObj(v);
    default: throw new Error(`schema guard: unknown type "${t}"`);
  }
}

export function createSchemaGuard(files: Record<string, JsonSchema>): SchemaGuard & {
  salvageDeviceAnswer(id: string, value: unknown, retype?: DeviceValueReader): SalvageResult;
  salvageDeviceLines(id: string, text: string, labels: DeviceLineLabels, retype?: DeviceValueReader): SalvageResult | undefined;
} {
  const byId = new Map<string, JsonSchema>();
  for (const [key, s] of Object.entries(files)) {
    byId.set(key, s);
    const id = s.$id;
    if (typeof id === 'string' && !byId.has(id)) byId.set(id, s);
  }

  function resolve(fromFile: string, ref: string): Loc {
    const [filePart, frag = ''] = ref.split('#');
    const file = filePart ? joinPath(dirOf(fromFile), filePart) : fromFile;
    const doc = byId.get(file) ?? (filePart ? byId.get(filePart) : undefined);
    if (!doc) throw new Error(`schema guard: ${fromFile} refers to ${ref}, and ${file} is not loaded`);
    const target = pointerGet(doc, frag);
    if (target === undefined || (typeof target !== 'boolean' && !isObj(target))) {
      throw new Error(`schema guard: ${fromFile} refers to ${ref}, which does not exist`);
    }
    return { file: byId.has(file) ? file : filePart!, schema: target as Schema };
  }

  // Load: every keyword must be known and every ref must resolve.
  function walk(file: string, s: unknown, where: string): void {
    if (typeof s === 'boolean') return;
    if (!isObj(s)) throw new Error(`schema guard: ${file}${where} is not a schema`);
    for (const k of Object.keys(s)) {
      if (!KNOWN.has(k)) throw new Error(`schema guard: ${file}${where} uses the keyword "${k}", which the guard does not know`);
    }
    if (typeof s.$ref === 'string') resolve(file, s.$ref);
    for (const k of ['properties', '$defs'] as const) {
      const m = s[k];
      if (isObj(m)) for (const [name, sub] of Object.entries(m)) walk(file, sub, `${where}/${k}/${name}`);
    }
    for (const k of ['items', 'not', 'if', 'then', 'else'] as const) if (k in s) walk(file, s[k], `${where}/${k}`);
    if (isObj(s.additionalProperties)) walk(file, s.additionalProperties, `${where}/additionalProperties`);
    for (const k of ['oneOf', 'anyOf', 'allOf'] as const) {
      const a = s[k];
      if (Array.isArray(a)) a.forEach((sub, i) => walk(file, sub, `${where}/${k}/${i}`));
    }
  }
  for (const [key, s] of Object.entries(files)) walk(key, s, '');

  function validate(file: string, s: Schema, v: unknown, path: string, errs: GuardError[], ownKeys = false): void {
    if (s === true) return;
    if (s === false) { errs.push({ path, rule: 'false', message: 'no value is allowed here' }); return; }
    const add = (rule: string, message: string, at = path) => errs.push({ path: at, rule, message });
    const has = (obj: object, key: string) => ownKeys ? Object.hasOwn(obj, key) : key in obj;
    const child = (key: string | number) => ownKeys ? childPath(path, key) : `${path}/${key}`;

    if (typeof s.$ref === 'string') {
      const loc = resolve(file, s.$ref);
      validate(loc.file, loc.schema, v, path, errs, ownKeys);
    }
    if (s.type !== undefined) {
      const types = Array.isArray(s.type) ? (s.type as string[]) : [s.type as string];
      if (!types.some((t) => typeOk(t, v))) { add('type', `must be ${types.join(' or ')}`); return; }
    }
    if (Array.isArray(s.enum) && !s.enum.some((e) => canon(e) === canon(v))) add('enum', 'must be one of the allowed values');
    if ('const' in s && canon(s.const) !== canon(v)) add('const', 'must be the fixed value');

    if (typeof v === 'number') {
      if (typeof s.minimum === 'number' && v < s.minimum) add('minimum', `must be ${s.minimum} or more`);
      if (typeof s.maximum === 'number' && v > s.maximum) add('maximum', `must be ${s.maximum} or less`);
      if (typeof s.exclusiveMinimum === 'number' && v <= s.exclusiveMinimum) add('exclusiveMinimum', `must be more than ${s.exclusiveMinimum}`);
      if (typeof s.exclusiveMaximum === 'number' && v >= s.exclusiveMaximum) add('exclusiveMaximum', `must be less than ${s.exclusiveMaximum}`);
    }
    if (typeof v === 'string') {
      const len = Array.from(v).length;
      if (typeof s.minLength === 'number' && len < s.minLength) add('minLength', `must be at least ${s.minLength} characters`);
      if (typeof s.maxLength === 'number' && len > s.maxLength) add('maxLength', `must be at most ${s.maxLength} characters`);
      if (typeof s.pattern === 'string' && !new RegExp(s.pattern, 'u').test(v)) add('pattern', 'does not match the pattern');
      if (typeof s.format === 'string') {
        const re = FORMATS[s.format];
        if (!re) throw new Error(`schema guard: unknown format "${s.format}"`);
        const isDate = s.format === 'date' || s.format === 'date-time';
        if (!re.test(v) || (isDate && !validDateFields(v, s.format))) add('format', `must be a ${s.format}`);
      }
    }
    if (Array.isArray(v)) {
      if (typeof s.minItems === 'number' && v.length < s.minItems) add('minItems', `must have at least ${s.minItems} items`);
      if (typeof s.maxItems === 'number' && v.length > s.maxItems) add('maxItems', `must have at most ${s.maxItems} items`);
      if (s.uniqueItems === true && new Set(v.map(canon)).size !== v.length) add('uniqueItems', 'items must not repeat');
      if (s.items !== undefined) v.forEach((item, i) => validate(file, s.items as Schema, item, child(i), errs, ownKeys));
    }
    if (isObj(v)) {
      if (Array.isArray(s.required)) for (const k of s.required as string[]) if (!has(v, k)) add('required', `"${k}" is missing`);
      const props = isObj(s.properties) ? s.properties : {};
      for (const [k, sub] of Object.entries(props)) if (has(v, k)) validate(file, sub as Schema, v[k], child(k), errs, ownKeys);
      if (s.additionalProperties !== undefined) {
        for (const k of Object.keys(v)) {
          if (has(props, k)) continue;
          if (s.additionalProperties === false) add('additionalProperties', `"${k}" is not allowed`, child(k));
          else validate(file, s.additionalProperties as Schema, v[k], child(k), errs, ownKeys);
        }
      }
    }
    const passes = (sub: Schema) => { const e: GuardError[] = []; validate(file, sub, v, path, e, ownKeys); return e.length === 0; };
    if (Array.isArray(s.allOf)) for (const sub of s.allOf as Schema[]) validate(file, sub, v, path, errs, ownKeys);
    if (Array.isArray(s.anyOf) && !(s.anyOf as Schema[]).some(passes)) add('anyOf', 'must match one of the allowed shapes');
    if (Array.isArray(s.oneOf) && (s.oneOf as Schema[]).filter(passes).length !== 1) add('oneOf', 'must match exactly one allowed shape');
    if (s.not !== undefined && passes(s.not as Schema)) add('not', 'must not match');
    if (s.if !== undefined) {
      if (passes(s.if as Schema)) { if (s.then !== undefined) validate(file, s.then as Schema, v, path, errs, ownKeys); }
      else if (s.else !== undefined) validate(file, s.else as Schema, v, path, errs, ownKeys);
    }
  }

  function root(id: string): JsonSchema {
    const s = byId.get(id);
    if (!s) throw new Error(`schema guard: no schema "${id}"`);
    return s;
  }

  function check(id: string, value: unknown): GuardResult {
    const errors: GuardError[] = [];
    validate(id, root(id), value, '', errors);
    return { ok: errors.length === 0, errors };
  }

  function fits(nodes: Loc[], value: unknown): boolean {
    return nodes.every(({ file, schema }) => {
      const errors: GuardError[] = [];
      validate(file, schema, value, '', errors, true);
      return errors.length === 0;
    });
  }

  // Follow references and conjunctions at this level. Try alternatives separately, retaining the full constraints.
  function* shapes(pending: Loc[], value: unknown, active: Loc[] = [], matchConditions = true): Generator<Loc[]> {
    const [node, ...rest] = pending;
    if (!node) { yield active; return; }
    const { file, schema: s } = node;
    if (s === true) { yield* shapes(rest, value, active, matchConditions); return; }
    if (s === false) return;
    const types = Array.isArray(s.type) ? s.type : [s.type];
    if (s.type !== undefined && !types.some((type) => typeOk(type as string, value))) return;
    const next = [...rest];
    if (typeof s.$ref === 'string') next.push(resolve(file, s.$ref));
    if (Array.isArray(s.allOf)) next.push(...s.allOf.map((schema: Schema) => ({ file, schema })));
    let conditional: Schema[] = [true];
    if (s.if !== undefined) {
      const yes = (s.then as Schema | undefined) ?? true;
      const no = (s.else as Schema | undefined) ?? true;
      conditional = matchConditions ? [fits([{ file, schema: s.if as Schema }], value) ? yes : no] : [yes, no];
    }
    const choices = (key: 'anyOf' | 'oneOf'): Schema[] => Array.isArray(s[key]) ? s[key] as Schema[] : [true];
    for (const branch of conditional) for (const any of choices('anyOf')) for (const one of choices('oneOf')) {
      const branches = [branch, any, one].filter((schema) => schema !== true).map((schema) => ({ file, schema }));
      yield* shapes([...next, ...branches], value, [...active, node], matchConditions);
    }
  }

  function repairStructure(nodes: Loc[], value: unknown, raw: unknown, path: string): Repair | undefined {
    const leftOut: LeftOut[] = [];
    if (Array.isArray(value) && Array.isArray(raw)) {
      const items = nodes.flatMap(({ file, schema }) => isObj(schema) && schema.items !== undefined
        ? [{ file, schema: schema.items as Schema }] : []);
      const kept: unknown[] = [];
      value.forEach((item, i) => {
        const at = childPath(path, i);
        const next = repair(items, item, raw[i], at);
        if (next) { kept.push(next.value); leftOut.push(...next.leftOut); }
        else leftOut.push({ path: at, raw: raw[i] });
      });
      return { value: kept, leftOut };
    }
    if (!isObj(value) || !isObj(raw)) return;
    const objects = nodes.flatMap(({ file, schema }) => isObj(schema)
      ? [{ file, props: isObj(schema.properties) ? schema.properties : {}, extra: schema.additionalProperties }] : []);
    const knows = (key: string) => objects.some(({ props }) => Object.hasOwn(props, key));
    const fact = knows('value') && knows('quote');
    const kept: [string, unknown][] = [];
    for (const [key, item] of Object.entries(value)) {
      const at = childPath(path, key);
      const fields = objects.flatMap(({ file, props, extra }) => {
        const schema = Object.hasOwn(props, key) ? props[key] : extra;
        return schema === undefined ? [] : [{ file, schema: schema as Schema }];
      });
      if (objects.some(({ props, extra }) => extra === false && !Object.hasOwn(props, key))) {
        leftOut.push({ path: at, raw: raw[key] });
        continue;
      }
      // A fact's own fields must pass together after retyping.
      if (fact) { kept.push([key, item]); continue; }
      const next = repair(fields, item, raw[key], at, true);
      if (!next) return;
      kept.push([key, next.value]);
      leftOut.push(...next.leftOut);
    }
    return { value: Object.fromEntries(kept), leftOut };
  }

  function repair(nodes: Loc[], value: unknown, raw: unknown, path: string, field = false): Repair | undefined {
    if (fits(nodes, value)) return { value, leftOut: [] };
    let best: Repair | undefined;
    let ambiguous = false;
    if (isObj(value) || Array.isArray(value)) {
      for (const shape of shapes(nodes, value)) {
        const candidate = repairStructure(shape, value, raw, path);
        if (!candidate || !fits(shape, candidate.value)) continue;
        if (!best || candidate.leftOut.length < best.leftOut.length) { best = candidate; ambiguous = false; }
        else if (candidate.leftOut.length === best.leftOut.length && canon(candidate.value) !== canon(best.value)) ambiguous = true;
      }
    }
    if (best && !ambiguous) return best;
    if (field && fits(nodes, null)) return { value: null, leftOut: [{ path, raw }] };
  }

  function salvageDeviceAnswer(id: string, raw: unknown, retype?: DeviceValueReader): SalvageResult {
    const schema = root(id);
    const typed = retype ? retypeStrings(raw, retype) : raw;
    const repaired = repair([{ file: id, schema }], typed, raw, '');
    const errors: GuardError[] = [];
    validate(id, schema, repaired ? repaired.value : typed, '', errors, true);
    return repaired && errors.length === 0 ? { ok: true, ...repaired } : { ok: false, errors };
  }

  function lineFields(id: string) {
    const fields = new Map<string, { text: boolean; other: boolean; nullable: boolean }>();
    for (const shape of shapes([{ file: id, schema: root(id) }], {}, [], false)) {
      const properties = new Map<string, Loc[]>();
      for (const { file, schema } of shape) {
        if (!isObj(schema) || !isObj(schema.properties)) continue;
        for (const [key, property] of Object.entries(schema.properties)) {
          if (!properties.has(key)) properties.set(key, []);
          properties.get(key)!.push({ file, schema: property as Schema });
        }
      }
      for (const [key, nodes] of properties) {
        const field = fields.get(key) ?? { text: false, other: false, nullable: false };
        // Check types here. Check the actual values in repair.
        const hasShape = (value: unknown) => !shapes(nodes, value, [], false).next().done;
        field.text ||= hasShape('');
        field.other ||= [0, false, [], {}].some(hasShape);
        field.nullable ||= fits(nodes, null);
        fields.set(key, field);
      }
    }
    return fields;
  }

  function salvageDeviceLines(id: string, text: string, labels: DeviceLineLabels, retype?: DeviceValueReader): SalvageResult | undefined {
    const fields = lineFields(id);
    const names = new Map<string, string | null>();
    function addLabel(key: string, label: string) {
      const name = lineLabel(label);
      if (name) names.set(name, !names.has(name) || names.get(name) === key ? key : null);
    }
    for (const [key, field] of fields) {
      addLabel(key, key);
      if (field.text && !field.other && Object.hasOwn(labels, key)) {
        for (const label of labels[key]!) addLabel(key, label);
      }
    }
    const values = new Map<string, Set<string>>();
    for (const line of text.split(/\r\n|\r|\n/)) {
      const colon = line.indexOf(':');
      if (colon < 0) continue;
      const key = names.get(lineLabel(line.slice(0, colon)));
      if (key == null) continue;
      const field = fields.get(key)!;
      if (!field.text || field.other) continue;
      if (!values.has(key)) values.set(key, new Set());
      values.get(key)!.add(line.slice(colon + 1).trim());
    }
    if (!values.size) return;
    const conflicts = new Map<string, LeftOut>();
    const answer = Object.fromEntries([...values].map(([key, found]) => {
      const [value, ...rest] = found;
      const nullable = fields.get(key)!.nullable;
      if (rest.length === 0) return [key, nullable && value === 'null' ? null : value];
      const path = childPath('', key);
      conflicts.set(path, { path, raw: [...found] });
      return [key, nullable ? null : ''];
    }));
    const result = salvageDeviceAnswer(id, answer, retype && ((path, value) => {
      if (!conflicts.has(path)) return retype(path, value);
    }));
    if (!result.ok) return result;
    return { ...result, leftOut: [...result.leftOut.filter(entry => !conflicts.has(entry.path)), ...conflicts.values()] };
  }

  function inline(file: string, s: Schema, seen: string[]): Schema {
    if (typeof s === 'boolean') return s;
    let out: Record<string, unknown> = {};
    if (typeof s.$ref === 'string') {
      const key = `${file}#${s.$ref}`;
      if (seen.includes(key)) throw new Error(`schema guard: ${s.$ref} refers to itself; the models cannot take that`);
      const loc = resolve(file, s.$ref);
      const inner = inline(loc.file, loc.schema, [...seen, key]);
      if (typeof inner === 'object') out = { ...inner };
    }
    for (const [k, val] of Object.entries(s)) {
      if (k === '$ref' || MODEL_DROP.has(k) || MODEL_BOUNDS.has(k)) continue;
      if (k === 'const') { out.enum = [val]; continue; }
      if (k === 'properties' && isObj(val)) {
        out.properties = Object.fromEntries(Object.entries(val).map(([n, sub]) => [n, inline(file, sub as Schema, seen)]));
      } else if ((k === 'items' || k === 'additionalProperties') && isObj(val)) {
        out[k] = inline(file, val as Schema, seen);
      } else if ((k === 'oneOf' || k === 'anyOf' || k === 'allOf') && Array.isArray(val)) {
        out[k === 'oneOf' ? 'anyOf' : k] = val.map((sub) => inline(file, sub as Schema, seen));
      } else {
        out[k] = val;
      }
    }
    const words = boundWords(s as Record<string, unknown>);
    if (words.length) out.description = [typeof out.description === 'string' ? out.description : '', words.join(', ')].filter(Boolean).join('; ');
    return out;
  }

  function nullable(s: unknown): unknown {
    if (Array.isArray(s)) return s.map(nullable);
    if (!isObj(s)) return s;
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(s)) out[k] = k === 'enum' || k === 'required' ? v : nullable(v);
    if (Array.isArray(out.type)) {
      const types = (out.type as string[]).filter((t) => t !== 'null');
      if (types.length < (out.type as string[]).length) out.nullable = true;
      out.type = types.length === 1 ? types[0] : types;
    }
    return out;
  }

  return {
    check,
    salvageDeviceAnswer,
    salvageDeviceLines,
    checkEach(id, value, arrayKey) {
      const s = root(id);
      const items = isObj(value) ? value[arrayKey] : undefined;
      const props = isObj(s.properties) ? s.properties : {};
      const arr = props[arrayKey];
      if (!Array.isArray(items) || !isObj(arr) || arr.items === undefined) {
        const r = check(id, value);
        return { kept: [], dropped: [{ index: -1, errors: r.ok ? [{ path: `/${arrayKey}`, rule: 'type', message: 'must be array' }] : r.errors }] };
      }
      const kept: unknown[] = [];
      const dropped: Array<{ index: number; errors: GuardError[] }> = [];
      items.forEach((item, i) => {
        const errs: GuardError[] = [];
        validate(id, arr.items as Schema, item, `/${arrayKey}/${i}`, errs);
        if (errs.length === 0) kept.push(item);
        else dropped.push({ index: i, errors: errs });
      });
      return { kept, dropped };
    },
    modelSchema: (id) => inline(id, root(id), []) as JsonSchema,
    openApiSchema: (id) => nullable(inline(id, root(id), [])) as JsonSchema,
    retryLine: (rule) => `Your last answer broke this rule: ${rule}. Follow every rule.`,
    has: (id) => byId.has(id),
  };
}
