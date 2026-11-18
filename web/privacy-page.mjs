// Builds the public privacy page (/privacy) from the repo's PRIVACY.md at build time, so there is one text and no
// second copy to drift. Handles the Markdown the policy uses: headings, paragraphs, lists, tables, bold, code, links.
import { readFileSync } from 'node:fs';

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

function inline(s) {
  const parts = s.split(/(`[^`]+`)/g);
  return parts.map((p) => {
    if (/^`[^`]+`$/.test(p)) return `<code>${esc(p.slice(1, -1))}</code>`;
    let h = esc(p);
    h = h.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
    h = h.replace(/\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/g, '<a href="$2">$1</a>');
    h = h.replace(/(^|[\s(])(https?:\/\/[^\s<)]+)/g, '$1<a href="$2">$2</a>');
    return h;
  }).join('');
}

const cells = (line) => line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((c) => c.trim());

/** Markdown to HTML for the subset PRIVACY.md uses. */
export function markdownToHtml(md) {
  const lines = md.replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) { i++; continue; }
    const h = /^(#{1,4})\s+(.*)$/.exec(line);
    if (h) { const n = h[1].length; out.push(`<h${n}>${inline(h[2])}</h${n}>`); i++; continue; }
    if (line.trim().startsWith('|')) {
      const rows = [];
      while (i < lines.length && lines[i].trim().startsWith('|')) rows.push(lines[i++]);
      const body = rows.filter((r) => !/^\s*\|[\s:|-]+\|\s*$/.test(r));
      const [head, ...rest] = body;
      out.push('<div class="table"><table><thead><tr>' + cells(head).map((c) => `<th>${inline(c)}</th>`).join('') + '</tr></thead><tbody>'
        + rest.map((r) => '<tr>' + cells(r).map((c) => `<td>${inline(c)}</td>`).join('') + '</tr>').join('') + '</tbody></table></div>');
      continue;
    }
    if (/^\s*(-|\d+\.)\s+/.test(line)) {
      const ordered = /^\s*\d+\./.test(line);
      const items = [];
      while (i < lines.length && lines[i].trim()) {
        const m = /^\s*(-|\d+\.)\s+(.*)$/.exec(lines[i]);
        if (m) items.push(m[2]); else items[items.length - 1] += ' ' + lines[i].trim();
        i++;
      }
      const tag = ordered ? 'ol' : 'ul';
      out.push(`<${tag}>` + items.map((t) => `<li>${inline(t)}</li>`).join('') + `</${tag}>`);
      continue;
    }
    const para = [];
    while (i < lines.length && lines[i].trim() && !/^(#{1,4}\s|\s*\||\s*(-|\d+\.)\s)/.test(lines[i])) para.push(lines[i++].trim());
    out.push(`<p>${inline(para.join(' '))}</p>`);
  }
  return out.join('\n');
}

/** The whole page: the policy plus its own small style, light and dark, phone width safe. */
export function privacyPage(md, appName) {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(appName)} privacy</title>
<style>
:root { --bg: #ffffff; --text: #16202a; --soft: #4a5866; --line: #d6dde4; --code: #eef2f5; }
@media (prefers-color-scheme: dark) { :root { --bg: #0b1a24; --text: #e8eef2; --soft: #a9b8c4; --line: #27404f; --code: #12303f; } }
* { box-sizing: border-box; }
body { margin: 0; background: var(--bg); color: var(--text); font: 16px/1.55 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; }
main { max-width: 820px; margin: 0 auto; padding: 24px 16px 48px; }
h1 { font-size: 28px; margin: 0 0 12px; } h2 { font-size: 20px; margin: 28px 0 8px; }
p, li { color: var(--text); } a { color: inherit; }
code { background: var(--code); padding: 1px 5px; border-radius: 5px; font-size: 14px; overflow-wrap: anywhere; }
.table { overflow-x: auto; } table { border-collapse: collapse; width: 100%; font-size: 14px; }
th, td { text-align: left; vertical-align: top; border-bottom: 1px solid var(--line); padding: 8px 6px; }
th { color: var(--soft); }
</style>
</head>
<body><main>
${markdownToHtml(md)}
</main></body>
</html>
`;
}

/** Vite plugin: writes privacy.html next to index.html on every build, and serves /privacy from the dev and preview
 *  servers too (the browser tests run on the dev server), always from the current PRIVACY.md. */
export function privacyPlugin({ policyPath, appName }) {
  // Returns nothing: Vite would call a returned function as a later hook.
  const serve = (server) => { server.middlewares.use((req, res, next) => {
    const path = (req.url ?? '').split('?')[0];
    if (path !== '/privacy' && path !== '/privacy.html') return next();
    res.setHeader('Content-Type', 'text/html; charset=utf-8');
    res.setHeader('Cache-Control', 'no-cache');
    res.end(privacyPage(readFileSync(policyPath, 'utf8'), appName));
  }); };
  return {
    name: 'privacy-page',
    configureServer: serve,
    configurePreviewServer: serve,
    generateBundle() {
      this.emitFile({ type: 'asset', fileName: 'privacy.html', source: privacyPage(readFileSync(policyPath, 'utf8'), appName) });
    },
  };
}
