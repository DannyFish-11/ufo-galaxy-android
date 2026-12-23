#!/usr/bin/env python3
"""Generate the Latin-script Uyghur resources (values-b+ug+Latn) from the Arabic-script ones (values-ug).

Transliteration follows ULY (Uyghur Latin Yéziqi). Text that is not Uyghur Arabic script is left as is.
Usage: python3 tools/uyghur/ug_latn.py
"""
import pathlib
import re
import sys

RES = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/res"
SRC, DST = RES / "values-ug", RES / "values-b+ug+Latn"

LETTERS = {
    "ا": "a", "ە": "e", "ب": "b", "پ": "p", "ت": "t", "ج": "j", "چ": "ch", "خ": "x", "د": "d", "ر": "r",
    "ز": "z", "ژ": "zh", "س": "s", "ش": "sh", "غ": "gh", "ف": "f", "ق": "q", "ك": "k", "گ": "g", "ڭ": "ng",
    "ل": "l", "م": "m", "ن": "n", "ھ": "h", "و": "o", "ۇ": "u", "ۆ": "ö", "ۈ": "ü", "ۋ": "w", "ې": "ë",
    "ى": "i", "ي": "y",
}
HAMZA = "ئ"
MARK = "\x01"
PUNCT = {"،": ",", "؛": ";", "؟": "?"}
# Letter pairs that would read as one ULY digraph when written next to each other.
SPLIT = {("n", "g"), ("n", "gh"), ("s", "h"), ("z", "h"), ("g", "h"), ("c", "h")}
# Names keep their capital wherever they stand.
NAMES = {"muka": "Muka", "uyghurche": "Uyghurche"}
WORD = re.compile("[%s%s]+" % ("".join(LETTERS), HAMZA))
ELEMENT = re.compile(r"(<(string|item)\b[^>]*>)(.*?)(</\2>)", re.S)
UNKNOWN = re.compile(r"[\u0600-\u06ff\u0750-\u077f\ufb50-\ufdff\ufe70-\ufeff]")


def word(w: str) -> str:
    out = []
    for i, ch in enumerate(w):
        if ch == HAMZA:
            if i:
                out.append("'")
            continue
        cur = LETTERS[ch]
        if out and (out[-1], cur) in SPLIT:
            out.append("'")
        out.append(cur)
    text = "".join(out)
    for stem, name in NAMES.items():
        if text.startswith(stem):
            return name + text[len(stem):]
    return text


def capitalize(text: str) -> str:
    """Capital letter at the start of the text and of each sentence after . ! ? or a line break."""
    def up(m):
        return m.group(1) + m.group(2).upper()
    # Only transliterated words (marked with MARK) are capitalised: URLs, commands and other literals keep their case.
    text = re.sub(r"^(\s*[\"«(\[]*" + MARK + r")([a-zöüë])", up, text)
    text = re.sub(r"((?<!\.)[.!?][»\")]*\s+[«\"(]?" + MARK + r"|\\n\s*[«\"(]?" + MARK + r"|(?<=\S)\|" + MARK + r")([a-zöüë])", up, text)
    return text.replace(MARK, "")


def text(s: str) -> str:
    was_arabic = bool(WORD.search(s))
    s = WORD.sub(lambda m: MARK + word(m.group()), s)
    for a, b in PUNCT.items():
        s = s.replace(a, b)
    s = s.replace("'", "\\'").replace("\\\\'", "\\'")
    return capitalize(s)


def convert(xml: str) -> str:
    def element(m):
        body = m.group(3)
        if "ui_locale" in m.group(1):
            body = "ug-Latn"
        return m.group(1) + text(body) + m.group(4)
    return ELEMENT.sub(element, xml)


def main() -> int:
    DST.mkdir(exist_ok=True)
    bad = 0
    for f in sorted(SRC.glob("*.xml")):
        out = convert(f.read_text(encoding="utf-8"))
        for m in UNKNOWN.finditer(re.sub(r"<!--.*?-->", "", out, flags=re.S)):
            bad += 1
            print(f"{f.name}: untransliterated character {m.group()!r} (U+{ord(m.group()):04X})", file=sys.stderr)
        (DST / f.name).write_text(out, encoding="utf-8")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
