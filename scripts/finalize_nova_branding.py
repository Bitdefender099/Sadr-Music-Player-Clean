#!/usr/bin/env python3
"""Preserve upstream Persian translations while applying Nova-specific resource overrides."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

root = Path("app/src/main/res")
backup = Path(sys.argv[1])
fa_path = root / "values-fa/strings.xml"
if not backup.is_file() or not fa_path.is_file():
    raise SystemExit("Persian resource backup or patched resource is missing.")

base = ET.parse(backup).getroot()
patched = ET.parse(fa_path).getroot()
existing = {node.attrib.get("name"): node for node in base.findall("string")}
for node in patched.findall("string"):
    name = node.attrib.get("name")
    if not name:
        continue
    if name in existing:
        target = existing[name]
        target.text = node.text
        target.attrib.update(node.attrib)
    else:
        base.append(node)

fa_path.write_text(
    '<?xml version="1.0" encoding="utf-8"?>\n'
    + ET.tostring(base, encoding="unicode")
    + "\n",
    encoding="utf-8",
)

# Normalize all localized app labels and visible resource text without touching
# Kotlin/Java package identifiers or internal source namespaces.
for strings_path in root.glob("values*/strings.xml"):
    data = strings_path.read_text(encoding="utf-8")
    data = data.replace("Rhythm", "Nova AI")
    data = re.sub(
        r'(<string\\s+name="app_name"[^>]*>).*?(</string>)',
        r'\\1Nova AI Music Player\\2',
        data,
        count=1,
    )
    strings_path.write_text(data, encoding="utf-8")

# Require every locale file to contain the same full application label.
for strings_path in root.glob("values*/strings.xml"):
    data = strings_path.read_text(encoding="utf-8")
    if 'name="app_name"' in data and "Nova AI Music Player" not in data:
        raise SystemExit(f"Incorrect app label in {strings_path}")
    if "Rhythm" in data:
        raise SystemExit(f"Legacy user-visible branding remains in {strings_path}")

print("Persian translations preserved; localized resources branded Nova AI Music Player.")
