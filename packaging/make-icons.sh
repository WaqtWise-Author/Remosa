#!/usr/bin/env bash
# Renders the Windows icon (the program's and the installer's, 16 to 256 px) from the brand icon
# (packaging/icons/icon.svg) into icons/remosa.ico.
#
# Needs: rsvg-convert and python3 with Pillow. Run it after changing packaging/icons/icon.svg, and commit the result
# (the Windows build embeds remosa.ico, and no runner has the tools to make it).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
source_svg="$here/icons/icon.svg"
out="$here/icons"
work="$(mktemp -d)"
cleanup() { if [ -n "${work:-}" ] && [ -d "$work" ]; then rm -r -- "$work"; fi; }
trap cleanup EXIT
mkdir -p "$out"

render() {  # render <pixels> <file>
  rsvg-convert -w "$1" -h "$1" "$source_svg" -o "$2"
}

# One file, several sizes. Windows picks the nearest, so each is drawn at its own size, not scaled down.
for size in 16 24 32 48 64 128 256; do render "$size" "$work/win-$size.png"; done

python3 - "$work" "$out" <<'PY'
import sys
from PIL import Image

work, out = sys.argv[1], sys.argv[2]

# Written by Pillow from the individually drawn sizes.
sizes = [16, 24, 32, 48, 64, 128, 256]
frames = [Image.open(f"{work}/win-{s}.png").convert("RGBA") for s in sizes]
frames[-1].save(
    f"{out}/remosa.ico",
    format="ICO",
    sizes=[(s, s) for s in sizes],
    append_images=frames[:-1],
)
PY
echo "Icon written to $out"
