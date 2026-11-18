// Writes <outDir>/sw.js after a Vite build: the service worker that saves every built file, so a reload works with no
// signal. The cache is named for the app and a hash of the files, so a new build is a new version. By default an
// update waits: it turns on only when the page sends SKIP_WAITING (the person's tap, startServiceWorker's apply()).
// From Chalk Ticket's sw-plugin (spec 16.A15). Use in vite.config.ts: plugins: [..., swPlugin({ name: 'myapp' })].
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { isAbsolute, join, relative } from 'node:path';

/** The worker's text for these built files (paths relative to the site root). */
export function swSource(files, version, { name, waitForTap = true } = {}) {
  if (!name) throw new Error('swSource needs a name (the cache prefix)');
  const urls = ['/', ...files.map((f) => '/' + f.replace(/\\/g, '/'))];
  const prefix = JSON.stringify(name + '-');
  return `// Built by the kit's swBuild.mjs. Do not edit.
const CACHE = ${JSON.stringify(name + '-' + version)};
const FILES = ${JSON.stringify(urls)};

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES))${waitForTap ? '' : '.then(() => self.skipWaiting())'});
});

self.addEventListener('activate', (e) => {
  e.waitUntil((async () => {
    for (const k of await caches.keys()) if (k !== CACHE && k.startsWith(${prefix})) await caches.delete(k);
    await self.clients.claim();
  })());
});

self.addEventListener('message', (e) => {
  if (e.data && e.data.type === 'SKIP_WAITING') self.skipWaiting();
});

self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (req.mode === 'navigate') {
    // A saved page of that name (/privacy or /privacy.html), else the app shell.
    const named = url.pathname.endsWith('.html') ? url.pathname : url.pathname.replace(/\\/$/, '') + '.html';
    const page = FILES.includes(named) ? named : '/index.html';
    e.respondWith(fetch(req).catch(() => caches.match(page, { cacheName: CACHE, ignoreVary: true })));
    return;
  }
  e.respondWith(caches.match(req, { cacheName: CACHE, ignoreVary: true }).then((hit) => hit || fetch(req)));
});
`;
}

function walk(dir) {
  const out = [];
  for (const n of readdirSync(dir)) {
    const p = join(dir, n);
    if (statSync(p).isDirectory()) out.push(...walk(p));
    else out.push(p);
  }
  return out;
}

/** The Vite plugin: after the build, writes sw.js for every built file. */
export function swPlugin(opts) {
  let outDir = 'dist';
  return {
    name: 'hybrid-kit-sw',
    apply: 'build',
    configResolved(c) { outDir = isAbsolute(c.build.outDir) ? c.build.outDir : join(c.root, c.build.outDir); },
    closeBundle() {
      const files = walk(outDir).map((p) => relative(outDir, p).replace(/\\/g, '/')).filter((f) => f !== 'sw.js').sort();
      const h = createHash('sha256');
      for (const f of files) { h.update(f); h.update(readFileSync(join(outDir, f))); }
      writeFileSync(join(outDir, 'sw.js'), swSource(files, h.digest('hex').slice(0, 16), opts));
    },
  };
}
