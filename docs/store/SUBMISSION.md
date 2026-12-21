# Microsoft Store Submission Guide (Eqho 0.10.0)

Paste-ready reference for every Microsoft Partner Center field, the Partner Center identity values you must set in your shell, and how to build, test, and upload Eqho's `.msix` package.

> **Owner rule:** Do **not** include any GitHub repository URLs anywhere in the Microsoft Store listing or Store UI.

The short version of what Eqho needs to run: **a 64-bit Windows 10 (1809+) or Windows 11 desktop, a microphone, and disk space for your chosen offline speech model (127 MB to 2.9 GB, plus 397 MB to 2.5 GB if you opt in to local AI proofreading).** Eqho is a native Rust + Slint 1.19 + `whisper.cpp 1.9.6` + `sherpa-onnx` (post-2.0.4) + optional `llama.cpp` desktop package with static CRT: no Python, no .NET, no WebView2, no VC++ Redistributable, no CUDA Toolkit, and no account required.

---

## 1. Product Reservation & Durable Add-On
| Field | Value |
|-------|-------|
| Product type | **MSIX or PWA app** (so the Store signs it, **not** "EXE or MSI app") |
| Name | **Eqho** (`EQHO_STORE_DISPLAY_NAME` must match the reserved product name **exactly**) |
| Durable Add-On | **`eqho_unlimited_unlock`** (Store ID: **`9PBMDXC339T9`**, Price: **$9.99 USD**, one-time purchase removing the 60 min / 7-day free quota) |

---

## 2. Where to Copy & Paste Partner Center Identity Values
In **Partner Center -> your product -> Product management -> Product identity**, copy these values into your PowerShell session before running `packaging\windows\build_msix.ps1 -Store`:

| Environment variable | Partner Center source | Where stamped |
|---|---|---|
| `EQHO_STORE_ID` | Base app Store ID (e.g. `9XXXXXXXXXXX`), **must NOT be placeholder `9NBLGGH4XXXX`** | Compiled into `Eqho.exe` (`eqho-app/src/license.rs` via `option_env!("EQHO_STORE_ID")`) |
| `EQHO_UNLIMITED_ADDON_ID` | Durable Add-On Store ID (defaults to published **`9PBMDXC339T9`**) | Compiled into `Eqho.exe` (`eqho-app/src/license.rs` via `option_env!("EQHO_UNLIMITED_ADDON_ID")`) |
| `EQHO_STORE_IDENTITY_NAME` | Package/Identity/Name (e.g. `12345Publisher.Eqho`) | `<Identity Name="...">` (`__IDENTITY_NAME__`) |
| `EQHO_STORE_PUBLISHER` | Package/Identity/Publisher (e.g. `CN=A1B2C3D4-...`) | `<Identity Publisher="...">` (`__PUBLISHER__`) |
| `EQHO_STORE_PUBLISHER_DISPLAY` | Package/Properties/PublisherDisplayName (e.g. `damt.xyz`) | `<PublisherDisplayName>` (`__PUBLISHER_DISPLAY_NAME__`) |
| `EQHO_STORE_DISPLAY_NAME` | Reserved Store product name (defaults to `Eqho` if unset) | `<Properties><DisplayName>` (`__DISPLAY_NAME__`) |

Do **not** commit Partner Center identity strings, base Store IDs, or signing certificates into the repository; `packaging/windows/AppxManifest.xml` stays a template with `__...__` placeholders.

---

## 3. Properties Page
| Field | Value |
|-------|-------|
| Category | **Productivity** |
| Subcategory | (leave blank) |
| Secondary category | **Utilities & tools** (optional) |
| Privacy policy URL | `https://eqho.damt.xyz/privacy/` |
| Website | `https://eqho.damt.xyz/` |
| Support contact info | Use a support email address or `https://damt.xyz` (**do not** use a repository URL) |

**Product declarations (checkboxes):**
- Uses the Microsoft commerce platform for purchases: **Yes** (Free base app with 60 min / 7-day rolling quota + one-time `$9.99` Durable Add-On `eqho_unlimited_unlock` / `9PBMDXC339T9` via `Windows.Services.Store.StoreContext::RequestPurchaseAsync`)
- Depends on non-Microsoft drivers or NT services: **No**
- Accesses, collects, or transmits personal information: **No**. *Privacy note:* All speech recognition (`whisper.cpp` and `sherpa-onnx`) and optional local AI proofreading (`llama.cpp`, off by default) run 100% locally on the user's PC. Audio is never uploaded anywhere (and is only saved locally on disk if the user explicitly enables the opt-in Save Voice Recordings toggle). The only network activity is (1) user-initiated download of open-source speech or proofreading model weights over HTTPS with SHA-256 verification, (2) Windows `StoreContext` add-on licence checks through the Microsoft Store, and (3) optional strictly opt-in anonymous telemetry/crash reports (off by default, never containing audio or text).
- Is a screen reader / accessibility tool: **No**
- Uses a Bluetooth/USB peripheral: **No** (uses standard Windows audio input / WASAPI microphones)

---

