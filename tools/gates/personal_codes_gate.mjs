import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { finish, loadConfig } from './_common.mjs';

const file = 'shared/tables/personal_codes.json';
const { root } = loadConfig();
const characterClass = /\[\^?(?:\\[\\[\]\-^.\/]|[\x20-\x5A\x5E-\x7E])+\]/y;
const syntax = /\\(?:b|[\\^$.*+?()[\]{}|/])|\(\?:|[()|+*?]|\{[0-9]+(?:,[0-9]+)?\}/y;
const special = String.raw`\^$.*+?()[]{}|`;

function patternError(pattern) {
  if (typeof pattern !== 'string' || !pattern.length) return 'must be a nonempty pattern';
  let withoutBoundaries = '';
  let previousRepeat = false;
  for (let i = 0; i < pattern.length;) {
    const char = pattern[i];
    const lexer = char === '[' ? characterClass : syntax;
    lexer.lastIndex = i;
    const token = lexer.exec(pattern)?.[0];
    if (!token) {
      if (char < ' ' || char > '~' || special.includes(char)) return 'uses syntax outside the supported subset';
      withoutBoundaries += char;
      previousRepeat = false;
      i++;
      continue;
    }
    if (char === '[' && (token === '[^]' || token.includes('&&'))) return 'uses an unsupported character class';
    if (token === '(' && pattern[i + 1] === '?') return 'uses a group outside the supported subset';
    const repeat = '{+*?'.includes(char);
    if (repeat && previousRepeat) return 'uses a repeat modifier outside the supported subset';
    if (char === '{' && token.slice(1, -1).split(',').some(limit => Number(limit) > 2147483647)) {
      return 'has a repeat limit above 2147483647';
    }
    withoutBoundaries += token === '\\b' ? '(?:)' : token;
    previousRepeat = repeat;
    i += token.length;
  }
  try {
    new RegExp(pattern, 'u');
    if (new RegExp(withoutBoundaries, 'u').test('')) return 'can match without consuming any text';
  } catch {
    return 'is not a valid regular expression';
  }
  return null;
}

let table;
try {
  table = JSON.parse(readFileSync(join(root, file), 'utf8'));
} catch (error) {
  if (error.code === 'ENOENT') finish('personal_codes_gate', [], 'no app code table');
  finish('personal_codes_gate', [file + ': ' + error.message]);
}
if (!Array.isArray(table)) finish('personal_codes_gate', [file + ': expected a list of code entries']);

const problems = [];
for (const [index, entry] of table.entries()) {
  const where = file + ' entry ' + (index + 1);
  if (typeof entry?.name !== 'string' || !entry.name.trim()) {
    problems.push(where + ': expected an entry name');
    continue;
  }
  const label = where + ' (' + entry.name + ')';
  if (Object.keys(entry).some(key => !['name', 'pattern', 'allow'].includes(key))) {
    problems.push(label + ': expected only name, pattern and optional allow');
  }
  const error = patternError(entry.pattern);
  if (error) problems.push(label + ' pattern ' + error);
  if (entry.allow !== undefined && !Array.isArray(entry.allow)) {
    problems.push(label + ': allow must be a list of patterns');
  }
  if (Array.isArray(entry.allow)) {
    for (const [rule, pattern] of entry.allow.entries()) {
      const error = patternError(pattern);
      if (error) problems.push(label + ' allow[' + rule + '] ' + error);
    }
  }
}
finish('personal_codes_gate', problems, table.length + ' entries');
