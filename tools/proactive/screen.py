#!/usr/bin/env python3
"""Finds and taps a text on the screen of an emulator, as a person does, with no code in the app.

    screen.py SERIAL wait TEXT [SECONDS]    waits for the text
    screen.py SERIAL tap TEXT [SECONDS]     scrolls to the text if necessary, and taps it
    screen.py SERIAL texts                  prints each text of the screen

TEXT is the complete text or description of an element. "TEXT#2" is its second match.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as xml


def shell(serial, *command):
    return subprocess.run(["adb", "-s", serial, "shell", *command], capture_output=True, text=True, timeout=30).stdout


def nodes(serial):
    """The elements with a text, each with its bounds. An empty list: the screen moves now."""
    shell(serial, "rm -f /data/local/tmp/screen.xml; uiautomator dump /data/local/tmp/screen.xml")
    try:
        root = xml.fromstring(shell(serial, "cat", "/data/local/tmp/screen.xml"))
    except xml.ParseError:
        return []
    return [(text, [int(n) for n in re.findall(r"\d+", node.get("bounds"))])
            for node in root.iter("node") for text in {node.get("text"), node.get("content-desc")} if text]


def find(serial, wanted, seconds, scroll=False):
    text, _, number = wanted.partition("#")
    end = time.time() + seconds
    while time.time() < end:
        found = [bounds for name, bounds in nodes(serial) if name == text and bounds[3] > bounds[1]]
        if len(found) >= int(number or 1):
            return found[int(number or 1) - 1]
        if scroll:
            shell(serial, "input", "swipe", "540", "1600", "540", "1000", "300")
    sys.exit(f"The screen does not show: {wanted}\nIt shows: {[name for name, _ in nodes(serial)]}")


if __name__ == "__main__":
    if len(sys.argv) < 3 or sys.argv[2] not in ("wait", "tap", "texts"):
        sys.exit(__doc__)
    device, action, *rest = sys.argv[1:]
    if action == "texts":
        print("\n".join(name for name, _ in nodes(device)))
    else:
        left, top, right, bottom = find(device, rest[0], float(rest[1]) if len(rest) > 1 else 20, scroll=action == "tap")
        if action == "tap":
            shell(device, "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
