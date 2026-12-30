"""Offline fixture generator. See FONTS.md for the input manifest."""
import ctypes
import hashlib
import io
import json
import operator
import struct
import sys
import unicodedata
import zlib
from functools import reduce
from pathlib import Path
from zipfile import ZipFile

from fontTools import subset
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from PIL import Image

source, dest, library = map(Path, sys.argv[1:])
# Bind the client's native library instead of the wheel's bundled FreeType.
original = ctypes.CDLL
try:
    ctypes.CDLL = lambda path, *a, **kw: original(
        str(library) if Path(path).name.startswith("libfreetype") else path, *a, **kw)
    import freetype as ft
finally:
    ctypes.CDLL = original
assert ft.version() == (2, 15, 0)
dest.mkdir(exist_ok=True, parents=True)


def checked(name, digest):
    data = (source / name).read_bytes()
    assert hashlib.sha256(data).hexdigest() == digest, name
    return io.BytesIO(data)


def pack(name, data):
    # RFC 1951 plus a little-endian CRC32 and original length.
    payload = zlib.compress(data, 9, -15) + struct.pack("<II", zlib.crc32(data), len(data))
    (dest / (name + ".deflate")).write_bytes(payload)
    print(name, len(data), len(payload), hashlib.sha256(data).hexdigest())


def alphabet():
    db = ZipFile(checked("Unihan.zip", "b8f000df69de7828d21326a2ffea462b04bc7560022989f7cc704f10521ef3e0"))
    rows = db.read("Unihan_OtherMappings.txt").decode().splitlines()
    tgh = {int(row.split(":")[1]): int(row.split()[0][2:], 16) for row in rows if "\tkTGH\t2013:" in row}
    primary = {tgh[i] for i in range(1, 3501)}
    primary.update(map(ord, "，。！？：；、（）【】《》“”‘’…—·「」『』〈〉〔〕～￥％＋－／＝＃＆＊＠　Ёё"))
    primary.update(map(ord, "…⋯▲▼◀▶△▽✓✔✕✖×●○■□◆◇★☆♥♡→←↑↓•·—–※№℃￥€©®♪☀+−÷≤≥∞"))
    primary.update(range(32, 127), range(161, 256), range(0x410, 0x450))
    primary.remove(173)
    gb = {ord(c) for a in range(176, 248) for b in range(161, 255)
          for c in bytes([a, b]).decode("gb2312", "ignore")}
    kana = {i for i in range(0x3040, 0x3100) if unicodedata.category(chr(i))[0] != "C"}
    secondary = (gb | kana) - primary
    assert (len(primary), len(secondary)) == (3831, 3454)
    return primary, secondary


def add_marks(font):
    # Original full-em outlines for the three marks absent from Noto Sans SC.
    assert font["head"].unitsPerEm == 1000
    marks = {"✔": [(65, 350), (182, 467), (385, 264), (818, 720), (935, 607), (385, 30)]}
    for mark, a in [("✕", 34), ("✖", 58)]:
        # Rotate one arm clockwise around the same optical center as the ellipsis.
        arm = [(-2*a, 0), (-320-a, 320-a), (-320+a, 320+a)]
        marks[mark] = []
        for _ in range(4):
            marks[mark].extend((500+x, 380+y) for x, y in arm)
            arm = [(y, -x) for x, y in arm]
    for mark, points in marks.items():
        name = f"uni{ord(mark):04X}"
        pen = TTGlyphPen(None)
        pen.moveTo(points[0])
        for point in points[1:]:
            pen.lineTo(point)
        pen.closePath()
        font["glyf"][name] = pen.glyph()
        font["hmtx"][name] = (1000, min(x for x, _ in points))
        for table in font["cmap"].tables:
            if table.isUnicode():
                table.cmap[ord(mark)] = name


