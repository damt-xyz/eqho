# Google Play: Data safety and declarations — Eqho Android

Answers for the Play Console forms, written from the code at `mobile/android` (v0.1.19, `play` flavor) and kept
consistent with the website policy (https://eqho.damt.xyz/privacy/, updated 24 December 2026). Google requires the
Data safety form to match the privacy policy, so change both together. The open-source (`foss`) build collects
nothing and needs no form.

Privacy policy URL: `https://eqho.damt.xyz/privacy/` (also linked in-app: Settings, onboarding).
In-app link target for the Android part: `https://eqho.damt.xyz/privacy/#android`.

## Data safety form

| Question | Answer | Why |
|---|---|---|
| Collects or shares any required user data types? | Yes | Only the optional analytics below. |
| Data encrypted in transit? | Yes | HTTPS to `eu.i.posthog.com` only. |
| Users can request data deletion? | Yes | Settings shows the anonymous ID with Copy and Request deletion (opens an email to support@damt.xyz with the ID). Events also auto-delete after 2 years. The policy says exactly this. |
| Data shared with third parties? | No | PostHog (EU) only stores and processes events on our behalf (a service provider), which Google does not count as sharing. |

Data types to declare, all **collected, optional (user can turn it off), purpose: Analytics, not shared**:

| Google category | What it is |
|---|---|
| Device or other IDs | The random analytics ID (`distinct_id`), created only when analytics is turned on |
| App activity → App interactions | `app_started`, `dictation_completed` (source, model, language, duration), `audio_file_transcribed` (format, duration, chunks), `weekly_quota_reached`, `upgrade_dialog_opened`, `purchase_restore_tapped` |
| Financial info → Purchase history | `purchase_started` and `purchase_completed` with the product ID. Conservative choice: over-declaring is safer than under-declaring |
| App info and performance (judgement call) | `app_version`, `arch`, `hardware_tier` (low/mid/high by RAM). Declare if you read these as device info |

Not collected, by Google's definitions:

- **Voice or sound recordings:** audio is processed on the device and is never uploaded to a server, so it is not "collected".
- **Audio file contents and names, transcripts, history, clipboard, text read by the accessibility service or keyboard,
  and everything typed on the Eqho keyboard:** all stay on the device.
- **Personal info, location, contacts, messages, photos, files:** none requested (see the permissions below).

Judgement call: model downloads come from GitHub (and Hugging Face as a backup) over HTTPS, which necessarily exposes
the device IP to those hosts. The Whisper models are fetched from `huggingface.co` (`ggerganov/whisper.cpp`); the
sherpa-onnx models (Parakeet) are fetched from Eqho's own releases at `github.com/damt-xyz/eqho-models` first, with the
pinned `huggingface.co` repos under `csukuangfj` as the fallback for the two big ones; the small English model has no
fallback (every file is SHA-256-verified whichever host serves it). The download is a plain HTTPS file request (User-Agent `Eqho-Android/<version>`,
a Range header to resume) that sends nothing the user dictates or types (the hosts see the IP address). The policy discloses it; decide whether you also want it
reflected in the form.

### Typing keyboard (EQ-R6B) — form impact

The Eqho input method is now a full typing keyboard next to dictation. **No Data safety answer changes.** From the
code: every key press goes `KeyboardController` → `InputSink` → Android `InputConnection.commitText` / key events,
straight into the focused field (`EqhoInputMethodService.keyboardSink`); nothing typed is written to history, logs,
analytics or the network, and no analytics event fires for typing. Dictation transcripts are saved to history only for
non-password, non-incognito fields (`ImePrivacyPolicy`), exactly as before. So the keyboard still collects nothing that
Google counts.

## Other Console declarations

| Item | Answer |
|---|---|
| Ads | No ads |
| In-app products | One-time product `eqho_unlimited_unlock`; no subscriptions |
| Target audience | Not directed at children; pick adult age groups |
| Accounts | None, so no account-deletion URL |
| Permissions in the manifest | `INTERNET`, `RECORD_AUDIO`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `VIBRATE` |
| Foreground service (microphone) | User-started dictation through the floating button; ongoing notification shown while it is on |
| Display over other apps | Floating dictation button, and a button next to voice notes in WhatsApp if the user turns that on |
| Files | No storage permission. If the user turns on "Button in WhatsApp", Android's own folder screen gives read access to WhatsApp's voice note folder only. After a tap on the button, names, times and lengths are read to find the tapped voice note, then its audio. Nothing is sent |
| AccessibilityService API | Declared with `isAccessibilityTool="false"` since 46: Eqho is for everyone, and Google allows the mark only for apps mainly made for people with disabilities. Purpose: App functionality. Data collected or shared through it: No. The form needs a video with the explanation (`AccessibilityDisclosureDialog`), refusing ("Not Now"), agreeing and dictating. If the form asks about disabilities, Google still sees a version with the old mark |
| Eqho keyboard (IME) | Full typing keyboard plus dictation. Typed keys go straight into the focused text box and are never stored, logged or sent. For dictation placement only, it reads up to 100 characters before the cursor, in memory. In password and no-learning fields, dictation is not saved to history and not counted in analytics |

## Analytics privacy flags

Every Android event carries the same flags as the desktop app: `$process_person_profile: false`, `$ip: null` and
`$geoip_disable: true` (`buildCapturePayload` in `EqhoAnalytics.kt`; callers cannot override them).
