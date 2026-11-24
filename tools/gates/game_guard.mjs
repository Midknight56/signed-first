// game_guard exits 3 only when free memory is under the configured floor.
// A game above the floor is reported, then the run continues.
import { holdIfGameUp } from './_common.mjs';

holdIfGameUp(process.argv[2] ?? 'game_guard');
