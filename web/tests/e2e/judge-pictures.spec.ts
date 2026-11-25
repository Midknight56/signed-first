import { expect, test } from '@playwright/test';
import { spawnSync } from 'node:child_process';
import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';

// The kit picture maker runs `playwright test <walk> --project=phone` with UPDATE_JUDGE_SHOTS=1. The judge walk here is
// a script (judge-walk.mjs), so this spec runs it against the real model and checks that every screen the contest
// pictures use was saved by this run. Outside the picture maker it is skipped. BASE names the app to walk (default:
// the live site in pictures.json). The live site's bot check refuses a browser with no window, so a dev server of this
// repo that talks to the live project is the other way (docs/submission/pictures.json says how).
test('the judge walk saves the screens for the contest pictures', async ({}, info) => {
  test.skip(process.env.UPDATE_JUDGE_SHOTS !== '1' || info.project.name !== 'phone', 'only the picture maker runs this');
  test.setTimeout(700_000);
  const cfg = JSON.parse(readFileSync(resolve('..', 'docs', 'submission', 'pictures.json'), 'utf8')) as {
    base: string;
    thumbnail: { screens: string[] };
    gallery: Array<{ screen: string }>;
  };
  const started = Date.now();
  const BASE = process.env.BASE ?? cfg.base;
  const walk = spawnSync(process.execPath, [resolve('tests', 'e2e', 'judge-walk.mjs')], {
    stdio: 'inherit', timeout: 600_000, env: { ...process.env, BASE },
  });
  expect(walk.status).toBe(0);
  for (const name of new Set([...cfg.thumbnail.screens, ...cfg.gallery.map((g) => g.screen)])) {
    const saved = statSync(resolve('..', 'docs', 'screens', 'judge', name)).mtimeMs;
    expect(saved, `${name} was saved by this walk`).toBeGreaterThan(started - 2000);
  }
});
