// node draw.mjs <work folder> <out folder> [scale, 2 = 3840x2160] [pictures, "1,2,3"]: draws the Store pictures from slides.html. See README.md.
import { mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const { chromium } = createRequire(join(process.env.NODE_PATH?.split(':')[0] || process.cwd(), 'x.js'))('playwright-core');
const [work, out, scale = '2', list = '1,2,3,4,5,6,7,8'] = process.argv.slice(2);
const page = pathToFileURL(join(dirname(fileURLToPath(import.meta.url)), 'slides.html')).href;
mkdirSync(out, { recursive: true });
// One big tile: with the usual small tiles, very soft shadows get seams at this size.
const browser = await chromium.launch({ args: ['--default-tile-width=4096', '--default-tile-height=4096', '--max-untiled-layer-width=4096', '--max-untiled-layer-height=4096'] });
let missing = 0;
await Promise.all(list.split(',').map(async (n) => {
  const p = await browser.newPage({ viewport: { width: 1920, height: 1080 }, deviceScaleFactor: Number(scale) });
  p.on('requestfailed', (r) => { missing += 1; console.error(`picture ${n}: missing ${r.url()}`); });
  p.on('pageerror', (e) => { missing += 1; console.error(`picture ${n}: ${e.message}`); });
  await p.goto(`${page}?s=${n}&w=${encodeURIComponent(pathToFileURL(resolve(work)).href)}`);
  await p.evaluate(async () => { await document.fonts.ready; await Promise.all([...document.images].map((i) => i.decode().catch(() => 0))); window.fit(); });
  await p.waitForTimeout(250);
  await p.screenshot({ path: join(out, `eqho-store-${n}.png`) });
  await p.close();
}));
await browser.close();
process.exitCode = missing ? 1 : 0;
