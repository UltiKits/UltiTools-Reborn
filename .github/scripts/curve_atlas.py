"""Generate the 26.3 edge font with Python 3 (zlib). Run from any directory."""
import json
import struct
import zlib
from pathlib import Path

assets = Path(__file__).resolve().parents[2] / "src/main/dialog-assets"
dest = assets / "edges"
dest.mkdir(exist_ok=True)


def chunk(tag, data):
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))


def sheet(index, height):
    edge = index == 8
    cols, rows = (16, 16) if edge else (3, 1)
    width = 2 if edge else max(2, 1 << index)
    stride = 1 + 4 * cols * width
    pixels = bytearray(stride * height * rows)
    for i in range(rows * cols):
        mode = 2 if edge else (0, 1, 3)[i]  # fallback, smooth, shared
        value = i if edge else 1 << index
        start = 1 + i // cols * stride * height + i % cols * width * 4
        if mode in (0, 3):
            pixels[start:start + value * 4] = b'\xff' * (value * 4)
        pixels[start + width * 4 - 1] |= 1
        pixels[start + stride:start + stride + 8] = bytes.fromhex('5dad1301f17e8801')
        pixels[start + 2*stride:start + 2*stride + 8] = bytes((44, 247, 185, 1, 172, mode, value, 1))
    header = struct.pack(">IIBBBBB", cols * width, rows * height, 8, 6, 0, 0, 0)
    name = f"{index}-{height}.png"
    (dest / name).write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header)
                              + chunk(b'IDAT', zlib.compress(pixels, 9)) + chunk(b'IEND', b''))
    return name, cols, rows


# Whole moves and the two six-bit chunks are exact binary fractions.
moves = {chr(0xf720 + n): n for n in range(-292, 293) if n}
for k in range(1, 64):
    moves[chr(0xf850 + k)] = k / 64
    moves[chr(0xf890 + k)] = k / 4096
providers = [dict(type="space", advances=moves)]
for dy in range(-6, 14):
    h = 13 if dy < 0 else 7 if dy < 4 else 3
    for i in range(9):
        file, cols, rows = sheet(i, h)
        cp = 0xe000 + (dy + 6) * 280 + i * 3
        grid = [''.join(chr(cp + row * cols + j) for j in range(cols)) for row in range(rows)]
        providers.append(dict(type="bitmap", height=h, ascent=7-dy, file="ultitools:edges/"+file, chars=grid))
font = json.dumps(dict(providers=providers), ensure_ascii=False, separators=(',', ':')).encode()
(assets / "edges.json.deflate").write_bytes(zlib.compress(font, 9, wbits=-15)
                                         + struct.pack("<II", zlib.crc32(font), len(font)))
