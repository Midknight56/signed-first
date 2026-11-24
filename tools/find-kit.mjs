import { statSync } from 'node:fs';
import { join, resolve } from 'node:path';

export const noKitMessage = 'no kit checkout found (set HYBRID_KIT or put hybrid-kit beside this app)';

export function kitLocations(app, override = process.env.HYBRID_KIT) {
  const parent = resolve(app, '..');
  return [override ? resolve(override) : undefined, parent, join(parent, 'hybrid-kit')];
}

export function findKit(app, override) {
  return kitLocations(app, override).find((root) => root &&
    ['tools/vendor.mjs', 'tools/gates/_common.mjs'].every((file) =>
      statSync(join(root, file), { throwIfNoEntry: false })?.isFile()));
}

export function kitGateFolder(app) {
  const kit = findKit(app);
  if (!kit) throw new Error(noKitMessage);
  return join(kit, 'tools', 'gates');
}
