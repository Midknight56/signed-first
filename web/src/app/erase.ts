// Delete my data (spec 4.8). The cloud steps run only when a cloud is set up; the local steps run last.
import type { World } from './world';

export async function eraseCloud(w: World): Promise<void> {
  w.queue.stop();
  if (w.cloud) await w.cloud.erase();
  for (const j of await w.jobStore.list()) await w.queue.remove(j.id);
  try { new BroadcastChannel('signed-first').postMessage('erased'); } catch { /* one tab only */ }
}
