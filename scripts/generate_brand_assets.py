"""Generate the SivMusic brand mark (SVG favicon + every icon the Tauri bundle needs).

Design: deep ink squircle, an aurora-gradient geometric "S" (two tangent arcs) drawn as one
round-capped stroke. Run from the project root:  python scripts/generate_brand_assets.py
Requires Pillow (pip install pillow).
"""
from __future__ import annotations

import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
ICONS = ROOT / "src-tauri" / "icons"
UI_ASSETS = ROOT / "ui" / "src" / "lib" / "assets"
DOC_ASSETS = ROOT / "assets" / "docs"

# Two tangent circles make the S: upper bowl centre (100,71) r=31, lower bowl centre (100,131) r=31.
R = 31.0
UP_C = (100.0, 71.0)
LO_C = (100.0, 131.0)
STROKE = 25.0

INK_TOP = (22, 29, 56, 255)    # #161D38
INK_BOT = (11, 16, 32, 255)    # #0B1020
AURORA = [(45, 212, 191), (56, 189, 248), (167, 139, 250)]  # teal -> sky -> violet


def s_centerline(steps: int = 160) -> list[tuple[float, float]]:
    """Upper arc: angle -18deg (right, slightly high) sweeping up/left to bottom (90deg).
    Lower arc: top (-90deg) sweeping right/down/left to 166deg (left, slightly low)."""
    pts: list[tuple[float, float]] = []
    # upper arc: angle decreases from -18deg to -270deg (= +90deg) — right, up, left, down
    for i in range(steps + 1):
        deg = -18 - 252 * (i / steps)
        rad = math.radians(deg)
        pts.append((UP_C[0] + R * math.cos(rad), UP_C[1] + R * math.sin(rad)))
    # lower arc from top (-90deg) back around to 166deg
    for i in range(steps + 1):
        deg = -90 + 256 * (i / steps)
        rad = math.radians(deg)
        pts.append((LO_C[0] + R * math.cos(rad), LO_C[1] + R * math.sin(rad)))
    return pts


def svg_path(points: list[tuple[float, float]]) -> str:
    d = f"M{points[0][0]:.1f} {points[0][1]:.1f}"
    for x, y in points[1:]:
        d += f" L{x:.1f} {y:.1f}"
    return d


def gradient_color(t: float) -> tuple[int, int, int]:
    t = max(0.0, min(1.0, t))
    if t < 0.5:
        a, b, u = AURORA[0], AURORA[1], t / 0.5
    else:
        a, b, u = AURORA[1], AURORA[2], (t - 0.5) / 0.5
    return tuple(int(round(a[i] + (b[i] - a[i]) * u)) for i in range(3))


def render(size: int, with_bg: bool = True) -> Image.Image:
    ss = 4  # supersample
    big = size * ss
    scale = big / 200.0

    # --- background squircle with a diagonal ink gradient ---
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    radius = int(big * 0.225)
    mask = Image.new("L", (big, big), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, big - 1, big - 1], radius=radius, fill=255)
    top = Image.new("RGBA", (big, big), INK_TOP)
    bot = Image.new("RGBA", (big, big), INK_BOT)
    grad = Image.new("RGBA", (big, big))
    gp, tp, bp = grad.load(), top.load(), bot.load()
    for y in range(big):
        for x in range(big):
            tt = (x + y) / (2.0 * big)
            a, b = tp[x, y], bp[x, y]
            gp[x, y] = (
                int(a[0] + (b[0] - a[0]) * tt),
                int(a[1] + (b[1] - a[1]) * tt),
                int(a[2] + (b[2] - a[2]) * tt),
                255,
            )
    img.paste(grad, (0, 0), mask)

    # --- S stroke mask: dense discs along the centreline, no joint artefacts ---
    curve = s_centerline()
    r = (STROKE / 2.0) * scale
    s_mask = Image.new("L", (big, big), 0)
    md = ImageDraw.Draw(s_mask)
    pts = [(x * scale, y * scale) for x, y in curve]
    for x, y in pts:
        md.ellipse([x - r, y - r, x + r, y + r], fill=255)

    # --- gradient fill for the S (diagonal teal -> sky -> violet) ---
    s_fill = Image.new("RGBA", (big, big))
    fp = s_fill.load()
    for y in range(big):
        for x in range(big):
            rr, gg, bb = gradient_color((x * 0.55 + y * 0.45) / big)
            fp[x, y] = (rr, gg, bb, 255)

    if with_bg:
        # soft glow behind the S so small sizes still read
        glow_mask = s_mask.filter(ImageFilter.GaussianBlur(big * 0.035))
        glow = Image.new("RGBA", (big, big), (0, 0, 0, 0))
        glow.paste((96, 170, 245, 120), (0, 0), glow_mask)
        img = Image.alpha_composite(img, glow)
        img.paste(s_fill, (0, 0), s_mask)
    else:
        img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
        img.paste(s_fill, (0, 0), s_mask)

    return img.resize((size, size), Image.LANCZOS)


