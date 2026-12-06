#!/usr/bin/env python3
"""Build values-ar/<file>.xml from values/<file>.xml plus a {name: arabic} table (tools/ar/<file>.json)."""
import json, re, sys, pathlib
root = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res"
for tbl in sorted((pathlib.Path(__file__).parent / "ar").glob("*.json")):
    name = tbl.stem
    ar = json.loads(tbl.read_text(encoding="utf-8"))
    out = ['<?xml version="1.0" encoding="utf-8"?>', '<resources>']
    for line in (root / "values" / f"{name}.xml").read_text(encoding="utf-8").splitlines():
        m = re.match(r'(\s*<string name="([^"]+)"[^>]*>)(.*)(</string>)\s*$', line)
        if m and m.group(2) in ar:
            t = ar[m.group(2)].replace("'", "\\'")
            out.append(f"{m.group(1)}{t}{m.group(4)}")
    out.append('</resources>')
    (root / "values-ar" / f"{name}.xml").write_text("\n".join(out) + "\n", encoding="utf-8")
    print(name, len(ar))
