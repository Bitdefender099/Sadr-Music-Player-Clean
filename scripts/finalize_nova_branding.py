#!/usr/bin/env python3
"""Apply Nova branding and remove the retired Persian locale resources."""
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET

ET.register_namespace("android", "http://schemas.android.com/apk/res/android")

root = Path("app/src/main/res")
# Install the two user-supplied Nova images: first is the app icon, second is
# used on the welcome screen and as the no-artwork album/artist fallback.
asset_root = Path("assets")
icon_asset = asset_root / "nova_icon.webp"
welcome_asset = asset_root / "nova_splash_art.webp"
if not icon_asset.is_file() or not welcome_asset.is_file():
    raise SystemExit("Nova icon and splash artwork assets are required.")
drawable_nodpi = root / "drawable-nodpi"
mipmap_nodpi = root / "mipmap-nodpi"
drawable_nodpi.mkdir(parents=True, exist_ok=True)
mipmap_nodpi.mkdir(parents=True, exist_ok=True)
shutil.copyfile(icon_asset, drawable_nodpi / "nova_icon.webp")
shutil.copyfile(welcome_asset, drawable_nodpi / "nova_splash_art.webp")
shutil.copyfile(welcome_asset, drawable_nodpi / "nova_fallback_cover.webp")
shutil.copyfile(icon_asset, mipmap_nodpi / "ic_launcher.webp")
shutil.copyfile(icon_asset, mipmap_nodpi / "ic_launcher_round.webp")

# Use the supplied Nova fallback artwork in both Coil requests and Compose
# placeholders, so resource shrinking keeps it in the final APK.
image_utils_path = Path("app/src/main/java/chromahub/rhythm/app/util/ImageUtils.kt")
image_utils_data = image_utils_path.read_text()
for old in ("placeholder(R.drawable.rhythm_logo)", "error(R.drawable.rhythm_logo)"):
    if old not in image_utils_data:
        raise SystemExit(f"Expected image fallback hook missing: {old}")
image_utils_data = image_utils_data.replace("placeholder(R.drawable.rhythm_logo)", "placeholder(R.drawable.nova_fallback_cover)")
image_utils_data = image_utils_data.replace("error(R.drawable.rhythm_logo)", "error(R.drawable.nova_fallback_cover)")
image_utils_path.write_text(image_utils_data)

placeholder_path = Path("app/src/main/java/chromahub/rhythm/app/shared/presentation/components/common/M3Placeholders.kt")
placeholder_data = placeholder_path.read_text()
for old, new in (
    ("import androidx.compose.foundation.background", "import androidx.compose.foundation.Image\\nimport androidx.compose.foundation.background"),
    ("import androidx.compose.ui.graphics.Shape", "import androidx.compose.ui.graphics.Shape\\nimport androidx.compose.ui.layout.ContentScale\\nimport androidx.compose.ui.res.painterResource"),
    ("import chromahub.rhythm.app.shared.data.model.AppSettings", "import chromahub.rhythm.app.R\\nimport chromahub.rhythm.app.shared.data.model.AppSettings"),
):
    if old not in placeholder_data:
        raise SystemExit(f"Nova fallback placeholder import anchor missing: {old}")
    placeholder_data = placeholder_data.replace(old, new, 1)
old_image = """            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )"""
new_image = """            Image(
                painter = painterResource(id = R.drawable.nova_fallback_cover),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )"""
if old_image not in placeholder_data:
    raise SystemExit("Nova fallback placeholder image anchor missing.")
placeholder_data = placeholder_data.replace(old_image, new_image, 1)
placeholder_path.write_text(placeholder_data)

# Replace inherited Rhythm logo drawables that are still referenced by the
# upstream startup theme and older UI surfaces.
drawable = root / "drawable"
drawable.mkdir(parents=True, exist_ok=True)
(drawable / "rhythm_logo.xml").write_text(
    """<bitmap xmlns:android="http://schemas.android.com/apk/res/android"
        android:src="@drawable/nova_icon" android:gravity="center" />"""
)
(drawable / "rhythm_splash_logo.xml").write_text(
    """<bitmap xmlns:android="http://schemas.android.com/apk/res/android"
        android:src="@drawable/nova_splash_art" android:gravity="center" />"""
)

# Android 12+ uses a separate system splash icon; point it at Nova explicitly.
for theme_path in root.glob("values*/themes.xml"):
    theme_data = theme_path.read_text()
    theme_data = theme_data.replace("@drawable/rhythm_logo", "@drawable/nova_icon")
    theme_path.write_text(theme_data)

# Nova is English-only. Remove the inherited Persian resource directory entirely.
fa_dir = root / "values-fa"
if fa_dir.exists():
    shutil.rmtree(fa_dir)

