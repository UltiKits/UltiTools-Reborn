# Rebuilding the dialog assets

The server and Maven use the checked-in files in `src/main/dialog-assets` without
downloading fonts or running Python. Run [fonts.py](fonts.py) offline to audit or
replace those files. Keep the following inputs in a separate directory. The script
checks their SHA-256 digests before use. Run Python with assertions enabled.

| Input filename | Source |
| --- | --- |
| `noto.ttf` | [Noto Sans SC 2.004, variable weight](https://raw.githubusercontent.com/google/fonts/main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf) |
| `Unihan.zip` | [Unicode 16.0.0](https://www.unicode.org/Public/16.0.0/ucd/Unihan.zip), field [kTGH](https://www.unicode.org/reports/tr38/#kTGH), year 2013, entries 1 through 3500 |
| `client.jar` | Vanilla Java Edition 26.3 client from the launcher installation |
| `402ded0eebd448033ef415e861a17513075f80e7` | 26.3 asset index, `minecraft/font/include/unifont.json` |
| `ccd5ac4767ce0a9c71d1dd62f2dc25449789b5dd` | 26.3 asset index, `minecraft/font/unifont.zip` |

Use the two asset objects under the launcher's `assets/objects` by their hash names.
Keep the [OFL notice](../../../main/dialog-assets/OFL.txt) and
[Unicode notice](../../../main/dialog-assets/UNICODE.txt) alongside the generated files
and in the pack. The renamed subsets Ulti Dialog SC and Ulti Dialog Extra use weight
550. Client inputs supply measurements and resource references. The client supplies
the game textures at render time.

## Reproduction

Use Python 3.12.3 (Unicode 15.0, zlib 1.3), fonttools 4.61.1, Pillow 13.0.0 and
freetype-py 2.5.1. Set `FREETYPE` to the absolute path of the extracted FreeType
2.15.0 library from the 26.3 launcher dependency
`org.lwjgl:lwjgl-freetype:3.4.3-mojang-2.15.0` for your platform. The Linux x64
library has SHA-256 `a9bbbffc48b294985093d879671589d28fcadeeaa174d9c17c94474919999c38`.
From the repository root with `INPUT` set to the input directory, run

```sh
out=$(mktemp -d)
python3 "$PWD/src/test/fixtures/dialog-panel/fonts.py" "$INPUT" "$out" "$FREETYPE"
find "$out" -type f | while IFS= read -r file; do
    cmp "$file" "src/main/dialog-assets/${file#"$out"/}" || exit 1
done
```

There are 73 generated files. The two fonts and 48 item font definitions are raw
DEFLATE streams followed by little-endian CRC32 and uncompressed length. The pack
writer moves those fields into ZIP headers. All other entries are stored verbatim.
`LayoutPackTest` verifies the unpacked fonts, metrics, bitmap cell bounds and item
references. `PanelTest.reproducible` pins the complete ZIP digest. Keep earlier
released digests when bumping the content version.

## Measurements and drawing

- `widths.bin` begins with four 65,536-byte planes of vanilla advances in pixels.
  Positive bytes represent bitmap widths, negative bytes encode Unihex widths by
  magnitude, and zero means unavailable. Five more planes hold quarter-pixel
  advances from FreeType at 4x resolution for the main face at 7 through 10 pixels
  and the extra face at 8 pixels. The generator checks that all 3,452 standalone
  extra glyphs advance by one em at both 8 and 10 pixels. Titles reuse the same
  coverage map and advance by 40 quarter pixels. Round once after adding all runs.
- The main face has 3,831 code points across nine shifts. It covers 46 common UI
  symbols, including both U+2026 and U+22EF on the same ellipsis outline. The
  generator adds original full-em outlines for U+2714, U+2715 and U+2716, which
  the source font lacks. These additions share the subset's OFL license.
  The extra face adds 3,454 GB2312 ideographs and kana, including two combining
  marks (U+3099 and U+309A) that still require fallback. Titles use 10 pixels at
  shifts -3, 0 and 3. Other sizes keep the five 8-pixel shifts -4, -2, 0, 2 and 4.
  Both sets cover offsets -4 through 4 within one pixel. The three additional
  providers cost an estimated 10 MB of client memory, pending measurement on a
  live client. Other measured glyphs use
  vanilla at the nearest line. Unknown or private-use characters become U+25A1.
  Right-to-left and combining sequences signal that the renderer needs a fallback.
- `items.txt` lists the 1,984 nonempty static 16 by 16 textures selected from
  `panel-sprites.properties` with their measured advances. Each font references at
  most 128 textures. Draw items last when nothing
  overlaps them because resource overrides can change widths.
- Run [icons.py](icons.py) with Pillow and an optional output path for a 4x
  preview on light and dark backgrounds. It draws 77 original icons without
  reading client textures. `item/icons.txt` lists their 16 by 16 cells in
  `item/icons.png` in row order, with `-` for unused cells. Their nine vertical
  positions cost 737,280 decoded bytes. The catalog resolves model faces and
  aliases once, including waxed copper variants. At 16 pixels a player head
  item uses a generic face. UUID heads remain native client objects.
- Each 26.3 bitmap provider allocates a code point map with 4,352 page references
  plus two 256-entry arrays. Budget about 19 KiB per provider with four-byte
  references, before pixel storage. The 1,984 item textures cost 1,984 providers
  per vertical position. To change the positions, set `ITEM_SHIFTS` in `fonts.py`
  to `(4,)`, `(2, 6)` or `(1, 4, 7)` and regenerate the assets in a clean directory.
  The server reads `item-shifts.txt` for both lookup and pack assembly.
  A future memory optimization could pair matching solid and click glyphs
  at widths of two pixels or more in two-cell sheets, saving 508 providers.
- Register contributions in `LayoutAssets.register`. Atlas IDs are in row-major
  order, with empty strings for skipped cells. Each bitmap cell must fit the
  client's 256 by 256 glyph texture.
  Only noninteractive paint glyphs have transparent bottom padding.
  Use two 1 by 64 click strips for a height of 128.
- Each floating panel sheet contains a symmetric fill and two outlines.
  Each glyph is 158 pixels wide and advances 159. Place copies of the fill
  at −154 and −4 relative to the center, then draw the outlines at those same
  positions. The 8-pixel overlap closes the center even on the first and last
  lines. The outer corners omit 4, 2, 1 and 1 pixels on successive scanlines.
  The 308-pixel panel covers the 300-pixel focus outline without changing
  the 288-pixel content area. Full pages retain a 300 by 170 cover with square corners.
  Leave uses a single 106 by 18 fill inside the native 108 by 20 hover rim.
- The renderer places each fill before the earliest row that overlaps it, while
  keeping it above any underlying foreground. Short strokes share six providers
  for the 24 masks in `paint.png`. For a fill displaced by whole rows,
  the mask index remains `25 * floorMod(dy, 9) + 5 * log2(height) + log2(width)`.
  For row distances −1 and 1 through 17, run [under.py](under.py) to generate 180 masks
  up to 8 pixels high. Widths through 8 use 8 by 16 cells in `under.png`.
  Width 16 uses 16 by 16 cells in `under16.png` to preserve the same advances. The 16-pixel-high strips extend through row 60.
  Widths 1, 2 and 4 share `narrow.png` (4 by 24 cells), widths 8 and 16 share
  `wide.png` (16 by 24 cells). The scrolling plate reuses those strips below the header.
- Run `skin.py` after generating the bitmap sheets. It stores layer identifiers
  in transparent texels. The controls fragment shader reads them at GUI scales
  1 to 4. The bitmap provider still measures advances from alpha alone.
  Custom plate corners use the rim font, with an 8-pixel fallback scanline
  and a ninth transparent tag pixel. Opposite fractional moves encode the
  corner side, clipping, radius, depth and vertical direction without drift.
- The v3 ZIP with these masks and icons has SHA-1
  `b5e680c809b622750a01c8aa710ed96a7cd4919f` and occupies 2,097,868 bytes.
  Its 8,021 providers include 7,899 bitmap providers. Counting PNG dimensions
  once per provider gives 73,342,804 decoded RGBA bytes for bundled bitmaps
  and 79,437,652 bytes including vanilla textures from the 26.3 client.