def face(cps, name):
    font = TTFont(checked("noto.ttf", "a3041811a78c361b1de50f953c805e0244951c21c5bd412f7232ef0d899af0da"),
                  recalcTimestamp=False)
    options = subset.Options()
    options.name_IDs = [0, 1, 2, 3, 4, 5, 6, 13, 14]
    options.layout_features = []
    options.hinting = False
    cut = subset.Subsetter(options)
    cut.populate(unicodes=sorted(cps))
    cut.subset(font)
    instantiateVariableFont(font, {"wght": 550}, inplace=True)
    if ord("✔") in cps:
        add_marks(font)
    for table in ["STAT", "GPOS", "GSUB", "BASE", "vhea", "vmtx"]:
        if table in font:
            del font[table]
    for key in [1, 2, 3, 4, 6, 17, 257]:
        font["name"].removeNames(nameID=key)
    for key, value in {1: name, 2: "Regular", 3: name+" 550 v1", 4: name, 6: name.replace(" ", "")}.items():
        font["name"].setName(value, key, 3, 1, 0x409)
    assert set(font.getBestCmap()) == cps
    font.recalcTimestamp = False
    buf = io.BytesIO()
    font.save(buf)
    return buf.getvalue()


def vanilla(jar):
    widths = bytearray(0x40000)
    definition = checked("402ded0eebd448033ef415e861a17513075f80e7",
                         "8b0624ab98ad3e6d4038b581f3cc83c497587a92e764da7784f7a4dfd528c1be")
    _, base = json.load(definition)["providers"]
    archive = ZipFile(checked("ccd5ac4767ce0a9c71d1dd62f2dc25449789b5dd",
                              "aea3e9918b0d31de6f94623080f04c31c8c16a5b1a2e8d99ab39f1acdddd30f7"))
    for line in archive.read(next(x for x in archive.namelist() if x.endswith(".hex"))).splitlines():
        key, body = line.split(b":")
        cp, stride = int(key, 16), len(body)//16
        mask = reduce(operator.or_, (int(body[i:i+stride], 16) for i in range(0, len(body), stride)))
        # Vanilla keeps a five-pixel advance for blank Unihex separators.
        # U+0020 and U+3000 use the bundled face instead.
        if not mask and cp not in (0x20, 0x3000) and unicodedata.category(chr(cp)) == "Zs":
            widths[cp] = 256 - 5
        if cp >= len(widths) or not mask:
            continue
        span = mask.bit_length() - (mask & -mask).bit_length() + 1
        for interval in base["size_overrides"]:
            if ord(interval["from"]) <= cp <= ord(interval["to"]):
                span = interval["right"] - interval["left"] + 1
        widths[cp] = 256 - (span//2 + 1)
    providers = json.loads(jar.read("assets/minecraft/font/include/default.json"))["providers"]
    for p in reversed(providers):
        image = Image.open(io.BytesIO(jar.read("assets/minecraft/textures/"+p["file"][10:])))
        alpha = image.convert("RGBA").getchannel("A")
        h, w = image.height//len(p["chars"]), image.width//len(p["chars"][0])
        for y, row in enumerate(p["chars"]):
            for x, c in enumerate(row):
                if ord(c):
                    bounds = alpha.crop((w*x, h*y, w*(x+1), h*(y+1))).getbbox()
                    widths[ord(c)] = int(bounds[2]*p.get("height", 8)/h + 0.5)+1 if bounds else 0
    # Width depends on the Japanese glyph setting for these code points.
    for cp in (0xfe45, 0xfe46, 0x26951, 0x2967f, 0x3106c):
        widths[cp] = 0
    assert widths[0x25a1]
    return widths


jar = ZipFile(checked("client.jar", "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d"))
metrics = vanilla(jar)
for idx, cps in enumerate(alphabet()):
    data = face(cps, ["Ulti Dialog SC", "Ulti Dialog Extra"][idx])
    pack(["main.ttf", "extra.ttf"][idx], data)
    f = ft.Face(io.BytesIO(data))
    for size in ([8, 10] if idx else range(7, 11)):
        table = bytearray(65536)
        f.set_pixel_sizes(size*4, size*4)
        for cp in sorted(cps):
            f.load_char(cp, 4194312)
            advance, rem = divmod(f.glyph.advance.x, 64)
            assert rem == 0 and 0 <= advance < 128 and (advance or unicodedata.combining(chr(cp))), (cp, advance)
            table[cp] = advance
        if idx:
            assert all(table[cp] == (0 if cp in (0x3099, 0x309a) else size*4) for cp in cps)
            print("extra", size, "px", table.count(size*4), "full-em advances")
        if not idx or size == 8:  # The title face reuses the body coverage map.
            metrics.extend(table)
(dest / "widths.bin").write_bytes(metrics)
print("metrics", len(metrics), hashlib.sha256(metrics).hexdigest())

# A missing texture invalidates the entire font in 26.3. Limit the scope to
# 128 icons and keep unrelated providers out of these fonts.
sprites = Path(__file__).resolve().parents[3] / "main/resources/panel-sprites.properties"
items = []
names = set(jar.namelist())
for line in sprites.read_text().splitlines():
    name, kind = line.split("=")
    file = kind + "/" + name + ".png"
    path = "assets/minecraft/textures/" + file
    if path not in names:
        continue
    if path+".mcmeta" in names and "animation" in json.loads(jar.read(path+".mcmeta")):
        continue
    image = Image.open(io.BytesIO(jar.read(path)))
    if image.size == (16, 16):
        bounds = image.convert("RGBA").getchannel("A").getbbox()
        if bounds:
            items.append((name, file, bounds[2]+1))
items.sort()
assert len(items) == len(set(item[0] for item in items)) < 6400
print("Eligible icons", len(items))
(dest / "items.txt").write_bytes("".join(f"{name} {width}\n" for name, _, width in items).encode())
ITEM_SHIFTS = (1, 4, 7)
(dest / "item-shifts.txt").write_bytes((" ".join(map(str, ITEM_SHIFTS)) + "\n").encode())
for start in range(0, len(items), 128):
    for offset in ITEM_SHIFTS:
        providers = [dict(type="bitmap", file="minecraft:"+file, height=16,
                          ascent=7-offset, chars=[chr(0xe000+i)])
                     for i, (_, file, _) in enumerate(items[start:start+128], start)]
        pack(f"i{start//128}_{offset}.json",
             json.dumps(dict(providers=providers), ensure_ascii=False, separators=(",", ":")).encode())

# Two copies of the rounded fill overlap by eight pixels at the center.
# Each top corner cuts four pixels, so the top and bottom rows meet exactly.
(dest / "plate").mkdir(exist_ok=True)
for n in range(1, 19):
    h = 9*n+8
    width = 158
    image = Image.new("1", (3*width, h))
    for y in range(h):
        k = min(y, h-1-y)
        start, end = [(4, width), (2, 4), (1, 2), (1, 2)][k] if k < 4 else (0, 1)
        image.paste(1, (start, y, width-start, y+1))
        for x in range(start, end):
            image.putpixel((width+x, y), 1)
            image.putpixel((3*width-1-x, y), 1)
    image.save(dest / "plate" / f"{n}.png", transparency=0, compress_level=9)

# Short strokes share transparent padding. Extended strokes carry a local y
# offset in the pixel mask. Font ascent selects the whole nine-pixel band.
paint = Image.new("LA", (8*128, 3*7))
for row in range(3):
    for col in range(8):
        x, y = col*128, row*7
        paint.paste((255, 255), (x, y, x+(1 << col), y+(1 << row)))
paint.save(dest / "paint.png", compress_level=9)

# Only 16-high strokes continue below the ordinary canvas. Pack their
# narrow cells separately to avoid decoding 16 columns for a 1px stroke.
for name, first, last, rows, cell in [
        ("under", 0, 5, range(4), 16), ("narrow", 0, 3, [4], 24), ("wide", 3, 5, [4], 24)]:
    pitch = 1 << (last-1)
    sheet = Image.new("LA", (pitch*(last-first)*len(rows), 9*cell))
    for offset in range(9):
        for row, power in enumerate(rows):
            for col in range(first, last):
                x = (row*(last-first)+col-first)*pitch
                y = offset*(cell+1)
                sheet.paste((255, 255), (x, y, x+(1 << col), y+(1 << power)))
    sheet.save(dest / (name + ".png"), compress_level=9)
