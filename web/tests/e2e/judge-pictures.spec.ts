import { expect, test } from '@playwright/test';
import { spawnSync } from 'node:child_process';
import { readFileSync, statSync } from 'node:fs';
import { resolve } from 'node:path';

// The kit picture maker runs `playwright test <walk> --project=phone` with UPDATE_JUDGE_SHOTS=1. The judge walk here is
// a script (judge-walk.mjs), so this spec runs it, on this run's local test build with the made-up model, and checks
// that every screen the contest pictures use was saved by this run. Outside the picture maker it is skipped.
// Pictures with the real model are taken in a real browser: the live site's bot check may refuse an automated one.
test('the judge walk saves the screens for the contest pictures', async ({}, info) => {
  test.skip(process.env.UPDATE_JUDGE_SHOTS !== '1' || info.project.name !== 'phone', 'only the picture maker runs this');
  test.setTimeout(700_000);
  const cfg = JSON.parse(readFileSync(resolve('..', 'docs', 'submission', 'pictures.json'), 'utf8')) as {
    thumbnail: { screens: string[] };
    gallery: Array<{ screen: string }>;
  };
  const started = Date.now();
  // The walk adds a slash to the address; the empty `p` at the end takes it.
  const BASE = process.env.BASE ?? `${info.project.use.baseURL}/?fake=1&device=none&p=`;
  const walk = spawnSync(process.execPath, [resolve('tests', 'e2e', 'judge-walk.mjs')], {
    stdio: 'inherit', timeout: 600_000, env: { ...process.env, BASE },
  });
  expect(walk.status).toBe(0);
  for (const name of new Set([...cfg.thumbnail.screens, ...cfg.gallery.map((g) => g.screen)])) {
    const saved = statSync(resolve('..', 'docs', 'screens', 'judge', name)).mtimeMs;
    expect(saved, `${name} was saved by this walk`).toBeGreaterThan(started - 2000);
  }
});
