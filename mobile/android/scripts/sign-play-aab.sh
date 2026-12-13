#!/usr/bin/env bash
# Interactive Google Play upload signing helper for Eqho Android App Bundles (.aab).
# - Stores the private upload keystore strictly OUTSIDE the git repo.
# - Reads keystore passwords silently (never echoed, never written to disk or git).
# - Signs the unsigned release .aab with SHA256withRSA and verifies via jarsigner.
set -euo pipefail

JAVA_HOME_DEFAULT="/home/devmvt39/tools/jdk17"
JAVA_HOME="${JAVA_HOME:-$JAVA_HOME_DEFAULT}"
KEYTOOL="$JAVA_HOME/bin/keytool"
JARSIGNER="$JAVA_HOME/bin/jarsigner"

KEYSTORE_DIR="/mnt/d/Vibe Coding/eqho-mobile/signing"
KEYSTORE_PATH="${EQHO_UPLOAD_KEYSTORE_PATH:-$KEYSTORE_DIR/eqho-upload-key.jks}"
KEY_ALIAS="${EQHO_UPLOAD_KEY_ALIAS:-eqho-upload}"

VERSION="${1:-0.1.6}"
RELEASE_DIR="/mnt/d/Vibe Coding/eqho-mobile/releases/v$VERSION"
UNSIGNED_AAB="$RELEASE_DIR/eqho-android-v$VERSION-release.aab"
SIGNED_AAB="$RELEASE_DIR/eqho-android-v$VERSION-release-signed.aab"

if [ ! -x "$KEYTOOL" ] || [ ! -x "$JARSIGNER" ]; then
  echo "ERROR: keytool/jarsigner not found under JAVA_HOME=$JAVA_HOME" >&2
  exit 1
fi

if [ ! -f "$UNSIGNED_AAB" ]; then
  echo "ERROR: Unsigned AAB not found: $UNSIGNED_AAB" >&2
  exit 1
fi

mkdir -p "$KEYSTORE_DIR"

if [ ! -f "$KEYSTORE_PATH" ]; then
  echo "=== Creating new Google Play Upload Keystore ==="
  echo "Path:  $KEYSTORE_PATH"
  echo "Alias: $KEY_ALIAS"
  echo "IMPORTANT: Save this keystore file and password in your password manager!"
  echo ""
  "$KEYTOOL" -genkeypair -v \
    -storetype PKCS12 \
    -keystore "$KEYSTORE_PATH" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000
  echo ""
  echo "Upload keystore created at: $KEYSTORE_PATH"
fi

echo ""
echo "=== Signing $UNSIGNED_AAB ==="
cp -f "$UNSIGNED_AAB" "$SIGNED_AAB"
"$JARSIGNER" -verbose \
  -sigalg SHA256withRSA \
  -digestalg SHA-256 \
  -keystore "$KEYSTORE_PATH" \
  "$SIGNED_AAB" \
  "$KEY_ALIAS"

echo ""
echo "=== Verifying AAB signature ==="
"$JARSIGNER" -verify "$SIGNED_AAB"

echo ""
echo "SUCCESS! Signed Play Bundle ready to upload:"
echo "  Windows: D:\\Vibe Coding\\eqho-mobile\\releases\\v$VERSION\\eqho-android-v$VERSION-release-signed.aab"
echo "  WSL:     $SIGNED_AAB"
