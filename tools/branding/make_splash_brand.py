#!/usr/bin/env python3
"""Make the splash credit images ("Data powered by" + official logo) for Sniff's system splash.

Usage (from the repo root):
    python3 tools/branding/make_splash_brand.py "/path/to/CG-GT Logos"

"CG-GT Logos" is the folder inside CoinGecko's brand kit zip (brand.coingecko.com -> Brand Kit).
Writes android/app/src/main/res/drawable-xxhdpi/splash_brand_cg.png and splash_brand_gt.png.
The logos are only resized, never recolored or changed (CoinGecko's brand rules).
Needs Pillow: pip3 install pillow
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

kit = Path(sys.argv[1]) if len(sys.argv) > 1 else sys.exit(__doc__)
res = Path("android/app/src/main/res")
font = ImageFont.truetype(str(res / "font/inter.ttf"), 34)
try:
    font.set_variation_by_axes([500])          # Inter Medium
except Exception:
    pass

LOGOS = {
    "splash_brand_cg": kit / "CG/CG-Lockup.png",        # white "coingecko", for dark backgrounds
    "splash_brand_gt": kit / "GT/GT-Lockup@2x-1.png",   # white "gecko", purple "terminal"
}
W, H = 600, 240            # Android's branding area is 200x80 dp; xxhdpi = 3 px per dp
LOGO_H, GAP = 96, 22       # logo 32 dp tall, 7 dp gap
TEXT, GREY = "Data powered by", (0x8F, 0x95, 0x9D, 255)   # Sniff "Slate"

out = res / "drawable-xxhdpi"
out.mkdir(parents=True, exist_ok=True)
for name, src in LOGOS.items():
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    logo = Image.open(src).convert("RGBA")
    logo = logo.resize((round(logo.width * LOGO_H / logo.height), LOGO_H), Image.LANCZOS)
    box = d.textbbox((0, 0), TEXT, font=font)
    tw, th = box[2] - box[0], box[3] - box[1]
    y = (H - (th + GAP + LOGO_H)) // 2
    d.text(((W - tw) // 2 - box[0], y - box[1]), TEXT, font=font, fill=GREY)
    img.alpha_composite(logo, ((W - logo.width) // 2, y + th + GAP))
    img.save(out / f"{name}.png")
    print("wrote", out / f"{name}.png")
