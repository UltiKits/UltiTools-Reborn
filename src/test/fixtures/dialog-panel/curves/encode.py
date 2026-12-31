"""Offline reference encoder for 26.3 bitmap-font edge cells. No runtime assets."""
import json
import math
from collections import defaultdict

SAMPLES = 1033216
SOLID = -1
CLEAR = -2
HALF_DIAGONAL = math.sqrt(0.5)
WHITE = bytes([255] * 4)
MAGIC = bytes.fromhex("5dad1301f17e88012cf7b901")


def bitmap(mode, value):
    """The first column sets the advance of an invisible 2x7 edge glyph to two."""
    w = 2 if mode == 2 else value
    data = bytearray(w * 7 * 4)
    if mode == 0:
        data[:4*w] = WHITE * w
    elif mode == 1:
        data[4*w-1] = 1
    for i in range(3):
        offset = (i+1)*4*w
        data[offset:offset+4] = MAGIC[i*4:i*4+4]
    data[16*w:16*w+4] = bytes((172, mode, value, 1))
    return w, bytes(data)


def radial(x, y, outer, inner=0):
    """x and y are measured from the circle center to the cell center."""
    radius = math.hypot(x, y)
    if radius - outer >= HALF_DIAGONAL or inner - radius >= HALF_DIAGONAL:
        return CLEAR
    outside = outer - radius < HALF_DIAGONAL
    inside = inner > 0 and radius - inner < HALF_DIAGONAL
    if not (outside or inside):
        return SOLID
    side = 1 if inside else 0
    if inside and outside:
        side = 1 + int(2 * (outer - inner))
    delta = round(2 * (outer if outside else inner)) - round(2 * radius)
    u, v = int(x * 2), int(y * 2)
    assert -1 <= delta <= 1 and 0 <= side <= 3
    assert -162 <= u <= 162 and -162 <= v <= 162 and (u-v) % 2 == 0
    return 12 * (u+162 + 325*((v+162)//2)) + 3*side + delta + 1


def half_plane(nx, ny, offset):
    if abs(offset) >= HALF_DIAGONAL:
        return SOLID if offset < 0 else CLEAR
    angle = round(math.atan2(ny, nx) * 1024/math.tau) % 1024
    return 640000 + angle*256 + round(offset*160) + 128


def hairline(nx, ny, offset):
    if abs(offset) >= 0.5 + HALF_DIAGONAL:
        return CLEAR
    angle = round(math.atan2(ny, nx) * 1024/math.tau) % 1024
    if angle >= 512:
        offset = -offset
    return 902144 + angle%512 * 256 + round(offset*100) + 128


def samples(alpha):
    """Escape for non-smooth intersections only. Each slot owns one fragment."""
    codes = []
    slot = 0
    for scale in range(1, 5):
        for j in range(scale):
            for i in range(scale):
                a = alpha((i+0.5)/scale-0.5, (j+0.5)/scale-0.5, scale)
                value = round(255*min(1, max(0, a)))
                if value:
                    codes.append(SAMPLES + slot*256 + value)
                slot += 1
    return codes


class Layer:
    """Each UI cell holds two independent masks. Coalesce only disjoint interiors."""
    def __init__(self, color):
        self.color = color
        self.runs = defaultdict(list)
        self.cells = []

    def put(self, x, y, old, code):
        if old:
            self.runs[0, y].append(x)
        if code == SOLID:
            self.runs[1, y].append(x)
        elif code != CLEAR:
            for i in code if isinstance(code, list) else [code]:
                self.cells.append((x, y, i))

    def commands(self):
        for (mode, y), row in self.runs.items():
            start = 0
            for i, x in enumerate(row):
                if i+1 < len(row) and row[i+1] == x+1:
                    continue
                n = i+1-start
                while n:
                    w = 1 << min(7, n.bit_length()-1)
                    yield row[start], y, mode, w, 0, self.color
                    start += w
                    n -= w
        for x, y, code in self.cells:
            yield x-1, y, 2, code >> 12, code & 4095, self.color


# One font with 9 ascents. All coordinates in the encoder use units of 1/4096.
def alphabet():
    for dy in range(9):
        for mode in range(3):
            for value in (range(256) if mode == 2 else [2**k for k in range(8)]):
                yield dy, mode, value


GLYPHS = {key: chr(0xe000+i) for i, key in enumerate(alphabet())}
MOVES = {n: chr(0xf000+i) for i, n in enumerate(
    [*range(1, 64), *range(64, 4096, 64), *[4096*k for k in range(-16, 17) if k],
     *[65536*k for k in range(-18, 19) if abs(k) > 1]])}


def move(dx):
    whole, fract = divmod(dx, 4096)
    big = math.trunc(whole / 16) * 16
    return ''.join(MOVES[n] for n in
                   [big*4096, (whole-big)*4096, fract & ~63, fract & 63] if n)


def components(layer):
    rows = defaultdict(list)
    for x, y, mode, value, low, color in layer.commands():
        rows[y//9].append((x*4096+low, y%9, mode, value))
    for row, commands in rows.items():
        cursor = 144*4096
        text = []
        for target, dy, mode, value in sorted(commands):
            text.extend((move(target-cursor), GLYPHS[dy, mode, value]))
            cursor = target + (2 if mode == 2 else value+1)*4096
            assert cursor <= 290*4096
        text.append(move(144*4096 - cursor))
        # The translation's value is "%s". Without the pack its empty fallback
        # hides the complete private-use string, including all its space moves.
        yield row, {"translate":"ultitools.l3.edges", "fallback":"", "with":[''.join(text)],
                    "color":"#%06x" % layer.color, "font":"ultitools:l3/edges"}


def page_delta(layer):
    return sum(len(json.dumps(obj, ensure_ascii=False, separators=(',', ':')).encode())+1
               for _, obj in components(layer))
