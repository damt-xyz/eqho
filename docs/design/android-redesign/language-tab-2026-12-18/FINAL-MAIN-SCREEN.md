# Language tab, main screen: final design (owner-approved 2026-12-18, mock v19)

Pictures next to this file: `final-v19-light.png`, `final-v19-dark.png` (six states each: ready, download needed, downloading, not enough storage, a 4 GB phone, download stopped).
This file replaces the main-screen parts of `README.md` in this folder (status card, quality chip, gradient meter, seven-state status card are RETIRED). Not drawn yet: the language sheet and the one-card layout for languages that have a single quality. Do not invent them; ask.

## Layout, top to bottom
1. Header as today (logo, dot, theme button, settings button, gradient line).
2. Label `DICTATION LANGUAGE` (small caps, muted). Language box: own name (24 sp, semibold) + English name (13 sp, muted, only when different) + caret. Quiet look: surface fill, hairline border, no shadow, no quality chip, no bar.
3. Label `QUALITY`. Two cards side by side, 10 dp gap, equal width, 16 dp radius, 14 dp top / 12 dp side / 10 dp bottom padding.
4. Notification box under the cards, only when there is something to say (see below).
5. Label `DOWNLOADED`: one row per downloaded model (name, size, Remove). Keep the (i) / details access so the model credits stay reachable.

## Card anatomy (a 2-column grid, the same at top and bottom)
- Column 1 is a 20 dp icon, gap 8 dp, column 2 is text. Everything in column 2 starts on the same vertical line.
- Top row: indicator (column 1) + title (column 2, 15 sp, 600). Under it: description (12.5 sp, muted) on the column-2 line. Texts: Standard "Fast and small" for English, otherwise "Smaller file"; High quality "Most accurate".
- Bottom row, anchored to the card bottom so both cards line up: icon column + text column. Content depends on the state.
- Cards never show shadows. Titles and names are never truncated or wrapped to a lone word.

## Card states (indicator, outline, bottom row)
| State | Indicator | Outline and fill | Bottom row |
|---|---|---|---|
| Idle, not downloaded | empty grey ring | hairline, no fill | grey download icon + size (e.g. `181 MB`) |
| Idle, downloaded, not selected | empty grey ring | hairline | text `Downloaded` (grey) |
| Chosen, needs a download | empty blue ring | blue 1 dp outline | blue download icon + size; the box "needs a download" opens |
| Downloading | blue ring that FILLS with the percentage | blue 1 dp outline | size only (grey), no icon; progress lives in the box |
| Active and ready (the model dictation uses) | blue check-circle | blue 1.5 dp outline, brightest fill (white in light, lifted fill in dark) | text `In use` (blue, 600) |
| Error (no storage, not enough RAM, download stopped) | grey ring | BLUE 1.5 dp outline (shows which card the box is about), transparent fill | everything inside greyed: title, description, icon and size or reason (e.g. chip icon + `Needs 6 GB RAM`) |
Rules: strong contrast (bright fill, check, bold, blue text) only for the active and ready card. Blue means: the chosen card (outline, ring, title, its download) and the card name inside notification titles. Everything else is grey.
`In use` = this model is what dictation uses now. `Downloaded` = stored on the phone, works offline, not the one in use. While a new language downloads, dictation keeps using the previous model and no card of the new language says `In use`.

## Notification box (the temporary box under the cards)
Plain box (surface fill, hairline border, 14 dp radius, no shadow, no pointer, no coloured edge). Left: one signature icon per kind (22 dp, ALL the same neutral text colour). Title = card name in blue bold + the rest in regular weight, ONE line (never an orphan word). Body lines are separate strings, one sentence each. Close `×` top right. Action text at the bottom right (blue, 600), never repeats the size.
| Kind | Icon (Phosphor) | Title | Body | Action |
|---|---|---|---|---|
| Needs a download (opens when a card whose model is not on the phone is chosen; nothing downloads by itself) | `cloud-arrow-down` | **High quality** needs a download | Tap the download button on the card. / Or tap Download below. | Download |
| Downloading | `download-simple` | Downloading **High quality** | `270 MB of 640 MB` / Keeps going if you leave the app. + 5 dp gradient progress bar | Cancel |
| Not enough storage | `hard-drives` | **High quality** needs storage | It needs 640 MB of free storage. / This phone has 310 MB free. | Free up space |
| Not enough RAM | `memory` | **High quality** needs more RAM | It needs a phone with 6 GB of RAM. / This phone has 4 GB of RAM. | none |
| Ready (shown once) | `check-circle` | **High quality** is ready | Works offline. | none |
| Slow on this phone (only after real measurements) | `gauge` | **High quality** is slow | Answers take about 5 seconds on this phone. / Standard is faster. | Switch to Standard |
| Download stopped | `wifi-slash` | **High quality** download stopped | Check the connection. | Try again |
The box closes on `×`, when the download starts (it becomes the downloading box), when another card is chosen, or after "ready" is shown once. The card name in the title is the card the box talks about. "RAM" and "storage" are always spelled out because "6 GB" alone reads as storage. The numbers on the card are phone memory sold sizes: show the nearest sold size (2, 3, 4, 6, 8, 12, 16 GB), not the raw reading.

## Download ring (animation)
The chosen card's indicator becomes a ring that fills clockwise with the real download percentage, in step with the bar in the box (one source of truth). Before the first byte (connecting) it rotates. It becomes the check-circle when the model is ready. With system animations off ("remove animations") show a static ring and update the percentage without motion.

## Colours (hex), same names in code
| Token | Dark | Light |
|---|---|---|
| page | #121215 | #F6F8FB (barely off-white, NOT grey fills) |
| surface (cards, box, language box, rows) | #17171B | #FFFFFF |
| selected (active and ready) fill | #2B2B34 | #FFFFFF |
| hairline | #303039 | #DDE2EA |
| blue (outline, ring, name, action) | #58A6FF | #1F6FD6 |
| text | #F5F6F8 | #16181D |
| muted | #A1A1AA | #55596A |
| dim (error card contents) | #85858F | #6E7282 |
| ring track | #4B4B57 | #C9CED8 |
No shadows anywhere in the light theme (separation = white on off-white plus hairlines). AA contrast: blue text on white is 4.9:1 (ok); check the blue on the off-white page for the error cards (must stay at least 4.5:1, otherwise use a slightly deeper blue for text only).

## Behaviour
- Choosing a language or quality stores the choice (`dictationQuality`), resolves the model with `DictationSelection`; if it is installed it becomes the active model, otherwise the needs-a-download box opens and the old model keeps working until the new one has downloaded and verified, then the active model switches by itself.
- Show only the cards that exist for the language (see the language rules in `coord/research`). A phone without enough RAM shows the card in the error state with the RAM box, never hides it silently.
- No auto-download. Big downloads: if the phone is on mobile data, say so before starting (text to be agreed).
- All texts in `strings.xml` with placeholders; number + unit joined with a non-breaking space; one sentence per string and per Text; titles and names never truncated.
