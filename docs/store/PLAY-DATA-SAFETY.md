# Google Play: Data safety and declarations — Eqho Android

Answers for the Play Console forms, written from the code at `mobile/android` (v0.1.19, `play` flavor) and kept
consistent with the website policy (https://eqho.damt.xyz/privacy/, updated 15 December 2026). Google requires the
Data safety form to match the privacy policy, so change both together. The open-source (`foss`) build collects
nothing and needs no form.

Privacy policy URL: `https://eqho.damt.xyz/privacy/` (also linked in-app: Settings, onboarding).
In-app link target for the Android part: `https://eqho.damt.xyz/privacy/#android`.

## Data safety form

| Question | Answer | Why |
|---|---|---|
| Collects or shares any required user data types? | Yes | Only the optional analytics below. |
| Data encrypted in transit? | Yes | HTTPS to `eu.i.posthog.com` only. |
| Users can request data deletion? | No | The anonymous ID is never shown in the app, so a request cannot be matched to a person; turning sharing off clears it, events auto-delete after 2 years. The policy says exactly this. There are no accounts, so the account-deletion rules do not apply. |
| Data shared with third parties? | No | PostHog (EU) only stores and processes events on our behalf (a service provider), which Google does not count as sharing. |

Data types to declare, all **collected, optional (user can turn it off), purpose: Analytics, not shared**:

| Google category | What it is |
|---|---|
| Device or other IDs | The random analytics ID (`distinct_id`), created only when analytics is turned on |
| App activity → App interactions | `app_started`, `dictation_completed` (source, model, language, duration), `audio_file_transcribed` (format, duration, chunks), `weekly_quota_reached`, `upgrade_dialog_opened`, `purchase_restore_tapped` |
| Financial info → Purchase history | `purchase_started` and `purchase_completed` with the product ID. Conservative choice: over-declaring is safer than under-declaring |
| App info and performance (judgement call) | `app_version`, `arch`, `hardware_tier` (low/mid/high by RAM). Declare if you read these as device info |

Not collected, by Google's definitions:

- **Voice or sound recordings:** audio is processed on the device and never leaves it, so it is not "collected".
- **Audio file contents and names, transcripts, history, clipboard, text read by the accessibility service or keyboard:**
  all stay on the device.
- **Personal info, location, contacts, messages, photos, files:** none requested (see the permissions below).

Judgement call: model downloads come from Hugging Face over HTTPS, which necessarily exposes the device IP to that
host. The policy discloses it; decide whether you also want it reflected in the form.

## Other Console declarations

| Item | Answer |
|---|---|
| Ads | No ads |
| In-app products | One-time product `eqho_unlimited_unlock`; no subscriptions |
| Target audience | Not directed at children; pick adult age groups |
| Accounts | None, so no account-deletion URL |
| Permissions in the manifest | `INTERNET`, `RECORD_AUDIO`, `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `VIBRATE` |
| Foreground service (microphone) | User-started dictation through the floating button; ongoing notification shown while it is on |
| Display over other apps | Floating dictation button |
| AccessibilityService API | Declared with `isAccessibilityTool="true"` (kept on purpose: Google may refuse it, since dictation is not a disability-access tool). Fallback if refused: remove the flag, then file the declaration with a demo video of `AccessibilityDisclosureDialog` (explanation, "Open Settings", "Not Now") and the enable and refuse flows |
| Voice keyboard (IME) | Dictation only; reads up to 100 characters before the cursor, in memory, to place text |

## Analytics privacy flags

Every Android event carries the same flags as the desktop app: `$process_person_profile: false`, `$ip: null` and
`$geoip_disable: true` (`buildCapturePayload` in `EqhoAnalytics.kt`; callers cannot override them).
