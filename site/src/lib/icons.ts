// Phosphor Icons (Regular, MIT; licence in public/licenses/phosphor-icons.txt), the same set as in the app.
const files = import.meta.glob('../icons/*.svg', { query: '?raw', import: 'default', eager: true }) as Record<string, string>;

export function icon(name: string): string {
  const svg = files[`../icons/${name}.svg`];
  if (!svg) throw new Error(`No icon "${name}" in src/icons`);
  return svg.replace('<svg ', '<svg aria-hidden="true" focusable="false" ');
}
