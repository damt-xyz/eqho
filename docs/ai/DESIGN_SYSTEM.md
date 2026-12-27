# Eqho Design System (v0.4.0 — Toolcraft-inspired)

> Source of truth for values: `src/theme.py`. This file owns the *laws* — how tokens are used. The look is inspired by the design language of `@pixel-point/toolcraft` but is a 100% original implementation (see DECISIONS.md — their license forbids code reuse). Both themes share the same geometry; only palettes differ.

## Tokens

- **Radii:** `RADIUS_SM=4` (buttons/inputs/chips) · `RADIUS_MD=6` (dropdown popups/menus) · `RADIUS_LG=8` (cards/panels) · `RADIUS_XL=12` (overlay bar, large containers).
- **Accent:** Eqho blue `#58a6ff` (dark) / `#0969da` (light). Toolcraft-blue `#0c8ce9` is a deliberate one-line swap option, commented in theme.py. Text ON the accent fill uses the `on_accent` slot — never hardcode white.
- **Type:** Inter, via **`theme.font(size, weight)` only** — no inline font tuples anywhere in `src/ui/` (grep enforced). Scale: xs 10 / sm 11 / base 13 / lg 15 / xl 17 / 2xl 20. Dense, pro-tool sizing: controls use `sm`, body `base`.
- **Spacing:** xs 4 / sm 8 / md 12 / lg 16 / xl 24 / 2xl 32. **Law:** card/section horizontal inset from tab edge = `md`; row padding inside a card = `md`; gap between sections = `lg`. Single-column and grid layouts use the SAME padding (that inconsistency was deferred issue e).
- **Palettes** (`ThemeColors`): DARK = near-black ramp `#0a0a0b` canvas / `#151517` cards+sidebar / `#1f1f23` inputs / `#29292e` hover / hairlines `#2a2a30` (controls) + `#232327` (cards) / text `#f5f6f8` · `#a1a1aa` · `#85858f`. LIGHT = `#f5f6f8` canvas / white cards / `#ecedf0` inputs / hairlines `#d4d6dc` + `#e4e6ea` / text `#1a1c1f` · `#4b4f58` · `#74747e`. All UI reads `colors.<slot>` — zero hex literals outside theme.py.

## Components

- **Desktop app (Rust and Slint):** all colors come from `rust/apps/eqho/theme/tokens.toml`. Tab bar, segmented choices and chosen cards use `nav-bg`, `nav-border`, `nav-selected` and `selected-outline`; a chosen button without a grey tray around it uses `choice-selected`; the square behind an icon on a card uses `icon-tile` and `icon-tile-hover`; gradients run from `accent` to `accent-bright`. A slider with a `default-value` shows a small "Reset" beside its value while it differs. The palettes in this file's token list above belong to the old Python app.

- **Bars of "Your activity" (owner decision, 2026-12-27):** today is `chart-strong`, the days before are `chart-soft`, a paler but clearly blue tone. The values are those of Eqho for Android (`EqhoTheme.kt`); change both or none. A day without words is a thin `border` line.

- **Cards:** `RADIUS_LG`, `border_width=1`, `border_color=colors.border_subtle`. Hairline-bordered panels, no shadows (customtkinter can't).
- **Buttons** (recipes in `src/ui/widgets.py`): `primary_button` (accent fill, `on_accent` text), `secondary_button` (bg_tertiary + 1px border), `ghost_button` (transparent + hover). Height 28, `RADIUS_SM`, `font("sm")`.
- **ThemedDropdown** (`src/ui/widgets.py`): closed state = 1px-bordered frame, value left, chevron `▾` pinned right; popup = `RADIUS_MD` + 1px border + DWM rounding, ≤8 items visible then scrolls; keyboard: Up/Down/Enter/Escape, selected item scrolled into view.
- **Voice note button and card (Windows):** button 40 px round, with Phosphor's "article-ny-times" bold (owner decision, the same icon as on Android). The icon has the text color, white in dark mode, and turns blue under the mouse (owner decision, 2026-12-24). Opens to 112 px with "Transcribe" on hover, 6 px beside the icon and centered by its letters, stands 4 px beside the last button of the chat or the message and never on the chat's own buttons. Card 372 px wide, radius 18, two-line heading (name 15 px semibold, place and language 13 px muted), text 16 px, buttons 34 px high. A note whose text is there has a grey icon with a 12 px check mark circle in `#0078D4` at its bottom right, and says "Show text" on hover (owner decision, 2026-12-24, the same as on Android). The card can be dragged by any free spot, and folds to a 272 x 52 px bar with the heading; its top right corner stays in place, so the same spot opens it again. In the card only the icon is blue, and Eqho's sound wave while it listens. All sizes grow with the scaling of the screen.
- **Overlay:** frameless, `overlay_*` slots, DWM-rounded, pulsing accent dot (650 ms), alpha fade in/out.

## Layout laws

- **Setting rows STACK**: label + description with the control below, left-aligned (`_setting_row`). Never side-by-side — controls crush into labels at narrow widths (Daniel, v0.6.2).
- **UI zoom**: `settings.ui_scale` (default 1.5) drives `ctk.set_widget_scaling` + `set_window_scaling`; responsive breakpoints multiply by the scale. Zoom control lives in General → Interface.
- **Logo assets are mode-named**: `*_dark.png` = shown IN dark mode (lighter art). `logo/new logo/` sources use the same convention — `make_icons.py` copies same-name. Verified by pixel luminance 2026-07-10; don't swap.
- **Logo color (owner decision, 2026-12-24)**: one color for all parts of the wordmark and the icon, `#3db2ff` in dark mode and `#0078d4` in light mode, as on Android. No second blue for the q or the bar in the icon. The icon files come from `tools/make_icons.py`, the Store tiles from `packaging/windows/generate_assets.py`, the website uses `--logo`. In the app it is the token `logo`, and the same two values stand in `logo.rs`; keep both the same.


- Dashboard 720×520 (min 600×420); 170px fixed sidebar (`bg_secondary`); content = one scrollable tab at a time.
- **Breakpoints on content-area width** (sidebar excluded): `BP_2COL=560`, `BP_3COL=900` → 1/2/3 columns.
- Every tab records the column count it was built with; `_show_tab` rebuilds a tab whose count is stale (fixes deferred issue d — no more resize+re-click).

## Theming model

- dark / light / system, persisted; pill switcher at sidebar bottom (active segment = accent fill + `on_accent` text).
- App UI resolves "system" via `AppsUseLightTheme`; the **tray icon** follows `SystemUsesLightTheme` (taskbar key) and re-polls it every 15 s to catch live theme flips.
- **Title bar:** `DwmSetWindowAttribute` attr 20 (fallback 19) matches the title bar to the theme; title-bar icon is theme-matched and set via `after(260ms)` to outlast CTkToplevel's own deferred icon call (that race was deferred issue b).
- Theme switch = full rebuild (`_rebuild_ui`) + title bar + icon re-application.

## customtkinter limits (don't fight these)

No shadows, no blur/acrylic/mica, no gradients (image-only), whole-window alpha only. DWM calls (rounding, dark title bar) are the sanctioned escape hatch — pattern in `src/ui/win32.py` and `overlay.py`.
