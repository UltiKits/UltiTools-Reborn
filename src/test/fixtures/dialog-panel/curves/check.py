"""Run with Python 3, glslangValidator on PATH and a local 26.3 client JAR argument."""
import math
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

from encode import GLYPHS, MOVES, Layer, bitmap, components, page_delta, radial


def stage(jar, extension, part, anchor, call):
    def expand(name):
        source = jar.read('assets/minecraft/shaders/' + name).decode()
        return re.sub(r'#include <minecraft:(.*?)>', lambda m: expand('include/' + m[1]), source)

    code = Path(__file__).with_name(part).read_text()
    source = expand('core/text.' + extension)
    assert source.count(anchor) == source.count('void main() {') == 1
    return source.replace('void main() {', code + '\nvoid main() {').replace(anchor, anchor + '\n' + call)


def compile_pair(client):
    with zipfile.ZipFile(client) as jar:
        vertex = stage(jar, 'vsh', 'curve.vert', 'texCoord0 = UV0;', '''
#ifdef IS_GUI
    curveVertex(Position.x, UV0);
#endif''')
        fragment = stage(jar, 'fsh', 'curve.frag', 'vec4 color = texColor * vertexColor * ColorModulator;', '''
#if defined(IS_GUI) && !defined(IS_GRAYSCALE) && !defined(OIT_ALPHA_ONLY)
    if (curveFragment(color)) {
        if (color.a <= 0.0) discard;
        fragColor = color;
        return;
    }
#endif''')
    with tempfile.TemporaryDirectory() as tmp:
        for flags in [[], ['IS_GUI'], ['IS_GUI', 'IS_GRAYSCALE'], ['IS_SEE_THROUGH']]:
            defines = ''.join('\n#define ' + key for key in flags)
            for name, shader in [('text.vert', vertex), ('text.frag', fragment)]:
                Path(tmp, name).write_text(shader.replace('#version 330', '#version 330' + defines))
            subprocess.run(['glslangValidator', '-V', '--auto-map-bindings', '-l', 'text.vert', 'text.frag'],
                           cwd=tmp, check=True)


def check_ring(size, hole):
    layer = Layer(0x235689)
    for j in range(size):
        for i in range(size):
            x, y = i + 0.5 - size/2, j + 0.5 - size/2
            r = math.hypot(x, y)
            code = radial(x, y, size/2, hole/2)
            layer.put(i, j, hole <= 2*r < size, code)
            if code < 0:
                continue
            # Recover the exact circle(s) without access to their original dimensions.
            index, flag = divmod(code, 12)
            v, u = divmod(index, 325)
            u -= 162
            v = 2*v - 162 + (u & 1)
            side, delta = divmod(flag, 3)
            diameter = math.floor(math.hypot(u, v) + 0.5) + delta - 1
            assert (u, v) == (2*x, 2*y)
            assert diameter == (hole if side == 1 else size)
            if side >= 2:
                assert diameter - side + 1 == hole

    # Replay the encoded text with bitmap advances, including the transparent padding.
    shifts = {value: key/4096 for key, value in MOVES.items()}
    glyphs = {value: key for key, value in GLYPHS.items()}
    actual = []
    for row, component in components(layer):
        x = 144
        for ch in component['with'][0]:
            if ch in shifts:
                x += shifts[ch]
            else:
                dy, mode, value = glyphs[ch]
                actual.append((math.floor(x), row*9+dy, mode, value, int(x%1*4096), layer.color))
                width, raw = bitmap(mode, value)
                x += max(i%width for i, a in enumerate(raw[3::4]) if a) + 2
            assert x <= 290
        assert x == 144
    assert sorted(actual) == sorted(layer.commands())
    return page_delta(layer)


if __name__ == '__main__':
    compile_pair(sys.argv[1])
    for diameter in [1, 2, 3, 16, 32, 47, 64, 100, 161, 162]:
        for inner in sorted({0, diameter//2, max(0, diameter-2), diameter-1}):
            check_ring(diameter, inner)
    print('162/96 ring component bytes including separators', check_ring(162, 96))
