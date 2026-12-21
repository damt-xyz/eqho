# Privacy

Speech recognition (`whisper.cpp` and `sherpa-onnx`) and optional local AI proofreading (`llama.cpp`, off by default)
run 100% locally on your own graphics card or processor. There is no account, no ads, and no cloud service. Your voice
and dictated text are never uploaded.

Audio stays in memory during transcription and is never sent anywhere. If you explicitly turn on **Save Voice
Recordings** (off by default), recordings are saved only on your own computer so you can play or re-transcribe them
locally and delete them anytime. Pre-recorded audio files you transcribe stay strictly on your device.

Eqho uses the network only to:

- **Download a speech or optional proofreading model you choose**, over HTTPS from GitHub Releases (Eqho's model
  releases, with Hugging Face as a secondary fallback) or from Hugging Face, during setup or in the Language tab. Once
  downloaded, dictation and proofreading work completely offline.
- **Check or complete your Microsoft Store unlock** (Microsoft Store version only): Eqho Desktop includes 60 minutes of
  free dictation per 7-day cycle, with an optional one-time Unlimited unlock ($9.99 or local Store equivalent) verified
  through `Windows.Services.Store.StoreContext`.
- **Send anonymous usage stats, only if you opt in.** This is off by default and can be changed during setup or in
  Settings -> Data & Trash. Official releases send anonymous feature and hardware details (including OS/arch, hardware
  tier, selected model ID, delivery mode, and whether local proofreading is enabled) to PostHog EU
  (`eu.i.posthog.com`) with no person profiles and no IP address. Audio, transcripts, file names, window titles, and
  clipboard data are never sent. Source builds without a build-time key cannot send anything.

Your settings, history, optional local voice recordings, local weekly quota (`quota.json`), Store licence cache
(`license.json`), logs, and downloaded models stay on your computer; [Install and uninstall](install.md) lists where.
The full [privacy policy](https://eqho.damt.xyz/privacy/) is on the website.

## Eqho for Android

Android works the same way: speech recognition runs on the phone and there is no account. It uses the network to
download a voice model and, in the Google Play version only, for Google Play billing and (only if you opt in)
anonymous usage stats. The open-source build has no billing and no analytics.

Two things differ from the desktop app. The optional accessibility service and the voice keyboard read the focused
text box in memory only, to place your words at the cursor. And when Eqho cannot insert text directly, it leaves the
dictated text on the clipboard as plain text. Details are in the
[Android section of the privacy policy](https://eqho.damt.xyz/privacy/#android).
