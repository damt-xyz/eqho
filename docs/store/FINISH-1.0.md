# Finish the Microsoft Store version 1.0.0

Where the work stands, so that anyone (or any tool) can finish it. Delete this file when 1.0 is in the Store.

## Done, in `dev`

- The new writing rule in the whole desktop app: setup, Language, Audio, Settings, messages, the Unlimited window.
- Store text: [`LISTING.md`](LISTING.md), every field, ready to paste.
- The eight Store pictures: [`store-pictures/`](store-pictures/), 3840x2160.
- Full license texts: `THIRD_PARTY_LICENSES.txt`, made by `packaging/licenses.py`, copied into every package.
- The Store version says that Eqho is open source (AGPL-3.0). It contains TinyASR (GPL-3.0), so Microsoft's standard license terms cannot apply.

- All 430 desktop tests pass, and the code checks for Linux and Windows are clean, each with and without the Store version.
- The package `Eqho-1.0.0-store.msix` is built and starts on Windows. It is not signed. That is right, Microsoft signs it.

## Still to do

1. **Upload in Partner Center:** the package, the texts of [`LISTING.md`](LISTING.md), the pictures. Change the price of the app to **Free**. Check that the add-on Eqho Unlimited is published. Paste the "Additional license terms".
2. **Not tested yet:** installing 1.0 from a Store package, and the update from 0.9.4.

## Build the package again (only if the code changes)

On a Windows PC with the Windows SDK:

- Runtime files: download the artifact `eqho-rust-windows-x64` of the newest green run of "Rust Windows Build & Clean-PC DLLs" and unpack the portable zip. Its folder is the `-DllDir` (it has the folder `onnx` in it).
- Set the variables of [`SUBMISSION.md`](SUBMISSION.md), section 2. The values are in Partner Center, and the identity is also in `AppxManifest.xml` of the last Store package. Set `EQHO_POSTHOG_KEY` too, or the page for anonymous stats is missing.
- `powershell -ExecutionPolicy Bypass -File packaging\windows\build_msix.ps1 -Store -DllDir <folder>`
- Result: `dist\store\Eqho-1.0.0-store.msix`.
