"""Generate searchable base emoji and their supported single-tone modifier positions."""
import urllib.request
from pathlib import Path

root = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
url = 'https://www.unicode.org/Public/emoji/15.1/emoji-test.txt'
groups = {'Smileys & Emotion': 'Faces', 'People & Body': 'People', 'Animals & Nature': 'Nature',
          'Food & Drink': 'Food', 'Travel & Places': 'Places', 'Activities': 'Activities',
          'Objects': 'Objects', 'Symbols': 'Symbols', 'Flags': 'Flags'}
items = {}
tones = set()
with urllib.request.urlopen(url, timeout=30) as data:
    for row in data:
        line = row.decode().strip()
        if line.startswith('# group: '):
            category = groups.get(line[9:])
        if '; fully-qualified' not in line or not category:
            continue
        symbol, version, name = line.split('# ', 1)[1].split(' ', 2)
        if any('🏻' <= char <= '🏿' for char in symbol):
            if symbol.endswith('🏻') and len(symbol) == 2:
                tones.add(symbol[0])
            continue
        items[symbol] = category, name
assert len(items) > 1800
with (root / 'emoji.tsv').open('w', encoding='utf-8', newline='\n') as output:
    for symbol, (category, name) in items.items():
        tone = int(symbol.rstrip('\ufe0f') in tones)
        output.write(f'{category}\t{symbol}\t{tone}\t{name}\n')
