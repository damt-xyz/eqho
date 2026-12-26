#!/usr/bin/env python3
"""Keeps the translations of the app (app/src/main/assets/i18n/*.po) in step with the code.

  translations.py update   adds texts that are new in the code, drops texts that are gone,
                           and writes the few texts that Android itself shows to values-xx
  translations.py check    lists what is missing or broken; exit code 1 if there is anything
"""
import os
import re
import sys

APP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main")
PO_DIR = os.path.join(APP, "assets", "i18n")
LANGUAGES = "es de it pt fr nl pl ru uk bg sk cs hr ro fi zh ja ko vi id mk sr sl lt lv tr hu et sq bs az th lo fa ur".split()
FORMS = {**{c: 1 for c in "zh ja ko vi id tr hu az th lo fa".split()}, **{c: 3 for c in "pl ru uk cs sk hr ro sr lt lv bs".split()}, "sl": 4}
RULES = {
    1: "nplurals=1; plural=0;",
    2: "nplurals=2; plural=(n != 1);",
    "fr": "nplurals=2; plural=(n > 1);",
    "ru": "nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : n%10>=2 && n%10<=4 && (n%100<12 || n%100>14) ? 1 : 2);",
    "pl": "nplurals=3; plural=(n==1 ? 0 : n%10>=2 && n%10<=4 && (n%100<12 || n%100>14) ? 1 : 2);",
    "cs": "nplurals=3; plural=(n==1 ? 0 : n>=2 && n<=4 ? 1 : 2);",
    "ro": "nplurals=3; plural=(n==1 ? 0 : n==0 || (n%100>0 && n%100<20) ? 1 : 2);",
}
RULES.update({
    "mk": "nplurals=2; plural=(n%10==1 && n%100!=11 ? 0 : 1);",
    "lt": "nplurals=3; plural=(n%10==1 && n%100!=11 ? 0 : n%10>=2 && (n%100<10 || n%100>=20) ? 1 : 2);",
    "sl": "nplurals=4; plural=(n%100==1 ? 0 : n%100==2 ? 1 : n%100==3 || n%100==4 ? 2 : 3);",
})
RULES.update(sr=RULES["ru"], lv=RULES["lt"], pt=RULES["fr"], uk=RULES["ru"], hr=RULES["ru"], bs=RULES["ru"], sk=RULES["cs"])
TEXT = r'"((?:[^"\\]|\\.)*)"'
# Texts in res/values/strings.xml, which Android shows by itself.
ANDROID = "share_target_label ime_name qs_tile_label accessibility_service_description ime_subtype_keyboard".split()


def from_kotlin(text):
    text = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), text)
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m.group(1), m.group(1)), text)


def texts_in_code():
    """All texts as {(context, one, other): file name}, in the order of the code."""
    found = {}
    folders = [f for edition in ("main", "play", "foss") for f in os.walk(os.path.join(APP, "..", edition, "java"))]
    for folder, _, names in sorted(folders):
        for name in sorted(names):
            if not name.endswith(".kt") or os.path.basename(folder) == "i18n":
                continue
            code = open(os.path.join(folder, name), encoding="utf-8").read()
            hits = [(m.start(), None, m.group(1), None) for m in re.finditer(r"\btr(?:Key)?\(\s*" + TEXT, code)]
            hits += [(m.start(), m.group(1), m.group(2), None) for m in re.finditer(r"\btrIn\(\s*" + TEXT + r",\s*" + TEXT, code)]
            hits += [(m.start(), None, m.group(2), m.group(3)) for m in
                     re.finditer(r"\btrCount\(\s*([^\n]*?),\s*" + TEXT + r",\s*" + TEXT, code)]
            for _, context, one, other in sorted(hits, key=lambda h: h[0]):
                key = (context, from_kotlin(one), None if other is None else from_kotlin(other))
                found.setdefault(key, name)
    xml = open(os.path.join(APP, "res", "values", "strings.xml"), encoding="utf-8").read()
    for name in ANDROID:
        found.setdefault((None, android_text(xml, name), None), "strings.xml")
    return found


def android_text(xml, name):
    text = re.search(r'<string name="%s"[^>]*>(.*?)</string>' % name, xml, re.S).group(1)
    return text.replace("&amp;", "&").replace("\\'", "'")


