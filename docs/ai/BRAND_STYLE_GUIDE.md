# Eqho Brand & UI Style Guide

> **Mandatory visual rules for all Eqho UI surfaces (Dashboard, Onboarding, Banners, Badges, Store Trial UI, and Floating Pill).** Every PR and agent task touching `.slint` or theme code MUST follow this guide.

---

## 1. Visual Identity & Tone

- **Aesthetic:** Calm, neutral precision instrument with generous whitespace and `1px` hairlines. The same look on desktop and Android.
- **Neutral surfaces (dark / light):** page `#121212` / `#F5F6F8`, card `#171717` / `#FFFFFF`, nested surface `#212121` / `#ECEDF0`, border `#313131` / `#D4D6DC`, quiet border `#272727` / `#E4E6EA`. Dark greys have the same red, green and blue: greys with more blue look purple on many screens.
- **Blue is rare.** It means "on" or "do this":
  - **Filled blue `#0078D4` in both modes** with white text: switches that are on, main buttons, check marks. Exception (owner, 2026-12-24): "Select audio" is grey, and under the mouse white on dark or a darker grey on light. Hover `#006CBE`, pressed `#005A9E`.
  - **Accent `#58A6FF` / `#0969DA`** for thin things: status dot, links, small icons, focus rings, today's bar.
  - **Sliders and progress bars** run from `#0078D4` to `#3DB2FF` in both modes. The slider knob is white.
- **Choices are neutral, never blue:** the tab bar and segmented choices are `#202020` / `#ECEDF0` with a `#3C3C3C` / `#D4D6DC` border, the open one is `#373737` / `#FFFFFF`. A chosen card has a `#888888` / `#9CA1AD` outline. A switch that is off is grey.
  - **White marks a choice only inside a grey tray** (tab bar, segmented choices). A chosen or pressed button that stands on a card or on the page is `choice-selected` (`#D8DCE3` / `#373737`): white on white does not show in the light theme (owner, 2026-12-25).
- Hover changes color only, never font weight.
- **Logo colors:** The wordmark and the icon have one color for all their parts: **`#3DB2FF` on dark** and **`#0078D4` on light**. Never two blues in one logo, no gradient, no other color. An icon file that is shown on every background (`eqho.ico`, `eqho.icns`) uses `#3DB2FF`. The status dot beside it uses the accent color, not the logo color. Vector files: `logo/eqho_wordmark_{dark,light}.svg` and `logo/eqho_icon_{dark,light}.svg`. The PNG, ICO and ICNS files come from `tools/make_icons.py`.
- **Copy tone:** Quiet, direct, never alarmist or nagging. State what happened and give one clear action. How to write is in section 6.

---

## 2. Semantic Color Law — ACCENT ONLY (NEVER FULL FILLS)

> **STRICT BAN:** Never flood a banner, notice card, tab, section, or badge container with solid or muted semantic warning/status fills (`Theme.warning-muted`, `Theme.success-muted`, `Theme.danger-muted`, or raw yellow/green/red backgrounds).

Semantic colors (**amber/yellow** = warning/attention, **green** = ready/approved/verified, **red** = error/destructive) exist to **signal state with surgical restraint**, never to paint surfaces.

### Allowed Uses of Warning / Success / Error Colors
1. **Banners & Notices** (e.g. `RecoveryBanner`, `StoreTrialBanner`, error callouts):
   - Container background: **always neutral** (`Theme.surface`).
   - Container border: **always neutral** (`1px Theme.border`).
   - Status signal: a crisp **`3px` left accent rail** (`Theme.warning` / `Theme.error` / `Theme.success`) clipped inside the rounded card + an optional **`6–7px` circular status dot** next to a neutral `Theme.text` bold heading.
   - Body copy: `Theme.text-muted` (never yellow/red paragraphs).
2. **Status Pills & Badges** (e.g. `✓ Ready`, `Download failed`, checklist indicators):
   - Background: **always neutral** (`Theme.surface-tertiary` or `transparent`).
   - Border: `1px Theme.border-subtle` (or `1px Theme.error` only on active failure states).
   - Status signal: **`6px` colored status dot** (`Theme.success` / `Theme.warning` / `Theme.error`) or restrained status text color.
3. **Inline Field Hints** (e.g. English-only model warning, mic blocked message):
   - Plain `Theme.warning` / `Theme.error` text directly below the control—no colored background box around it.
4. **Primary Brand Accent (`Theme.accent` blue):**
   - Reserved for primary action buttons (`ButtonKind.accent`), toggles that are on, slider tracks, selected checkmarks, selected favorite stars, the ring of the interactive guide, and interactive links. Tabs and segmented choices are neutral.
5. **Model cards (Language):**
   - Neutral in every state: gray border, a brighter neutral border when selected, and a small blue check only on the model in use. No blue fills or blue titles.
   - **Download** is a neutral button: white on dark, light gray on light.
   - The square behind the icon is `icon-tile` (`#D8DCE3` / `#373737`), and `icon-tile-hover` (`#C6CBD6` / `#474747`) while the mouse is on the card. It has to stand out from the card in every state (owner, 2026-12-25); a test keeps it at 1.2:1 or more.
   - The language is the title of the card. No extra icon, label or divider above the model cards.
   - **Download stands at the bottom of the card, below its content** (owner, 2026-12-25), never in a corner. Choosing a card whose model is missing opens that line, and a card beside it grows with it: "Downloaded" in grey, or an outlined Download if that model is missing too. Progress and Cancel take the same place.
   - Problems with a card (no space, too slow, download stopped) are a speech bubble (`ModelNoticeBubble`) whose tip points at that card.
