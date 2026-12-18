# Language tab, FINAL direction (owner-approved 2026-12-18, updated the same day)

**This section replaces the older description below wherever they differ.** Pictures: `language-tab-v6-2-stacked-rows.png` (the quality section in all states: ready, download needed, downloading, not enough space, a 4 GB phone, a 3 GB phone, light theme) and `language-tab-v5-b-quiet.png` (the whole screen, the language list with Basic caution, light theme). The older `language-tab-v4-b-*.png` are kept for history only.

## What changed from the first version
1. **No speed/accuracy bars and no ratings on the cards.** A card has a title, one short line (for example "Fast and small", "Most accurate", "Smaller download", "One model for Chinese") and its action.
2. **The action belongs to the model.** The quality options are **stacked full-width rows**; each row has its own action at the right: a soft button with the download icon and the size ("181 MB"), or "On this phone", or progress ("42%" with Cancel, and a 4 dp gradient progress bar along the bottom edge of the row inside its rounded border), or "Not available". There is **no separate status card** any more.
3. **Reasons and errors sit inside the row they belong to**, under the description, aligned with the title text: the 4 GB reason inside the High quality row ("Needs 6 GB of memory." / "This phone has 4 GB."), not enough space inside the chosen row ("Not enough free space." / "This needs 640 MB." / "The phone has 310 MB free." and the button "Free up space" inside the row). A row that is not available has its title and description at 50% and "Not available" at the right; its reason is at full contrast. When nothing fits (3 GB phone) both rows show their reason, and under them one line "English works on this phone." and a button "Use English".
4. **Selection style:** the chosen row has a 1.5 dp azure border, surface-2 fill, a check-circle (20 sp, azure) at the START of the title and the title text in azure. Unchosen rows have an empty circle (Phosphor `circle`, muted) at the start. The same in the language sheet: the current language has a check-circle in a fixed 22 dp slot at the start of the row and its name in azure; the other rows keep the slot empty so names stay aligned.
5. **Quiet quality words:** no quality word or meter on every language. The language box and the language sheet show the chip "Basic" only for a weak language (today Vietnamese and Indonesian), and for such a language one line under the language box: "Works, but expect more mistakes."
6. **One sentence per line, natural breaks (owner rule).** Every message is a list of short sentences, each in its own line or paragraph (own string resource, own `Text`), never two sentences in one wrapping paragraph and never "balanced" wrapping. A sentence may wrap only inside itself and then with the paragraph line breaker (no single word alone on the last line). This rule applies to every multi-sentence text in the app, not only this tab.
7. The ready state is only the row itself ("On this phone" at the right of the chosen row) plus one quiet line under the rows: check-circle 18 sp azure and "Ready. Works offline." (13 sp muted). While downloading, the one quiet line under the rows says "Keeps going if you leave the app." The "On this phone" list below stays as described.

The rest of this file (language box, language sheet, soft button, ratings table for the old bars) still applies except where the list above says otherwise; the bars and their ratings table are NOT used on the cards any more.

---

# Language tab, option B "quality cards" (owner-approved 2026-12-18)

Pictures: `language-tab-v4-b-main.png` (English, German, Chinese, the language list, light theme) and `language-tab-v4-b-states.png` (downloading, not enough space, a 4 GB phone, a 3 GB phone, slow on this phone, light theme). CSS px = dp/sp. The earlier Models screen look (icons, colours, "In use" card) is retired. The tab is called **Language** (Phosphor icon `translate`). Header (azure dot and line) and bottom bar do not change.

## Screen, top to bottom
1. Label "Dictation language" (11 sp semibold, uppercase, letter spacing .07 em, muted). Below it the language box: border 1 dp, radius 12, fill surface-2, padding 12 x 14. Left: the language's own name (24 sp semibold, letter spacing -.01 em) and, if it differs, the English name (13 sp muted, 8 dp gap). Right: quality chip (11.5 sp semibold muted, fill surface, radius 6, padding 3 x 9) with the word Excellent / Very good / Good / Basic, then Phosphor `caret-down` 20 sp. Tapping opens the language sheet.
2. Label "Quality", 16 dp above. Two cards side by side (equal width, 10 dp gap), or ONE full-width card when the language has only one model (no choice, no control).
3. Optional one-line reason under the cards (Phosphor `info` 18 sp muted + 12.5 sp text in the normal colour, balanced wrapping).
4. Status card (see states), 12 dp above.
5. Label "On this phone" (18 dp above) and a card with one row per installed model: plain description (see `installedModelLabel`), size and Remove on the right (11.5 sp muted); (i) opens the real model name, size and source link (credits stay visible).

