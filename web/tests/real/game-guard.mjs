import { holdIfGameUp as kitHold } from '../../../tools/gates/_common.mjs';

// Stops a run that opens a window while a game or a full screen app is up: the kit guard
// (tools/gates/game_up.ps1), exit 3 "NOT RUN: game up". GAME_GUARD_ALLOW=1 runs anyway (the window
// still opens on the side display, muted), for when the owner allows window runs while he plays.
export function holdIfGameUp(name = 'real run') {
  if (process.env.GAME_GUARD_ALLOW === '1') { console.log(`${name}: game guard skipped (GAME_GUARD_ALLOW=1)`); return; }
  kitHold(name);
}
