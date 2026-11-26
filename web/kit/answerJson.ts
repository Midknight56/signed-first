// A model's JSON answer as a value. Device models (Chrome's, Apple's) wrap their JSON in a ```json fence, sometimes
// with words around it, and answer a bare list where the schema wants an object with one list field. Both are read
// here; the schema guard and every app check still run on the value after.
import type { JsonSchema } from './types';

const FENCE = /```[A-Za-z]*[ \t]*\r?\n?([\s\S]*?)(?:```|$)/;

/** The JSON inside the first ``` fence, else the whole text. */
export function unfence(text: string): string {
  const t = text.trim();
  const m = FENCE.exec(t);
  return (m ? m[1]! : t).trim();
}

/** The one list field a bare list belongs in: the schema is an object whose only property, or only required one, is a list. */
export function listField(schema: JsonSchema | undefined): string | null {
  const s = schema as { type?: unknown; properties?: Record<string, { type?: unknown }>; required?: string[] } | undefined;
  if (!s?.properties || (s.type !== undefined && s.type !== 'object')) return null;
  const lists = Object.entries(s.properties).filter(([, p]) => p?.type === 'array').map(([k]) => k);
  if (lists.length !== 1) return null;
  const req = s.required ?? [];
  return req.every((k) => k === lists[0]) && (req.length === 1 || Object.keys(s.properties).length === 1) ? lists[0]! : null;
}

/** The answer as a value, or undefined when it is not JSON. A bare list is wrapped into the schema's one list field. */
export function answerJson(text: string, schema?: JsonSchema): unknown {
  let value: unknown;
  try {
    value = JSON.parse(unfence(text));
  } catch {
    return undefined;
  }
  const field = Array.isArray(value) ? listField(schema) : null;
  return field ? { [field]: value } : value;
}

/** Close a stalled JSON answer by appending only the missing object braces. */
export function closeJsonObjects(head: string): string | undefined {
  if (!/["}\]\d]$|(?:true|false|null)$/.test(head)) return;

  const open: string[] = [];
  let inString = false;
  let escaped = false;
  for (const char of head) {
    if (inString) {
      if (escaped) escaped = false;
      else if (char === '\\') escaped = true;
      else if (char === '"') inString = false;
    } else if (char === '"') {
      inString = true;
    } else if (char === '{' || char === '[') {
      open.push(char);
    } else if (char === '}' || char === ']') {
      if (open.pop() !== (char === '}' ? '{' : '[')) return;
    }
  }
  if (inString || open.length === 0 || open.includes('[')) return;

  const closed = head + '}'.repeat(open.length);
  try {
    JSON.parse(closed);
    return closed;
  } catch {
    return undefined;
  }
}
