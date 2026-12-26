# Eqho for Android: redesign spec (source of truth for the build)

Decided by the owner on 2026-12-15 / 16. Images are in `images/` (open `images/final-board.png` first). The exact
sizes, colors and structure of every screen are in `board/board.html` (read it as code: 1 CSS px = 1 dp, 1 sp = 1 px
of font size). The Android code lives in `mobile/android/app/src/main/java/xyz/damt/eqho/`.

## Hard rules for every screen
- **Base:** keep the current app look (dark theme first, light theme must also work). Only change what this spec says.
- **No green, no yellow, anywhere.** Blue family (`accentFill` 0xFF0078D4 in both modes, `accentLine` 0xFF58A6FF on dark and 0xFF0969DA on light; navy 0xFF1A489B is gone since 2026-12-24), greys, and red (`error`) only for real problems.
- **No full-width big blue buttons.** Buttons are compact (34 dp high, 30 dp small), radius 10. Exceptions: the two equal-width buttons in the bottom sheet / onboarding bar (44 dp high, equal width, 10 dp gap).
- **Icons are Phosphor** (`res/font/phosphor.ttf`). The glyphs are in `ui/EqhoIcons.kt` (`PhosphorGlyph`). The font also supports
  ligatures, so an icon can be drawn by its name (for example `Text("palette", fontFamily = Phosphor)`); test it on a real device. Add new
  glyphs to `PhosphorGlyph`. Never hand-draw icons. No decorative icons, no italics.
- **No orphan words.** Wrapped text must be balanced: use `LineBreak.Balanced`/`Heading` (androidx.compose.ui.text.style.LineBreak) where available, otherwise insert manual breaks for the few strings affected.
- **Touch targets at least 48 dp** (use `minimumInteractiveComponentSize()` or padding around smaller visuals). Every icon-only control needs a `contentDescription`.
- **Motion is rare and respects reduce-motion** (`Settings.Global.ANIMATOR_DURATION_SCALE == 0f` means static).
- Text sizes: page title 18 sp semibold, card title 15 sp semibold, row title 14 sp medium, helper 12 sp muted, section label 11 sp semibold uppercase 0.07 em tracking. Screen margin 16 dp, card gap 8 dp, card radius 12 dp, row padding 11 dp x 14 dp.

## Calmer look (owner-approved 2026-12-24, code 46)

**Replaces everything below wherever they differ.** Same rules as the desktop cards (`docs/ai/BRAND_STYLE_GUIDE.md`, model cards and selected rows).

- Blue only for: wordmark, status dot, selected tab, switches that are on, sliders and progress, small check marks, favourite stars, the current bar in a chart, and the one main button of a sheet or guide page.
- Neutral: card outlines (brighter when chosen), titles, icons, links in rows, filter chips.
- The one action of a card is `EqhoNeutralButton` (white on dark, grey on light). "Unlock" is an outline button until the free minutes are used up.
- No line under the header. The dot alone shows the state; content fades out below the header.
- Dictate: finish setup, your numbers, one card for language and model (opens the Language tab), one card with scratchpad and last dictation (on trial since 2026-12-24; two lines and Copy, tap opens History, audio files are skipped, switch in Settings > Data and privacy; hidden while the scratchpad is in use), free version (title and minutes beside Unlock, bar below). Live streaming, floating button, Auto-Insert and mic button are only in Settings.
- Language: the two quality cards share one row (icon tile and state on top, then name, one line, size). Under 340 dp width or above 1.15 text size they go under each other. The note sits below and points at the chosen card.
- Settings rows that open something: `caret-right` stays in Eqho, `arrow-up-right` leaves it (browser or Android settings). No "Open" word; the whole row is the tap target.
- Section titles carry a small grey icon, as on the desktop: Dictation language `translate`, Quality `waveform`, Downloaded `hard-drives`, Transcribed files `file-audio`. Settings pages have none, because the capsule above them already shows their icon.
- Downloaded: one line per model (name, info button, Remove). Size, model name, licence and "Also used by" are behind the info button. Only an "Old download" shows its size, because it has no info button.
- Chips: 48 dp high tap area, but the press shows only inside the chip (`EqhoTapArea`).
- Logo and icon mark: `EqhoColors.logo` (`#3DB2FF` on dark, `#0078D4` on light), never two blues. The header shows the real wordmark file at 29 dp height and an 8 dp status dot in the accent colour (`accentLine`).
- Tab names grow with the text size only up to 1.1, so all four stay in reach.

