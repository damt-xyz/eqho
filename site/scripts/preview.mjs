// Turns a finished build into a preview that lives in a subfolder of the live website.
//   node scripts/preview.mjs <build folder> </subfolder>
// Every link that starts at the main address gets the subfolder in front, and search engines are told to stay away.
import { readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [dir, base] = process.argv.slice(2);
if (!dir || !/^\/[a-z0-9-]+$/.test(base ?? '')) throw new Error('usage: node scripts/preview.mjs <build folder> </subfolder>');

// Files that only make sense at the main address.
for (const name of ['robots.txt', 'sitemap.xml', 'llms.txt', ...readdirSync(dir).filter((f) => /^google.*\.html$/.test(f))]) rmSync(join(dir, name), { force: true });

const moved = (url) => (url.startsWith('/') && !url.startsWith('//') ? base + url : url);
let pages = 0;
for (const entry of readdirSync(dir, { recursive: true, withFileTypes: true })) {
  if (!entry.isFile() || !/\.(html|css|webmanifest)$/.test(entry.name)) continue;
  const file = join(entry.parentPath ?? entry.path, entry.name);
  let text = readFileSync(file, 'utf8');
  if (entry.name.endsWith('.html')) {
    pages += 1;
    text = text
      .replace(/<link rel="(?:canonical|alternate)"[^>]*>/g, '')
      .replace(/<meta name="robots"[^>]*>/g, '')
      .replace('<head>', '<head><meta name="robots" content="noindex, nofollow">')
      .replace(/\b(href|src|poster)="([^"]*)"/g, (_, name, url) => `${name}="${moved(url)}"`)
      .replace(/\bsrcset="([^"]*)"/g, (_, set) => `srcset="${set.split(/,\s+/).map(moved).join(', ')}"`);
  }
  if (entry.name.endsWith('.webmanifest')) text = text.replace(/"src": "([^"]*)"/g, (_, url) => `"src": "${moved(url)}"`);
  text = text.replace(/url\((['"]?)(\/[^)'"]*)\1\)/g, (_, quote, url) => `url(${quote}${moved(url)}${quote})`);
  writeFileSync(file, text);
}
console.log(`preview: ${pages} pages for ${base}/`);
