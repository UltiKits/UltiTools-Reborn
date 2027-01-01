"""Check the compatibility guide and the maintainer pages: readable sizes, a complete index and working links."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
GUIDE = ROOT / "COMPATIBILITY.md"
PAGES = sorted(page for page in (ROOT / "compatibility").glob("*.md") if page.name != "DEPRECATIONS.md")
INVENTORY = sorted((ROOT / "maintainers").glob("*/*.md"))
READERS = [GUIDE, *PAGES, *INVENTORY, *(ROOT / name for name in
                            ("README.md", "README.zh-CN.md", "REVIEW.md", "CONTRIBUTING.md", "PROJECT.md",
                             ".github/scripts/CI.md"))]
# Anchors of the single-file guide. Published JARs and older pages still link to them.
OLD_ANCHORS = ROOT / ".github/scripts/testdata/compatibility-anchors.txt"
# GitHub stops rendering Markdown at 512 KB.
SIZE_LIMIT = 400_000
FENCE = re.compile(r"^ {0,3}(`{3,}|~{3,})(.*)$")
HEADING = re.compile(r"^#{1,6}[ \t]+(.+?)\s*$")
LINK = re.compile(r"\]\(([^)\s]+)\)|^\[[^]]+\]:\s*(\S+)", re.MULTILINE)
REPOSITORY = "https://github.com/UltiKits/UltiTools-Reborn/blob/main/"


def prose(path):
    """Return the lines outside fenced code."""
    fence, lines = None, []
    for line in path.read_text(encoding="utf-8").splitlines():
        marker = FENCE.match(line)
        if fence:
            if marker and marker[1].startswith(fence) and not marker[2].strip():
                fence = None
        elif marker:
            fence = marker[1]
        else:
            lines.append(line)
    return lines


def anchors(path):
    """Return the heading anchors GitHub generates."""
    seen, found = {}, set()
    for line in prose(path):
        heading = HEADING.match(line)
        if heading:
            title = re.sub(r"\[([^]]*)\]\([^)]*\)", r"\1", heading[1]).lower()
            slug = re.sub(r"[^\w\- ]", "", title).replace(" ", "-")
            count = seen[slug] = seen.get(slug, -1) + 1
            found.add(f"{slug}-{count}" if count else slug)
    return found


def broken_links(path):
    broken = []
    for match in LINK.finditer("\n".join(prose(path))):
        link = match[1] or match[2]
        local = link.startswith(REPOSITORY)
        if "://" in link and not local or link.startswith("mailto:"):
            continue
        name, _, fragment = link.removeprefix(REPOSITORY).partition("#")
        target = (ROOT if local else path.parent) / name if name else path
        if not target.exists() or fragment and target.suffix == ".md" and fragment not in anchors(target):
            broken.append(link)
    return broken


class CompatibilityPagesTests(unittest.TestCase):

    def test_pages_stay_small_enough_to_render(self):
        self.assertTrue(INVENTORY)
        for page in (GUIDE, *PAGES, *INVENTORY):
            with self.subTest(page=page.name):
                self.assertLess(page.stat().st_size, SIZE_LIMIT)

    def test_the_guide_lists_every_page(self):
        self.assertTrue(PAGES)
        listed = set(re.findall(r"^\| \[[^]]+\]\(compatibility/([^)#]+)\)", GUIDE.read_text(encoding="utf-8"), re.M))
        self.assertEqual(listed, {page.name for page in PAGES})

    def test_old_anchors_still_exist_in_the_guide(self):
        old = set(OLD_ANCHORS.read_text(encoding="utf-8").split())
        self.assertIn("command-engine-as-of-700", old)
        self.assertEqual(old - anchors(GUIDE), set())

    def test_links_resolve(self):
        for reader in READERS:
            with self.subTest(reader=str(reader.relative_to(ROOT))):
                self.assertEqual(broken_links(reader), [])

    def test_the_project_card_warns_that_releases_are_permanent(self):
        # A pull request that only edits PROJECT.md skips the release tooling suites but runs this file.
        card = " ".join((ROOT / "PROJECT.md").read_text(encoding="utf-8").split())
        self.assertIn("**Publishing a GitHub Release is permanent.**", card)
        self.assertIn("`--prerelease` does not prevent permanent Maven Central publication", card)


if __name__ == "__main__":
    unittest.main()