# Normalize remaining localized resources without changing internal package/class names.
for strings_path in root.glob("values*/strings.xml"):
    tree = ET.parse(strings_path)
    for node in tree.getroot().iter():
        if node.text:
            node.text = node.text.replace("Rhythm", "Nova AI")
        if node.tag == "string" and node.attrib.get("name") == "app_name":
            node.text = "Nova AI Music Player"
    tree.write(strings_path, encoding="utf-8", xml_declaration=True)

for strings_path in root.glob("values*/strings.xml"):
    tree = ET.parse(strings_path)
    for node in tree.getroot().iter():
        if node.tag == "string" and node.attrib.get("name") == "app_name" and node.text != "Nova AI Music Player":
            raise SystemExit(f"Incorrect app label in {strings_path}")
        if node.text and "Rhythm" in node.text:
            raise SystemExit(f"Legacy user-visible branding remains in {strings_path}")

# Replace inherited upstream support and donation destinations with Nova's own repository.
about_path = Path("app/src/main/java/chromahub/rhythm/app/shared/presentation/screens/settings/AboutScreen.kt")
about_data = about_path.read_text()
for old, new in {
    "cromaguy/Rhythm": "Bitdefender099/Sadr-Music-Player-Clean",
    "https://discord.gg/XjPyUYPQYc": "https://github.com/Bitdefender099/Sadr-Music-Player-Clean/issues",
    "discord.gg/XjPyUYPQYc": "github.com/Bitdefender099/Sadr-Music-Player-Clean/issues",
    "https://t.me/RhythmSupport": "https://github.com/Bitdefender099/Sadr-Music-Player-Clean/issues",
    "t.me/RhythmSupport": "github.com/Bitdefender099/Sadr-Music-Player-Clean/issues",
    "https://ko-fi.com/anjishnunandi": "https://github.com/Bitdefender099/Sadr-Music-Player-Clean",
    "ko-fi.com/anjishnunandi": "github.com/Bitdefender099/Sadr-Music-Player-Clean",
    "https://rhythmweb.vercel.app/": "https://github.com/Bitdefender099/Sadr-Music-Player-Clean",
    "rhythmweb.vercel.app": "github.com/Bitdefender099/Sadr-Music-Player-Clean",
}.items():
    about_data = about_data.replace(old, new)
about_path.write_text(about_data)

# Keep the in-app updater pointed at Nova and select the actual Nova APK asset.
updater_path = Path("app/src/main/java/chromahub/rhythm/app/shared/presentation/viewmodel/AppUpdaterViewModel.kt")
updater_data = updater_path.read_text()
updater_data = updater_data.replace('private val githubOwner = "cromaguy"', 'private val githubOwner = "Bitdefender099"')
updater_data = updater_data.replace('private val githubRepo = "Rhythm"', 'private val githubRepo = "Sadr-Music-Player-Clean"')
updater_data = updater_data.replace("https://nightly.link/cromaguy/Rhythm/workflows/nightly.yml/main/Rhythm-Nightly-Artifacts.zip", "https://github.com/Bitdefender099/Sadr-Music-Player-Clean/releases")
updater_data = updater_data.replace("Rhythm-Nightly-Artifacts.zip", "Nova-AI-Music-Player.zip")
updater_data = updater_data.replace("https://github.com/cromaguy/Rhythm/releases", "https://github.com/Bitdefender099/Sadr-Music-Player-Clean/releases")
selector_anchor = """        val flavorAssets =
            uploadedApks.filter { asset ->
"""
selector_replacement = """        val novaAssets = uploadedApks.filter { asset ->
            val lowerName = asset.name.lowercase(Locale.ROOT)
            lowerName.contains("nova-ai-music-player")
        }
        if (novaAssets.isNotEmpty()) {
            return novaAssets.firstOrNull { asset -> isUniversalApkName(asset.name) }
                ?: novaAssets.firstOrNull { asset -> !hasAbiSuffix(asset.name) }
                ?: novaAssets.first()
        }

        val flavorAssets =
            uploadedApks.filter { asset ->
"""
if "lowerName.contains(\"nova-ai-music-player\")" not in updater_data:
    if selector_anchor not in updater_data:
        raise SystemExit("Updater release APK selector anchor missing for Nova asset.")
    updater_data = updater_data.replace(selector_anchor, selector_replacement, 1)
updater_path.write_text(updater_data)

# Replace hard-coded product labels outside Android string resources.
for relative_path, replacements in {
    "app/src/main/java/chromahub/rhythm/app/activities/CrashActivity.kt": {
        "Rhythm App Crash Log": "Nova AI Crash Log",
    },
    "app/src/main/java/chromahub/rhythm/app/util/AutoEQImportExport.kt": {
        "Rhythm App Export": "Nova AI Export",
    },
}.items():
    target = Path(relative_path)
    content = target.read_text()
    for old, new in replacements.items():
        content = content.replace(old, new)
    target.write_text(content)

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
