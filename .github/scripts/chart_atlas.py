"""Regenerate the checked-in chart textures with Python 3.12 and Pillow 13.0.0."""
from math import atan2, degrees, hypot
from pathlib import Path
from PIL import Image

OUTPUT = Path(__file__).resolve().parents[2] / "src/main/dialog-assets/chart"
OUTPUT.mkdir(parents=True, exist_ok=True)


def save(name, cells, cols):
    size = cells[0].width
    atlas = Image.new("L", (cols * size, ((len(cells) + cols - 1) // cols) * size))
    for index, cell in enumerate(cells):
        atlas.paste(cell, (index % cols * size, index // cols * size))
    indexed = Image.frombytes("P", atlas.size, atlas.tobytes())
    indexed.putpalette([255] * 48)
    indexed.save(OUTPUT / (name + ".png"), bits=4, transparency=bytes(range(0, 256, 17)), optimize=True)


def mask(size, coverage):
    image = Image.new("L", (size, size))
    for x in range(size):
        for y in range(size):
            image.putpixel((x, y), round(15 * max(0, min(1, coverage(x, y)))))
    return image


def segment(length, vertical, phase, delta, sign):
    u, v = (delta, 2 * length * sign) if vertical else (2 * length, delta)

    def coverage(x, y):
        h = x - 1.5 - (phase if vertical else 0)
        k = y - 1.5 - (0 if vertical else phase) + min(v, 0)
        t = min(1, max(0, (h * u + k * v) / (u * u + v * v)))
        return 2.1 - hypot(h - t * u, k - t * v)

    return mask(2 * length + 6, coverage)


save("dot", [mask(8, lambda x, y: 4.5 - hypot(x - 3.5, y - 3.5))], 1)
# Enumerate all spacings for 2..30 points and all possible vertical differences.
used = set()
for gaps in range(1, 30):
    for i in range(gaps):
        dx = round(148 * (i + 1) / gaps) - round(148 * i / gaps)
        for dy in range(-52, 53):
            vertical = int(abs(dy) > dx)
            major, minor = (abs(dy), dx) if vertical else (dx, dy)
            offset = last = 0
            while offset < major:
                n = min(16, 1 << ((major - offset).bit_length() - 1))
                offset += n
                end = round(2 * minor * offset / major)
                used.add((n, vertical, min(last, end) % 2, end-last, -1 if vertical and dy < 0 else 1))
                last = end

for n in (1, 2, 4, 8, 16):
    keys = [(n, v, p, d, s) for v in (0, 1) for p in (0, 1)
            for d in range(0 if v else -2*n, 2*n+1) for s in ((-1, 1) if v else (1,))]
    print(n, "omitted indices in ChartAssets", [i for i, k in enumerate(keys) if k not in used])
    save(f"line{n}", [segment(*k) for k in keys if k in used], 16)

for kind, inner in (("pie", 0), ("ring", 38)):
    slices = [Image.new("L", (128, 128)) for _ in range(360)]
    for i in range(128):
        for j in range(128):
            dx, dy = i - 63.5, j - 63.5
            radius = hypot(dx, dy)
            alpha = round(15 * max(0, min(1, 64.5 - radius, radius - inner + 0.5)))
            slices[int(degrees(atan2(dx, -dy)) % 360)].putpixel((i, j), alpha)
    for start in range(0, 360, 64):
        save(kind + str(start), slices[start:start+64], 8)
