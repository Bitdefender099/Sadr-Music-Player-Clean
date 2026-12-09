#!/usr/bin/env python3
"""Apply Nova branding and remove the retired Persian locale resources."""
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET

ET.register_namespace("android", "http://schemas.android.com/apk/res/android")

root = Path("app/src/main/res")
# Nova is English-only. Remove the inherited Persian resource directory entirely.
fa_dir = root / "values-fa"
if fa_dir.exists():
    shutil.rmtree(fa_dir)

# Normalize remaining localized resources without changing internal package/class names.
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

# Android launcher/widget labels are also user-visible; resources alone do not cover hardcoded labels.
manifest_path = root.parent / "AndroidManifest.xml"
manifest_tree = ET.parse(manifest_path)
android_label = "{http://schemas.android.com/apk/res/android}label"
label_map = {
    "Rhythm Lyrics": "Nova AI Lyrics",
    "Rhythm Cookie": "Nova AI Cookie",
    "Rhythm Stats": "Nova AI Stats",
}
for element in manifest_tree.getroot().iter():
    label = element.attrib.get(android_label)
    if label in label_map:
        element.set(android_label, label_map[label])
    elif label and "Rhythm" in label:
        element.set(android_label, label.replace("Rhythm", "Nova AI"))
manifest_tree.write(manifest_path, encoding="utf-8", xml_declaration=True)

for element in manifest_tree.getroot().iter():
    label = element.attrib.get(android_label)
    if label and "Rhythm" in label:
        raise SystemExit(f"Legacy manifest label remains: {label}")

if (root / "values-fa").exists():
    raise SystemExit("Persian locale resources must not be packaged.")

print("English-only Nova resources and visible branding verified.")
