"""Regenerate the app icon set from the logo sources, in the locked logo colors.

One color per logo (see docs/ai/BRAND_STYLE_GUIDE.md): `DARK` on dark backgrounds, `LIGHT` on
light ones. The sources in `logo/new logo/` still have two blues and stay as they are. This
script gives every pixel of the shape one color and keeps its transparency.

    python3 tools/make_icons.py

Afterwards run `python3 packaging/windows/generate_assets.py` for the Microsoft Store tiles.
"""

from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "logo" / "new logo"
ASSETS = ROOT / "assets"
LOGO = ROOT / "logo"
SITE = ROOT / "site" / "public"

DARK = (0x3D, 0xB2, 0xFF)
LIGHT = (0x00, 0x78, 0xD4)

# Website icons: the mark on a solid dark square.
TILE = (0x0E, 0x11, 0x16)
TILES = {"apple-touch-icon.png": 180, "icon-192.png": 192, "icon-512.png": 512}
TILE_MARK_HEIGHT = 0.57

# The names say where a file is shown: *_dark.png IN dark mode, *_white/_light in light mode.
SOURCES = {
    "logo_32_dark.png": DARK,
    "logo_64_dark.png": DARK,
    "logo_horizontal_dark.png": DARK,
    "logo_32_white.png": LIGHT,
    "logo_64_white.png": LIGHT,
    "logo_horizontal_light.png": LIGHT,
}


def one_color(image: Image.Image, color: tuple[int, int, int]) -> Image.Image:
    alpha = image.convert("RGBA").getchannel("A")
    out = Image.new("RGBA", image.size, (*color, 0))
    out.putalpha(alpha)
    return out


def recolor_ico(path: Path) -> None:
    """One icon for every background, so it has the brighter blue."""
    with Image.open(path) as ico:
        sizes = sorted(ico.info["sizes"])
        frames = [one_color(ico.ico.getimage(size), DARK) for size in sizes]
    frames[-1].save(path, format="ICO", sizes=sizes, append_images=frames[:-1])


def recolor_icns(path: Path) -> None:
    with Image.open(path) as icns:
        by_width = {
            w * scale: icns.icns.getimage((w, h, scale)).copy() for w, h, scale in icns.info["sizes"]
        }
    frames = [one_color(by_width[w], DARK) for w in sorted(by_width)]
    frames[-1].save(path, format="ICNS", append_images=frames[:-1])


def website_tile(size: int) -> Image.Image:
    with Image.open(ASSETS / "eqho.icns") as icns:
        mark = icns.icns.getimage((512, 512, 2)).convert("RGBA").getchannel("A")
    mark = mark.crop(mark.getbbox())
    height = round(size * TILE_MARK_HEIGHT)
    width = round(mark.width * height / mark.height)
    mark = mark.resize((width, height), Image.Resampling.BOX)
    tile = Image.new("RGB", (size, size), TILE)
    tile.paste(DARK, ((size - width) // 2, (size - height) // 2), mark)
    return tile


def main() -> None:
    for name, color in SOURCES.items():
        logo = one_color(Image.open(SRC / name), color)
        targets = [ASSETS / name, LOGO / name]
        if (SITE / "assets" / name).exists():
            targets.append(SITE / "assets" / name)
        for target in targets:
            logo.save(target, optimize=True)
    one_color(Image.open(SRC / "logo_32_dark.png"), DARK).save(ASSETS / "logo_32.png", optimize=True)
    for ico in (ASSETS / "eqho.ico", SITE / "favicon.ico"):
        recolor_ico(ico)
    recolor_icns(ASSETS / "eqho.icns")
    for name, size in TILES.items():
        website_tile(size).save(SITE / name, optimize=True)
    print("icons written")


if __name__ == "__main__":
    main()