def quote(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t") + '"'


def read_po(code):
    path = os.path.join(PO_DIR, code + ".po")
    if not os.path.exists(path):
        return {}
    entries, now, field = {}, {}, None
    for line in open(path, encoding="utf-8").read().split("\n") + [""]:
        line = line.strip()
        if not line:
            if now.get("msgid"):
                forms = [now[k] for k in sorted(now) if k.startswith("msgstr")]
                entries[(now.get("msgctxt"), now["msgid"], now.get("msgid_plural"))] = forms
            now, field = {}, None
        elif not line.startswith("#"):
            word, _, rest = line.partition('"')
            field = word.strip() or field
            now[field] = now.get(field, "") + from_kotlin(rest[:-1])
    return entries


def write_po(code, texts, entries):
    count = FORMS.get(code, 2)
    out = ['msgid ""', 'msgstr ""', '"Content-Type: text/plain; charset=UTF-8\\n"', '"Language: %s\\n"' % code,
           '"Plural-Forms: %s\\n"' % RULES.get(code, RULES[count] if count < 3 else ""), ""]
    for (context, one, other), source in texts.items():
        forms = entries.get((context, one, other)) or [""] * (count if other else 1)
        out.append("#: " + source)
        if context:
            out.append("msgctxt " + quote(context))
        out.append("msgid " + quote(one))
        if other is None:
            out.append("msgstr " + quote(forms[0]))
        else:
            out.append("msgid_plural " + quote(other))
            out += ["msgstr[%d] %s" % (i, quote(form)) for i, form in enumerate(forms)]
        out.append("")
    os.makedirs(PO_DIR, exist_ok=True)
    open(os.path.join(PO_DIR, code + ".po"), "w", encoding="utf-8").write("\n".join(out))


def write_android(code, entries):
    xml = open(os.path.join(APP, "res", "values", "strings.xml"), encoding="utf-8").read()
    rows = []
    for name in ANDROID:
        text = (entries.get((None, android_text(xml, name), None)) or [""])[0]
        if text:
            text = text.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'").replace('"', '\\"')
            plain = ' formatted="false"' if "%" in text else ""
            rows.append('    <string name="%s"%s>%s</string>\n' % (name, plain, text))
    # Android counts Serbian without a script as Cyrillic, so phones set to Latin need their own folder.
    for name in {"id": ["in"], "sr": ["sr", "b+sr+Latn"]}.get(code, [code]) if rows else []:
        folder = os.path.join(APP, "res", "values-" + name)
        os.makedirs(folder, exist_ok=True)
        open(os.path.join(folder, "strings.xml"), "w", encoding="utf-8").write(
            '<?xml version="1.0" encoding="utf-8"?>\n<!-- Written by scripts/translations.py from assets/i18n/%s.po -->\n<resources>\n%s</resources>\n'
            % (code, "".join(rows)))


def problems(code, texts, entries):
    count = FORMS.get(code, 2)
    for key in texts:
        context, one, other = key
        forms = entries.get(key)
        if not forms or not all(forms):
            yield "missing: %r" % one
            continue
        if len(forms) != (count if other else 1):
            yield "%d forms instead of %d: %r" % (len(forms), count, one)
        for form in forms:
            if other is None and sorted(re.findall(r"\{\d\}", form)) != sorted(re.findall(r"\{\d\}", one)):
                yield "different {0}: %r -> %r" % (one, form)
            if other and set(re.findall(r"\{[1-9]\}", form)) != set(re.findall(r"\{[1-9]\}", other)):
                yield "different {1}: %r -> %r" % (one, form)
            if re.search("[\u2013\u2014]", form):
                yield "long dash: %r" % form
            if form != form.strip():
                yield "space at the edge: %r" % form


def main():
    texts = texts_in_code()
    if sys.argv[1:] == ["update"]:
        for code in LANGUAGES:
            entries = read_po(code)
            write_po(code, texts, entries)
            write_android(code, entries)
    bad = 0
    for code in LANGUAGES:
        found = list(problems(code, texts, read_po(code)))
        bad += len(found)
        if found:
            print("%s: %d" % (code, len(found)), *found[:8], sep="\n  ")
    print("%d texts, %d languages, %d problems" % (len(texts), len(LANGUAGES), bad))
    return 1 if bad and sys.argv[1:] != ["update"] else 0


if __name__ == "__main__":
    sys.exit(main())