def write_favicon_svg() -> None:
    curve = s_centerline(80)
    d = svg_path(curve)
    svg = f'''<svg width="200" height="200" viewBox="0 0 200 200" fill="none" xmlns="http://www.w3.org/2000/svg">
<defs>
<linearGradient id="sivbg" x1="0" y1="0" x2="200" y2="200" gradientUnits="userSpaceOnUse">
<stop offset="0" stop-color="#161D38"/>
<stop offset="1" stop-color="#0B1020"/>
</linearGradient>
<linearGradient id="sivs" x1="45" y1="25" x2="155" y2="175" gradientUnits="userSpaceOnUse">
<stop offset="0" stop-color="#2DD4BF"/>
<stop offset="0.5" stop-color="#38BDF8"/>
<stop offset="1" stop-color="#A78BFA"/>
</linearGradient>
</defs>
<rect width="200" height="200" rx="45" fill="url(#sivbg)"/>
<path d="{d}" stroke="url(#sivs)" stroke-width="{STROKE:g}" stroke-linecap="round" stroke-linejoin="round"/>
</svg>
'''
    UI_ASSETS.mkdir(parents=True, exist_ok=True)
    (UI_ASSETS / "favicon.svg").write_text(svg, encoding="utf-8")


def main() -> None:
    write_favicon_svg()
    ICONS.mkdir(parents=True, exist_ok=True)

    master = render(1024)
    master.save(ICONS / "icon.png")
    for size, name in [
        (32, "32x32.png"),
        (64, "64x64.png"),
        (128, "128x128.png"),
        (256, "128x128@2x.png"),
    ]:
        render(size).save(ICONS / name)

    # Windows store logos
    for size, name in [
        (30, "Square30x30Logo.png"),
        (44, "Square44x44Logo.png"),
        (71, "Square71x71Logo.png"),
        (89, "Square89x89Logo.png"),
        (107, "Square107x107Logo.png"),
        (142, "Square142x142Logo.png"),
        (150, "Square150x150Logo.png"),
        (284, "Square284x284Logo.png"),
        (310, "Square310x310Logo.png"),
        (50, "StoreLogo.png"),
    ]:
        render(size).save(ICONS / name)

    # ICO: multi-resolution
    ico_sizes = [16, 24, 32, 48, 64, 128, 256]
    ico_imgs = [render(s) for s in ico_sizes]
    ico_imgs[-1].save(ICONS / "icon.ico", format="ICO", sizes=[(s, s) for s in ico_sizes], append_images=ico_imgs[:-1])

    # ICNS
    icns = render(1024)
    icns.save(ICONS / "icon.icns", format="ICNS")

    # Docs / social banners
    DOC_ASSETS.mkdir(parents=True, exist_ok=True)
    makeup = render(512)
    preview = Image.new("RGBA", (1280, 640), (11, 16, 32, 255))
    preview.alpha_composite(makeup, (96, 64))
    preview.convert("RGB").save(DOC_ASSETS / "sivmusic-social-preview.png")
    preview.convert("RGB").save(DOC_ASSETS / "sivmusic-github-image.png")

    print("brand assets written")


if __name__ == "__main__":
    main()
