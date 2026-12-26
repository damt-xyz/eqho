// Single source for every outbound link and the release the downloads come from.
export const REPO_URL = 'https://github.com/damt-xyz/eqho';
export const RELEASES_URL = `${REPO_URL}/releases`;
export const LEGACY_URL = `${REPO_URL}/releases/tag/v0.8.10`;
export const SUPPORT_EMAIL = 'support@damt.xyz';
// The release behind the download links. The pages do not name it.
export const VERSION = '0.9.5';
export const STORE_URL = 'https://apps.microsoft.com/detail/9P9X5P0G0F3W';
export const DOWNLOAD_PAGE = '/download/';
// The Android app is in a closed test on Google Play. People join the group first, then the test.
export const ANDROID_BETA = `${DOWNLOAD_PAGE}#android`;
export const ANDROID_GROUP = 'https://groups.google.com/g/eqho-testers/about';
export const ANDROID_TEST = 'https://play.google.com/apps/testing/xyz.damt.eqho';
const file = (name: string) => `${REPO_URL}/releases/download/v${VERSION}/${name}`;
// The files of the release named above. Change names and sizes together with VERSION.
export const FILES = {
  windows: file(`Eqho-Setup-${VERSION}-win-x64.exe`),
  windowsZip: file(`Eqho-portable-${VERSION}-win-x64.zip`),
  mac: file(`Eqho-${VERSION}-macos-arm64.dmg`),
  macIntel: file(`Eqho-${VERSION}-macos-x64.dmg`),
  linux: file(`Eqho-${VERSION}-linux-x64.AppImage`),
  linuxDeb: file(`Eqho-${VERSION}-linux-x64.deb`),
  linuxTar: file(`Eqho-${VERSION}-linux-x64.tar.gz`),
};