6. **Selected rows in lists (languages, settings sections):** neutral gray background and bold text. No blue text, border or fill.
7. **Favorite stars (`StarIcon`):** outline with rounded corners, muted when off and blue when on. Never filled and never yellow.

### Forbidden Anti-Patterns
- Full-width yellow/amber-filled banners or tabs (`background: Theme.warning-muted`).
- Green-filled "Success!" boxes or green-washed model cards (`background: Theme.success-muted`).
- Red-filled error blocks (`background: Theme.danger-muted`).
- Stacked or competing accent badges in the same row.

---

## 3. Card Structure & Hierarchy

- **Section Cards (`SectionCard`):** Card-integrated uppercase muted section header (`11px`, `font-weight: 700`, `letter-spacing: 0.6px`, `Theme.text-muted`) separated from card content by a crisp `1px` full-width `Theme.border-subtle` divider.
- **Spacing:** Consistent `16px` outer tab padding, `12px–16px` between cards, `12px` inside cards.
- **No nested cards-inside-cards** unless representing distinct interactive selection options.
- **First setup:** Two halves per page, no cards on the left, and at most two choices. Title, text and the first choice keep the same position on every page. Steps are neutral dots at the bottom.
- **Wording:** Never write as if Eqho listens to or watches the user ("Eqho can hear you"). Talk about the device: "Your microphone works".

---

## 4. Icons & Imagery

- **Vector-first:** All UI icons are vectors.
- **No flags for languages:** A language is not a country. English, Spanish, Portuguese or Arabic belong to many countries, and no flag is right for everyone who speaks them. Show the language by its own name, with the translated name beside it.
- **Never upscale tiny aliased bitmaps.**

---

## 5. Store Build Compliance

- **Zero GitHub URLs or mentions** anywhere in Store UI strings or Store-build surfaces.
- **Calm trial UI:**
  - Active trial: single quiet bottom footer line (`"N day(s) left in your trial · Buy Eqho"` on the left, clickable `"Made by damt.xyz"` on the right; `"Made with Slint"` attribution lives in `Settings → About`).
  - Expired trial: neutral `Theme.surface` top banner with accent `Buy Eqho` button—never red/yellow alarm chrome.

---

## 6. Writing: say it so that a five-year-old understands it

Owner rule (2026-12-27) for everything people read: store texts and pictures, texts in the app, website, release notes, messages to testers. People decide in seconds, and Eqho is new to them.

**The one rule above all others: after reading, people have fewer questions than before, never more.** Eqho is an unusual product and hard to picture. The text has one job: to explain it, clearly and in few words. It is not there to sound good. A phrase that sounds nice but makes people ask "what does that mean?" goes out.

### What to write

1. **Say what the app does, first.** "Turn your voice into text."
2. **The first paragraph answers three questions:** What does it do? What do I have to do? Where does it happen (on the phone or the PC, no cloud, no upload to a server)?
3. **Say what happens, with real things in it:** phone, cloud, server, button, message, voice note, file, minutes. Not feelings, not slogans, not praise for ourselves.
4. **Short sentences, one thing in each.** Everyday words. If a technical word is needed, explain it in the same sentence: "open source: anyone can read its code".
5. **Every sentence is true.** Look it up in the app: numbers, sizes, "any app", what Eqho reads, saves and uploads.
6. **One name for one thing,** in all texts.

### The test: every sentence, one by one, before anyone sees the text

Read the sentence alone, as someone who has never heard of Eqho. Ask these questions. If one of them is open, the answer goes into the sentence.

| Question | Fails | Passes |
|---|---|---|
| **Where?** Where to, where from? | Your voice is not sent to anyone. | Your voice is never uploaded to a server. |
| **What exactly?** | 60 minutes free, for everything together. | 60 minutes of audio every week. Talking, voice notes and recordings all count. |
| **How?** What do I tap, what do I see? | Eqho reads your voice notes. | Share a voice note from your chat app to Eqho. Eqho shows you the text. |
| **Can it mean something else?** | All your texts in one place. (Sounds like SMS.) | Find the text again later. Eqho saves it on your phone. |
| **Is it always true?** | Works in any app. Everything is saved. | Works in almost any app. (Password fields are skipped.) Eqho saves the text on your phone. (Not from private browser tabs.) Be careful with "any", "every", "all", "never". |
| **Would you say it to a friend?** | Talk instead of typing. Private AI. | It turns your voice into text. |

**"No" and "not" need a name.** Say what there is none of: no cloud, no account, no subscription. "Nothing", "anyone", "never leaves" and "stays" say nothing.

**When a sentence is rejected, do not swap its words.** First write down what the reader has to know, then write exactly that. Then look for the same mistake in every other text, and correct all of them at once. "Your voice never leaves your phone" became "Your voice is not sent to anyone": other words, same mistake.

### Do not use

| Words | Write |
|---|---|
| offline, 100% offline, local | "Your phone does all the work. There is no cloud." Or, if you mean that: "Works without internet." |
| never leaves, stays on, not sent to anyone, private, private AI | "There is no cloud, and your voice is never uploaded to a server." |
| talk instead of typing | "Turn your voice into text." "Write messages with your voice." |
| speech model, offline model | "Choose your language. Eqho downloads it once." |
| speaks 36 languages | "Works in 36 languages" |
| your texts (for what Eqho wrote) | "the text" |
| headings that praise Eqho ("Why people switch to Eqho") | what the part is about: "Price" |
