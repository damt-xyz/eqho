"""Writes THIRD_PARTY_LICENSES.txt: the full license texts of everything that is inside Eqho.

    python3 packaging/licenses.py            (from the repository, needs the crates in Cargo's cache)

The Rust crates come from `cargo tree` for Windows and Linux. The texts are taken from the crates themselves.
A crate without a text of its own gets the standard text of its license from another crate.
"""
import os, re, subprocess, glob, collections, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TARGETS = ('x86_64-pc-windows-msvc', 'x86_64-unknown-linux-gnu')
CACHE = os.path.expanduser('~/.cargo/registry/src')

crates = {}
for target in TARGETS:
    out = subprocess.run(['cargo', 'tree', '--offline', '-p', 'eqho-app', '--target', target, '-e', 'normal', '--prefix', 'none', '-f', '{p}|{l}|{r}'],
                         cwd=os.path.join(ROOT, 'rust'), capture_output=True, text=True, check=True).stdout
    for line in out.splitlines():
        pkg, lic, repo = line.replace(' (*)', '').split('|')
        name, version = pkg.split()[:2]
        if '(/' not in pkg: crates[(name, version.lstrip('v'))] = (lic, repo)

def text_of(path):
    return '\n'.join(l.rstrip() for l in open(path, encoding='utf-8', errors='replace').read().replace('\r', '').strip('\n').split('\n'))

texts = collections.defaultdict(list); bare = []
for (name, version), (lic, repo) in sorted(crates.items()):
    folders = glob.glob(f'{CACHE}/*/{name}-{version}')
    files = [f for d in folders for f in sorted(glob.glob(d + '/*') + glob.glob(d + '/LICENSES/*')) if os.path.isfile(f) and re.match(r'(licen[sc]e|copying|copyright|notice|unlicense)', os.path.basename(f), re.I) or '/LICENSES/' in f]
    if not files: bare.append(f'{name} {version} ({lic}) {repo}')
    for f in files: texts[text_of(f)].append(f'{name} {version}')

more = [('TinyASR', 'rust/vendor/tinyasr/LICENSE'), ('Inter (font)', 'assets/fonts/LICENSE-Inter.txt'), ('Phosphor Icons (font)', 'assets/fonts/LICENSE-Phosphor.txt')]
for name, path in more:
    p = os.path.join(ROOT, path)
    if os.path.exists(p): texts[text_of(p)].append(name)
    else: print('no file:', path, file=sys.stderr)
extra = {
    'whisper.cpp and ggml': ('Copyright (c) 2023-2026 The ggml authors', 'mit'),
    'ONNX Runtime': ('Copyright (c) Microsoft Corporation', 'mit'),
    'Silero VAD': ('Copyright (c) 2020-present Silero Team', 'mit'),
}
MIT = '''Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.'''
for name, (who, _) in extra.items(): texts['MIT License\n\n' + who + '\n\n' + MIT].append(name)
apache = next(t for t in texts if 'Apache License' in t[:200] and 'END OF TERMS AND CONDITIONS' in t)
texts[apache] += ['sherpa-onnx', 'OpenCC character tables']

# Symphonia brings no text of its own. Its source code is at the address in the list.
texts[text_of('/usr/share/common-licenses/MPL-2.0')] += [f'{n} {v}' for (n, v), (lic, _) in crates.items() if 'MPL-2.0' in lic]

line = '=' * 78
with open(os.path.join(ROOT, 'THIRD_PARTY_LICENSES.txt'), 'w', encoding='utf-8') as out:
    out.write('Eqho: the full license texts of the software inside Eqho\n' + line + '\n\nWhat each part is and where it comes from: THIRD_PARTY_NOTICES.txt.\nMade by packaging/licenses.py. Do not edit by hand.\n\n')
    if bare: out.write('These parts name their license but bring no text. The texts are below.\n\n' + '\n'.join('  ' + b for b in bare) + '\n\n')
    for text, names in sorted(texts.items(), key=lambda x: (-len(x[1]), x[1][0])):
        out.write(line + '\nUsed by: ' + ', '.join(sorted(set(names))) + '\n' + line + '\n\n' + text + '\n\n')
print(len(crates), 'crates,', len(texts), 'texts,', len(bare), 'without a text')
