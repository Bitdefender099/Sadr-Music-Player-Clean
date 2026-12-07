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

# Expand existing 64-bit PEQ engine capacity to 64 filters.
peq_model = root / "app/src/main/java/chromahub/rhythm/app/infrastructure/audio/peq/PeqModel.kt"
peq_data = peq_model.read_text()
old_limit = "const val MAX_FILTERS = 20"
new_limit = "const val MAX_FILTERS = 64"
if old_limit in peq_data:
    peq_data = peq_data.replace(old_limit, new_limit, 1)
elif new_limit not in peq_data:
    raise SystemExit("Expected PEQ filter limit not found; refusing an unsafe patch.")
peq_model.write_text(peq_data)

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

# Install the native 64-filter editor into the existing Rhythm equalizer screen.
editor_source = root / "NovaParametricEditor.kt"
editor_target = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/NovaParametricEditor.kt"
if not editor_source.exists():
    raise SystemExit("Nova parametric editor source is missing.")
editor_target.write_text(editor_source.read_text())

equalizer_screen = root / "app/src/main/java/chromahub/rhythm/app/features/local/presentation/screens/EqualizerScreen.kt"
screen_data = equalizer_screen.read_text()
editor_call = "                NovaParametricEditor(viewModel)\\n\\n"
anchor = "                Surface(\\n                    color = MaterialTheme.colorScheme.surfaceContainer,"
if "NovaParametricEditor(viewModel)" not in screen_data:
    if anchor not in screen_data:
        raise SystemExit("Equalizer screen insertion point not found.")
    screen_data = screen_data.replace(anchor, editor_call + anchor, 1)
equalizer_screen.write_text(screen_data)

# Do not introduce any startup language chooser. Rhythm's existing settings switcher remains the only control.
assert "const val MAX_FILTERS = 64" in peq_model.read_text()
print("Nova identity, Persian language option, and 64-filter parametric EQ capacity applied; original Rhythm UI/audio code preserved.")
