"""Generate short-stroke masks grouped by cell width (Pillow)."""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[3] / "main/dialog-assets"


def masks(name, widths):
    cell = max(widths)
    sheet = Image.new("RGBA", (4 * len(widths) * cell, 9 * 16))
    for offset in range(9):
        top = 16 * offset + offset
        for row, height in enumerate((1, 2, 4, 8)):
            for column, width in enumerate(widths):
                left = cell * (row * len(widths) + column)
                sheet.paste("white", (left, top, left + width, top + height))
    sheet.save(ROOT / name, optimize=True)


if __name__ == "__main__":
    masks("under.png", (1, 2, 4, 8))
    masks("under16.png", (16,))
