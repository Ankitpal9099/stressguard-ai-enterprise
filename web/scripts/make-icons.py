"""Draws the app icons of the web screen (the same dial as icon.svg) as PNG files in web/icons/.

Phones need PNG icons to install a web app. Run it again only if the dial changes:

    python scripts/make-icons.py

It needs Pillow (pip install pillow). The web screen itself needs nothing: the PNG files are committed.
"""
import math
from pathlib import Path

from PIL import Image, ImageDraw

BRAND = (0x17, 0x61, 0x5E, 255)  # --brand in styles.css and the colour of icon.svg
WHITE = (255, 255, 255, 255)
SUPER = 4  # draw four times larger, then shrink: smooth edges

# The dial of icon.svg, in its own 32 x 32 units: an arc (centre 16,22, radius 10), a needle to (21,13), a hub.
CX, CY, R, STROKE = 16.0, 22.0, 10.0, 3.0
NEEDLE_END = (21.0, 13.0)
HUB_R = 2.4
# What the dial covers, strokes included: x 4.5 to 27.5 and y 10.5 to 23.5
BOX_CENTRE = (16.0, 17.0)
BOX_WIDTH = 23.0


def stamp_line(draw, points, radius, fill):
    """A line with round ends: a filled circle at every step along the way."""
    for x, y in points:
        draw.ellipse((x - radius, y - radius, x + radius, y + radius), fill=fill)


def dial(size, scale, centre_box, rounded):
    """One icon. scale = pixels per svg unit; centre_box = put the dial's middle at the picture's middle."""
    n = size * SUPER
    img = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    if rounded:
        d.rounded_rectangle((0, 0, n - 1, n - 1), radius=n * 8 / 32, fill=BRAND)
    else:
        d.rectangle((0, 0, n, n), fill=BRAND)
    k = scale * SUPER
    if centre_box:
        ox, oy = n / 2 - BOX_CENTRE[0] * k, n / 2 - BOX_CENTRE[1] * k
    else:
        ox, oy = 0.0, 0.0

    def p(x, y):
        return ox + x * k, oy + y * k

    arc = []
    for i in range(0, 721):
        a = math.pi + math.pi * i / 720  # from the left, over the top, to the right
        arc.append(p(CX + R * math.cos(a), CY + R * math.sin(a)))
    stamp_line(d, arc, STROKE / 2 * k, WHITE)
    needle = []
    for i in range(0, 401):
        t = i / 400
        needle.append(p(CX + (NEEDLE_END[0] - CX) * t, CY + (NEEDLE_END[1] - CY) * t))
    stamp_line(d, needle, STROKE / 2 * k, WHITE)
    hx, hy = p(CX, CY)
    d.ellipse((hx - HUB_R * k, hy - HUB_R * k, hx + HUB_R * k, hy + HUB_R * k), fill=WHITE)
    return img.resize((size, size), Image.LANCZOS)


def main():
    out = Path(__file__).resolve().parent.parent / "icons"
    out.mkdir(exist_ok=True)
    # "any" icons: the same rounded square as icon.svg (32 units across the whole picture)
    for size in (192, 512):
        dial(size, size / 32, centre_box=False, rounded=True).save(out / f"icon-{size}.png", optimize=True)
    # "maskable" icon: a full square the phone may cut into a circle or a squircle, so the dial stays inside the
    # safe middle (about 56 % of the width; the farthest corner of the dial is then 33 % of the width from the centre).
    s = 512
    dial(s, 0.56 * s / BOX_WIDTH, centre_box=True, rounded=False).save(out / "icon-maskable-512.png", optimize=True)
    # Apple touch icon (iPhone home screen): a full square, a little larger dial; iOS rounds the corners itself
    s = 180
    dial(s, 0.62 * s / BOX_WIDTH, centre_box=True, rounded=False).convert("RGB").save(out / "apple-touch-icon.png", optimize=True)
    for f in sorted(out.glob("*.png")):
        print(f.name, f.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
