#!/usr/bin/env python3
"""Apply the minimal Nova AI identity/language patch to the pinned Rhythm checkout."""
from pathlib import Path
import re

root = Path(".")
gradle = root / "app/build.gradle.kts"
text = gradle.read_text()
old = 'applicationId = "chromahub.rhythm.app"'
if old not in text:
    raise SystemExit("Expected Rhythm applicationId was not found; refusing an unsafe patch.")
gradle.write_text(text.replace(old, 'applicationId = "com.novaai.musicplayer"'))

# Keep the original Rhythm UI and resources. Change only the visible app name.
for path in (root / "app/src/main/res").glob("values*/strings.xml"):
    data = path.read_text()
    data, count = re.subn(r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
                          r'\1Nova AI\2', data, count=1)
    if count:
        path.write_text(data)

lang = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/components/settings/LanguageSwitcher.kt"
data = lang.read_text()
anchor = 'LanguageOption("en", "English", "English", 100),'
if anchor not in data:
    raise SystemExit("Language list anchor not found; refusing an unsafe patch.")
if 'LanguageOption("fa"' not in data:
    data = data.replace(anchor, anchor + '\n        LanguageOption("fa", "Persian", "فارسی", 0),')
lang.write_text(data)

locale = root / "app/src/main/res/xml/locale_config.xml"
data = locale.read_text()
if '<locale android:name="fa"/>' not in data:
    data = data.replace('<locale android:name="en"/>', '<locale android:name="en"/>\n    <locale android:name="fa"/>')
locale.write_text(data)

# Do not introduce any startup language chooser. Rhythm's existing settings switcher remains the only control.
print("Nova identity and Persian language option applied; original Rhythm UI/audio code preserved.")
