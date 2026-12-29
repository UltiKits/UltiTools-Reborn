"""Run with Python 3 to regenerate the committed GUI sheets and fade textures offline."""
import math
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3] / 'main/dialog-assets/motion'


def chunk(tag, data):
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data))


def png(name, frames, alpha, rgb=b'\xff\xff\xff'):
    path = ROOT / (name + '.png')
    path.parent.mkdir(parents=True, exist_ok=True)
    header = struct.pack('>IIBBBBB', 16, frames * 16, 8, 6, 0, 0, 0)
    rows = b''.join(b'\0' + b''.join(rgb + bytes([round(alpha(x, y, f))]) for x in range(16))
                    for f in range(frames) for y in range(16))
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header)
                     + chunk(b'IDAT', zlib.compress(rows, 9)) + chunk(b'IEND', b''))


def spinner(x, y, frame):
    radius = math.hypot(x - 7.5, y - 7.5)
    phase = (math.atan2(y - 7.5, x - 7.5) / math.tau - frame / 16) % 1
    return min(1, max(0, 1.75 - abs(radius - 5.8))) * (45 + 210 * phase)


png('spinner', 16, spinner)
png('spinner/static', 1, spinner)
for i in range(8):
    png(f'bar{i}', 16, lambda x, y, f: 65 + 135 * max(0, 1 - abs((16*i+x-8*f+64) % 128 - 64) / 32))
    png(f'bar{i}/static', 1, lambda x, y, f: 90)
for i in range(9):
    png(f'fade{i}', 1, lambda x, y, f: 255*i/8, bytes.fromhex('eaf1f7'))