## 1. Header (all main screens)
Layout: wordmark `eqho` (30 sp light, accentLine) + **status dot** (10 dp) right after it; at the right the two circle buttons (40 dp, 1 dp border): theme (Phosphor `sun`/`moon`) and settings (`gear-six`). Under the header a **2 dp full-width line**.
- The line is ONE gradient from `accentFill` to `accentLine`, left to right, over the full width. Nothing else (no fading, no extra color).
- Status states (a single `EqhoStatus` derived from app state, shown by dot + line):
  1. **READY**: solid `accentLine` dot; full gradient line, still.
  2. **LISTENING** (in-app dictation active): dot with soft pulsing halo; the line's SAME two colors slide along the bar (move the existing gradient; never add a color).
  3. **WORKING** (model download or audio-file transcription): ring dot (border `accentLine`, open at the top, may rotate); the line is a progress bar: the gradient fills to the progress fraction, the rest is `borderSubtle`.
  4. **SETUP NEEDED** (no mic permission or no model): hollow dot (1.5 dp `textSubtle` border); the line fills to steps done out of 2 (mic, model).
  5. **PROBLEM** (for example a failed download): solid `error` dot; line `error` at 60%/15% alpha. Tap shows the reason and one action (Retry).
- Tap the dot: a small popup (arrow up, `surfaceTertiary` bg): bold line + muted line + optional link action ("Finish setup >", "Retry >").
- Never color alone: each state has its own dot shape; provide `contentDescription`/semantics ("Eqho status: ready").
- Motion (only when not reduce-motion): idle is completely still. One slow slide of the line colors when status becomes READY after launch/setup and when a dictation ends. LISTENING/WORKING may move. Never loop while idle.

## 2. Bottom navigation (floating pill, as today)
Tabs: **Dictate** (microphone), **Models** (stack), **Audio** (waveform), **History** (clock-counter-clockwise). The selected tab is a neutral `navSelected` pill (`#373737` on dark, white on light; no blue since 2026-12-24) with icon + label; the others show label only. The old name "General" is replaced by "Dictate" everywhere (code, strings, analytics keys stay as they are).

## 3. Dictate tab (was General)
Order, top to bottom:
1. **Finish setup card** (only while setup is incomplete): title "Finish setup", counter "1 of 2"; rows: Microphone ("To hear you dictate", button Allow) and Offline model ("181 MB, stays on your phone" + link "Choose another model", button Download). A done step shows a filled `accentLine` circle with a Phosphor `check`. Replaces the two old yellow notice cards (`EqhoNoticeBanner` WARNING usage must disappear from this screen). While downloading, the model row shows progress. When both are done the card disappears.
2. **Scratchpad** card, exactly like today ("SCRATCHPAD" header, placeholder "Tap to test dictation...") plus a **Clear** link at the top right. No big button. Dimmed with text "Available after setup." until setup is done.
3. **Speech** card: rows Language (select), Model (select; show "No model yet" when none is installed), Live streaming ("Words appear as you speak", switch).
4. **Floating button** card (rename from "Floating Pill"): row "Floating button" ("Shows only while you type", switch); a dismissible explanation box (real pill preview: tile > pill with cross and check, caption "Tap the button to dictate. The check inserts the text, the cross cancels.", small close X at its top right). After closing, the card header shows a "How it works" link that brings it back (persist the choice); row "Auto-Insert" ("Types straight into the text box"; value "On" as plain bold text, or an Enable button when off); row "Mic button" ("Tap to start and stop, or hold to talk", segmented Tap | Hold).
5. **Free allowance** slim card: "Free this week: 0 of 60 min", link "Unlock · $x.xx", 4 dp progress bar with the gradient.

