#!/usr/bin/env python3
"""Check the pipe-delimited tables in the framework UAT checklist."""

import argparse
from pathlib import Path
import re
import sys

DEFAULT_CHECKLIST = Path(__file__).resolve().parents[2] / "UAT-CHECKLIST.md"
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


def check(path):
    block = []
    fence = None
    tables = rows = codex = 0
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
        if not block:
            continue
        start, header = block[0]
        if header.count("Owned by") != 1:
            raise ValueError(f"line {start}: expected exactly one 'Owned by' column")
        if len(block) < 2 or not all(RULE.fullmatch(cell) for cell in block[1][1]):
            raise ValueError(f"line {start}: missing or invalid header separator")
        owner_index = header.index("Owned by")
        for row_number, row in block[1:]:
            if len(row) != len(header):
                raise ValueError(f"line {row_number}: expected {len(header)} cells, got {len(row)}")
        for row_number, row in block[2:]:
            owner = row[owner_index]
            if owner != "codex" and not OWNER.fullmatch(owner):
                raise ValueError(f"line {row_number}: invalid 'Owned by' value {owner!r}")
            codex += owner == "codex"
            rows += 1
        tables += 1
        block.clear()
    if not tables:
        raise ValueError("no checklist tables found")
    return tables, rows, codex


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checklist", nargs="?", type=Path, default=DEFAULT_CHECKLIST)
    path = parser.parse_args().checklist
    try:
        tables, rows, codex = check(path)
    except (OSError, ValueError) as error:
        print(f"{path.name}: {error}", file=sys.stderr)
        return 1
    print(f"{path.name}: {tables} tables, {rows} rows; owners: {codex} codex, "
          f"{rows - codex} automated. All cell counts and owners valid.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