## Quality card
Border 1 dp, radius 14, padding 12, fill surface. Selected: border 1.5 dp azure line colour, fill surface-2, check-circle 18 sp azure at the top right of the title row. Title 15 sp semibold; line under it 12 sp muted (line height 1.4), e.g. "Fast and small", "Most accurate", "Smaller download", "One model for Chinese". Then a two-row grid: labels "Speed" and "Accuracy" (11.5 sp muted) and 5-segment bars (4 dp high, 2 dp gaps, radius 2). Last line 11.5 sp dim: the download size ("130 MB") or "Not available" when disabled. Disabled card: 50% opacity, not selectable.
**Bars are one gradient** (owner request): segment k (1 to 5) is filled for k <= rating, colour = mix(start, end, (k-1)/4), dark theme start #1A489B end #58A6FF; light theme start = 42% from #1F6FD6 towards white, end #1F6FD6. Empty segments use the border colour.
Ratings (speed, accuracy): English Standard (Flash) 5, 3; English High quality (Turbo) 4, 5; Standard for the 12 other European languages (Global Mini) 2, 2; High quality for them (European Turbo) 4, 4; Chinese, Japanese, Korean, Vietnamese, Indonesian (Global Mini) 2, 3.

## Status card (card, padding 13 x 14, 14 sp semibold)
- **Ready**: Phosphor check-circle 20 sp azure, "Ready. Works offline."
- **Download needed**: "Download once, N MB" (no wrapping inside the number and unit) and the soft button "Download".
- **Downloading**: "Downloading P%" and soft button "Cancel"; progress bar 6 dp, radius 3, track = border colour, fill = the same gradient; note (12.5 sp muted) "X of Y MB. It keeps going if you leave the app."
- **Not enough free space**: title "Not enough free space", note "This needs 640 MB and the phone has 310 MB free." (real numbers), soft button "Free up space" (opens the system storage settings).
- **A 4 GB phone**: the High quality card is disabled (50%, "Not available") and the reason line says "High quality needs 6 GB of memory. This phone has 4 GB." (real numbers). Standard stays selectable.
- **A 3 GB phone and nothing fits**: no card selectable (all disabled), status card title "This phone can't dictate in German" (language name), note "It needs 4 GB of memory and this phone has 3 GB. English works on this phone.", soft button "Use English" (switches the language to English).
- **Slow on this phone**: only after real measurements: after at least 3 uses of this model, if the average time is more than 0.75 x the length of the speech (constant `SLOW_REALTIME_FACTOR = 0.75`, easy to retune), the card says "Slow on this phone", note "Tested here: answers in about N seconds. Standard is faster on this phone.", soft button "Switch to Standard". Never shown before a real measurement.
- **No battery message anywhere** (decided: not measured, so not claimed).
All "N MB" and "N GB" keep the number and unit on one line (non-breaking space). Notes use balanced line breaking so no single word is left alone on a line.

## Soft button
Height 34 dp, radius 10, 13 sp semibold, 1.5 dp border azure line colour, fill: light theme 86% of the way from azure line colour to white, dark theme 16% of the way from #17171B to azure line colour, normal text colour.

## Language sheet (opened from the language box)
Bottom sheet, radius 22 at the top, grab handle 40 x 4 dp. Title "Dictation language" 17 sp semibold, search box (border 1 dp, radius 12, fill surface-2), then one card with a row per language in alphabetical order of the English name: own name 16 sp semibold + English name 12 sp muted (hide the English name when it is the same, or already contained in the own name), right: quality word 12 sp muted + 4-segment meter (9 x 5 dp, radius 2, 3 dp gaps, same gradient over 4 steps, filled count Excellent 4, Very good 3, Good 2, Basic 1). The current language has the surface-2 fill and a check.
Language own names: Български, 中文, Nederlands, English, Suomi, Français, Deutsch, Bahasa Indonesia, Italiano, 日本語, 한국어, Polski, Português, Русский, Slovenčina, Español, Українська, Tiếng Việt. They must render with proper fonts for each script.

## Behaviour
Picking a language or quality stores the choice; the model is resolved by the selection logic (`DictationSelection.kt`); if it is not installed the status card offers the download; dictation keeps using the model that is already on the phone until the new one has finished downloading, then switches by itself. All new texts go into `strings.xml` (no hard-coded strings): this screen will be translated.
