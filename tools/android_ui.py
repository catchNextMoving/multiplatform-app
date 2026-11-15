"""Small adb UI smoke-test helper; operates only the explicitly selected emulator."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ADB = Path(os.environ.get("ANDROID_HOME", Path.home() / "AppData/Local/Android/Sdk")) / "platform-tools/adb.exe"
SERIAL = os.environ.get("CANNECT_TEST_SERIAL", "emulator-5554")


def adb(*args, binary=False):
    return subprocess.check_output([str(ADB), "-s", SERIAL, *map(str, args)], text=not binary, encoding=None if binary else "utf-8", errors=None if binary else "replace")


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/cannect-ui.xml")
    return list(ET.fromstring(adb("shell", "cat", "/sdcard/cannect-ui.xml")).iter("node"))


def click(text, contains=False):
    candidates = [node for node in nodes() if (text in node.get("text", "") if contains else text == node.get("text", "")) or text == node.get("content-desc", "")]
    if not candidates: raise AssertionError(f"Visible UI target missing: {text}")
    bounds = list(map(int, re.findall(r"\d+", candidates[-1].get("bounds"))))
    adb("shell", "input", "tap", (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2)


def snapshot(name):
    target = Path("androidApp/build/ui-smoke")
    target.mkdir(parents=True, exist_ok=True)
    (target / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["texts", "click", "contains", "type", "back", "scroll", "shot", "edit"])
    parser.add_argument("value", nargs="?", default="")
    args = parser.parse_args()
    if args.action == "texts":
        for node in nodes():
            if node.get("text") or node.get("content-desc"): print(node.get("text") or node.get("content-desc"))
    elif args.action in {"click", "contains"}: click(args.value, args.action == "contains")
    elif args.action == "type": adb("shell", "input", "text", args.value.replace(" ", "%s"))
    elif args.action == "edit":
        edits = [node for node in nodes() if node.get("class") == "android.widget.EditText"]
        index = int(args.value or "0")
        bounds = list(map(int, re.findall(r"\d+", edits[index].get("bounds"))))
        adb("shell", "input", "tap", (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2)
    elif args.action == "back": adb("shell", "input", "keyevent", "4")
    elif args.action == "scroll": adb("shell", "input", "swipe", "540", "1850", "540", "600", "350")
    elif args.action == "shot": snapshot(args.value)