## 4. Age Ratings (IARC Questionnaire)
Answer **No** to all questions (no violence, no user-to-user sharing, no data collection, no gambling or controlled substances). Result: **Everyone / 3+** in all regions.

---

## 5. Pricing and Availability
| Field | Value |
|-------|-------|
| Base price | **Free** (includes 60 minutes of offline dictation every 7 rolling days) |
| In-app Durable Add-On | **`eqho_unlimited_unlock`** (`9PBMDXC339T9`): **$9.99 USD** one-time unlock for unlimited offline dictation |
| Upgrading paid 0.9.x users | Automatically grandfathered locally via cached `license.json` (`Full`) on upgrading PCs |
| Markets | **All markets** |
| Visibility | **Public** |
| Discoverability | Available in Store, discoverable |
| Release schedule | **As soon as it passes certification** |
| Device families | **Windows 10/11 Desktop** only |

Reference: <https://learn.microsoft.com/en-us/windows/apps/publish/publish-your-app/price-and-availability>

---

## 6. System Requirements
| Requirement | Minimum | Recommended |
|---|---|---|
| **OS** | Windows 10 version 1809 (build **17763**) | Windows 11 (64-bit) |
| **Architecture** | **x64 (64-bit)** | x64 |
| **Processor** | Any 64-bit x86-64 CPU | Modern 4-core+ CPU |
| **Memory (RAM)** | **4 GB** | 8 GB |
| **Free disk space** | **300 MB** (app + Light ~130 MB model) | 2 GB to 4 GB (for larger multilingual / High quality models + optional Proofread) |
| **Graphics** | Any Windows display (software-rendered Slint UI; fast ONNX CPU models built in) | Vulkan-capable NVIDIA, AMD, or Intel GPU |
| **Audio** | Any Windows microphone (WASAPI) | Headset or USB microphone |
| **Internet** | Required once to download a speech model; **100% offline thereafter** | Optional |
| **Runtime prerequisites** | **None**: static CRT `Eqho.exe` + bundled `whisper.cpp` / `sherpa-onnx` / `llama.cpp` DLLs | None |

---

## 7. What the Package Declares (`packaging/windows/AppxManifest.xml`)
| Manifest field | Value | Meaning |
|---|---|---|
| Identity Name | `__IDENTITY_NAME__` (stamped at build) | Partner Center package identity |
| Publisher | `__PUBLISHER__` (stamped at build) | Partner Center publisher GUID |
| Version | `<major>.<minor>.<patch>.0` (stamped from `rust/Cargo.toml`) | Four-part MSIX version (`0.10.0.0`) |
| ProcessorArchitecture | `x64` | 64-bit Windows desktop |
| Min OS / Max tested | `10.0.17763.0` / `10.0.26100.0` | Windows 10 1809 through Windows 11 24H2 |
| Entry point | `Windows.FullTrustApplication` (`Eqho.exe`) | Packaged Win32 desktop application |
| Capabilities | `rescap:Capability Name="runFullTrust"`, `DeviceCapability Name="microphone"` | Win32 desktop execution + user-initiated microphone capture |
| Startup task | `desktop:StartupTask` (`TaskId="EqhoStartup"`, `Enabled="false"`, `DisplayName="Eqho"`) | Managed via `Windows.ApplicationModel.StartupTask` when packaged |

---