## 4. Models tab
No page title or subtitle. Group labels "English optimized" and "Multilingual · 21 verified". Each model row: **title** (+ small tags like EN, "11 languages"), directly under it the **description** (12 sp muted), and at the bottom the **size** (11.5 sp dim; "Installed, active" is shown here too). Compact secondary "Download" button on the right ("Remove" link for installed, "Cancel" while downloading with a thin progress bar). The recommended model has a Phosphor `seal-check` icon (accentLine) next to its name; tapping it opens a small bubble "Recommended for your phone / Fast, great everyday accuracy, and it fits this phone's memory." (dismiss on outside tap). Footer line "Models use X MB of your storage."

## 5. Audio tab
No page title or subtitle. One card: icon (Phosphor `waveform` in accentLine, 36 dp tile), title "Transcribe audio files", one line "Voice notes and recordings, offline.", Model and Language selects side by side (small label above value), a muted formats line "WAV MP3 M4A OPUS OGG FLAC" and a compact "Choose file" button at the right. Below: label "Transcribed files" and the list; each item: file name + date, 2-line text, `2:14 · English`, and the actions row at the RIGHT: Delete (muted), Export .txt (muted), **Copy** (small secondary button, the rightmost = nearest the thumb).

## 6. History tab
Search field (Phosphor `magnifying-glass`), then a chip row that STARTS with a **Filters** button (Phosphor `funnel`, count badge) followed by quick chips (Today, Dictation, Audio). The Filters button opens a bottom sheet: Date (Any time, Today, This week, This month, Pick dates), Source (Dictation, Audio files), Language (select), Length (Any, Under 10 s, 10 s to 1 min, Over 1 min), Sort by (Newest, Oldest, Longest), and two EQUAL-width buttons "Reset" and "Show N results". Items: meta line (`14:32 · English · 6 s` + delivery method at the right), 2-line text, actions at the RIGHT: Delete (muted) then **Copy** (rightmost). Footer "Stored only on this phone" + link "Recently deleted (N)".

## 7. Settings
Opened by the gear. The list page: title row (round back button + "Settings"), then ONE card of five rows, each with a free Phosphor icon (NO box around it) in accentLine, title, one-line summary, caret: Appearance (`palette`), Dictation (`microphone`), Keyboard (`keyboard`), Data and privacy (`shield-check`), Help and about (`info`).
Inside a section, the top row is a **menu pill** (like the bottom navbar): a round back button + a pill with 5 items; the open section shows icon + name on a `navSelected` pill in the same colors as the tab bar, the others are icon-only; one tap switches section. Sections (all real settings from `SettingsTab.kt`):
- **Appearance**: Look: Theme (System/Light/Dark), Touch feedback (haptics; if system haptics are off show a neutral inline link "Open Android settings", never a yellow box). Floating button: Show floating button, Only while I am typing.
- **Dictation**: How it listens: Mic button (Tap | Hold; this was mislabeled "Voice Keyboard"), Live streaming, Stop when I pause, Pause length (slider), Mic sensitivity (slider). Clean-up: Remove filler words, Voice commands. Advanced: Free memory when idle (select), GPU acceleration (Vulkan, experimental).
- **Keyboard**: Auto-Insert (On/Enable), **Eqho keyboard** (the new short name; button "Switch keyboard"), Switch back after dictating, Input settings (button).
- **Data and privacy**: Deleted dictations (auto-clear select), Offline models (size + Manage), Share anonymous stats (switch; only in the play flavor). When on: "Your anonymous ID" (monospace) with a small copy icon at its right, ONE button "Request deletion", one line "A random number, not linked to you. It lets us delete your data if you ask. Turning sharing off clears it." (keep the existing DeletionRequest logic.)
- **Help and about**: Setup guide (Open), Voice test (Open), Eqho Unlimited (free minutes, Unlock button, Restore purchase), About (Version, Privacy policy, Open-source licenses, Made by damt.xyz).
- **Sliders** (Pause length, Mic sensitivity): value text at the right of the title (`0.9 s`, `60%`), track filled with the blue gradient (`#0078D4` to `#3DB2FF`, the two logo blues, the same in both modes and for every progress bar since 2026-12-24), white thumb, end words under the track (Quick/Patient, Low/High), and a bubble above the thumb with the value while dragging.

