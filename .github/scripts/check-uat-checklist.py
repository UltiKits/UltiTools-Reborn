#!/usr/bin/env python3
"""Check the pipe-delimited tables in the framework UAT checklist and feature inventory."""

import argparse
from pathlib import Path
import re
import sys

DEFAULT_CHECKLIST = Path(__file__).resolve().parents[2] / "maintainers/uat"
DEFAULT_FEATURES = DEFAULT_CHECKLIST.with_name("features")
LISTED_PAGE = re.compile(r"^[0-9]+\. \[[^]]+\]\(([^)/]+\.md)\)", re.MULTILINE)
FEATURE_HEADER = ["ID", "Feature", "Kind", "How to reach", "Permission", "Target", "Tier", "Manual", "Source"]
OWNER = re.compile(r"(?:[A-Za-z_][A-Za-z0-9_]*\.)+[A-Za-z_][A-Za-z0-9_$]*#[A-Za-z_][A-Za-z0-9_]*")
RULE = re.compile(r":?-+:?")
PIPE = re.compile(r"\\.|\|")
FENCE = re.compile(r" {0,3}(?:(`{3,})[^`]*|(~{3,}).*)")
BLOCK_START = re.compile(r"(?: {4}| {0,3}\t)| {0,3}(?:#{1,6}(?:[ \t]+|$)|>|<|"
                         r"(?:[-+*]|[0-9]{1,9}[.)])(?:[ \t]+|$)|"
                         r"(?:(?:-[ \t]*){3,}|(?:\*[ \t]*){3,}|(?:_[ \t]*){3,})$)")


def cells(line):
    # Skip escaped characters before looking for cell boundaries.
    pipes = [m.start() for m in PIPE.finditer(line) if m[0] == "|"]
    if not pipes or pipes[0] != 0:
        pipes.insert(0, -1)
    if pipes[-1] != len(line) - 1:
        pipes.append(len(line))
    return [line[start + 1:end].strip() for start, end in zip(pipes, pipes[1:])]


def has_pipe(line):
    return any(match[0] == "|" for match in PIPE.finditer(line))


def table_blocks(path):
    block = []
    fence = None
    lines = path.read_text(encoding="utf-8").splitlines() + [""]
    for number, text in enumerate(lines, 1):
        if fence:
            if re.fullmatch(r" {0,3}" + fence[0] + "{" + str(len(fence)) + r",}[ \t]*", text):
                fence = None
            continue
        opening = FENCE.fullmatch(text)
        if opening:
            fence = opening[1] or opening[2]
        line = text.strip()
        if line and not opening and not BLOCK_START.match(text) and (
                block or line.startswith("|") or (
                    has_pipe(line) and has_pipe(lines[number])
                    and all(RULE.fullmatch(cell) for cell in cells(lines[number].strip()))
                )):
            block.append((number, cells(line)))
            continue
        if block:
            yield block
            block = []


def check_header(block, inventory):
    start, header = block[0]
    if inventory:
        if header != FEATURE_HEADER:
            raise ValueError(f"line {start}: expected feature inventory header")
    elif header.count("Owned by") != 1:
        raise ValueError(f"line {start}: expected exactly one 'Owned by' column")
    if len(block) < 2 or not all(RULE.fullmatch(cell) for cell in block[1][1]):
        raise ValueError(f"line {start}: missing or invalid header separator")
    owner_index = None if inventory else header.index("Owned by")
    for row_number, row in block[1:]:
        if len(row) != len(header):
            raise ValueError(f"line {row_number}: expected {len(header)} cells, got {len(row)}")
    return owner_index


def pages(path):
    """Return the files to check: the path itself, or a directory's README and its pages in listed order."""
    if not path.is_dir():
        return [path]
    readme = path / "README.md"
    listed = LISTED_PAGE.findall(readme.read_text(encoding="utf-8"))
    present = {page.name for page in path.glob("*.md")} - {readme.name}
    if len(listed) != len(set(listed)) or set(listed) != present:
        raise ValueError(f"{path.name}/README.md must list every page once; check {sorted(set(listed) ^ present)}")
    return [readme, *(path / name for name in listed)]


def check(path, *, inventory=False):
    """Check every page; row IDs are unique across the whole inventory."""
    ids = set()
    totals = [0, 0, 0]
    for page in pages(path):
        try:
            counts = check_page(page, ids, inventory)
            if not counts[0] and page.name != "README.md":
                raise ValueError("no checklist tables found")
        except ValueError as error:
            raise ValueError(f"{page.name}: {error}") from error
        totals = [total + count for total, count in zip(totals, counts)]
    return totals


def check_page(path, ids, inventory):
    tables = rows = codex = 0
    for block in table_blocks(path):
        owner_index = check_header(block, inventory)
        for row_number, row in block[2:]:
            rows += 1
            if inventory:
                if not row[0] or row[0] in ids:
                    raise ValueError(f"line {row_number}: missing or duplicate feature ID {row[0]!r}")
                ids.add(row[0])
                continue
            owner = row[owner_index]
            if owner != "codex" and not OWNER.fullmatch(owner):
                raise ValueError(f"line {row_number}: invalid 'Owned by' value {owner!r}")
            codex += owner == "codex"
        tables += 1
    return tables, rows, codex


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checklist", nargs="?", type=Path, default=DEFAULT_CHECKLIST)
    parser.add_argument("--features", type=Path)
    args = parser.parse_args()
    features = args.features
    if features is None and args.checklist == DEFAULT_CHECKLIST:
        features = DEFAULT_FEATURES
    try:
        tables, rows, codex = check(args.checklist)
        if features:
            count, total, _ = check(features, inventory=True)
            print(f"{features.name}: {count} tables, {total} unique feature IDs.")
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        return 1
    print(f"{args.checklist.name}: {tables} tables, {rows} rows; owners: {codex} codex, "
          f"{rows - codex} automated. All cell counts and owners valid.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
