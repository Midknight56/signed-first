// Prompt builders (spec 6.4): the only code that makes text for a model. Their facts have no field for a client,
// a job, a signature or a price book.
import clientLine from '../../../shared/prompts/client_line.txt?raw';
import scopeDraft from '../../../shared/prompts/scope_draft.txt?raw';
import scopeDraftTools from '../../../shared/prompts/scope_draft_tools.txt?raw';
import clientSummary from '../../../shared/prompts/client_summary.txt?raw';
import secondReader from '../../../shared/prompts/second_reader.txt?raw';
import clauseCards from '../../../shared/prompts/clause_cards.txt?raw';
import jobSummary from '../../../shared/prompts/job_summary.txt?raw';
import type { Trade } from './types';

export type PromptFeature = 'client_line' | 'scope_draft' | 'scope_draft_tools' | 'client_summary' | 'second_reader' | 'clause_cards' | 'job_summary';

export interface PromptFacts {
  ask?: string;
  trades?: readonly Trade[];
  works?: readonly string[];
  lineRows?: ReadonlyArray<{ work: string; source: string }>;
  clause?: string;
  /** A0 only: the pasted line. It is never sent off the device. */
  line?: string;
}

export interface BuiltPrompt {
  feature: PromptFeature;
  instructions: string;
  input: string;
  text: string;
}

const TEMPLATES: Record<Exclude<PromptFeature, 'scope_draft_tools'>, string> = {
  client_line: clientLine,
  scope_draft: scopeDraft,
  client_summary: clientSummary,
  second_reader: secondReader,
  clause_cards: clauseCards,
  job_summary: jobSummary,
};

const USER_FIELDS = /\{\{(ASK|WORKS|CLAUSE|LINE)\}\}/;
export const JOB_SUMMARY_MAX_ORDERS = 20;
export const JOB_SUMMARY_WORKS_CHARS = 120;

/**
 * Where A3 starts in its model list so it never uses the cloud model that answered A1 (spec 5.4, R E08).
 * Null when no allowed model is left ("Second reader unavailable"). Stepping down stops before the excluded model.
 */
export function readerModelPlan(list: readonly string[], exclude: string | null): { modelIndex: number; stepDown: boolean } | null {
  const start = list.findIndex((m) => m !== exclude);
  if (start < 0) return null;
  return { modelIndex: start, stepDown: exclude === null || !list.slice(start + 1).includes(exclude) };
}

/** The works A5 sends: the newest 20 signed orders, newest first (spec 5.6). Older ones are counted by code, not sent. */
export function jobSummaryWorks(orders: ReadonlyArray<{ number: number; status: string; works: string }>): string[] {
  return orders
    .filter((o) => o.status === 'signed')
    .sort((a, b) => b.number - a.number)
    .slice(0, JOB_SUMMARY_MAX_ORDERS)
    .map((o) => o.works);
}

/** Splits a template where the user's own words start (the label line before the first user field). */
function split(template: string): { instructions: string; input: string } {
  const lines = template.split('\n');
  let at = lines.findIndex((l) => USER_FIELDS.test(l));
  if (at > 0 && lines[at - 1]!.trim().endsWith(':')) at -= 1;
  return { instructions: lines.slice(0, at).join('\n') + '\n', input: lines.slice(at).join('\n') };
}

function fill(s: string, values: Record<string, string>): string {
  return s.replace(/\{\{([A-Z_]+)\}\}/g, (_, k: string) => {
    if (!(k in values)) throw new Error(`no value for ${k}`);
    return values[k]!;
  });
}

export function buildPrompt(feature: PromptFeature, f: PromptFacts): BuiltPrompt {
  const trades = (f.trades ?? []).join(', ');
  if (feature === 'scope_draft_tools') {
    const instructions = scopeDraftTools;
    const input = `Here is the contractor's note. Call price_line once for each piece of work in it.\nTrades: ${trades}\nNote:\n"""${f.ask ?? ''}"""\n`;
    return { feature, instructions, input, text: instructions + input };
  }
  const works =
    feature === 'job_summary'
      ? (f.works ?? []).slice(0, JOB_SUMMARY_MAX_ORDERS).map((w) => `- ${[...w].slice(0, JOB_SUMMARY_WORKS_CHARS).join('')}`)
      : feature === 'second_reader'
        ? (f.lineRows ?? []).map((r) => `- ${r.work} (from: "${r.source}")`)
        : (f.works ?? []).map((w) => `- ${w}`);
  const values: Record<string, string> = {
    TRADE_IDS: trades,
    ASK: f.ask ?? '',
    WORKS: works.join('\n'),
    CLAUSE: f.clause ?? '',
    LINE: f.line ?? '',
  };
  const parts = split(TEMPLATES[feature]);
  const instructions = fill(parts.instructions, values);
  const input = fill(parts.input, values);
  return { feature, instructions, input, text: instructions + input };
}

/** The app's planning estimate of tokens (spec 5.0); not a bound. */
export function estimateTokens(text: string): number {
  return Math.ceil(text.length / 3);
}

export type EnvelopeFeature = 'scope_draft' | 'second_reader' | 'clause_cards' | 'job_summary';

const OUTPUT_SCHEMA: Record<EnvelopeFeature, string> = {
  scope_draft: 'scope-draft.schema.json',
  second_reader: 'second-reader.schema.json',
  clause_cards: 'clause-cards.schema.json',
  job_summary: 'plain-text',
};

export interface RequestEnvelope {
  version: 1;
  feature: EnvelopeFeature;
  instructions: string;
  input: string;
  outputSchemaId: string;
  models: string[];
  targetRevision: number;
  consentVersion: 1;
}

/** The exact request a user consents to before any call that may reach the cloud (spec 16 C2). */
export function buildEnvelope(p: BuiltPrompt, models: readonly string[], targetRevision: number): RequestEnvelope {
  const feature = p.feature as EnvelopeFeature;
  if (!(feature in OUTPUT_SCHEMA)) throw new Error(`${p.feature} never goes to the cloud`);
  return {
    version: 1,
    feature,
    instructions: p.instructions,
    input: p.input,
    outputSchemaId: OUTPUT_SCHEMA[feature],
    models: [...models],
    targetRevision,
    consentVersion: 1,
  };
}

export function envelopeBytes(e: RequestEnvelope): number {
  return new TextEncoder().encode(e.instructions + e.input).length;
}
