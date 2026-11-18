import { holdIfGameUp as kitHold } from '../../../tools/gates/_common.mjs';

// Stops a run that opens a window while a game or a full screen app is up: the kit guard
// (tools/gates/game_up.ps1), exit 3 "NOT RUN: game up".
export function holdIfGameUp(name = 'real run') {
  kitHold(name);
}
