import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

// Stops a run that opens a window while a game or a full screen app is up (tools/dev/game_up.ps1).
export function holdIfGameUp() {
  const script = fileURLToPath(new URL('../../../tools/dev/game_up.ps1', import.meta.url));
  try {
    execFileSync('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', script], { stdio: 'pipe', windowsHide: true });
  } catch (e) {
    console.log(String(e.stdout ?? '').trim() || 'game check failed');
    console.log('Held: no window opens while a game is up. Run again when it closes.');
    process.exit(2);
  }
}
