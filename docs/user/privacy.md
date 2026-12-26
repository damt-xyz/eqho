# Privacy

Speech recognition (`whisper.cpp`, `sherpa-onnx`, `transcribe.cpp` and TinyASR) and text cleanup (fixed rules, no AI model) run 100% locally on your own graphics card or processor. There is no account, no ads, and no cloud service. Your voice and dictated text are never uploaded.

Audio stays in memory during transcription and is never sent anywhere. If you explicitly turn on **Save Voice Recordings** (off by default), recordings are saved only on your own computer so you can play or re-transcribe them locally and delete them anytime. Pre-recorded audio files you transcribe stay strictly on your device.

**The button beside voice notes (Windows).** To know where to show it, Eqho looks in the window in front of you for play buttons of voice notes. It reads the names and positions of buttons, sliders and other boxes there, not your messages, and keeps none of it. To put a small check on notes you have transcribed, it also reads the time and length of a voice note, and keeps them with its text until you delete that text. Nothing is played or recorded until you click. Then Eqho plays that one note, listens only to the app it is in, and turns that app down so nobody hears it. The sound stays in memory and is dropped when the text is ready. It also reads the name at the top of that chat, so you can find the text again as "Ana Horvat · Messenger · Firefox". Text and name are saved like the text of any audio file, on your computer only. If something goes wrong, **Report issue** opens a page on GitHub with the Eqho and Windows version, the chat app and browser and what went wrong, but no names, messages or sound. Only you can send it. The chat app itself may tell the sender that you played the note, as it always does. You can turn the button off in Settings, or for one chat app on its card.

The **Email** and **ChatGPT** buttons, which you can add next to a transcript, only do something when you click them. Email opens a new message in your mail app. ChatGPT copies the text and opens the website. Eqho does not send the text in either case, you do.

Eqho uses the network only to:

- **Download a speech model you choose**, over HTTPS from GitHub (mostly Eqho's own model releases) or from Hugging Face, during setup or in the Language tab. Once downloaded, dictation works completely offline.
- **Check or complete your Microsoft Store unlock** (Microsoft Store edition only): Eqho Desktop is free to use for 60 minutes per week, with an optional one-time Unlimited unlock ($9.99 or local Store equivalent) verified through `Windows.Services.Store.StoreContext`.
- **Send anonymous usage stats, only if you opt in.** This is off by default and can be changed during setup or in Settings -> Data and storage. Official releases send anonymous feature and hardware details (including OS/arch, the language of your system, hardware tier, selected model ID, and delivery mode) to PostHog EU (`eu.i.posthog.com`) with no person profiles. Like every web request, it shows the server your IP address. It is not saved and not used to find out where you are, and Eqho does not send the country in your system's settings. Audio, transcripts, custom words, file names, window titles, the apps you use, and clipboard data are never sent. Source builds without a build-time key cannot send anything.
- **Send a crash report, only if you agree.** If Eqho crashes, it asks at the next start whether to send a report, and you can read it first. "Yes, share" at the end of the setup covers both the usage stats and crash reports, so Eqho then sends them without asking. Settings -> Data and storage has a separate choice for each: ask first, always or never for crash reports, on or off for the stats. A report has the error, the places in Eqho's code and version numbers, never your voice or text.

**Your activity** in the Dictation tab (words, minutes of audio, time saved) is counted on your computer in `activity.json`. It holds numbers per day, never text, and is not sent anywhere. **Settings -> Data and storage** can set it back to zero.

Your settings, history, activity numbers, optional voice recordings, local weekly quota (`quota.json`), Store licence cache (`license.json`), logs, and downloaded models stay on your computer; [Install and uninstall](install.md) lists where. The full [privacy policy](https://eqho.damt.xyz/privacy/) is on the website.

## Eqho for Android

Android works the same way: speech recognition runs on the phone and there is no account. It uses the network only to
download the speech models you choose (Whisper models over HTTPS from Hugging Face; Parakeet models over HTTPS from
GitHub — Eqho's own releases — and Hugging Face as a backup: an ordinary web request where those hosts see your IP
address, and nothing you dictate or type is sent) and, in the Google Play version only, for Google
Play billing and (only if you opt in) anonymous usage stats. The open-source build has no billing and no analytics.

The minutes, words and time saved on the Dictate tab and under "Your numbers" are counted per day on the phone, without any text, and are never sent.

Two things differ from the desktop app. The optional accessibility service and the Eqho keyboard's dictation read
the focused text box in memory only, to place your words at the cursor. The Eqho keyboard also works as a full typing
keyboard: everything you type passes through it straight into the text box, and typed text is not stored, logged or
sent anywhere. And when Eqho cannot insert text directly, it leaves the dictated text on the clipboard as plain text. While analytics sharing is on, Settings shows your anonymous ID with
a Copy button and a Request deletion button. Details are in the
[Android section of the privacy policy](https://eqho.damt.xyz/privacy/#android).

The "Button in WhatsApp" switch in the Audio tab is off until you turn it on. While WhatsApp is open, the accessibility
service then looks for voice notes on the screen, their position, length and time, in memory only. It never looks at your
messages. You also allow access to WhatsApp's voice note folder in Android's own folder screen. When you tap the button,
Eqho finds that voice note there by its time and length and transcribes it on your phone.
To mark notes you have read with a small check, Eqho keeps their length, time and file name on the phone until you delete
the transcript or turn the switch off. Turning the switch off also gives the access to the folder back.
