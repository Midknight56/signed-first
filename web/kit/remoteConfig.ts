// Kit config: Remote Config values with in app defaults, the model allow list filter, and the cloud switch.
import type { KitConfig, RemoteSource } from './interfaces';

type Defaults = Record<string, string | number | boolean>;

export function createKitConfig(o: {
  defaults: Defaults;
  allowList: string[];
  /** Keys that hold model lists. Default: every key whose name starts with `cloud_model`. */
  modelListKeys?: string[];
  source?: RemoteSource;
  log?: (line: string) => void;
}): KitConfig {
  const allow = new Set(o.allowList);
  const listKeys = new Set(o.modelListKeys ?? Object.keys(o.defaults).filter((k) => k.startsWith('cloud_model')));
  const log = o.log ?? (() => {});
  let userSwitch = true;
  // Lead ruling 17 Nov: the cloud starts off and turns on only after a fresh fetch this session says so
  // (the Remote Config condition allows only free tier countries).
  let freshThisSession = false;

  /** A model list is a JSON array (`["a","b"]`) or a comma list (`a,b`). */
  const split = (v: string): string[] => {
    const t = v.trim();
    if (t.startsWith('[')) {
      try {
        const arr = JSON.parse(t);
        if (Array.isArray(arr)) return arr.map((x) => String(x).trim()).filter(Boolean);
      } catch { /* fall through to the comma form */ }
    }
    return t.split(',').map((s) => s.trim()).filter(Boolean);
  };
  for (const k of listKeys) {
    const bad = split(String(o.defaults[k] ?? '')).filter((n) => !allow.has(n));
    if (bad.length) throw new Error(`kit config: default ${k} has names off the allow list: ${bad.join(', ')}`);
  }

  const raw = (key: string): string => {
    const fetched = o.source?.getString(key);
    if (fetched !== undefined && fetched !== '') return fetched;
    if (!(key in o.defaults)) throw new Error(`kit config: no default for "${key}"`);
    return String(o.defaults[key]);
  };

  return {
    modelList(key) {
      const fetched = o.source?.getString(key);
      const fallback = split(String(o.defaults[key] ?? ''));
      if (fetched === undefined || fetched === '') return fallback;
      const names = split(fetched);
      const bad = names.filter((n) => !allow.has(n));
      if (bad.length || names.length === 0) {
        log(`kit config: ignored ${key} from Remote Config (off the allow list: ${bad.join(', ') || 'empty'}); using the in app default`);
        return fallback;
      }
      return names;
    },
    string: raw,
    number(key) {
      const n = Number(raw(key));
      return Number.isFinite(n) ? n : Number(o.defaults[key]);
    },
    bool(key) {
      const v = raw(key).toLowerCase();
      return v === 'true' || v === '1' || v === 'yes' || v === 'on';
    },
    cloudEnabled() {
      if (!userSwitch || !freshThisSession) return false;
      return 'cloud_enabled' in o.defaults ? this.bool('cloud_enabled') : false;
    },
    userCloudSwitch: () => userSwitch,
    setUserCloudSwitch(on) { userSwitch = on; },
    async fetch() {
      if (!o.source) return false;
      try {
        const activated = await o.source.fetchAndActivate();
        freshThisSession = true;
        return activated;
      } catch (e) {
        log(`kit config: fetch failed (${e instanceof Error ? e.message : String(e)}); keeping the values in use`);
        return false;
      }
    },
  };
}
