// Usage: node tools/gates/device_prompt_gate.mjs --root <app>
//
// The phone model (Gemini Nano) copies schema text it is shown back as its answer, and an example answer with null
// or missing fields teaches it to write numbers as words in quotes. Both were fixed by hand in four apps on 25 Nov
// 2026. This gate fails:
//   1. a prompt given schema text: a .plus(...) or *Prompt(...) call in app code whose arguments name a schema, or
//      JSON schema words ("type": "object", "properties": {, "required": [, "$schema") in app code or a prompt file;
//   2. an example answer that does not fill every field of its schema: a null, a missing field, or a value of the
//      wrong type (a number written as a string). Examples are read from "Example answer: {...}" in app code and
//      prompt files, from DeviceExample("""{...}"""), and from shared/prompts/device_examples.json.
import { existsSync } from 'node:fs';
import { basename, dirname, join } from 'node:path';
import { finish, isKitOwnShell, loadConfig, read, repoFiles, skip } from './_common.mjs';

const name = 'device_prompt_gate';
const schemaDir = 'shared/schemas/ai';

const isCode = (f) => (/^android\/app\/src\/main\/.*\.kt$/.test(f))
  || (/^ios\/.*\.swift$/.test(f) && !f.startsWith('ios/Kit/') && !/(^|\/)[^/]*Tests?(\/|$)/.test(f));
const isPromptFile = (f) => /^shared\/prompts\/[^/]+\.txt$/.test(f);
const examplesFile = 'shared/prompts/device_examples.json';

