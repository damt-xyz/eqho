# Store pictures

The eight Microsoft Store pictures (3840x2160). What each one shows is in the "Screenshots Plan" of [`../LISTING.md`](../LISTING.md). The finished pictures are in [`../store-pictures/`](../store-pictures/).

## Files

| File | What it does |
| --- | --- |
| `slides.html` | All eight pictures as one page: `?s=1` to `?s=8`. Texts, positions and colors are here. |
| `draw.mjs` | Draws `slides.html` in full size with Chromium. |
| `pill.rs` | The listening pill, drawn by the app's own code (`pillfx.rs`). |
| `cloud.py` | The crossed-out cloud. |
| `objects3d.py` | The bars and the sound wave in 3D (Blender). |
| `cut.py` | Cuts the rows of History and the search field out of the app's own pictures. |
| `store-logos.mjs`, `eqho-mark.svg` | The Store logos. |

## Draw them again

You need a Rust toolchain, Node with `playwright-core` and its Chromium, and Python with `pillow`, `numpy` and `bpy`. `W` is any empty work folder.

1. **The app's own windows.** Run the drawing test on Windows, so that the letters are the ones Windows users see. It writes `store3_*.png` (2640x1650):

   ```powershell
   $env:EQHO_DUMP_SCREENSHOTS = "W\dump"
   cargo test -p eqho-ui --test render_tests software_renders_dark_and_light
   ```

2. **The parts**, from this folder:

   ```sh
   rustc -O --edition 2024 pill.rs -o $W/pill && $W/pill $W/pill.raw
   python cut.py $W
   mkdir -p $W/obj
   python cloud.py $W/obj/cloud.png
   python objects3d.py bars $W/obj/bars.png 2960 2220 160 7
   python objects3d.py wave $W/obj/wave.png 3200 1800 160 7
   ```

   The last number is the number of processor threads. For a quick look, use half the size and 32 samples instead of 160.

3. **The pictures:** `node draw.mjs $W $W/out`. A missing part is reported and the command ends with an error.

## Rules

Every picture has its own composition. No laptops or other devices, no badges, no flags, no names of other apps, no small texts. Numbers look like real life ("3 h 43 min", not "4 h 00 min"). The line under the headline has two rows only where it is long. Everything shown must be true in the app.
