# Finish the Microsoft Store version 1.0.0

Where the work stands, so that anyone (or any tool) can finish it. Delete this file when 1.0 is in the Store.

## Done, on the branch `feat/store-1.0`

- The new writing rule in the whole desktop app: setup, Language, Audio, Settings, messages, the Unlimited window.
- Store text: [`LISTING.md`](LISTING.md), every field, ready to paste.
- The eight Store pictures: [`store-pictures/`](store-pictures/), 3840x2160.
- Full license texts: `THIRD_PARTY_LICENSES.txt`, made by `packaging/licenses.py`, copied into every package.
- The Store version says that Eqho is open source (AGPL-3.0). It contains TinyASR (GPL-3.0), so Microsoft's standard license terms cannot apply.

## Still to do

1. **All tests and code checks** on this branch: `cargo test` for the desktop crates, and `cargo clippy` for Linux and Windows, each with and without `--features store`. Then merge into `dev`.
2. **Look at the new words in the app** once: the setup, the Language tab and Settings, in a small window too.
3. **Build the package** on a Windows PC with the Windows SDK:
   - Runtime files: download the artifact `eqho-rust-windows-x64` of the newest green run of "Rust Windows Build & Clean-PC DLLs" and unpack the portable zip. Its folder is the `-DllDir` (it has the folder `onnx` in it).
   - Set the variables of [`SUBMISSION.md`](SUBMISSION.md), section 2. The values are in Partner Center, and the first four are also in `AppxManifest.xml` of the last Store package. Set `EQHO_POSTHOG_KEY` too, or the page for anonymous stats is missing.
   - `powershell -ExecutionPolicy Bypass -File packaging\windows\build_msix.ps1 -Store -DllDir <folder>`
   - Result: `dist\store\Eqho-1.0.0-store.msix`. It is not signed. That is right, Microsoft signs it.
4. **Upload in Partner Center:** the package, the texts, the pictures. Change the price of the app to **Free**. Check that the add-on Eqho Unlimited is published. Paste the "Additional license terms".