## 8. Onboarding (six pages)
Top: progress dots (active one is a 22 dp pill) and "Skip". **Page content is vertically centered** between the top bar and the bottom bar. The bottom bar always has equal-width buttons (44 dp): "Back" (secondary) + "Continue" (primary); page 1 has one "Get started"; the last page has "No thanks" + "Share anonymously".
1. **How it works**: wordmark, "Speak anywhere. 100% offline.", "Tap the Eqho button above your keyboard, then talk." and an ANIMATED demo (see `images/onboarding-page1-animation.mp4`, about 10 s loop): keyboard slides up, the Eqho button appears, a tap ripple, it opens into the pill with cross and check, words appear live (blue), a tap ripple on the check, the words turn white, the button returns. Three step chips (1 Tap, 2 Speak, 3 Check) highlight in sync with a caption. Reduce-motion: show the final frame still.
2. **The Eqho keyboard**: "Or use the Eqho keyboard", "A keyboard like the one you know, with a talk button built in.", animated the same way with the keyboard demo.
3. **Permissions** ("Allow three things / Once. You can change them later."): group "Required": Microphone (Allow); group "Optional": Floating button (Open Settings), Auto-Insert (Enable). Keep the existing accessibility disclosure dialog.
4. **Model** ("Choose a model / Downloaded once over Wi-Fi. After that, dictation works offline."): Language select + the recommended model row preselected + "Choose another model".
5. **Try it** (the existing live sandbox): "Three quick steps": 1 Tap the box below, 2 Tap the floating Eqho button, 3 Say a sentence, then tap the check; then the scratchpad.
6. **Anonymous stats** (play flavor only): "Help make Eqho better / Optional. Anonymous, and off until you say yes.", rows Shared / Never collected (short texts in the board), link "See exactly what is sent".

## 9. Eqho Unlimited (unlock): bottom sheet that grows to the full screen
What happens after "Unlock" is described in `docs/ai/DECISIONS.md` ("one living infinity sign", 2026-12-26).
A bottom sheet (handle, rounded 24 dp top corners): the small living infinity sign without a box, title "Eqho Unlimited", message ("You used your 60 free minutes this week. They reset in 3 days." when the limit is reached, otherwise "Use Eqho as much as you like."), the price row, two check lines ("No weekly limit for dictation and voice notes", "Pay once, no subscription, no ads"), two EQUAL buttons "Not now" + "Unlock · $price", and the footer "One-time purchase through Google Play" + link "Restore purchase". All centered on one axis.
**Launch discount:** regular price is $7.99; the launch price is $4.99. When Play reports a discount (an offer cheaper than the full price), the price row shows the full price struck through (`$7.99`), the current price large (`$4.99`) and a tag "Launch price", and the footer starts with "Launch price, for a limited time". Never hardcode prices: use the formatted prices Play Billing returns (the app already selects the lowest offer; see `entitlement/` and `EqhoBillingConfig`).

## 10. Eqho keyboard (new input method, phase 1)
A typing keyboard in the Gboard layout (dark, 46 dp keys, 4 rows: letters, shift/backspace, ?123/comma/emoji key/space/period/enter) plus a slim 48 dp row above it: a language chip at the left (stand-in; the left slot is reserved for AI proofreading later) and the **Eqho button** at the right (a 64 x 34 dp capsule with the Eqho mark). Tap it: the keys dim (stay in place), the row shows "Listening", a round X (cancel) and a blue capsule with moving bars; tap the capsule to finish (text is inserted at the cursor), the X throws the words away. Reuse the existing dictation controller (`ime/DictationSessionController.kt`). Phase 1 scope: letters, shift/caps, symbols layers, backspace (with repeat), enter (honoring the editor action), space, comma, period, key pop-up, haptics setting. NOT in phase 1: autocorrect, word suggestions, swipe typing, emoji picker, multiple languages. Never log or store what is typed; password fields behave as a normal keyboard but never save history.

## Definition of done for each task
Unit tests and lint pass for both flavors (`testPlayDebugUnitTest testFossDebugUnitTest lintPlayDebug lintFossDebug`), no new warnings from these changes, no hardcoded colors outside the theme, dark and light both checked.
