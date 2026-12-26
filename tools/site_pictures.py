"""Make the app pictures of the website and the README from the UI tests.

Run from the repository root:
    EQHO_DUMP_SCREENSHOTS=/tmp/eqho-shots cargo test --manifest-path rust/Cargo.toml -p eqho-ui --test render_tests software_renders
    python3 tools/site_pictures.py /tmp/eqho-shots
"""

import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "site" / "public" / "assets" / "ui"
README = ROOT / "assets" / "readme"


def main() -> None:
    shots = Path(sys.argv[1])
    for theme in ("dark", "light"):
        for name in ("dictation", "language", "audio", "history"):
            picture = Image.open(shots / f"site_{name}_{theme}.png").convert("RGB")
            picture.save(SITE / f"ui-{name}-{theme}.webp", quality=88, method=6)
            if name == "dictation":
                picture.save(README / f"app-{theme}.webp", quality=88, method=6)
            print(name, theme, picture.size)


if __name__ == "__main__":
    main()
