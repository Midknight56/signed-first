// ULID ids (26 characters, Crockford base32: time first, so ids sort by time) and the device id.
import type { KeyValueStore } from './interfaces';

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

export function newId(now: number = Date.now()): string {
  let t = Math.floor(now);
  let time = '';
  for (let i = 0; i < 10; i++) {
    time = ALPHABET[t % 32] + time;
    t = Math.floor(t / 32);
  }
  const bytes = new Uint8Array(16);
  globalThis.crypto.getRandomValues(bytes);
  let rand = '';
  for (let i = 0; i < 16; i++) rand += ALPHABET[bytes[i]! % 32];
  return time + rand;
}

export async function getDeviceId(kv: KeyValueStore): Promise<string> {
  const have = await kv.get<string>('device_id');
  if (have) return have;
  const id = newId();
  await kv.set('device_id', id);
  return id;
}
