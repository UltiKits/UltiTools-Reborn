# Offline GUI curve experiment

Run `python3 -B check.py /path/to/26.3/client.jar` here with
`glslangValidator` on PATH. The probe expands the local client's shader includes,
compiles and links four variants, and replays the cursor and geometry codes
for rings. It never starts a client. These fixtures stay outside the runtime pack.

The font has nine ascents (7 down to -1), one for each integer offset within
a text row. Each same-color layer uses a translated string with one argument,
an empty fallback, and a net advance of zero relative to the row center.
Use unstyled, upright, shadowless glyphs on an integer-aligned GUI.

* Mode 0 carries white fallback runs on the first scanline. The shader hides them.
* Mode 1 carries analytic interior runs. Both kinds have widths 1, 2, ..., 128
  in powers of two. Marker alpha is 1/255, below the vanilla discard threshold.
* Mode 2 carries one analytic edge cell inside a transparent 2 by 7 quad.
  The quad starts at x - 1 + low/4096. Both ends carry the same fractional
  coordinate. The first column encodes the high byte, leaving the tint intact.
  A fragment outside the intended unit cell contributes nothing.

`radial` codes recover exact half-unit radii and centers. `half_plane` and
`hairline` quantize a local normal and signed distance. For a joint with
several active boundaries, `samples` can store one coverage value per screen
pixel for GUI scales 1 through 4. Group adjacent sectors before splitting
their contributions. Two complementary alpha layers alone would leak the
background. For front weight f and back weight b, draw b/(1-f) followed by f,
omitting the back when f equals one. Layer order matters.

The shaders assume the 26.3 font atlas layout and float positions. A client
that snaps glyphs to integers will lose the low bits. Check the complete pair
together with any other GUI text customization before using the encoding.
