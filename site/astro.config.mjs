import { defineConfig } from 'astro/config';

export default defineConfig({
  devToolbar: { enabled: false },
  // Served at https://eqho.damt.xyz/ (GitHub Pages custom domain); the old
  // damt-xyz.github.io/eqho/ address redirects here.
  site: 'https://eqho.damt.xyz',
  base: '/',
});
