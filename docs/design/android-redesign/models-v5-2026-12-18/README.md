# Models screen v5 (owner-approved 2026-12-18)

Visual reference: `models-v5.png` (dark and light, whole list, and the pinned card for three models). It still shows models that are being removed; the real list is the 4 models of the plan. `pinned-card-levels.png` shows why level 2 was chosen. CSS px in the pictures = dp/sp in the app.

## Which model gets which look
| Model | Icon (Phosphor name) | Scope colour |
|---|---|---|
| English Flash | `lightning` | English = sky |
| English Turbo | `rocket-launch` | English = sky |
| Global Mini | `cube` | Global = azure |
| European Turbo | `rocket-launch` | European = coral |
The icon belongs to the NAME WORD (every Turbo is a rocket), the colour belongs to the SCOPE (English, Global, European). Icon: 26 sp glyph in a 28 dp wide column, 2 dp top padding, 12 dp gap to the text column, drawn in the scope colour.

## Colours (hex)
| Scope | Dark: line | Dark: fill | Light: line |
|---|---|---|---|
| English (sky) | #2FD0F2 | #0B6F8F | #08708F |
| Global (azure) | #58A6FF | #1A489B | #1F6FD6 |
| European (coral) | #FF8F73 | #B5432A | #E8674D |
Put them in the theme as model colours, not inline.

## Rows (all models that are not in use)
- Padding 11 dp vertical, 14 dp horizontal; 1 dp divider in the border colour between rows.
- Line 1: name 15 sp semibold, then (multilingual models only) a count tag, 11 sp semibold, muted text on the surface-2 colour, radius 5, padding 2 x 6, 6 dp gap. Count tag text: "N languages", N = the model's language list size (Global Mini 11, European Turbo 13). **English models get no tag.** The name must never be truncated: if name and tag do not fit on one line, the tag wraps under the name.
- Line 2: the ONE description, 12.5 sp, muted, line height 1.45, 3 dp under the name. **No "best at" line** (no "Fastest", "Most accurate").
- (i) button stays top right as built in EQ-G5/G6.
- Bottom line: Installed (left, 11.5 sp, dim) + Remove + **Use**, or just **Download** at the right. Gap 8 dp above.
- **Use button, soft style, all three colours:** height 34 dp, radius 10, 13 sp semibold, 1.5 dp border in the scope line colour, fill = pale tint of the same colour (light theme: 86% of the way from line colour to white; dark theme: 16% of the way from #17171B to line colour), text in the normal text colour. Download button stays the neutral grey one.

## Pinned "In use" card (toned down, level 2)
- Border 1 dp #3E3E4A (dark) / #C5CAD4 (light), NOT coloured. Dark theme background one step lighter (surface-2 #202026); light theme stays white.
- "IN USE" label with its check icon: normal text colour at 82% opacity (not coloured). (i) neutral. "More details" in the normal text colour, semibold, with its arrow. The real model name + size line is unchanged.
- Big icon left (same 26 sp, scope colour), then name 19 sp semibold (+ count tag when multilingual), then the ONE description. No "best at" line.
- Speed and Accuracy bars keep the colour: 5 segments, 5 dp high, 3 dp gaps, radius 3; segment k (1..5) is filled for k <= rating, colour = mix(start, line, (k-1)/4) where start = the dark "fill" colour in dark theme and 42% from the line colour towards white in light theme (so the bar is one gradient from pale or deep to the full colour). Empty segments keep today's track colour.
- Header (azure dot and line) does NOT change.

## Ratings (replace the current ones)
| Model | Speed | Accuracy |
|---|---|---|
| English Flash | 5 Very fast | 3 Good |
| English Turbo | 4 Fast | 5 Very high |
| Global Mini | 2 Slow | 2 Fair |
| European Turbo | 4 Fast | 4 High |
Use the existing label scheme and add "Fair" if it is missing.

## Grouping
Pinned card first. Then a group "Other English models" (English models not in use), then "Multilingual" (Global Mini, European Turbo, except the one in use). The group titles carry no counts.
