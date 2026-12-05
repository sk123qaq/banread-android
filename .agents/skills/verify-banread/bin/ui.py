#!/usr/bin/env python3
"""Tiny uiautomator driver for BanRead verification.

Compose reports every clickable node as clickable=false, so nothing here uses
ACTION_CLICK: it dumps the accessibility tree, matches a node by text or
content-desc, and taps the centre of its bounds with `input tap`.

    ui.py dump                       # list visible nodes
    ui.py show <text> [--desc]       # show matching nodes only
    ui.py tap <text> [--desc]        # tap best match (exact, then shortest partial)
    ui.py wait <text> [--desc] [--timeout 30]   # block until it appears
    ui.py assert <text> ...          # every needle must exist, else exit 1
    ui.py gone <text> ...            # no needle may exist, else exit 1

Matching: an exact (stripped) text/desc wins; otherwise the shortest node that
contains the needle. Long descriptive paragraphs mention the same words as the
control you meant, so exact-first is what keeps taps honest.

Env: ADB (default "adb"), SERIAL (default $ANDROID_SERIAL or emulator-5554).
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = os.environ.get("ADB", "adb").split()
SERIAL = os.environ.get("SERIAL") or "emulator-5554"
if not re.match(r"^emulator-\d+$", SERIAL):
    raise SystemExit(f"FAIL: refusing non-emulator SERIAL={SERIAL!r} (physical devices are off-limits)")
BOUNDS = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def sh(*args: str) -> str:
    return subprocess.run(
        [*ADB, "-s", SERIAL, *args], capture_output=True, text=True, check=False
    ).stdout


def nodes():
    # /data/local/tmp keeps the dump out of /sdcard, which DocumentsUI lists in "Recent".
    sh("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml")
    raw = subprocess.run(
        [*ADB, "-s", SERIAL, "exec-out", "cat", "/data/local/tmp/ui.xml"],
        capture_output=True, text=True, check=False,
    ).stdout
    start = raw.find("<?xml")
    if start < 0:
        return []
    tree = ET.fromstring(raw[start:])
    out = []
    for n in tree.iter("node"):
        box = BOUNDS.match(n.get("bounds") or "")
        if not box:
            continue
        x1, y1, x2, y2 = map(int, box.groups())
        out.append(
            {
                "text": (n.get("text") or "").strip(),
                "desc": (n.get("content-desc") or "").strip(),
                "class": n.get("class") or "",
                "x": (x1 + x2) // 2,
                "y": (y1 + y2) // 2,
                "bounds": (x1, y1, x2, y2),
            }
        )
    return out


def find(needle, desc=False):
    exact, partial = [], []
    for n in nodes():
        hay = n["desc"] if desc else f'{n["text"]}\n{n["desc"]}'
        if not hay.strip():
            continue
        if hay.strip() == needle:
            exact.append(n)
        elif needle in hay:
            partial.append(n)
    pool = exact or sorted(partial, key=lambda n: len(n["text"] + n["desc"]))
    return pool[0] if pool else None


def tap(n):
    sh("shell", "input", "tap", str(n["x"]), str(n["y"]))


def flag(args, name):
    if name in args:
        i = args.index(name)
        args.pop(i)
        return True
    return False


def opt(args, name, default=None):
    if name in args:
        i = args.index(name)
        val = args[i + 1]
        del args[i : i + 2]
        return val
    return default


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    cmd, args = sys.argv[1], sys.argv[2:]
    desc_only = flag(args, "--desc")

    if cmd == "dump":
        for n in nodes():
            label = n["text"] or n["desc"]
            if not label:
                continue
            print(f'{label!r:60} {n["class"].split(".")[-1]:20} {n["bounds"]}')
        return 0

    if cmd == "show":
        needle = args[0]
        for n in nodes():
            hay = n["desc"] if desc_only else f'{n["text"]}\n{n["desc"]}'
            if needle in hay:
                print(f'{n["text"]!r} | {n["desc"]!r} | {n["class"]} | {n["bounds"]}')
        return 0

    if cmd == "tap":
        needle = args[0]
        n = find(needle, desc_only)
        if not n:
            print(f"MISSING: {needle!r} not on screen")
            return 1
        tap(n)
        print(f"tapped {needle!r} at {n['x']},{n['y']}")
        return 0

    if cmd in ("tap-stable", "tap-settled"):
        # Tap only once the node's bounds are identical in two consecutive dumps:
        # drawer rows and picker grid items are tappable-but-misplaced mid-animation.
        needle = args[0]
        timeout = float(opt(args, "--timeout", "15"))
        deadline = time.time() + timeout
        prev = None
        while time.time() < deadline:
            n = find(needle, desc_only)
            if n and prev and n["bounds"] == prev:
                tap(n)
                print(f"tapped {needle!r} at {n['x']},{n['y']} (settled)")
                return 0
            prev = n["bounds"] if n else None
            time.sleep(1.0)
        print(f"TIMEOUT: {needle!r} never settled")
        return 1

    if cmd == "tap-last":
        # Drawer roots stack top-to-bottom, so the last exact match is the row in
        # the drawer rather than the breadcrumb or a header with the same text.
        needle = args[0]
        hits = [
            n for n in nodes()
            if (n["desc"] if desc_only else n["text"] + "\n" + n["desc"]).strip() == needle
            or needle in (n["desc"] if desc_only else n["text"] + "\n" + n["desc"])
        ]
        if not hits:
            print(f"MISSING: {needle!r} not on screen")
            return 1
        n = max(hits, key=lambda n: n["y"])
        tap(n)
        print(f"tapped last {needle!r} at {n['x']},{n['y']}")
        return 0

    if cmd == "wait":
        needle = args[0]
        timeout = float(opt(args, "--timeout", "30"))
        deadline = time.time() + timeout
        while time.time() < deadline:
            if find(needle, desc_only):
                print(f"found {needle!r}")
                return 0
            time.sleep(1.5)
        print(f"TIMEOUT after {timeout:.0f}s waiting for {needle!r}")
        return 1

    if cmd in ("assert", "gone"):
        missing = [a for a in args if not find(a)]
        present = [a for a in args if find(a)]
        if cmd == "assert":
            for needle in missing:
                print(f"MISSING: {needle!r}")
            return 1 if missing else 0
        for needle in present:
            print(f"STILL PRESENT: {needle!r}")
        return 1 if present else 0

    print(f"unknown command {cmd!r}")
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
