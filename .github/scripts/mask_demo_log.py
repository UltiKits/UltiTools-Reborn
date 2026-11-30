#!/usr/bin/env python3
"""Stream Maven diagnostics without the demo server's known private fields."""

import os
import re
import sys


# CSI includes SGR (colour); OSC includes terminal hyperlinks.
ANSI = re.compile(r"(?:\x1b\[|\x9b)[0-?]*[ -/]*[@-~]"
                  r"|(?:\x1b\]|\x9d)[^\x07\x1b\x9c]*(?:\x07|\x1b\\|\x9c)")
CONTROLS = re.compile(r"[\x00-\x08\x0b-\x1f\x7f-\x9f]")
UUID = re.compile(
    r"(?<![0-9a-f])(?:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|[0-9a-f]{32})(?![0-9a-f])",
    re.IGNORECASE,
)
PRIVATE_FIELD = re.compile(r"(?:Server UUID|服务器UUID|Set-Cookie|Cookie|Authorization):", re.IGNORECASE)
PAPER_TIMING = re.compile(r"\bPaper (?:startup|shutdown)\s*[:=]\s*[0-9]+\s+ms\s*;", re.IGNORECASE)


def mask_line(raw):
    if raw.endswith(b"\r\n"):
        body, ending = raw[:-2], b"\r\n"
    elif raw.endswith(b"\n"):
        body, ending = raw[:-1], b"\n"
    else:
        body, ending = raw, b""

    line = CONTROLS.sub("", ANSI.sub("", body.decode("utf-8", errors="replace")))
    # Use the first field boundary: later text on the same line may all be private.
    field = PRIVATE_FIELD.search(line)
    if field:
        line = line[:field.end()] + " [REDACTED]"
    timing = PAPER_TIMING.search(line)
    if timing:
        line = line[:timing.end() - 1].rstrip()
    line = UUID.sub("[REDACTED]", line)
    # GitHub's legacy command delimiter can be recognised even after a log prefix.
    line = re.sub(r":(?=:)", ": ", line).replace("##[", "# #[")
    return line.encode("utf-8") + ending


def write_line(fd, data):
    # Write directly so there is no buffered retry on interpreter shutdown after an I/O error.
    pending = memoryview(data)
    while pending:
        written = os.write(fd, pending)
        if not written:
            raise OSError("Unable to write filtered output")
        pending = pending[written:]


def main():
    try:
        fd = sys.stdout.fileno()
        for line in sys.stdin.buffer:
            filtered = mask_line(line)
            write_line(fd, filtered)
    except Exception:
        # Never interpolate the input or the exception: either can contain private text.
        print("Demo log filtering failed.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
