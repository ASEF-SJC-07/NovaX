#!/usr/bin/env python3
"""Generate Android/desktop launcher icons.

Uses branding.logo_data.B64 when present; otherwise draws a brand fallback
so Windows packaging always has desktop/icon.ico.
"""
from __future__ import annotations

import base64
import io
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "branding"))

try:
    from logo_data import B64  # type: ignore
except Exception:
    B64 = ""

try:
    from PIL import Image, ImageDraw
except ImportError:
    import subprocess

    subprocess.check_call([sys.executable, "-m", "pip", "install", "pillow", "-q"])
    from PIL import Image, ImageDraw


def draw_brand(size: int) -> Image.Image:
    """Cyan/blue X on dark navy — matches NovaX brand colors."""
    im = Image.new("RGBA", (size, size), (2, 5, 22, 255))
    d = ImageDraw.Draw(im)
    m = max(2, size // 8)
    w = max(2, size // 12)
    cyan = (0, 229, 255, 255)
    blue = (47, 123, 255, 255)
    d.line([(m, m), (size - m, size - m)], fill=cyan, width=w)
    d.line([(size - m, m), (m, size - m)], fill=blue, width=w)
    # soft orbit ring
    ring = max(1, size // 64)
    d.ellipse(
        [m // 2, size // 3, size - m // 2, 2 * size // 3],
        outline=(30, 144, 255, 200),
        width=ring,
    )
    return im


if B64:
    try:
        im = Image.open(io.BytesIO(base64.b64decode(B64))).convert("RGBA")
        print("using embedded logo B64")
    except Exception as e:
        print(f"logo B64 decode failed ({e}); using drawn brand")
        im = draw_brand(512)
else:
    print("no logo B64; drawing brand fallback")
    im = draw_brand(512)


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

# adaptive foreground canvas
fg_size = 432
fg = Image.new("RGBA", (fg_size, fg_size), (0, 0, 0, 0))
logo = im.resize((int(fg_size * 0.78), int(fg_size * 0.78)), Image.Resampling.LANCZOS)
ox = (fg_size - logo.size[0]) // 2
oy = (fg_size - logo.size[1]) // 2
fg.paste(logo, (ox, oy), logo)
fg_path = ROOT / "app/src/main/res/drawable/ic_launcher_foreground.png"
# Prefer PNG adaptive foreground when raster is available; remove conflicting XML if present
xml_fg = ROOT / "app/src/main/res/drawable/ic_launcher_foreground.xml"
if xml_fg.exists():
    xml_fg.unlink()
    print("removed", xml_fg)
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