## 8. Store Listing Copy
`docs/store/LISTING.md` is the **single source of truth** for the Store listing text (description, short description, features, What's new, keywords, copyright, privacy summary, screenshots plan, and certification notes).
- **Owner rule:** zero repository URLs anywhere in the listing.

---

## 9. Submission Options: `runFullTrust` Justification (REQUIRED)
Because Eqho declares `rescap:Capability Name="runFullTrust"`, Partner Center requires a written justification on the **Submission Options** page. Paste this:

> Eqho is a full-trust Win32 desktop application (written in Rust using the Slint UI toolkit, packaged as MSIX) for offline voice-to-text dictation and pre-recorded audio transcription. It declares `runFullTrust` because packaged Win32 executables require it to run outside the UWP AppContainer sandbox and provide system-wide dictation: Eqho lives in the Windows system tray, registers a user-configurable global keyboard shortcut (`WH_KEYBOARD_LL`) so users can start and stop dictation from any desktop app, renders a non-activating floating listening pill (`WS_EX_NOACTIVATE`), inserts transcribed text into the user's focused window via private clipboard paste or Unicode `SendInput`, optionally ducks system audio via WASAPI during dictation, and spawns isolated child processes (`Eqho.exe --model-host` for `whisper.cpp` / `sherpa-onnx`, and optional `Eqho.exe --proofread-host` for local `llama.cpp` proofreading) so model switches cleanly release memory. Eqho declares the `microphone` capability solely to capture voice audio while the user is actively dictating. Audio is never uploaded to any server (and is only saved locally if the user explicitly opts into Save Voice Recordings). Eqho installs no drivers or NT services and makes network requests only when the user explicitly downloads an offline model over HTTPS, when Windows checks the Store add-on licence via `StoreContext`, or if the user explicitly opts into anonymous usage/crash reporting.

---

## 10. Notes for Certification (Reviewer Instructions)
Paste this into **Notes for certification**:

> Eqho is a local offline voice-to-text dictation and audio-file transcription app that runs in the Windows system tray.
>
> 1. On first launch, a short 6-step setup wizard opens: choose one of 32 verified dictation languages, verify microphone input, choose a local speech model to download (for example, English Light is ~130 MB and downloads quickly over HTTPS), optionally choose whether to mute other audio while speaking, and test dictation directly in Step 6.
> 2. After setup, Eqho lives in the system tray (left-click the Eqho icon to open the Dashboard with General, Language, Audio, and History tabs; right-click for Start/Stop Dictation, Open Dashboard, and Quit).
> 3. To dictate into any application (such as Notepad), focus a text field, press **Alt+Q**, speak, and press **Alt+Q** again. Transcribed text appears at the cursor. Hovering over the floating pill reveals a quick control bar (silent cancel, timer, 32-language text-only menu, Live/Batch toggle, pin, and Done). You can also transcribe `.wav`, `.mp3`, `.m4a`, `.ogg`, and `.flac` files offline in the **Audio** tab.
> 4. No account or sign-in is required. All speech recognition and optional local AI proofreading run locally on the device (Vulkan GPU or multi-core CPU).
> 5. Eqho is free to install with 60 minutes of offline dictation every 7 rolling days. The optional one-time Durable Add-On `eqho_unlimited_unlock` (Store ID `9PBMDXC339T9`, $9.99 USD) unlocks unlimited dictation via `StoreContext::RequestPurchaseAsync`. During free usage, the bottom bar quietly shows remaining weekly minutes and an "Unlock Unlimited ($9.99)" button; once 60 minutes are reached in a 7-day window, dictation pauses cleanly between sessions (never mid-sentence) until the weekly reset or one-time unlock.

---

## 11. Verifying Store Quota UI States Before Submission
Build with `--features store` and launch isolated demo sessions (each uses a throwaway temp config dir, never touches `%APPDATA%\Eqho`, never calls Store APIs, and never writes `license.json` or `quota.json`):

```powershell
.\Eqho.exe --demo-dashboard --demo-license=trial
.\Eqho.exe --demo-dashboard --demo-license=trial-ended
.\Eqho.exe --demo-dashboard --demo-license=full
.\Eqho.exe --demo-dashboard --demo-license=unknown
```

---

## 12. Build & Upload Steps (Windows)
1. Ensure Windows 10/11 SDK (`makeappx.exe`, `makepri.exe`, `signtool.exe`), Rust 1.95+, and the clean-PC `0.10.0` runtime DLL folder (`whisper.cpp 1.9.6` + `onnx/` `sherpa-onnx` post-2.0.4 + `llm/` `llama.cpp b12894`) are present.
2. Verify committed MSIX logo assets match `generate_assets.py`:
   ```bash
   python3 packaging/windows/generate_assets.py --check
   ```
3. Set all Partner Center identity environment variables in PowerShell:
   ```powershell
   $env:EQHO_STORE_ID                = "<Partner Center Base App Store ID, e.g. 9XXXXXXXXXXX>"
   $env:EQHO_UNLIMITED_ADDON_ID      = "9PBMDXC339T9"
   $env:EQHO_STORE_IDENTITY_NAME     = "<Partner Center Package/Identity/Name>"
   $env:EQHO_STORE_PUBLISHER         = "<Partner Center Package/Identity/Publisher, e.g. CN=...>"
   $env:EQHO_STORE_PUBLISHER_DISPLAY = "<Partner Center PublisherDisplayName>"
   $env:EQHO_STORE_DISPLAY_NAME      = "Eqho"
   ```
4. Build the unsigned Partner Center `.msix` (**do not** pass `-SkipBuild` so `EQHO_STORE_ID` and `EQHO_UNLIMITED_ADDON_ID` are compiled into `Eqho.exe`):
   ```powershell
   powershell -ExecutionPolicy Bypass -File packaging\windows\build_msix.ps1 `
     -Store `
     -DllDir "D:\Vibe Coding\_vm\eqho\0.10.0\dlls"
   ```
   *(If cross-compiling `Eqho.exe` from WSL with `cargo xwin`, export `EQHO_STORE_ID="<RealStoreId>"` and `EQHO_UNLIMITED_ADDON_ID="9PBMDXC339T9"` in the WSL build command first, then pass `-ExePath <built-store-Eqho.exe> -SkipBuild` to `build_msix.ps1 -Store`.)*
5. Upload `dist\store\Eqho-0.10.0-store.msix` (unsigned; Microsoft signs Store packages during certification) on the **Packages** tab in Partner Center.
6. Optional local sideload & Windows App Certification Kit (WACK) check before upload (keep test `.pfx` outside the repo):
   ```powershell
   powershell -ExecutionPolicy Bypass -File packaging\windows\build_msix.ps1 `
     -SignForSideload C:\temp\eqho-test.pfx `
     -DllDir "D:\Vibe Coding\_vm\eqho\0.10.0\dlls"
   Add-AppxPackage dist\store\Eqho-0.10.0-sideload.msix
   ```
