#!/usr/bin/env bash
# Renders the tray icons as raw bytes (what the tray library takes), from the drawings in packaging/icons.
#
#   icon-64.rgba       64x64, the app icon
#   tray-<size>.alpha  the icon in one colour, at the sizes Windows shows it in: how much of each pixel is covered
#
# Needs: rsvg-convert and python3 with Pillow. Run it after changing packaging/icons/icon.svg or tray.svg.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
drawings="$here/../../../packaging/icons"
work="$(mktemp -d)"
cleanup() { if [ -n "${work:-}" ] && [ -d "$work" ]; then rm -r -- "$work"; fi; }
trap cleanup EXIT

rsvg-convert -w 64 -h 64 "$drawings/icon.svg" -o "$work/icon-64.png"
for size in 16 20 24 28 32 40 48 64; do
  rsvg-convert -w "$size" -h "$size" "$drawings/tray.svg" -o "$work/tray-$size.png"
done
python3 - "$work" "$here" <<'PY'
import glob, os, sys
from PIL import Image
work, here = sys.argv[1], sys.argv[2]
for path in sorted(glob.glob(f"{work}/*.png")):
    image = Image.open(path).convert("RGBA")
    name = os.path.basename(path)[:-4]
    name, data = (f"{name}.rgba", image.tobytes()) if name == "icon-64" else (f"{name}.alpha", image.getchannel("A").tobytes())
    open(f"{here}/{name}", "wb").write(data)
    print(f"{name}: {image.size[0]}x{image.size[1]}, {len(data)} bytes")
PY
