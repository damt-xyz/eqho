"""Rebuild the offline typing assets with Python 3, or verify them without network access."""
import hashlib
from pathlib import Path
import sys
import urllib.request
import unicodedata

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main/assets/typing'
REV = '525f9b560de45753a5ea01069454e72e9aa541c6'
URL = f'https://raw.githubusercontent.com/hermitdave/FrequencyWords/{REV}/content/2018'
ALPHABETS = {
    'mk': 'абвгдѓежзѕијклљмнњопрстќуфхцчџш',
    'ru': 'абвгдеёжзийклмнопрстуфхцчшщъыьэюя',
    'bg': 'абвгдежзийклмнопрстуфхцчшщъьюя',
    'uk': 'абвгґдеєжзиіїйклмнопрстуфхцчшщьюя',
    'sr': 'abcčćdđefghijklmnoprsštuvzž',
    'lt': 'aąbcčdeęėfghiįyjklmnoprsštuųūvzž',
    'lv': 'aābcčdeēfgģhiījkķlļmnņoprsštuūvzž',
    'tr': 'abcçdefgğhıijklmnoöprsştuüvyzâîû',
    'hu': 'aábcdeéfghiíjklmnoóöőpqrstuúüűvwxyz',
    'et': 'abcdefghijklmnopqrsšzžtuvwõäöüxy',
    'sq': 'abcçdeëfghijklmnopqrstuvxyz',
    'bs': 'abcčćdđefghijklmnoprsštuvzž',
    'fa': 'آأؤئءابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی',
}
# There is no list for Azerbaijani and Urdu, and Thai and Lao write no spaces between words.
# The Ukrainian subtitle list mixes in Russian source dialogue.
RUSSIAN = set('что это мне как меня нет его она тебя если они чтобы есть просто кто почему спасибо тебя было только когда мой очень сейчас уже еще или тебя тоже здесь хорошо тебя все для того хочу будет знаю давай так надо быть потому хочу тогда это'.split())
ROOT.mkdir(parents=True, exist_ok=True)
manifest = []
for code in 'en mk sl de it es pt ru nl pl fr uk bg sk fi cs hr ro sr lt lv tr hu et sq bs fa'.split():
    path = ROOT / f'{code}.txt'
    if '--check' not in sys.argv:
        with urllib.request.urlopen(f'{URL}/{code}/{code}_50k.txt', timeout=30) as stream:
            words = {}
            script = 'CYRILLIC' if code in ('mk', 'ru', 'uk', 'bg') else 'ARABIC' if code == 'fa' else 'LATIN'
            for row in stream:
                word = row.decode().split()[0]
                if code == 'fa':  # The list mixes in the Arabic letters for ye and kaf.
                    word = word.replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک')
                if code in ALPHABETS and not set(word).issubset(ALPHABETS[code]):
                    continue
                if code == 'uk' and word in RUSSIAN:
                    continue
                if ((2 if code == 'fa' else 3) <= len(word) <= 21 and word == word.lower() and word.isalpha()
                        and all(unicodedata.name(ch).startswith(script) for ch in word)):
                    words[word] = None
                if len(words) == 15000:
                    break
            assert len(words) >= 10000
            path.write_bytes(('\n'.join(words) + '\n').encode())
    manifest.append(f'{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.name}\n')
    print(code, flush=True)
checks = ROOT / 'SHA256SUMS'
if '--check' in sys.argv:
    assert checks.read_text() == ''.join(manifest)
else:
    checks.write_text(''.join(manifest))
