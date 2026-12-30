"""Run with python3 scroll.py and the OSMesa setup from stripes.py.

Exercise the native sprite pass over the field backing. Compare each scissored
result with the same rows of an unobstructed control, before label overlays.
LayoutRasterTest checks the actual backing glyphs and short canvas baselines.
"""
from functools import lru_cache

from stripes import block, clean, ct, gl, render

SCALE = 3
CENTER = 213  # 1280 physical pixels
BAND = 9
gl.glClearColor(*([ct.c_float(1)] * 4))
block(2, *([0]*7), (BAND+0.5)/32-1, 0, 0, 0, 0)
gl.glEnable(3089)  # GL_SCISSOR_TEST


def body_bottom(screen):
    return (screen + SCALE - 1) // SCALE - 33


def pixels(screen, kind, width, height, top):
    # Keep each widget's first scanline at framebuffer y=359 to reuse the small
    # buffer. The projection and the vertex coordinates stay in screen space.
    bottom = body_bottom(screen)
    gl.glViewport(0, 360-screen+top*SCALE, 1280, screen)
    gl.glScissor(0, 360-(bottom-top)*SCALE, 1280, (bottom-33)*SCALE)
    block(1, 2*SCALE/1280, 0, 0, 0, 0, -2*SCALE/screen, 0, 0, 0, 0, 1, 0, -1, 1, 0, 1)
    return render(clean, width, height, SCALE, CENTER, kind == "slider", 0, top,
                  3 if kind in ("toggle", "choice") else 1)


@lru_cache(None)
def reference(screen, kind, width, height):
    image = pixels(screen, kind, width, height, 91)
    if kind == "text":
        # A completely opaque native field would also be self-consistent.
        center = len(image) // 2 + width * SCALE * 2
        assert image[center:center+4] == bytes([255]*4)
    return image


@lru_cache(None)
def mismatch(screen, kind, width, height, top):
    first = max(top, 33)
    end = min(top+height, body_bottom(screen))
    # 26.3 GuiRenderState drops empty intersections. A partial intersection
    # keeps the original quad endpoints for BlitRenderState and tiled blits.
    if first >= end:
        return ()
    expected = reference(screen, kind, width, height)
    actual = pixels(screen, kind, width, height, top)
    stride = width*SCALE*4
    # glReadPixels returns the last visible screen row first.
    start = (top+height-end)*SCALE*stride
    stop = (top+height-first)*SCALE*stride
    if actual[start:stop] == expected[start:stop]:
        return ()
    return tuple(y for y in range(first*SCALE, end*SCALE)
                 if different_row(actual, expected, ((top+height)*SCALE-y-1)*stride, stride))


def different_row(actual, expected, offset, stride):
    return actual[offset:offset+stride] != expected[offset:offset+stride]


def sweep(screen, header, fields, extra=0):
    # FocusableTextWidget padding, 10px gaps, 13px text captions, then
    # Submit and the remaining action rows of ButtonListDialogScreen.
    y = header+8
    controls = []
    for kind, width, height in fields:
        y += 10 + (13 if kind == "text" else 0)
        controls.append((kind, width, height, 33+y))
        y += height
    amount = max(0, y+30+extra*22-(body_bottom(screen) - 33))
    errors = {}
    for scroll in range(amount+1):
        for i, (kind, width, height, top) in enumerate(controls, 1):
            rows = mismatch(screen, kind, width, height, top-scroll)
            if rows:
                errors[scroll, i] = (min(rows), max(rows), len(rows))
    return errors


def check():
    text = ("text", 194, 56)
    photo = sweep(800, 45, [text]*6)
    print("photo: first screen field 2, last screen field 4", photo.get((0, 2)), photo.get((356, 4)))
    failures = len(photo)
    cases = [("text", w, h) for w in (106, 194, 282) for h in (20, 38, 56)]
    cases += [("slider", w, 20) for w in (110, 178, 266)]
    cases += [("toggle", 278, 20), ("choice", 278, 20)]
    for field in cases:
        step = field[2]+(23 if field[0] == "text" else 10)
        short = [field]*((162-18)//step)
        if step == 79:
            short += [("toggle", 278, 20)]*2  # 157px, within the original canvas
        counts = [len(sweep(720, 18, short, n)) for n in (0, 4)]
        counts.append(len(sweep(720, 18, [field]*((540-18)//step))))
        print(field, "differences (short, short + 4 buttons, tall)", counts, flush=True)
        failures += sum(counts)
    print("distinct positions", mismatch.cache_info().currsize, "differences", failures)
    assert not failures, failures


if __name__ == "__main__":
    check()
