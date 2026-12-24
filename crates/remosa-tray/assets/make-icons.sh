#!/usr/bin/env bash
# Renders the tray icon as raw RGBA bytes (what the tray library takes), from the brand icon.
#
#   icon-64.rgba       64x64, the app icon
#
# Needs: rsvg-convert and python3 with Pillow. Run it after changing packaging/icons/icon.svg.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
cleanup() { if [ -n "${work:-}" ] && [ -d "$work" ]; then rm -r -- "$work"; fi; }
trap cleanup EXIT

rsvg-convert -w 64 -h 64 "$here/../../../packaging/icons/icon.svg" -o "$work/icon-64.png"
python3 - "$work" "$here" <<'PY'
import sys
from PIL import Image
work, here = sys.argv[1], sys.argv[2]
image = Image.open(f"{work}/icon-64.png").convert("RGBA")
open(f"{here}/icon-64.rgba", "wb").write(image.tobytes())
print(f"icon-64.rgba: {image.size[0]}x{image.size[1]}, {len(image.tobytes())} bytes")
PY
