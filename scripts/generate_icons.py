#!/usr/bin/env python3
"""Generate Android/desktop launcher icons from branding logo when available."""
from __future__ import annotations
import base64, io, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "branding"))

try:
    from logo_data import B64
except Exception:
    B64 = ""

if not B64:
    print("No embedded logo B64; skipping raster icon generation (adaptive XML icon is used).")
    # Still create a simple desktop ico-less placeholder note
    raise SystemExit(0)

try:
    from PIL import Image
except ImportError:
    import subprocess
    subprocess.check_call([sys.executable, "-m", "pip", "install", "pillow", "-q"])
    from PIL import Image

im = Image.open(io.BytesIO(base64.b64decode(B64))).convert("RGBA")

def save(path: Path, size: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    im.resize((size, size), Image.Resampling.LANCZOS).save(path, "PNG")
    print("wrote", path, size)

for folder, size in {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}.items():
    save(ROOT / "app/src/main/res" / folder / "ic_launcher.png", size)

fg_size = 432
fg = Image.new("RGBA", (fg_size, fg_size), (0, 0, 0, 0))
logo = im.resize((int(fg_size * 0.78), int(fg_size * 0.78)), Image.Resampling.LANCZOS)
ox = (fg_size - logo.size[0]) // 2
oy = (fg_size - logo.size[1]) // 2
fg.paste(logo, (ox, oy), logo)
fg_path = ROOT / "app/src/main/res/drawable/ic_launcher_foreground.png"
fg_path.parent.mkdir(parents=True, exist_ok=True)
fg.save(fg_path, "PNG")
print("wrote", fg_path)

save(ROOT / "desktop/src/main/resources/icon.png", 256)
icons = [im.resize((s, s), Image.Resampling.LANCZOS) for s in (16, 32, 48, 64, 128, 256)]
ico_path = ROOT / "desktop/icon.ico"
ico_path.parent.mkdir(parents=True, exist_ok=True)
icons[0].save(ico_path, format="ICO", sizes=[(s, s) for s in (16, 32, 48, 64, 128, 256)])
print("wrote", ico_path)
print("ok")
