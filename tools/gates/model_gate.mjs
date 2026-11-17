// model_gate: every model name in the code, prompts and Remote Config template must be on the allow list
// (the free "billing not required" names). Also fails when the allow list itself names a billed model.
// Usage: node tools/gates/model_gate.mjs [path ...]   (default paths: "modelScan" in kit.gates.json)
import { readFileSync, existsSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { loadConfig, walk, read, isText, finish } from './_common.mjs';

const { root, config, files } = loadConfig();
const allowFile = config.allowList ?? 'shared/tables/model-allowlist.json';
if (!existsSync(join(root, allowFile))) finish('model_gate', [`allow list not found: ${allowFile}`]);
const raw = JSON.parse(readFileSync(join(root, allowFile), 'utf8'));
const allow = new Set(Array.isArray(raw) ? raw : raw.models ?? []);

// Names that need the paid Blaze plan (Firebase model list, read 16 Nov 2026): never allowed, even on the list.
const BILLED = [/^gemini-4-argon/, /^gemini-4-carbon/, /^imagen-/, /^veo-/, /^nano-banana/, /-image(-|$)/];
const NAME = /\b(?:gemini|gemma|imagen|veo)-[a-z0-9][a-z0-9.\-]*[a-z0-9]|\bnano-banana[a-z0-9.\-]*/gi;

const problems = [];
for (const n of allow) if (BILLED.some((re) => re.test(n))) problems.push(`${allowFile}: "${n}" needs billing and may not be on the allow list`);

const targets = files.length ? files : config.modelScan ?? ['web/src', 'android/app/src', 'ios', 'shared', 'remoteconfig.template.json'];
const list = targets.flatMap((t) => {
  const p = join(root, t);
  if (!existsSync(p)) return [];
  return statSync(p).isDirectory() ? walk(root, t) : [t];
}).filter((f) => isText(f) && f !== allowFile);

let scanned = 0;
for (const f of list) {
  scanned++;
  const lines = read(root, f).split(/\r?\n/);
  lines.forEach((line, i) => {
    for (const m of line.matchAll(NAME)) {
      const name = m[0].toLowerCase();
      // A Chrome flag link (chrome://flags/#...) names a browser setting, not a model the app calls.
      if (/chrome:\/\/flags\/#[\w-]*$/i.test(line.slice(0, m.index + m[0].length))) continue;
      if (!allow.has(name)) problems.push(`${f}:${i + 1}: "${m[0]}" is not on the allow list (${allowFile})`);
    }
  });
}
// Lead ruling 17 Nov: the cloud is on only in free tier countries. The template's allow condition must list
// exactly the codes in the regions file, and cloud_enabled must default to false.
const regionsFile = config.cloudRegions ?? (existsSync(join(root, 'shared/rules/cloud-regions.json')) ? 'shared/rules/cloud-regions.json' : null);
const templateFile = config.rcTemplate ?? 'remoteconfig.template.json';
let regionNote = 'no regions file';
if (regionsFile) {
  if (!existsSync(join(root, regionsFile))) problems.push(`regions file not found: ${regionsFile}`);
  else if (!existsSync(join(root, templateFile))) problems.push(`Remote Config template not found: ${templateFile}`);
  else {
    const r = JSON.parse(readFileSync(join(root, regionsFile), 'utf8'));
    const codes = new Set((Array.isArray(r) ? r : r.codes ?? []).map((c) => String(c).toLowerCase()));
    const tpl = JSON.parse(readFileSync(join(root, templateFile), 'utf8'));
    const ce = tpl.parameters?.cloud_enabled;
    if (!ce) problems.push(`${templateFile}: no cloud_enabled parameter`);
    else {
      if (String(ce.defaultValue?.value).toLowerCase() !== 'false') problems.push(`${templateFile}: cloud_enabled must default to "false"`);
      const onConds = Object.entries(ce.conditionalValues ?? {}).filter(([, v]) => String(v.value).toLowerCase() === 'true').map(([k]) => k);
      if (onConds.length !== 1) problems.push(`${templateFile}: cloud_enabled needs exactly one condition that turns it on (found ${onConds.length})`);
      for (const name of onConds) {
        const cond = (tpl.conditions ?? []).find((c) => c.name === name);
        const m = cond && /device\.country\s+in\s+\[([^\]]*)\]/.exec(cond.expression);
        if (!m) { problems.push(`${templateFile}: condition "${name}" is not a device.country in [...] list`); continue; }
        if (/&&|\|\|/.test(cond.expression.replace(m[0], ''))) problems.push(`${templateFile}: condition "${name}" must be only the country list`);
        const listed = new Set([...m[1].matchAll(/['"]([A-Za-z]{2})['"]/g)].map((x) => x[1].toLowerCase()));
        const missing = [...codes].filter((c) => !listed.has(c));
        const extra = [...listed].filter((c) => !codes.has(c));
        if (missing.length || extra.length) problems.push(`${templateFile}: condition "${name}" differs from ${regionsFile} (missing: ${missing.join(' ') || 'none'}; extra: ${extra.join(' ') || 'none'})`);
      }
      regionNote = `${codes.size} cloud regions match`;
    }
  }
}

finish('model_gate', problems, `${scanned} files, ${allow.size} allowed names, ${regionNote}`);
