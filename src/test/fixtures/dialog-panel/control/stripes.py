"""Run with python3 stripes.py and OSMesa (override its library path with OSMESA).

Compare every output pixel with an exact endpoint-sum oracle, including the
one-pixel nine-slice caps. No client textures or running game are needed.
"""
import ctypes as ct
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4] / "main/dialog-assets/controls"
VERT = (ROOT / "position_tex_color.vsh").read_text()
FRAG = (ROOT / "position_tex_color.fsh").read_text()
gl = ct.CDLL(os.getenv("OSMESA", "libOSMesa.so"))
gl.OSMesaCreateContextExt.restype = ct.c_void_p
ctx = ct.c_void_p(gl.OSMesaCreateContextExt(0x1908, 0, 0, 0, None))
screen = ct.create_string_buffer(2560 * 384 * 4)
assert gl.OSMesaMakeCurrent(ctx, screen, 5121, 2560, 384)

# Bound each varying by four binary32 spacings in the control region
# (|coordinate| <= 180, |squared| <= 32400). Opposite lane errors double
# in a derivative. Exercise both signs, both axes and quiet adjacent quads.
NOISE = """
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 lane = vec2(pixel & 1)*2.0-1.0;
    int pair = (pixel.x / 2 + 1) % 6;
    float polarity = pair < 3 ? 1.0 : -1.0;
    float amplitude = pair % 3 == 0 ? 0.0 : polarity;
    vec2 signQ = pair % 3 == 1 ? lane : -lane;
    vec4 noisy = bounds + amplitude * vec4(lane/16384.0,signQ/128.0);
"""


def program(fragment):
    obj = gl.glCreateProgram()
    for kind, source in [(35633, VERT), (35632, fragment)]:
        shader = gl.glCreateShader(kind)
        gl.glShaderSource(shader, 1, ct.byref(ct.c_char_p(source.encode())), None)
        gl.glCompileShader(shader)
        log = ct.create_string_buffer(4096)
        gl.glGetShaderInfoLog(shader, len(log), None, log)
        assert not log.value, log.value
        gl.glAttachShader(obj, shader)
    gl.glLinkProgram(obj)
    gl.glGetProgramInfoLog(obj, len(log), None, log)
    assert not log.value, log.value
    gl.glUseProgram(obj)
    for i, name in enumerate([b"DynamicTransforms", b"Projection", b"Globals"]):
        gl.glUniformBlockBinding(obj, gl.glGetUniformBlockIndex(obj, name), i)
    return obj


def block(i, *values):
    gl.glBindBuffer(35345, i+1)
    gl.glBufferData(35345, len(values)*4, (ct.c_float*len(values))(*values), 35040)
    gl.glBindBufferBase(35345, i, i+1)


prefix, body = FRAG.split("void main() {")
clean = program(FRAG)
noisy = program(prefix + "void main() {" + NOISE + body.replace("bounds", "noisy"))
start = body.index("vec4 dx =")
end = body.index("vec2 mid =")
oracle = program(prefix + "uniform vec2 endpoints;\nvoid main() {" +
                 body[:start] + "vec2 slope = endpoints;\n" + body[end:])
location = gl.glGetUniformLocation(oracle, b"endpoints")
assert location >= 0
identity = [1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1]
block(0, *identity, *identity, 1,1,1,1, 0,0,0,0)
gl.glEnableVertexAttribArray(0)
gl.glBindTexture(3553, 1)
gl.glTexParameteri(3553, 10241, 9728)
gl.glTexImage2D(3553, 0, 6408, 1, 1, 0, 6408, 5121, bytes([255]*4))


def render(shader, width, height, scale, center, slider, origin, top=91, border=1):
    gl.glUseProgram(shader)
    # Black input interiors, gray tracks and a bright thumb.
    shade = ct.c_float(0.45 if slider else 0)
    gl.glVertexAttrib4f(2, shade, shade, shade, ct.c_float(1))
    gl.glClear(16384)
    left = center-width//2

    def tile(x, y, w, h):
        if shader == oracle:
            gl.glUniform2f(location, ct.c_float(2*(x-center)+w), ct.c_float(2*(y-97)+h))
        points = (ct.c_float*12)(x,y,0, x,y+h,0, x+w,y+h,0, x+w,y,0)
        gl.glVertexAttribPointer(0, 3, 5126, 0, 0, points)
        gl.glDrawElements(4, 6, 5125, (ct.c_uint*6)(0,1,2,2,3,0))

    columns = [(left,border), (left+width-border,border)]
    inner = width-2*border
    step = 200-2*border
    columns.extend((left+border+i,min(step,inner-i)) for i in range(0,inner,step))
    for x, w in columns:
        if height == 20:
            tile(x, top, w, 20)
        else:
            tile(x, top, w, 1)
            tile(x, top+height-1, w, 1)
            for y in range(top+1,top+height-1,18):
                tile(x, y, w, 18)
    if slider:
        gl.glVertexAttrib4f(2, *([ct.c_float(1)]*4))
        tile(left+width-8, top, 8, 20)
    w, h = width*scale, height*scale
    result = ct.create_string_buffer(w*h*4)
    gl.glReadPixels(origin+center*scale-w//2, 360-h, w, h, 6408, 5121, result)
    assert not gl.glGetError()
    return result.raw


def check():
    failures = cases = clean_failures = injected_failures = 0
    for scale in range(1,7):
        windows = [(w,0) for w in (320,321,641,959,1279,1280,1281,1920,2559,2560)]
        if scale == 3:
            # Change the 2x2 derivative pairing without changing the projection.
            windows.append((1280,385))
        for window, origin in windows:
            if window < 320*scale:
                continue
            center = ((window+scale-1)//scale)//2
            gl.glViewport(origin, 360-149*scale, window, 240*scale)
            block(1, 2*scale/window,0,0,0, 0,-2/240,0,0, 0,0,1,0, -1,1,0,1)
            for band, fill in [(9,0xffffff), (16,0x111111), (3,0xfad8ab)]:
                gl.glClearColor(*(ct.c_float(v/255) for v in fill.to_bytes(3,"big")),ct.c_float(1))
                block(2, *([0]*7), (band+0.5)/32-1, 0,0,0,0)
                for height in (20,38,56,0):
                    slider = height == 0
                    for width in ((110,178,266) if slider else (106,194,282)):
                        args = width, height or 20, scale, center, slider, origin
                        expected = render(oracle, *args)
                        baseline = render(clean, *args)
                        actual = render(noisy, *args)
                        cases += 1
                        clean_failures += baseline != expected
                        injected_failures += actual != expected
                        failures += actual != expected or baseline != expected
                        if window == 1280 and scale == 3 and width == 282 and height == 20 and band == 3:
                            start = (width*scale*28+scale)*4
                            print("282 at 3x, baseline", list(baseline[start:start+120:4]))
                            print("282 at 3x, injected", list(actual[start:start+120:4]))
                            assert expected[start:start+120:4] == bytes([250]*30)
            print("scale", scale, "window", window, "cases", cases, "mismatches", failures, flush=True)
    print("clean failures", clean_failures, "injected failures", injected_failures)
    assert not failures, (failures,cases)


if __name__ == "__main__":
    check()
