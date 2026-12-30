"""Generate the skin atlases and compact fonts (Pillow). Run after fonts.py."""
from pathlib import Path
import json
import math
import struct
import zlib
from PIL import Image

root = Path(__file__).resolve().parents[3] / "main/dialog-assets"
white = (255, 255, 255, 255)
clear = (255, 255, 255, 0)


def pack(name, providers):
    data = json.dumps(dict(providers=providers), ensure_ascii=False, separators=(",", ":")).encode()
    raw = zlib.compress(data, 9, -15) + struct.pack("<II", zlib.crc32(data), len(data))
    (root / (name + ".json.deflate")).write_bytes(raw)


def save(image, name):
    pixels = image.get_flattened_data() if hasattr(image, "get_flattened_data") else image.getdata()
    colors = sorted(set(pixels))
    out = Image.new("P", image.size)
    out.putpalette(bytes(c for color in colors for c in color[:3]))
    out.putdata([colors.index(pixel) for pixel in pixels])
    out.save(root / (name + ".png"), transparency=bytes(c[3] for c in colors), optimize=True)


def tag(image, x, y, code):
    assert image.getpixel((x, y))[3] == 0
    image.putpixel((x, y), (93, 173, code, 0))


def pad(r, depth):
    return 0 if depth >= r else r - math.floor(math.sqrt(r*r - (r-depth-.5)**2) + .5)


for n in range(1, 19):
    image = Image.open(root / f"plate/{n}.png").convert("RGBA")
    for i in range(3):
        tag(image, 158*i+(156 if i==2 else 1), 0, 6+i)
    save(image, f"plate/{n}")

faces = Image.open(root / "control-faces.png").convert("RGBA")
image = Image.new("RGBA", (139*8, 20), clear)
image.paste(faces.crop((0, 0, 139*6, 20)))
# Preserve the old 150/255 surface contribution over black. The higher
# opacity leaves only 30/255 of the native white hover rim visible.
for x in range(139*2, 139*4):
    for y in range(20):
        if image.getpixel((x, y))[3] == 150:
            image.putpixel((x, y), (170, 170, 170, 225))
for i in range(8):
    x = 139*i
    if i >= 6:
        for y in (1, 18):
            image.putpixel((x+(1 if i == 6 else 137), y), white)
    tag(image, x+(138 if i in (0, 3) else 0), 0, i if i < 6 else i+3)
save(image, "control-faces")

for path in root.glob("control-caps*.png"):
    height = int(path.stem[12:14] or "20")
    image = Image.new("RGBA", (54*9, Image.open(path).height), clear)
    for i in range(54):
        r = i//6
        for y in range(height):
            depth = min(y, height-1-y)
            cut = pad(r, depth)
            for x in range(9):
                side = 8-x if i%2 else x
                edge = depth == 0 or side == cut or side < pad(r, depth-1)
                a = [38 if side >= cut and not edge else 0, 205 if side >= cut and edge else 0,
                     255 if side < cut else 0][i%6//2]
                image.putpixel((i*9+x, y), (255, 255, 255, a))
        # Two digits share one palette across the sheet.
        tag(image, i*9, image.height-1, 16+i//6)
        tag(image, i*9+1, image.height-1, 32+i%6)
        tag(image, i*9+2, image.height-1, 48+height)
    if path.stem != "control-caps":
        # Radius zero has no exterior masks.
        image.paste(image.crop((54,0,486,image.height)),(36,0))
        image = image.crop((0,0,468,image.height))
    save(image, path.stem)

# Each 8px scanline has a solid version and four cut depths on each side.
# Marker texels carry no alpha and never change the vanilla advance.
for h in (1, 16):
    image = Image.new("RGBA", (81, h), clear)
    for i in range(9):
        cut = i if i <= 4 else 4-i
        for x in range(max(0, cut), 8+min(0, cut)):
            image.putpixel((i*9+x, 0), white)
        tag(image, i*9+8, 0, 12)
    save(image, f"rim{h}")

# Fractional cursor moves are exact binary fractions, including their inverses.
moves = {chr(0xe800+i): i for i in range(-156, 157)}
for i in [*range(-15,16), *range(-240,241,16)]:
    moves[chr(0xec00+i)] = i/4096
providers = [dict(type="space", advances=moves)]
for dy in range(-9, 162):
    h = 16 if dy < 6 else 1
    chars = "".join(chr(0xe000+9*(dy+9)+i) for i in range(9))
    providers.append(dict(type="bitmap", file=f"ultitools:rim{h}.png", height=h, ascent=7-dy, chars=[chars]))
pack("rim", providers)
