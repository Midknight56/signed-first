// game_guard: `node tools/gates/game_guard.mjs <name>` exits 0 when no game is up, else 3 "NOT RUN: game up".
// Put it in front of a browser run in an npm script: "e2e": "node ../tools/gates/game_guard.mjs e2e && playwright test".
import { holdIfGameUp } from './_common.mjs';

holdIfGameUp(process.argv[2] ?? 'game_guard');
