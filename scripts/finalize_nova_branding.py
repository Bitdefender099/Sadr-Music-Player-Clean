#!/usr/bin/env python3
"""Preserve upstream Persian translations while applying Nova-specific resource overrides."""
from pathlib import Path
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

newline = chr(10)
fa_path.write_text(
    '<?xml version="1.0" encoding="utf-8"?>' + newline
    + ET.tostring(base, encoding="unicode") + newline,
    encoding="utf-8",
)

# Normalize localized resources without changing internal package/class names.
for strings_path in root.glob("values*/strings.xml"):
    tree = ET.parse(strings_path)
    for node in tree.getroot().findall("string"):
        if node.text:
            node.text = node.text.replace("Rhythm", "Nova AI")
        if node.attrib.get("name") == "app_name":
            node.text = "Nova AI Music Player"
    tree.write(strings_path, encoding="utf-8", xml_declaration=True)

for strings_path in root.glob("values*/strings.xml"):
    tree = ET.parse(strings_path)
    for node in tree.getroot().findall("string"):
        if node.attrib.get("name") == "app_name" and node.text != "Nova AI Music Player":
            raise SystemExit(f"Incorrect app label in {strings_path}")
        if node.text and "Rhythm" in node.text:
            raise SystemExit(f"Legacy user-visible branding remains in {strings_path}")

print("Persian translations preserved; localized resources branded Nova AI Music Player.")