const schemaWords = [
  /\\?"type\\?"\s*:\s*\\?"object\\?"/,
  /\\?"properties\\?"\s*:\s*\{/,
  /\\?"required\\?"\s*:\s*\[/,
];
// "$schema" alone is a key that code reading schema files names; it counts only in a prompt file.
const promptFileWords = [...schemaWords, /"\$schema"/];

const lineAt = (text, index) => text.slice(0, index).split('\n').length;

// Skips a Kotlin or Swift string that starts at i ("..." or """..."""), with ${...} and \(...) inside it.
function stringEnd(text, i) {
  const raw = text.startsWith('"""', i);
  let j = i + (raw ? 3 : 1);
  while (j < text.length) {
    if (raw && text.startsWith('"""', j)) return j + 3;
    if (!raw && text[j] === '\\' && text[j + 1] !== '(') { j += 2; continue; }
    if (!raw && text[j] === '"') return j + 1;
    if (!raw && text[j] === '\n') return j;
    if (text.startsWith('${', j)) { j = codeEnd(text, j + 2, '}'); continue; }
    if (text.startsWith('\\(', j)) { j = codeEnd(text, j + 2, ')'); continue; }
    j++;
  }
  return j;
}

// Finds the closer that ends code started at i, skipping strings and nested brackets. Returns the index after it.
function codeEnd(text, i, closer) {
  const pairs = { '(': ')', '{': '}', '[': ']' };
  const stack = [closer];
  let j = i;
  while (j < text.length && stack.length) {
    const c = text[j];
    if (c === '"') { j = stringEnd(text, j); continue; }
    if (pairs[c]) stack.push(pairs[c]);
    else if (c === stack[stack.length - 1]) stack.pop();
    j++;
  }
  return j;
}

// Blanks // and /* */ comments outside strings, keeping every index and line number.
function withoutComments(text) {
  let out = '';
  let i = 0;
  while (i < text.length) {
    if (text[i] === '"') { const end = stringEnd(text, i); out += text.slice(i, end); i = end; continue; }
    if (text.startsWith('//', i)) {
      const end = text.indexOf('\n', i) === -1 ? text.length : text.indexOf('\n', i);
      out += ' '.repeat(end - i); i = end; continue;
    }
    if (text.startsWith('/*', i)) {
      const close = text.indexOf('*/', i + 2);
      const end = close === -1 ? text.length : close + 2;
      out += text.slice(i, end).replace(/[^\n]/g, ' '); i = end; continue;
    }
    out += text[i]; i++;
  }
  return out;
}

function schemaInPrompts(file, text, problems) {
  const code = withoutComments(text);
  const call = /(\.plus|\b[A-Za-z]*Prompt)\(/g;
  for (let m; (m = call.exec(code));) {
    if (/\b(fun|func)\s+$/.test(code.slice(Math.max(0, m.index - 12), m.index))) continue;
    const start = m.index + m[0].length;
    const args = code.slice(start, codeEnd(code, start, ')') - 1);
    if (/schema/i.test(args)) problems.push(`${file}:${lineAt(code, m.index)}: a prompt is given schema text (${m[0].replace(/^\./, '')}...): show one example answer instead`);
  }
  schemaWordsIn(file, code, problems);
}

function schemaWordsIn(file, text, problems, words = schemaWords) {
  for (const word of words) {
    const m = word.exec(text);
    if (m) problems.push(`${file}:${lineAt(text, m.index)}: JSON schema words in a prompt (${m[0]}): show one example answer instead`);
  }
}

// The JSON object that starts at i, read with JSON's own string rules. A Kotlin string may hold it escaped (\").
function jsonAt(text, i) {
  let source = text.slice(i);
  if (source.startsWith('{\\"')) source = source.split('\n')[0].replaceAll('\\"', '"').replaceAll('\\\\', '\\');
  let depth = 0;
  let inString = false;
  for (let j = 0; j < source.length; j++) {
    const c = source[j];
    if (inString) {
      if (c === '\\') j++;
      else if (c === '"') inString = false;
    } else if (c === '"') inString = true;
    else if (c === '{' || c === '[') depth++;
    else if (c === '}' || c === ']') {
      depth--;
      if (depth === 0) {
        try { return JSON.parse(source.slice(0, j + 1)); } catch { return undefined; }
      }
    }
  }
  return undefined;
}

function examplesIn(file, text) {
  const found = [];
  const promptName = isPromptFile(file) ? basename(file, '.txt') : null;
  for (const marker of [/Example answer:\s*(?=\{)/g, /DeviceExample\(\s*"""\s*(?=\{)/g]) {
    for (let m; (m = marker.exec(text));) {
      const at = m.index + m[0].length;
      found.push({ where: `${file}:${lineAt(text, at)}`, answer: jsonAt(text, at), hint: promptFeature(file), promptName });
    }
  }
  return found;
}

const promptFeature = (file) => (isPromptFile(file) ? basename(file, '.txt').replace(/_(device|shape|phone)$/, '') : null);

// --- Schemas -------------------------------------------------------------------------------------------------------

function loadSchemas(root) {
  const schemas = new Map();
  for (const file of repoFiles(root).filter((f) => f.startsWith(`${schemaDir}/`) && f.endsWith('.schema.json'))) {
    try {
      schemas.set(basename(file, '.schema.json'), { file, doc: JSON.parse(read(root, file)) });
    } catch {
      // A broken schema file is another gate's finding.
    }
  }
  return schemas;
}

function resolve(root, schema, owner) {
  let node = schema;
  let doc = owner;
  for (let hops = 0; node && typeof node.$ref === 'string' && hops < 20; hops++) {
    const [path, pointer = ''] = node.$ref.split('#');
    if (path) {
      const file = join(dirname(doc.file), path).split('\\').join('/');
      if (!existsSync(join(root, file))) return { node: {}, doc };
      doc = { file, doc: JSON.parse(read(root, file)) };
    }
    node = pointer.split('/').filter(Boolean).reduce((at, key) => at?.[key.replaceAll('~1', '/').replaceAll('~0', '~')], doc.doc);
  }
  return { node: node ?? {}, doc };
}

const kindOf = (value) => (value === null ? 'null' : Array.isArray(value) ? 'array'
  : Number.isInteger(value) ? 'integer' : typeof value);

function check(root, value, schema, owner, path, problems) {
  const { node, doc } = resolve(root, schema, owner);
  const at = path || 'the answer';
  if (value === null) { problems.push(`${at} is null`); return; }
  for (const key of ['anyOf', 'oneOf']) {
    if (!Array.isArray(node[key])) continue;
    const branches = node[key].filter((b) => resolve(root, b, doc).node.type !== 'null');
    const tries = branches.map((b) => { const p = []; check(root, value, b, doc, path, p); return p; });
    if (tries.length && !tries.some((p) => p.length === 0)) problems.push(...tries[0]);
  }
  for (const part of node.allOf ?? []) check(root, value, part, doc, path, problems);
  const types = [node.type].flat().filter((t) => t && t !== 'null');
  const kind = kindOf(value);
  if (types.length && !types.includes(kind) && !(kind === 'integer' && types.includes('number'))) {
    problems.push(`${at} is ${kind === 'integer' ? 'a number' : `a ${kind}`}, the schema says ${types.join(' or ')}`);
    return;
  }
  if (Array.isArray(node.enum) && !node.enum.some((e) => JSON.stringify(e) === JSON.stringify(value))) {
    problems.push(`${at} is not one of the schema's values`);
  }
  if (kind === 'object') {
    const props = node.properties ?? {};
    for (const key of Object.keys(props)) {
      const child = path ? `${path}.${key}` : key;
      if (!(key in value)) problems.push(`${child} is missing`);
      else check(root, value[key], props[key], doc, child, problems);
    }
    if (node.additionalProperties === false) {
      for (const key of Object.keys(value)) if (!(key in props)) problems.push(`${path ? `${path}.` : ''}${key} is not in the schema`);
    }
  }
  if (kind === 'array' && node.items) {
    if (value.length === 0) problems.push(`${at} is an empty list: show one item`);
    value.forEach((item, index) => check(root, item, node.items, doc, `${at}[${index}]`, problems));
  }
}

// The schema an example answers: its feature's file when the name says, else the one sharing the most fields.
function schemaFor(root, schemas, example) {
  if (schemas.has(example.promptName)) return example.promptName;
  if (example.hint) {
    const named = [...schemas.keys()].filter((key) => key === example.hint || key.startsWith(`${example.hint}_`)
      || example.hint.startsWith(key));
    if (named.length === 1) return named[0];
  }
  const keys = Object.keys(example.answer);
  let best = null;
  let score = [0, 0];
  for (const [key, entry] of schemas) {
    const props = Object.keys(resolve(root, entry.doc, entry).node.properties ?? {});
    const shared = keys.filter((k) => props.includes(k)).length;
    const next = [shared, -(props.length - shared)];
    if (shared > score[0] || (shared === score[0] && shared > 0 && next[1] > score[1])) { best = key; score = next; }
  }
  return best;
}

function main() {
  const { root } = loadConfig();
  if (isKitOwnShell(root)) skip(name, "the kit's own shell holds no app prompts");
  const files = repoFiles(root);
  const problems = [];
  const examples = [];
  for (const file of files.filter(isCode)) {
    const text = read(root, file);
    schemaInPrompts(file, text, problems);
    examples.push(...examplesIn(file, text));
  }
  for (const file of files.filter(isPromptFile)) {
    const text = read(root, file);
    schemaWordsIn(file, text, problems, promptFileWords);
    examples.push(...examplesIn(file, text));
  }
  if (files.includes(examplesFile)) {
    let list = null;
    try { list = JSON.parse(read(root, examplesFile)); } catch { problems.push(`${examplesFile}: cannot read valid JSON`); }
    for (const [feature, entry] of Object.entries(list ?? {})) {
      examples.push({ where: examplesFile, answer: entry?.answer, hint: feature });
    }
  }
  const schemas = loadSchemas(root);
  for (const example of examples) {
    if (example.answer === undefined || example.answer === null || typeof example.answer !== 'object' || Array.isArray(example.answer)) {
      problems.push(`${example.where}: the example answer is not one JSON object`);
      continue;
    }
    const feature = schemaFor(root, schemas, example);
    if (!feature) { problems.push(`${example.where}: the example answer matches no schema in ${schemaDir}`); continue; }
    const entry = schemas.get(feature);
    const found = [];
    check(root, example.answer, entry.doc, entry, '', found);
    for (const p of found) problems.push(`${example.where} (${feature}): ${p}`);
  }
  if (problems.length) console.log(`device_prompt_gate: read ${examples.length} examples`);
  finish(name, problems, `${examples.length} examples fill their schemas, no prompt holds schema text`);
}

main();
