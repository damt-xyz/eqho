import { defineConfig } from 'astro/config';

export default defineConfig({
  devToolbar: { enabled: false },
  // Served at https://eqho.damt.xyz/ (GitHub Pages custom domain); the old
  // damt-xyz.github.io/eqho/ address redirects here.
  site: 'https://eqho.damt.xyz',
  base: '/',
  // Languages the website had until December 2026. Old links lead to the English start page.
  redirects: Object.fromEntries(['sv', 'da', 'nb', 'cs', 'ro', 'hu', 'el', 'hr', 'ca', 'hi', 'th', 'he', 'mk', 'sr-Latn'].map((lang) => [`/${lang}`, '/'])),
});
