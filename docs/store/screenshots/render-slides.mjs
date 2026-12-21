// Renders 6 Microsoft Store Desktop presentation slides for Eqho 0.10.0
// (1920x1080 + 3840x2160 4K + 00_overview_contact_sheet.png).
//
// Built strictly per Eqho's Product Visual & Slideshow Strategy Playbook, tailored to
// 16:9 Desktop (Windows / macOS / Linux):
//   - Deep Obsidian (#090B10) & Sapphire (#029CFF) palette with subtle masked structural grid
//   - Bundled Inter OTF typography + bundled Phosphor icon font (zero fallback font drift)
//   - Zero AI-style top eyebrow pills, zero country flags, zero rainbow third-party icons,
//     zero GitHub URLs, zero long dashes
//   - Authentic Rust-rendered 2-strand iridescent floating pill (`eqho_core::pillfx`)
//   - 5 mathematically even concentric capsule echo ripples (`delta_x == delta_y == step`)
//   - Real 2x HiDPI 0.9.6 Slint UI captures framed as 3D angled studio close-ups
//
// Usage:
//   NODE_PATH="/mnt/d/Vibe Coding/glitch-lab/node_modules" node docs/store/screenshots/render-slides.mjs \
//     --caps /tmp/eqho-096-caps --out "/mnt/d/Vibe Coding/_vm/eqho/0.9.6/store-slides"
import { createRequire } from 'node:module';
import { readFileSync, mkdirSync, existsSync } from 'node:fs';
import { dirname, resolve, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const require = createRequire(join(process.env.NODE_PATH?.split(':')[0] || process.cwd(), 'x.js'));
const { chromium } = require('playwright');
const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(here, '../../..');
const fontsDir = join(repoRoot, 'assets/fonts');

const arg = (n, d) => {
  const i = process.argv.indexOf(n);
  return i > 0 ? process.argv[i + 1] : d;
};
const caps = resolve(arg('--caps', '/tmp/eqho-096-caps'));
const out = resolve(arg('--out', join(repoRoot, 'dist/store-assets/screenshots')));
mkdirSync(out, { recursive: true });

const markSvg = readFileSync(join(here, 'eqho-mark.svg'), 'utf8');
const capDataUri = (name) => {
  const p = join(caps, name);
  if (!existsSync(p)) {
    throw new Error(`Missing capture file: ${p}`);
  }
  return `data:image/png;base64,${readFileSync(p).toString('base64')}`;
};

const fontUrl = (file) => pathToFileURL(join(fontsDir, file)).href;
const fontCss = `
  @font-face { font-family: "Inter"; font-weight: 400; src: url("${fontUrl('Inter-Regular.otf')}") format("opentype"); }
  @font-face { font-family: "Inter"; font-weight: 500; src: url("${fontUrl('Inter-Medium.otf')}") format("opentype"); }
  @font-face { font-family: "Inter"; font-weight: 600; src: url("${fontUrl('Inter-SemiBold.otf')}") format("opentype"); }
  @font-face { font-family: "Inter"; font-weight: 700; src: url("${fontUrl('Inter-Bold.otf')}") format("opentype"); }
  @font-face { font-family: "Phosphor"; font-weight: 400; src: url("${fontUrl('Phosphor.ttf')}") format("truetype"); }
`;

// Crisp inline Phosphor-style SVGs (zero font-glyph fallback / tofu risk in headless Chromium)
const svgIcon = (paths, size = 20) =>
  `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${paths}</svg>`;

const PH = {
  mic: svgIcon('<rect x="9" y="2.5" width="6" height="11" rx="3"/><path d="M5 10.5a7 7 0 0 0 14 0"/><path d="M12 17.5v4"/><path d="M8.5 21.5h7"/>', 22),
  waveform: svgIcon('<path d="M4 10v4M8 7v10M12 4v16M16 7v10M20 10v4"/>', 20),
  fileAudio: svgIcon('<path d="M14 2.5H6.5A2 2 0 0 0 4.5 4.5v15a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V8Z"/><path d="M14 2.5V8h5.5"/><path d="M9.5 14v3M12 12v5M14.5 13.5v3.5"/>', 24),
  globe: svgIcon('<circle cx="12" cy="12" r="9"/><path d="M3.2 9.5h17.6M3.2 14.5h17.6"/><path d="M12 3a13 13 0 0 1 0 18M12 3a13 13 0 0 0 0 18"/>', 20),
  sparkle: svgIcon('<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9Z"/><path d="M19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8Z"/>', 17),
  shieldOff: svgIcon('<path d="M12 3l7.5 3v5.5c0 5-3.2 8.7-7.5 10-4.3-1.3-7.5-5-7.5-10V6Z"/><path d="M9 12l2 2 4-4"/>', 22),
  cpu: svgIcon('<rect x="7" y="7" width="10" height="10" rx="2"/><rect x="10" y="10" width="4" height="4" rx="0.5"/><path d="M9.5 3.5V7M14.5 3.5V7M9.5 17v3.5M14.5 17v3.5M3.5 9.5H7M3.5 14.5H7M17 9.5h3.5M17 14.5h3.5"/>', 22),
  gpu: svgIcon('<rect x="3" y="6.5" width="18" height="11" rx="2.2"/><circle cx="9" cy="12" r="2.7"/><circle cx="15.8" cy="12" r="2.1"/><path d="M6 17.5v2M10 17.5v2"/>', 19),
  check: svgIcon('<circle cx="12" cy="12" r="9"/><path d="M8.5 12.2l2.4 2.4 4.8-5.1"/>', 22),
  copy: svgIcon('<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15H4.5a2 2 0 0 1-2-2V4.5a2 2 0 0 1 2-2H13a2 2 0 0 1 2 2V5"/>', 18),
  search: svgIcon('<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.8-3.8"/>', 18),
  history: svgIcon('<path d="M4.5 12a7.5 7.5 0 1 0 2.2-5.3L4.5 9"/><path d="M4.5 4.5V9H9"/><path d="M12 8v4.5l3 1.8"/>', 17),
  envelope: svgIcon('<rect x="3" y="5" width="18" height="14" rx="2"/><path d="M3.5 6.5L12 13l8.5-6.5"/>', 17),
  doc: svgIcon('<path d="M14 2.5H6.5A2 2 0 0 0 4.5 4.5v15a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V8Z"/><path d="M14 2.5V8h5.5"/><path d="M8.5 13h7M8.5 16.5h5"/>', 17),
  fileDoc: svgIcon('<path d="M14 2.5H6.5A2 2 0 0 0 4.5 4.5v15a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V8Z"/><path d="M14 2.5V8h5.5"/><path d="M8.5 13h7M8.5 16.5h4.5"/>', 17),
  code: svgIcon('<path d="M8.5 8L4 12l4.5 4M15.5 8L20 12l-4.5 4M13.5 5.5l-3 13"/>', 17),
};

const LANGUAGES_32 = [
  ['EN', 'English'],
  ['ES', 'Spanish'],
  ['DE', 'German'],
  ['IT', 'Italian'],
  ['PT', 'Portuguese'],
  ['FR', 'French'],
  ['NL', 'Dutch'],
  ['PL', 'Polish'],
  ['RU', 'Russian'],
  ['UK', 'Ukrainian'],
  ['BG', 'Bulgarian'],
  ['SK', 'Slovak'],
  ['CS', 'Czech'],
  ['HR', 'Croatian'],
  ['RO', 'Romanian'],
  ['SV', 'Swedish'],
  ['NO', 'Norwegian'],
  ['DA', 'Danish'],
  ['SL', 'Slovenian'],
  ['MK', 'Macedonian'],
  ['SR', 'Serbian'],
  ['EL', 'Greek'],
  ['FI', 'Finnish'],
  ['TR', 'Turkish'],
  ['AR', 'Arabic'],
  ['HI', 'Hindi'],
  ['ZH', 'Mandarin'],
  ['JA', 'Japanese'],
  ['KO', 'Korean'],
  ['VI', 'Vietnamese'],
  ['ID', 'Indonesian'],
  ['MS', 'Malay'],
];

// Mathematically even concentric capsule echo ripples (delta_x == delta_y == step on all 4 sides).
function concentricRipplesSvg(groupW, groupH, { startGap = 20, step = 28 } = {}) {
  const opacities = [0.34, 0.22, 0.135, 0.075, 0.035];
  const strokes = [1.6, 1.45, 1.35, 1.2, 1.1];
  const maxD = startGap + (opacities.length - 1) * step;
  const pad = 6;
  const svgW = Math.ceil(groupW + (maxD + pad) * 2);
  const svgH = Math.ceil(groupH + (maxD + pad) * 2);
  const cx = svgW / 2;
  const cy = svgH / 2;
  const rx0 = groupW / 2;
  const ry0 = groupH / 2;

  const rects = opacities
    .map((op, i) => {
      const d = startGap + i * step;
      const rx = rx0 + d;
      const ry = ry0 + d;
      const w = rx * 2;
      const h = ry * 2;
      const x = cx - rx;
      const y = cy - ry;
      return `<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" rx="${ry.toFixed(1)}" ry="${ry.toFixed(1)}" fill="none" stroke="rgba(56,189,248,${op})" stroke-width="${strokes[i]}" />`;
    })
    .join('\n');

  return `<svg class="ripples-svg" width="${svgW}" height="${svgH}" viewBox="0 0 ${svgW} ${svgH}" xmlns="http://www.w3.org/2000/svg">${rects}</svg>`;
}

// Authentic Rust-rendered 2-strand dark pill + 5 mathematically even concentric ripples.
function pillWithRipplesHtml({ width = 340, startGap = 18, step = 24, showHalo = true } = {}) {
  const height = Math.round((width * 132) / 720);
  const src = capDataUri('pill_dark_real.png');
  return `
    <div class="pill-stage" style="width:${width}px;height:${height}px;">
      ${showHalo ? `<div class="pill-halo" style="width:${width + 240}px;height:${height + 200}px;"></div>` : ''}
      ${concentricRipplesSvg(width, height, { startGap, step })}
      <img class="real-pill" src="${src}" width="${width}" height="${height}" alt="Eqho floating listening pill" />
    </div>
  `;
}

// Authentic Desktop under-pill micro-bar matching 0.9.6.14 (neutral X and check, text-only EN chip).
function desktopUnderbarHtml({ lang = 'EN', mode = 'Live', timer = '0:14' } = {}) {
  return `
    <div class="underbar">
      <div class="ub-icon">✕</div>
      <div class="ub-div"></div>
      <div class="ub-timer">${timer}</div>
      <div class="ub-chip"><span>${lang}</span><span class="ub-chev">▾</span></div>
      <div class="ub-chip mode">${mode}</div>
      <div class="ub-icon active-pin">
        <svg width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
          <path d="M9.5 2.5L13.5 6.5L11.5 8.5L10.5 11.5L4.5 5.5L7.5 4.5L9.5 2.5Z"/>
          <path d="M7.5 8.5L3 13"/>
        </svg>
      </div>
      <div class="ub-icon">✓</div>
    </div>
  `;
}

// Quiet corner brand signature (clean logo mark + wordmark, no AI badge or step pill).
function brandMarkHtml() {
  const svg = markSvg.replace(/width="512" height="512"/, 'width="30" height="30"');
  return `
    <div class="brand-sig">
      <div class="brand-tile">${svg}</div>
      <span class="brand-word">eqho</span>
    </div>
  `;
}

const baseCss = `${fontCss}
  * { box-sizing: border-box; }
  html, body {
    margin: 0; padding: 0; width: 1920px; height: 1080px; overflow: hidden;
    background: #090B10;
    font-family: "Inter", sans-serif;
    -webkit-font-smoothing: antialiased;
    color: #F3F6FB;
  }
  .ph {
    font-family: "Phosphor";
    font-style: normal;
    font-weight: 400;
    line-height: 1;
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }
  .slide {
    position: relative;
    width: 1920px;
    height: 1080px;
    overflow: hidden;
    background: linear-gradient(155deg, #090B10 0%, #0D1018 52%, #080A0F 100%);
  }
  /* Subtle low-opacity architectural grid softly masked toward edges */
  .slide::before {
    content: "";
    position: absolute;
    inset: 0;
    background-image:
      linear-gradient(to right, rgba(255,255,255,0.022) 1px, transparent 1px),
      linear-gradient(to bottom, rgba(255,255,255,0.022) 1px, transparent 1px);
    background-size: 64px 64px;
    -webkit-mask-image: radial-gradient(ellipse 84% 78% at 50% 50%, #000 38%, transparent 100%);
    mask-image: radial-gradient(ellipse 84% 78% at 50% 50%, #000 38%, transparent 100%);
    pointer-events: none;
  }

  .brand-sig {
    position: absolute;
    top: 52px;
    left: 72px;
    z-index: 30;
    display: inline-flex;
    align-items: center;
    gap: 12px;
    opacity: 0.92;
  }
  .brand-tile {
    width: 40px;
    height: 40px;
    border-radius: 11px;
    background: linear-gradient(180deg, #161C29 0%, #0F131C 100%);
    border: 1px solid rgba(255,255,255,0.12);
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 8px 24px rgba(0,0,0,0.45);
  }
  .brand-word {
    font-size: 25px;
    font-weight: 600;
    letter-spacing: -0.03em;
    color: #E8F0FC;
  }

  /* Split widescreen layout (left typography + right 3D studio stage) */
  .split-layout {
    position: relative;
    z-index: 5;
    width: 100%;
    height: 100%;
    display: flex;
    align-items: center;
    padding: 0 84px 0 76px;
    gap: 64px;
  }
  .copy-col {
    width: 650px;
    flex-shrink: 0;
    display: flex;
    flex-direction: column;
    gap: 28px;
    padding-top: 28px;
  }
  .headline {
    margin: 0;
    font-size: 84px;
    font-weight: 700;
    line-height: 1.01;
    letter-spacing: -0.044em;
    color: #F8FAFE;
  }
  .headline-lg {
    font-size: 92px;
  }
  .subtitle {
    margin: 0;
    font-size: 30px;
    font-weight: 500;
    line-height: 1.38;
    letter-spacing: -0.015em;
    color: #B8C6DC;
  }
  .stage-col {
    flex: 1;
    height: 100%;
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  /* Authentic Rust pill + 5 concentric ripples */
  .pill-stage {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  .pill-halo {
    position: absolute;
    left: 50%;
    top: 50%;
    transform: translate(-50%, -50%);
    background: radial-gradient(ellipse at center, rgba(2,156,255,0.22) 0%, rgba(2,156,255,0.08) 42%, transparent 72%);
    pointer-events: none;
    z-index: 0;
  }
  .ripples-svg {
    position: absolute;
    left: 50%;
    top: 50%;
    transform: translate(-50%, -50%);
    pointer-events: none;
    z-index: 1;
  }
  .real-pill {
    position: relative;
    z-index: 2;
    display: block;
    filter: drop-shadow(0 12px 28px rgba(0, 0, 0, 0.58)) drop-shadow(0 0 22px rgba(2, 156, 255, 0.24));
  }

  /* Authentic Desktop under-pill micro-bar */
  .underbar {
    position: relative;
    z-index: 4;
    display: inline-flex;
    align-items: center;
    gap: 8px;
    height: 38px;
    padding: 0 11px;
    border-radius: 999px;
    background: rgba(21, 23, 30, 0.92);
    border: 1px solid rgba(255, 255, 255, 0.14);
    box-shadow: 0 12px 32px rgba(0, 0, 0, 0.55);
    color: #DCE6F7;
    font-size: 14px;
    font-weight: 500;
  }
  .ub-icon {
    width: 24px;
    height: 24px;
    border-radius: 999px;
    display: flex;
    align-items: center;
    justify-content: center;
    color: #9AA8BE;
    font-size: 13px;
  }
  .ub-icon.active-pin { color: #58A6FF; }
  .ub-div { width: 1px; height: 15px; background: rgba(255,255,255,0.14); }
  .ub-timer {
    font-variant-numeric: tabular-nums;
    font-size: 13px;
    color: #9AA8BE;
    padding: 0 3px;
  }
  .ub-chip {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    height: 24px;
    padding: 0 8px;
    border-radius: 6px;
    background: rgba(255,255,255,0.07);
    border: 1px solid rgba(255,255,255,0.09);
    font-size: 12.5px;
    font-weight: 600;
    color: #E8F0FC;
  }
  .ub-chip.mode { font-weight: 500; color: #C2CFE0; }
  .ub-chev { font-size: 10px; opacity: 0.7; }

  /* Keycap cue (Slide 1) */
  .hotkey-cue {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    margin-top: 8px;
  }
  .keycap {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    height: 44px;
    min-width: 54px;
    padding: 0 16px;
    border-radius: 11px;
    background: linear-gradient(180deg, #1B2130 0%, #111520 100%);
    border: 1px solid rgba(255,255,255,0.16);
    border-bottom-width: 3px;
    border-bottom-color: rgba(0,0,0,0.65);
    box-shadow: 0 8px 20px rgba(0,0,0,0.45), inset 0 1px 0 rgba(255,255,255,0.12);
    font-size: 19px;
    font-weight: 600;
    color: #E8F0FC;
    letter-spacing: -0.01em;
  }
  .key-plus {
    font-size: 20px;
    font-weight: 600;
    color: #6B7B96;
  }
  .key-caption {
    margin-left: 8px;
    font-size: 20px;
    font-weight: 500;
    color: #8EA0BC;
  }

  /* 3D angled desktop editor window (Slide 1) */
  .hero-stage {
    position: relative;
    width: 1060px;
    height: 820px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    perspective: 1800px;
  }
  .desktop-editor-3d {
    width: 940px;
    border-radius: 22px;
    background: linear-gradient(180deg, #161B27 0%, #0E121B 100%);
    border: 1.5px solid rgba(255,255,255,0.14);
    box-shadow:
      0 42px 96px rgba(0,0,0,0.72),
      0 0 0 1px rgba(2,156,255,0.12),
      inset 0 1px 0 rgba(255,255,255,0.14);
    transform: rotateY(-8deg) rotateX(4deg);
    overflow: hidden;
    position: relative;
    z-index: 3;
  }
  .win-chrome {
    height: 52px;
    padding: 0 22px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    background: rgba(255,255,255,0.03);
    border-bottom: 1px solid rgba(255,255,255,0.08);
  }
  .win-title-group {
    display: flex;
    align-items: center;
    gap: 10px;
    color: #9FB0CA;
    font-size: 16px;
    font-weight: 500;
  }
  .win-controls {
    display: flex;
    align-items: center;
    gap: 10px;
  }
  .win-ctrl {
    width: 12px;
    height: 12px;
    border-radius: 999px;
    background: rgba(255,255,255,0.14);
  }
  .editor-body {
    padding: 44px 48px 54px;
    display: flex;
    flex-direction: column;
    gap: 20px;
  }
  .editor-doc-title {
    font-size: 28px;
    font-weight: 700;
    color: #F1F5FC;
    letter-spacing: -0.025em;
  }
  .editor-p {
    margin: 0;
    font-size: 26px;
    font-weight: 400;
    line-height: 1.55;
    color: #CFD9E8;
  }
  .editor-p .spoken-live {
    color: #FFFFFF;
    font-weight: 500;
  }
  .caret {
    display: inline-block;
    width: 3px;
    height: 30px;
    background: #029CFF;
    border-radius: 2px;
    vertical-align: -5px;
    margin-left: 3px;
    box-shadow: 0 0 14px rgba(2,156,255,0.9);
  }
  .hero-pill-anchor {
    margin-top: 38px;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 14px;
    position: relative;
    z-index: 6;
  }

  /* Slide 2: Progressive 3-tier 3D monochrome desktop window cascade */
  .cascade-stage {
    position: relative;
    width: 1040px;
    height: 860px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: flex-start;
    padding-top: 30px;
  }
  .cascade-stack {
    position: relative;
    width: 960px;
    height: 585px;
  }
  .app-card {
    position: absolute;
    left: 50%;
    border-radius: 20px;
    border: 1.5px solid rgba(255,255,255,0.13);
    overflow: hidden;
    display: flex;
    flex-direction: column;
  }
  /* Back card (smallest, calmest) */
  .app-card.tier-1 {
    top: 0;
    width: 720px;
    margin-left: -360px;
    background: #10141F;
    opacity: 0.72;
    box-shadow: 0 18px 44px rgba(0,0,0,0.45);
    z-index: 1;
  }
  /* Middle card (larger, 100% opaque so zero bleed-through!) */
  .app-card.tier-2 {
    top: 108px;
    width: 830px;
    margin-left: -415px;
    background: #131826;
    border-color: rgba(255,255,255,0.16);
    box-shadow: 0 26px 60px rgba(0,0,0,0.62);
    z-index: 2;
  }
  /* Front main card (largest, glowing sapphire rim, 100% opaque) */
  .app-card.tier-3 {
    top: 222px;
    width: 940px;
    margin-left: -470px;
    background: linear-gradient(180deg, #181F30 0%, #101420 100%);
    border-color: rgba(56,189,248,0.46);
    box-shadow:
      0 34px 86px rgba(0,0,0,0.78),
      0 0 0 1px rgba(2,156,255,0.22),
      0 0 48px rgba(2,156,255,0.12);
    z-index: 3;
  }
  .card-bar {
    height: 46px;
    padding: 0 22px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    background: rgba(255,255,255,0.035);
    border-bottom: 1px solid rgba(255,255,255,0.08);
    font-size: 15px;
    font-weight: 600;
    color: #B4C2D8;
  }
  .card-bar-left {
    display: inline-flex;
    align-items: center;
    gap: 10px;
  }
  .card-bar-meta {
    font-size: 13px;
    font-weight: 500;
    color: #7788A4;
  }
  .card-content {
    padding: 24px 28px 28px;
    font-size: 21px;
    line-height: 1.5;
    color: #DCE5F4;
  }
  .card-content.front {
    font-size: 24px;
    padding: 28px 32px 26px;
    color: #F4F8FF;
  }
  .proofread-footer {
    margin-top: 20px;
    padding-top: 16px;
    border-top: 1px solid rgba(255,255,255,0.09);
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 15px;
    color: #8CA1BE;
  }
  .pr-active {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    color: #60B5FF;
    font-weight: 600;
  }
  .cascade-pill-anchor {
    margin-top: 56px;
    display: flex;
    flex-direction: column;
    align-items: center;
    position: relative;
    z-index: 6;
  }

  /* Slide 3 & 6: 3D tilted real 2x HiDPI Desktop Dashboard captures */
  .ui-stage {
    position: relative;
    width: 1080px;
    height: 860px;
    perspective: 1850px;
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .ui-frame-3d {
    border-radius: 22px;
    overflow: hidden;
    border: 1.5px solid rgba(255,255,255,0.16);
    background: #0E1118;
    box-shadow:
      0 48px 110px rgba(0,0,0,0.82),
      0 0 0 1px rgba(255,255,255,0.06);
  }
  .ui-frame-3d img {
    display: block;
    width: 100%;
    height: auto;
  }

  /* Slide 3 specific: Audio tab angled back + opaque foreground conversion card */
  .audio-bg-frame {
    position: absolute;
    top: 34px;
    left: 16px;
    width: 960px;
    transform: rotateY(-10deg) rotateX(5deg);
    opacity: 0.92;
  }
  .audio-fg-card {
    position: absolute;
    right: -12px;
    bottom: 42px;
    width: 680px;
    border-radius: 22px;
    background: #121723; /* 100% opaque so zero bleed-through */
    border: 1.5px solid rgba(56,189,248,0.44);
    box-shadow:
      0 38px 92px rgba(0,0,0,0.86),
      0 0 42px rgba(2,156,255,0.16);
    padding: 28px 30px;
    display: flex;
    flex-direction: column;
    gap: 18px;
    z-index: 10;
  }
  .audio-fg-top {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
  }
  .audio-file-id {
    display: flex;
    align-items: center;
    gap: 14px;
  }
  .audio-file-icon {
    width: 48px;
    height: 48px;
    border-radius: 13px;
    background: rgba(2,156,255,0.16);
    border: 1px solid rgba(56,189,248,0.34);
    color: #58B8FF;
    font-size: 24px;
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .audio-file-name {
    font-size: 21px;
    font-weight: 700;
    color: #F6F9FF;
    letter-spacing: -0.02em;
  }
  .audio-file-meta {
    font-size: 14.5px;
    font-weight: 500;
    color: #8CA0BD;
    margin-top: 2px;
  }
  .audio-done-tag {
    font-size: 14px;
    font-weight: 600;
    color: #58B8FF;
    background: rgba(2,156,255,0.12);
    border: 1px solid rgba(56,189,248,0.28);
    padding: 6px 12px;
    border-radius: 9px;
  }
  .audio-fg-transcript {
    background: #0B0E16;
    border: 1px solid rgba(255,255,255,0.09);
    border-radius: 14px;
    padding: 18px 20px;
    font-size: 18.5px;
    line-height: 1.5;
    color: #E2EAF7;
  }
  .audio-fg-footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }
  .fmt-list {
    display: flex;
    align-items: center;
    gap: 7px;
  }
  .fmt-tag {
    font-size: 12.5px;
    font-weight: 600;
    letter-spacing: 0.04em;
    color: #9FB1CC;
    background: rgba(255,255,255,0.06);
    border: 1px solid rgba(255,255,255,0.09);
    padding: 5px 9px;
    border-radius: 7px;
  }
  .export-mini-row {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 14px;
    font-weight: 600;
    color: #C7D5E9;
  }
  .export-mini-btn {
    padding: 6px 11px;
    border-radius: 8px;
    background: rgba(255,255,255,0.07);
    border: 1px solid rgba(255,255,255,0.12);
  }

  /* Slide 4: Widescreen 21 Languages grid + 3D angled Models close-up */
  .top-header-layout {
    position: relative;
    z-index: 5;
    width: 100%;
    height: 100%;
    padding: 112px 76px 64px;
    display: flex;
    flex-direction: column;
    gap: 44px;
  }
  .header-row {
    display: flex;
    align-items: flex-end;
    justify-content: space-between;
    gap: 48px;
  }
  .header-row .headline {
    font-size: 76px;
  }
  .header-row .subtitle {
    max-width: 680px;
    font-size: 27px;
    text-align: right;
  }
  .lang-models-body {
    flex: 1;
    display: flex;
    align-items: center;
    gap: 48px;
    min-height: 0;
  }
  .lang-grid-card {
    width: 780px;
    flex-shrink: 0;
    background: linear-gradient(180deg, #141926 0%, #0E121C 100%);
    border: 1.5px solid rgba(255,255,255,0.13);
    border-radius: 22px;
    padding: 26px 28px;
    box-shadow: 0 32px 76px rgba(0,0,0,0.65);
    display: flex;
    flex-direction: column;
    gap: 18px;
  }
  .lang-grid-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding-bottom: 14px;
    border-bottom: 1px solid rgba(255,255,255,0.09);
  }
  .lang-grid-title {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    font-size: 18px;
    font-weight: 600;
    color: #E8F0FC;
  }
  .lang-grid-sub {
    font-size: 15px;
    font-weight: 500;
    color: #8496B2;
  }
  .lang-grid-4x8 {
    display: grid;
    grid-template-columns: repeat(4, 1fr);
    gap: 8px;
  }
  .lang-cell {
    height: 46px;
    padding: 0 11px;
    border-radius: 10px;
    background: rgba(255,255,255,0.035);
    border: 1px solid rgba(255,255,255,0.07);
    display: flex;
    align-items: center;
    gap: 9px;
  }
  .lang-cell.highlight {
    background: rgba(2,156,255,0.12);
    border-color: rgba(56,189,248,0.34);
  }
  .lang-iso {
    width: 30px;
    height: 22px;
    border-radius: 5px;
    background: rgba(255,255,255,0.07);
    border: 1px solid rgba(255,255,255,0.10);
    font-size: 11px;
    font-weight: 700;
    letter-spacing: 0.04em;
    color: #9FB1CC;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  .lang-cell.highlight .lang-iso {
    background: rgba(2,156,255,0.22);
    border-color: rgba(56,189,248,0.45);
    color: #7CC8FF;
  }
  .lang-name {
    font-size: 15px;
    font-weight: 600;
    color: #E7EFFC;
    white-space: nowrap;
  }
  .models-stage-3d {
    flex: 1;
    height: 100%;
    perspective: 1700px;
    display: flex;
    align-items: center;
    justify-content: center;
  }
  .models-frame {
    width: 920px;
    transform: rotateY(-9deg) rotateX(3deg);
  }

  /* Slide 5: Minimalist Iconic Privacy & Offline Desktop Showcase */
  .privacy-layout {
    position: relative;
    z-index: 5;
    width: 100%;
    height: 100%;
    padding: 112px 96px 76px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: space-between;
    text-align: center;
  }
  .privacy-head {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 20px;
  }
  .privacy-head .headline {
    font-size: 86px;
  }
  .privacy-head .subtitle {
    font-size: 30px;
    max-width: 980px;
  }
  .privacy-center {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 26px;
    margin: 8px 0;
  }
  .local-compute-strip {
    display: inline-flex;
    align-items: center;
    gap: 14px;
    padding: 10px 20px;
    border-radius: 14px;
    background: rgba(255,255,255,0.045);
    border: 1px solid rgba(255,255,255,0.12);
    font-size: 17px;
    font-weight: 600;
    color: #C7D6EC;
    position: relative;
    z-index: 5;
  }
  .local-compute-dot {
    width: 9px;
    height: 9px;
    border-radius: 999px;
    background: #38BDF8;
    box-shadow: 0 0 12px rgba(56,189,248,0.85);
  }
  .proof-grid {
    width: 100%;
    max-width: 1560px;
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 28px;
    position: relative;
    z-index: 6;
  }
  .proof-item {
    background: linear-gradient(180deg, rgba(22,27,40,0.92) 0%, rgba(14,18,27,0.96) 100%);
    border: 1.5px solid rgba(255,255,255,0.11);
    border-radius: 20px;
    padding: 28px 30px;
    display: flex;
    align-items: flex-start;
    gap: 18px;
    text-align: left;
    box-shadow: 0 24px 54px rgba(0,0,0,0.48);
  }
  .proof-icon {
    width: 48px;
    height: 48px;
    border-radius: 13px;
    background: rgba(2,156,255,0.13);
    border: 1px solid rgba(56,189,248,0.28);
    color: #58B8FF;
    font-size: 24px;
    display: flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
  .proof-title {
    font-size: 24px;
    font-weight: 700;
    color: #F4F8FF;
    letter-spacing: -0.02em;
    margin-bottom: 6px;
  }
  .proof-desc {
    font-size: 18px;
    font-weight: 400;
    line-height: 1.42;
    color: #9FB0CA;
  }

  /* Slide 6: 3D History studio close-up */
  .history-frame-3d {
    width: 1050px;
    transform: rotateY(-9deg) rotateX(4deg);
  }
  .history-caption-list {
    display: flex;
    flex-direction: column;
    gap: 14px;
    margin-top: 8px;
  }
  .history-point {
    display: flex;
    align-items: center;
    gap: 14px;
    font-size: 22px;
    font-weight: 500;
    color: #D2DDF0;
  }
  .history-point-ico {
    width: 34px;
    height: 34px;
    border-radius: 10px;
    background: rgba(2,156,255,0.14);
    border: 1px solid rgba(56,189,248,0.28);
    color: #58B8FF;
    font-size: 17px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }
`;

const slides = [
  {
    id: 'eqho-01-hero',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="split-layout">
          <div class="copy-col">
            <h1 class="headline headline-lg">Speak instead<br>of typing.</h1>
            <p class="subtitle">Press Alt+Q in any desktop app.<br>Words appear right where your<br>cursor is, completely offline.</p>
            <div class="hotkey-cue">
              <span class="keycap">Alt</span>
              <span class="key-plus">+</span>
              <span class="keycap">Q</span>
              <span class="key-caption">Start or stop anywhere</span>
            </div>
          </div>
          <div class="stage-col">
            <div class="hero-stage">
              <div class="desktop-editor-3d">
                <div class="win-chrome">
                  <div class="win-title-group">
                    <span class="ph" style="font-size:18px;color:#58B8FF;">${PH.doc}</span>
                    <span>Release_Notes.md</span>
                  </div>
                  <div class="win-controls">
                    <span class="win-ctrl"></span>
                    <span class="win-ctrl"></span>
                    <span class="win-ctrl"></span>
                  </div>
                </div>
                <div class="editor-body">
                  <div class="editor-doc-title">Q4 Launch Summary</div>
                  <p class="editor-p">
                    The new desktop build passed every stress check on both GPU and CPU laptops.
                    <span class="spoken-live">Just press Alt+Q, talk naturally, and your sentences land straight in the document without switching windows</span><span class="caret"></span>
                  </p>
                </div>
              </div>
              <div class="hero-pill-anchor">
                ${pillWithRipplesHtml({ width: 356, startGap: 18, step: 24 })}
                ${desktopUnderbarHtml({ lang: 'EN', mode: 'Live', timer: '0:14' })}
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
  {
    id: 'eqho-02-every-app',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="split-layout">
          <div class="copy-col">
            <h1 class="headline">Write faster<br>in every app.</h1>
            <p class="subtitle">Draft emails, docs, code comments,<br>and messages by voice. Optional<br>offline AI Proofread cleans pauses.</p>
          </div>
          <div class="stage-col">
            <div class="cascade-stage">
              <div class="cascade-stack">
                <div class="app-card tier-1">
                  <div class="card-bar">
                    <span class="card-bar-left"><span class="ph">${PH.envelope}</span> Mail Draft</span>
                    <span class="card-bar-meta">To: Product Team</span>
                  </div>
                  <div class="card-content">
                    Hi everyone, sharing the updated launch timeline before Friday's review...
                  </div>
                </div>
                <div class="app-card tier-2">
                  <div class="card-bar">
                    <span class="card-bar-left"><span class="ph">${PH.doc}</span> Project Notes</span>
                    <span class="card-bar-meta">Saved locally</span>
                  </div>
                  <div class="card-content">
                    1. Confirm all 32 offline languages pass QA. 2. Package Windows and Linux builds.
                  </div>
                </div>
                <div class="app-card tier-3">
                  <div class="card-bar">
                    <span class="card-bar-left"><span class="ph" style="color:#58B8FF;">${PH.code}</span> Team Message</span>
                    <span class="card-bar-meta">Direct input · No copy-paste</span>
                  </div>
                  <div class="card-content front">
                    Let's ship the offline Audio tab today and keep local AI proofreading optional so everyone chooses speed or polish.<span class="caret"></span>
                    <div class="proofread-footer">
                      <span class="pr-active"><span class="ph" style="font-size:16px;">${PH.sparkle}</span> Local AI Proofread · Light Fix</span>
                      <span>Stitches pauses and self-corrections offline</span>
                    </div>
                  </div>
                </div>
              </div>
              <div class="cascade-pill-anchor">
                ${pillWithRipplesHtml({ width: 320, startGap: 16, step: 22 })}
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
  {
    id: 'eqho-03-audio-files',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="split-layout">
          <div class="copy-col">
            <h1 class="headline">Turn any recording<br>into text.</h1>
            <p class="subtitle">Transcribe meetings, lectures, and<br>voice memos offline. Auto-detects<br>language and exports in one click.</p>
          </div>
          <div class="stage-col">
            <div class="ui-stage">
              <div class="ui-frame-3d audio-bg-frame">
                <img src="${capDataUri('store_audio_dark_2x.png')}" alt="Eqho Audio tab" />
              </div>
              <div class="audio-fg-card">
                <div class="audio-fg-top">
                  <div class="audio-file-id">
                    <div class="audio-file-icon"><span class="ph">${PH.fileAudio}</span></div>
                    <div>
                      <div class="audio-file-name">team_meeting.m4a</div>
                      <div class="audio-file-meta">14:28 · Auto-detect: English · Global Ultra</div>
                    </div>
                  </div>
                  <div class="audio-done-tag">Transcribed offline</div>
                </div>
                <div class="audio-fg-transcript">
                  "Action items from today's product review: finalize the 32 offline languages, keep local proofreading optional, and ship the new Audio tab."
                </div>
                <div class="audio-fg-footer">
                  <div class="fmt-list">
                    <span class="fmt-tag">WAV</span>
                    <span class="fmt-tag">MP3</span>
                    <span class="fmt-tag">M4A</span>
                    <span class="fmt-tag">OGG</span>
                    <span class="fmt-tag">FLAC</span>
                  </div>
                  <div class="export-mini-row">
                    <span class="export-mini-btn">Word</span>
                    <span class="export-mini-btn">.md</span>
                    <span class="export-mini-btn">.txt</span>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
  {
    id: 'eqho-04-languages-models',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="top-header-layout">
          <div class="header-row">
            <h1 class="headline">32 languages, all offline.</h1>
            <p class="subtitle">Simple Light and High quality models,<br>plus Cyrillic and Latin script switching.</p>
          </div>
          <div class="lang-models-body">
            <div class="lang-grid-card">
              <div class="lang-grid-head">
                <span class="lang-grid-title">
                  <span class="ph" style="font-size:20px;color:#58B8FF;">${PH.globe}</span>
                  32 Verified Dictation Languages
                </span>
                <span class="lang-grid-sub">Multi-script Cyrillic/Latin · Starred Favorites</span>
              </div>
              <div class="lang-grid-4x8">
                ${LANGUAGES_32.map(
                  ([code, name], idx) => `
                  <div class="lang-cell ${idx === 0 ? 'highlight' : ''}">
                    <span class="lang-iso">${code}</span>
                    <span class="lang-name">${name}</span>
                  </div>`,
                ).join('')}
              </div>
            </div>
            <div class="models-stage-3d">
              <div class="ui-frame-3d models-frame">
                <img src="${capDataUri('store_models_dark_2x.png')}" alt="Eqho Models tab" />
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
  {
    id: 'eqho-05-privacy-offline',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="privacy-layout">
          <div class="privacy-head">
            <h1 class="headline">Your voice never<br>leaves your PC.</h1>
            <p class="subtitle">Speech recognition and optional AI proofreading run strictly on your hardware.</p>
          </div>
          <div class="privacy-center">
            <div class="local-compute-strip">
              <span class="local-compute-dot"></span>
              <span class="ph" style="font-size:19px;color:#58B8FF;">${PH.gpu}</span>
              <span>Local Vulkan GPU &amp; Fast ONNX CPU</span>
              <span style="opacity:0.35;">|</span>
              <span>Zero Network Required</span>
            </div>
            ${pillWithRipplesHtml({ width: 520, startGap: 22, step: 30 })}
          </div>
          <div class="proof-grid">
            <div class="proof-item">
              <div class="proof-icon"><span class="ph">${PH.mic}</span></div>
              <div>
                <div class="proof-title">Zero uploads.</div>
                <div class="proof-desc">Your voice never touches a server, and private pastes stay out of Win+V history.</div>
              </div>
            </div>
            <div class="proof-item">
              <div class="proof-icon"><span class="ph">${PH.cpu}</span></div>
              <div>
                <div class="proof-title">Works completely offline.</div>
                <div class="proof-desc">Download a model once and dictate anywhere with Wi-Fi turned off.</div>
              </div>
            </div>
            <div class="proof-item">
              <div class="proof-icon"><span class="ph">${PH.check}</span></div>
              <div>
                <div class="proof-title">No subscription.</div>
                <div class="proof-desc">Free for 60 min every 7 days, or unlock Unlimited once for $9.99. No account.</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
  {
    id: 'eqho-06-history-export',
    html: () => `
      <div class="slide">
        ${brandMarkHtml()}
        <div class="split-layout">
          <div class="copy-col">
            <h1 class="headline">Every dictation,<br>saved offline.</h1>
            <p class="subtitle">Search past notes, compare<br>Proofread vs Original, and export<br>straight to your favorite editor.</p>
            <div class="history-caption-list">
              <div class="history-point">
                <span class="history-point-ico"><span class="ph">${PH.sparkle}</span></span>
                <span>One-click Proofread | Original switch</span>
              </div>
              <div class="history-point">
                <span class="history-point-ico"><span class="ph">${PH.fileDoc}</span></span>
                <span>Send straight to Word, Markdown, or custom apps</span>
              </div>
              <div class="history-point">
                <span class="history-point-ico"><span class="ph">${PH.history}</span></span>
                <span>Optional saved WAV clips &amp; Recently Deleted</span>
              </div>
            </div>
          </div>
          <div class="stage-col">
            <div class="ui-stage">
              <div class="ui-frame-3d history-frame-3d">
                <img src="${capDataUri('store_history_dark_2x.png')}" alt="Eqho History tab" />
              </div>
            </div>
          </div>
        </div>
      </div>
    `,
  },
];

const wrapDoc = (body) => `<!doctype html>
<html>
<head>
<meta charset="utf-8" />
<style>${baseCss}</style>
</head>
<body>${body}</body>
</html>`;

async function main() {
  const browser = await chromium.launch({ headless: true });
  try {
    const hdPaths = [];
    for (const s of slides) {
      // 1920x1080 (1x)
      const ctx1 = await browser.newContext({ viewport: { width: 1920, height: 1080 }, deviceScaleFactor: 1 });
      const page1 = await ctx1.newPage();
      await page1.setContent(wrapDoc(s.html()), { waitUntil: 'load' });
      await page1.evaluate(() => document.fonts.ready);
      const hdFile = join(out, `${s.id}-1920x1080.png`);
      await page1.screenshot({ path: hdFile, type: 'png' });
      hdPaths.push({ id: s.id, file: hdFile });
      await ctx1.close();

      // 3840x2160 (4K Store master via 2x deviceScaleFactor)
      const ctx2 = await browser.newContext({ viewport: { width: 1920, height: 1080 }, deviceScaleFactor: 2 });
      const page2 = await ctx2.newPage();
      await page2.setContent(wrapDoc(s.html()), { waitUntil: 'load' });
      await page2.evaluate(() => document.fonts.ready);
      const uhdFile = join(out, `${s.id}-3840x2160.png`);
      await page2.screenshot({ path: uhdFile, type: 'png' });
      await ctx2.close();
      console.log(`rendered ${s.id} (1080p + 4K)`);
    }

    // Overview Contact Sheet (2x3 grid of all 6 slides side by side for visual QA)
    const sheetCtx = await browser.newContext({ viewport: { width: 1920, height: 1840 }, deviceScaleFactor: 1 });
    const sheetPage = await sheetCtx.newPage();
    const tiles = hdPaths
      .map(({ id, file }) => {
        const b64 = readFileSync(file).toString('base64');
        return `<div class="tile"><img src="data:image/png;base64,${b64}" /><div class="cap">${id}</div></div>`;
      })
      .join('');
    await sheetPage.setContent(
      `<!doctype html><html><head><style>${fontCss}
        html,body{margin:0;padding:0;background:#07090E;font-family:"Inter",sans-serif;color:#D4DFEE;}
        .wrap{padding:36px 40px;display:flex;flex-direction:column;gap:24px;}
        .hdr{display:flex;justify-content:space-between;align-items:baseline;}
        .hdr h1{margin:0;font-size:28px;font-weight:700;color:#F6F9FF;letter-spacing:-0.02em;}
        .hdr span{font-size:15px;color:#8799B5;}
        .grid{display:grid;grid-template-columns:repeat(2,1fr);gap:24px;}
        .tile{background:#10141F;border:1px solid rgba(255,255,255,0.12);border-radius:14px;padding:12px;display:flex;flex-direction:column;gap:8px;}
        .tile img{width:100%;height:auto;border-radius:8px;display:block;}
        .cap{font-size:14px;font-weight:600;color:#A5B5CE;}
      </style></head><body>
        <div class="wrap">
          <div class="hdr"><h1>Eqho 0.10.0 Desktop Store Slideshow Contact Sheet</h1><span>6 Slides · 1920x1080 &amp; 3840x2160 · Obsidian &amp; Sapphire</span></div>
          <div class="grid">${tiles}</div>
        </div>
      </body></html>`,
      { waitUntil: 'load' },
    );
    await sheetPage.evaluate(() => document.fonts.ready);
    await sheetPage.screenshot({ path: join(out, '00_overview_contact_sheet.png'), type: 'png' });
    await sheetCtx.close();
    console.log('rendered 00_overview_contact_sheet.png');
  } finally {
    await browser.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
