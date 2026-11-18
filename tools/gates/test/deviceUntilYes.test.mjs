// wiring_gate rule device-until-yes: a feature the spec says runs ONLY_ON_DEVICE until the person's yes must not be
// registered with a mode that can reach the cloud (PREFER_*, ONLY_IN_CLOUD). PREFER_ON_DEVICE falls back to the cloud
// inside the SDK, with no ask. Config: kit.gates.json "deviceUntilYes": [{ "feature": "F2_line", "why": "..." }].
// Run: node --test tools/gates/test/deviceUntilYes.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const GATE = join(dirname(fileURLToPath(import.meta.url)), '..', 'wiring_gate.mjs');
const LIST = { deviceUntilYes: [{ feature: 'F2_line', why: 'spec A: on the device until the yes' }] };

function app(files, config = LIST) {
  const dir = mkdtempSync(join(tmpdir(), 'kit-untilyes-'));
  writeFileSync(join(dir, 'kit.gates.json'), JSON.stringify(config));
  for (const [f, text] of Object.entries(files)) {
    mkdirSync(dirname(join(dir, f)), { recursive: true });
    writeFileSync(join(dir, f), text);
  }
  return dir;
}
const gate = (dir, ...args) => {
  const r = spawnSync(process.execPath, [GATE, '--root', dir, ...args], { encoding: 'utf8', windowsHide: true });
  return { status: r.status, out: r.stdout + r.stderr };
};
const each = (dirs, fn) => { try { fn(); } finally { for (const d of dirs) rmSync(d, { recursive: true, force: true }); } };

// The run calls are ONLY_ON_DEVICE, so the consent rule stays out of these tests.
const KT_FILE = 'android/app/src/main/java/x/data/Core.kt';
const KT = (mode) => `package x.data
object FeatureIds { const val F2 = "F2_line" }
class Core(val router: Router, val yes: Boolean) {
    init { router.register(Feature(FeatureIds.F2, ${mode}, { emptyList() })) }
    suspend fun line(t: String) = router.run(FeatureIds.F2, Input(t), Mode.ONLY_ON_DEVICE)
}
`;
const KT_UI = { 'android/app/src/main/java/x/ui/LineScreen.kt': `package x.ui
@Composable fun LineScreen(core: Core) { Button(onClick = { scope.launch { core.line("a") } }) {} }
` };
const WEB = (mode) => ({ 'web/src/ai/hybrid.ts': `export const SPECS = [
  { id: 'F2_line', mode: '${mode}', output: 'json' },
];
export async function line(router, t) { return router.run('F2_line', { prompt: t }, { mode: 'ONLY_ON_DEVICE' }); }
`, 'web/src/screens/Line.tsx': `export function Line() { return <button onClick={() => line(router, 'a')}>Go</button>; }
` });
const IOS = (mode) => ({ 'ios/App/AI/AIService.swift': `import HybridKit
final class AIService {
  func line(_ t: String) async throws -> String {
    let spec = FeatureSpec(id: "F2_line", mode: ${mode}, cloudModels: [])
    return try await router.run(spec, prompt: t, mode: .onlyOnDevice).text
  }
}
`, 'ios/App/Screens/LineView.swift': `import SwiftUI
struct LineView: View { let ai: AIService; var body: some View { Button("Go") { Task { _ = try? await ai.line("a") } } } }
` });

test('android: a listed feature registered PREFER_ON_DEVICE fails; ONLY_ON_DEVICE or a switch on the yes passes', () => {
  const bad = app({ [KT_FILE]: KT('Mode.PREFER_ON_DEVICE'), ...KT_UI });
  const cloud = app({ [KT_FILE]: KT('Mode.ONLY_IN_CLOUD'), ...KT_UI });
  const good = app({ [KT_FILE]: KT('Mode.ONLY_ON_DEVICE'), ...KT_UI });
  const sw = app({ [KT_FILE]: KT('if (yes) Mode.PREFER_ON_DEVICE else Mode.ONLY_ON_DEVICE'), ...KT_UI });
  const unlisted = app({ [KT_FILE]: KT('Mode.PREFER_ON_DEVICE'), ...KT_UI }, {});
  each([bad, cloud, good, sw, unlisted], () => {
    const a = gate(bad, '--platform', 'android');
    assert.equal(a.status, 1, a.out);
    assert.match(a.out, /\[android\] feature F2_line is registered PREFER_ON_DEVICE: .*Core\.kt:4 .*ONLY_ON_DEVICE until the yes \(spec A: on the device until the yes\)/);
    const b = gate(cloud, '--platform', 'android');
    assert.equal(b.status, 1, b.out);
    assert.match(b.out, /F2_line is registered ONLY_IN_CLOUD/);
    for (const d of [good, sw, unlisted]) { const r = gate(d, '--platform', 'android'); assert.equal(r.status, 0, r.out); }
  });
});

test('web: a listed feature registered PREFER_ON_DEVICE fails; ONLY_ON_DEVICE passes', () => {
  const bad = app(WEB('PREFER_ON_DEVICE'));
  const good = app(WEB('ONLY_ON_DEVICE'));
  each([bad, good], () => {
    const a = gate(bad, '--platform', 'web');
    assert.equal(a.status, 1, a.out);
    assert.match(a.out, /\[web\] feature F2_line is registered PREFER_ON_DEVICE: web\/src\/ai\/hybrid\.ts:2/);
    const b = gate(good, '--platform', 'web');
    assert.equal(b.status, 0, b.out);
  });
});

test('ios: a listed feature with .preferOnDevice fails; .onlyOnDevice or `yes ? .preferOnDevice : .onlyOnDevice` passes', () => {
  const bad = app(IOS('.preferOnDevice'));
  const good = app(IOS('.onlyOnDevice'));
  const sw = app(IOS('yes ? .preferOnDevice : .onlyOnDevice'));
  each([bad, good, sw], () => {
    const a = gate(bad, '--platform', 'ios');
    assert.equal(a.status, 1, a.out);
    assert.match(a.out, /\[ios\] feature F2_line is registered PREFER_ON_DEVICE: ios\/App\/AI\/AIService\.swift:4/);
    for (const d of [good, sw]) { const r = gate(d, '--platform', 'ios'); assert.equal(r.status, 0, r.out); }
  });
});

test('an entry with no why is a setup error', () => {
  const d = app({ [KT_FILE]: KT('Mode.ONLY_ON_DEVICE'), ...KT_UI }, { deviceUntilYes: [{ feature: 'F2_line' }] });
  each([d], () => {
    const r = gate(d, '--platform', 'android');
    assert.equal(r.status, 2, r.out);
    assert.match(r.out, /deviceUntilYes entry needs "feature" and "why"/);
  });
});
