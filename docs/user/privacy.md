# Privacy

Speech recognition runs 100% locally through whisper.cpp on your own graphics card or processor. There is no account
and no cloud service. Your audio and your dictated text are never uploaded.

Eqho uses the network only to:

- **Download a voice model you choose**, over HTTPS from Hugging Face, during setup or in the Models tab.
- **Check the Store license** (Microsoft Store version only) for your trial or purchase.
- **Send anonymous usage stats, only if you opt in.** This is off by default and can be changed during setup or in
  Settings → Data & Trash. Official releases send anonymous feature and hardware details to PostHog EU
  (`eu.i.posthog.com`) with no person profiles and no IP address. Audio, transcripts, file names, window titles and
  clipboard data are never sent. Source builds without a build-time key cannot send anything.

Your settings, history, logs and models stay on your computer; [Install and uninstall](install.md) lists where. The
full [privacy policy](https://eqho.damt.xyz/privacy/) is on the website.

## Eqho for Android

Android works the same way: speech recognition runs on the phone and there is no account. It uses the network only to
download the speech models you choose (Whisper models over HTTPS from Hugging Face; Parakeet models over HTTPS from
GitHub — Eqho's own releases — and Hugging Face as a backup: an ordinary web request where those hosts see your IP
address, and nothing you dictate or type is sent) and, in the Google Play version only, for Google
Play billing and (only if you opt in) anonymous usage stats. The open-source build has no billing and no analytics.

The minutes, words and time saved on the Dictate tab are counted on the phone and are never sent.

Two things differ from the desktop app. The optional accessibility service and the Eqho keyboard's dictation read
the focused text box in memory only, to place your words at the cursor. The Eqho keyboard also works as a full typing
keyboard: everything you type passes through it straight into the text box, and typed text is not stored, logged or
sent anywhere. And when Eqho cannot insert text directly, it leaves the dictated text on the clipboard as plain text. While analytics sharing is on, Settings shows your anonymous ID with
a Copy button and a Request deletion button. Details are in the
[Android section of the privacy policy](https://eqho.damt.xyz/privacy/#android).
