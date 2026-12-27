# Eqho Android

Eqho for Android turns your voice into text on your phone. It shares `eqho-core` (Rust) and `whisper.cpp` with Desktop Eqho.

Licensed under **GNU AGPL-3.0** (`AGPL-3.0-only`). External pull requests require signing the [damt.xyz CLA](https://github.com/damt-xyz/.github/blob/main/CLA.md); see [CONTRIBUTING.md](https://github.com/damt-xyz/.github/blob/main/CONTRIBUTING.md).

## Distribution Flavors

`mobile/android/app/build.gradle.kts` defines two Gradle product flavors on the `distribution` dimension:

- **`foss` (F-Droid / Open Source):**
  - 100% free and unlimited offline dictation.
  - Zero Google Play Billing dependency (`com.android.billingclient` is excluded from the classpath).
  - Zero analytics or telemetry key (`BuildConfig.POSTHOG_KEY` is always empty).
  - Build command:
    ```bash
    ./gradlew assembleFossRelease
    ```

- **`play` (Google Play):**
  - Free tier with 60 min/week allowance (7-day rolling cycle starting on first dictation) plus a single one-time unlock (`eqho_unlimited_unlock`) via Google Play Billing. Zero ads, zero subscriptions.
  - Strictly opt-in anonymous PostHog EU telemetry when `EQHO_POSTHOG_KEY` is supplied at build time (off by default; zero audio, text, or app names).
  - Build command:
    ```bash
    EQHO_EDITION=play ./gradlew bundlePlayRelease
    ```

## Native Build (Rust + whisper.cpp)

Build `libeqho_mobile_ffi.so` and `libwhisper.so` (16 KB page-size aligned for Android 15+) before assembling:

```bash
./scripts/build-native.sh
```

## Running Tests & Verification

```bash
./gradlew testFossDebugUnitTest testPlayDebugUnitTest
./gradlew lintFossDebug lintPlayDebug
```

## F-Droid Metadata

- The Google Play texts are in `docs/store/PLAY-LISTING.md`. How to write them: `docs/ai/BRAND_STYLE_GUIDE.md`, section 6.
- The F-Droid store text and pictures live in `fastlane/metadata/android/en-US/` in the repository root. F-Droid does not look for them anywhere else.
- A ready-to-submit `fdroiddata` recipe template lives in `mobile/android/fdroid/xyz.damt.eqho.yml`.
