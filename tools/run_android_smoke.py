"""Repeatable, fixture-only Android UI smoke tests (no third-party Python packages).

Prerequisites:
  1. Start tools/mobile_fixture_server.py on loopback port 18080.
  2. Build :androidApp:assembleFixture. This must produce package
     com.wcwdfu.cannect.fixture with API http://10.0.2.2:18080.
  3. Run:
     python tools/run_android_smoke.py --serial emulator-5554 --fixture-apk
       androidApp/build/outputs/apk/fixture/androidApp-fixture.apk

Only the dedicated fixture package is installed/reset. Production packages are
never installed, cleared, launched or used for writes. The script resets the
in-memory fixture server, drives actual UI, and uses its control API for faults.
OAuth callback values stay in memory and are redacted from diagnostics.
Default flows: market, guest, community, journal, settings_retry.
Use --flows market to run a small initial connectivity/UI check.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
import zlib

import android_ui

PACKAGE = "com.wcwdfu.cannect.fixture"
MARKER = "cannect-mobile-fixture-v1"
FLOWS = ("market", "guest", "community", "journal", "settings_retry")
ROOT = Path(__file__).resolve().parents[1]


class SmokeFailure(RuntimeError): pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl): raise SmokeFailure("Fixture control endpoint attempted a redirect; refusing.")


def apk_metadata(apk: Path, aapt: Path, api_origin: str) -> tuple[str, str]:
    result = subprocess.run([str(aapt), "dump", "badging", str(apk)], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=15)
    if result.returncode: raise SmokeFailure("aapt could not inspect the supplied fixture APK.")
    package = re.search(r"^package: name='([^']+)'", result.stdout, re.MULTILINE)
    activity = re.search(r"^launchable-activity: name='([^']+)'", result.stdout, re.MULTILINE)
    if not package or package.group(1) != PACKAGE: raise SmokeFailure("APK package must be com.wcwdfu.cannect.fixture; refusing any other app.")
    if not activity: raise SmokeFailure("Fixture APK has no launchable activity.")
    if "application-debuggable" not in result.stdout: raise SmokeFailure("The fixture APK must be debuggable.")
    with zipfile.ZipFile(apk) as archive:
        dex_files = [item for item in archive.infolist() if re.fullmatch(r"classes\d*\.dex", item.filename)]
        if not dex_files: raise SmokeFailure("The APK has no DEX files.")
        if not any(api_origin.encode() + b"\0" in archive.read(item) for item in dex_files):
            raise SmokeFailure("The exact local fixture API origin was not found in APK DEX strings; rebuild assembleFixture.")
    return package.group(1), activity.group(1)


def find_aapt(sdk: Path) -> Path:
    candidates = list((sdk / "build-tools").glob("*/aapt.exe")) + list((sdk / "build-tools").glob("*/aapt"))
    if not candidates: raise SmokeFailure("aapt was not found. Supply --aapt from Android SDK build-tools.")
    return sorted(candidates, key=lambda path: tuple(int(value) for value in re.findall(r"\d+", path.parent.name)))[-1]


def chart_png(path: Path) -> None:
    """Generate a small real PNG with deterministic candles, using only stdlib."""
    width, height = 640, 360
    rows = [bytearray([12, 25, 43] * width) for _ in range(height)]
    for index in range(35):
        x = 20 + index * 17
        center = 235 - index * 3 + int(35 * ((index % 7) - 3) / 3)
        rising = index % 3 != 0
        color = (42, 212, 168) if rising else (244, 90, 104)
        for y in range(max(10, center - 30), min(height - 10, center + 32)): rows[y][x * 3:x * 3 + 3] = bytes(color)
        for y in range(max(10, center - 12), min(height - 10, center + 16)):
            for dx in range(-5, 6): rows[y][(x + dx) * 3:(x + dx) * 3 + 3] = bytes(color)
    def chunk(kind, data): return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)
    pixels = b"".join(b"\0" + row for row in rows)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b""))


class Smoke:
    def __init__(self, args):
        self.args = args
        self.sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "AppData/Local/Android/Sdk"))
        self.adb_path = Path(args.adb) if args.adb else self.sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        self.aapt = Path(args.aapt) if args.aapt else find_aapt(self.sdk)
        self.apk = Path(args.fixture_apk).resolve()
        parsed = urllib.parse.urlsplit(args.fixture_url)
        if parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or parsed.username or parsed.password or parsed.path not in ("", "/") or parsed.query or parsed.fragment:
            raise SmokeFailure("--fixture-url must be an HTTP 127.0.0.1 origin, without credentials or a path.")
        if parsed.port != 18080: raise SmokeFailure("The dedicated fixture build uses port 18080; other ports are refused.")
        self.origin = "http://127.0.0.1:18080"
        self.api_origin = "http://10.0.2.2:18080"
        self.run_id = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
        self.output = Path(args.output).resolve() if args.output else ROOT / "androidApp/build/ui-smoke" / self.run_id
        self.output.mkdir(parents=True, exist_ok=True)
        self.opener = urllib.request.build_opener(NoRedirect)
        self.secrets = set()
        self.width, self.height = 1080, 2400
        self.last_nodes = []
        self.deadline = None
        self.connected = False
        self.installed = False
        self.authenticated = False
        self.rotation_settings = {}
        self.steps = []
        self.passed_flows = []
        self.sequence = 0
        self.activity = ""
        self.asset_name = "cannect-smoke-" + self.run_id + ".png"
        self.device_asset = "/sdcard/Pictures/CannectSmoke/" + self.asset_name
        self.current_flow = "preflight"
        self.current_action = "initializing"

    def trace(self, action):
        self.current_action = action
        line = datetime.now(timezone.utc).isoformat(timespec="seconds") + " " + self.current_flow + ": " + self.redact(action)
        print(line, flush=True)
        with (self.output / "steps.log").open("a", encoding="utf-8") as stream: stream.write(line + "\n")

    def redact(self, text):
        for value in sorted(self.secrets, key=len, reverse=True):
            if value: text = text.replace(value, "[REDACTED]")
        return re.sub(r"(?i)((?:code|state|code_verifier|codeVerifier|access_token|refresh_token|token|WEASEL_SESSION)=)[^&\s\"']+", r"\1[REDACTED]", text)

    def adb(self, *args, binary=False):
        if not re.fullmatch(r"emulator-\d+", self.args.serial): raise SmokeFailure("Only an explicitly named emulator-<port> serial is allowed.")
        values = [str(value) for value in args]
        if values and values[0] == "shell": values = ["shell", shlex.join(values[1:])]
        remaining = None if self.deadline is None else self.deadline - time.monotonic()
        if remaining is not None and remaining < 0.5: raise SmokeFailure("UI condition timed out during " + self.current_action)
        timeout = 15 if remaining is None else min(15, remaining)
        try:
            result = subprocess.run([str(self.adb_path), "-s", self.args.serial, *values], capture_output=True, timeout=timeout)
        except subprocess.TimeoutExpired as error: raise SmokeFailure("ADB operation timed out during " + self.current_action + " (" + str(round(timeout, 1)) + "s budget).") from error
        if result.returncode: raise SmokeFailure("ADB operation failed: " + self.redact(result.stderr.decode("utf-8", "replace"))[:500])
        return result.stdout if binary else result.stdout.decode("utf-8", "replace")

    def control(self, path="/__test__/state", payload=None):
        if not path.startswith("/__test__/"): raise SmokeFailure("Host HTTP access is restricted to fixture control endpoints.")
        body = None if payload is None else json.dumps(payload).encode()
        request = urllib.request.Request(self.origin + path, data=body, headers={"Content-Type": "application/json"}, method="GET" if payload is None else "POST")
        try:
            with self.opener.open(request, timeout=3) as response: value = json.load(response)
        except (urllib.error.URLError, TimeoutError) as error: raise SmokeFailure("Local fixture control endpoint is unavailable.") from error
        if not isinstance(value, dict): raise SmokeFailure("Invalid fixture control response.")
        if path == "/__test__/state" and value.get("fixture") != MARKER: raise SmokeFailure("Fixture marker missing or incompatible. Restart the current fixture server.")
        return value

    def wait(self, predicate, message, timeout=15):
        previous = self.deadline
        self.deadline = min(previous, time.monotonic() + timeout) if previous else time.monotonic() + timeout
        try:
            while time.monotonic() < self.deadline:
                value = predicate()
                if isinstance(value, ET.Element) or value: return value
                time.sleep(min(0.2, max(0, self.deadline - time.monotonic())))
            raise SmokeFailure(message)
        finally: self.deadline = previous

    def nodes(self):
        result = android_ui.nodes()
        bounds = [self.bounds(node) for node in result]
        if bounds:
            self.width = max(bound[2] for bound in bounds)
            self.height = max(bound[3] for bound in bounds)
        self.last_nodes = [node for node in result if self.bounds(node)[2] > self.bounds(node)[0] and self.bounds(node)[3] > self.bounds(node)[1]]
        return self.last_nodes

    @staticmethod
    def bounds(node): return tuple(map(int, re.findall(r"\d+", node.get("bounds", "[0,0][0,0]"))))

    @staticmethod
    def matches(node, text, contains=False):
        values = (node.get("text", ""), node.get("content-desc", ""))
        return any(text in value if contains else text == value for value in values)

    def visible(self, text, contains=False):
        matches = [node for node in self.nodes() if self.matches(node, text, contains)]
        return max(matches, key=lambda node: self.bounds(node)[1]) if matches else None

    def wait_text(self, text, contains=False):
        self.trace("wait for " + text)
        return self.wait(lambda: self.visible(text, contains), "Expected visible text did not appear: " + text)

    def tap(self, node):
        left, top, right, bottom = self.bounds(node)
        if node.get("enabled", "true") == "false": raise SmokeFailure("Attempted to tap a disabled UI target.")
        self.adb("shell", "input", "tap", (left + right) // 2, (top + bottom) // 2)

    def click(self, text, contains=False):
        node = self.wait_text(text, contains)
        self.trace("tap " + text)
        self.tap(node)

    def scroll(self, direction="down", y=None):
        if y is not None:
            self.adb("shell", "input", "swipe", int(self.width * .88), y, int(self.width * .12), y, 220)
        else:
            containers = [self.bounds(node) for node in self.last_nodes if node.get("scrollable") == "true"]
            left, top, right, bottom = max(containers, key=lambda item: item[3] - item[1]) if containers else (0, 0, self.width, self.height)
            # Use the scroll container's gutter; chart canvases consume center drags as panning.
            x = right - max(12, int((right - left) * .03))
            start, end = (.78, .30) if direction == "down" else (.30, .78)
            self.adb("shell", "input", "swipe", x, int(top + (bottom - top) * start), x, int(top + (bottom - top) * end), 220)

    def find_scroll(self, text, contains=False, max_swipes=7):
        self.trace("scroll to " + text)
        remaining = max_swipes
        def attempt():
            nonlocal remaining
            node = self.visible(text, contains)
            if node is not None: return node
            if remaining <= 0: raise SmokeFailure("Bounded scrolling could not find: " + text)
            self.scroll()
            remaining -= 1
            return None
        return self.wait(attempt, "Scrolling timed out: " + text)

    def click_scroll(self, text, contains=False):
        node = self.find_scroll(text, contains)
        self.trace("tap " + text)
        self.tap(node)

    def top(self):
        previous = None
        for _ in range(5):
            current = tuple(node.get("text") for node in self.nodes() if node.get("text"))
            if current == previous: return
            previous = current
            self.scroll("up")

    def horizontal_click(self, text, anchor):
        node = self.visible(text)
        if node is not None:
            self.tap(node)
            return
        bounds = self.bounds(self.wait_text(anchor))
        y = (bounds[1] + bounds[3]) // 2
        attempts = 0
        def seek():
            nonlocal attempts
            target = self.visible(text)
            if target is not None: return target
            if attempts >= 6: raise SmokeFailure("Horizontal controls did not expose: " + text)
            self.scroll(y=y)
            attempts += 1
            return None
        self.tap(self.wait(seek, "Horizontal scrolling timed out."))

    def hide_keyboard(self):
        def shown():
            state = self.adb("shell", "dumpsys", "input_method")
            current = re.search(r"^\s*mInputShown\s*=\s*(true|false)\s*$", state, re.MULTILINE)
            return current is not None and current.group(1) == "true"
        if shown():
            self.trace("dismiss keyboard and wait for IME to close")
            self.adb("shell", "input", "keyevent", "4")
            self.wait(lambda: not shown(), "Android keyboard did not close after BACK.", timeout=5)

    def fill_edit(self, index, text):
        if not re.fullmatch(r"[A-Za-z0-9 ._-]*", text): raise SmokeFailure("Smoke input must be safe fixture ASCII text.")
        fields = [node for node in self.nodes() if node.get("class") == "android.widget.EditText"]
        if index >= len(fields): raise SmokeFailure("Expected editable field was not visible.")
        self.tap(fields[index])
        def focused_field(): return next((node for node in self.nodes() if node.get("class") == "android.widget.EditText" and node.get("focused") == "true"), None)
        focused = self.wait(focused_field, "Tapped editor did not receive input focus.")
        existing = focused.get("text", "")
        if len(existing) > 256 or "\n" in existing: raise SmokeFailure("Smoke replacement expects a short single-line fixture value.")
        if existing:
            # ADB Ctrl+A can be consumed before Compose establishes selection; clear deterministic fixture text explicitly.
            self.adb("shell", "input", "keyevent", "123")
            self.adb("shell", "input", "keyevent", *(["67"] * len(existing)))
            self.wait(lambda: (field := focused_field()) is not None and field.get("text", "") == "", "Existing fixture editor value was not fully cleared.")
        if text: self.adb("shell", "input", "text", text.replace(" ", "%s"))
        self.wait(lambda: (field := focused_field()) is not None and field.get("text", "") == text, "Text entry did not exactly match the requested fixture value.")
        self.hide_keyboard()

    def snapshot(self, name):
        self.sequence += 1
        target = self.output / f"{self.sequence:02d}-{name}.png"
        target.write_bytes(self.adb("exec-out", "screencap", "-p", binary=True))
        self.steps.append({"flow": self.current_flow, "screenshot": target.name})

    def request_count(self, method, path):
        requests = self.control().get("requests", [])
        return sum(item.get("method") == method and re.fullmatch(path, item.get("path", "")) is not None for item in requests)

    def request_after(self, method, path, before):
        self.wait(lambda: self.request_count(method, path) > before, "Fixture did not receive the expected " + method + " request.")

    def require_connected(self):
        if not self.connected: raise SmokeFailure("No fixture application request sentinel has been verified; writes are forbidden.")

    def launch(self):
        if not self.installed: raise SmokeFailure("Refusing to launch an app before fixture APK verification.")
        self.adb("shell", "am", "start", "-W", "-n", PACKAGE + "/" + self.activity)

    def setup(self):
        if not self.apk.is_file(): raise SmokeFailure("--fixture-apk must name an existing APK.")
        if not self.adb_path.is_file(): raise SmokeFailure("ADB not found. Supply --adb.")
        _, self.activity = apk_metadata(self.apk, self.aapt, self.api_origin)
        if self.adb("shell", "getprop", "ro.kernel.qemu").strip() != "1": raise SmokeFailure("The selected device did not identify itself as an emulator.")
        self.control()
        self.control(payload={"reset": True})
        self.adb("install", "-r", self.apk)
        self.installed = True
        self.adb("shell", "run-as", PACKAGE, "pwd")
        self.adb("shell", "am", "force-stop", PACKAGE)
        if "Success" not in self.adb("shell", "pm", "clear", PACKAGE): raise SmokeFailure("Could not reset the fixture application.")
        self.adb("logcat", "-c")
        before = self.request_count("GET", "/api/v1/market/catalog")
        self.launch()
        self.request_after("GET", "/api/v1/market/catalog", before)
        if not self.request_count("GET", "/api/v1/auth/me"): raise SmokeFailure("Fixture session GET sentinel missing after a fresh launch.")
        self.connected = True
        self.ensure_english()
        self.snapshot("home-connected")
        for name in ("accelerometer_rotation", "user_rotation"): self.rotation_settings[name] = self.adb("shell", "settings", "get", "system", name).strip()

    def ensure_english(self):
        header = self.wait(lambda: next((node for node in self.nodes() if self.matches(node, "로그인") or self.matches(node, "Sign in")), None), "Fresh fixture app did not show its sign-in entry point.")
        if self.matches(header, "로그인"):
            self.click("로그인")
            self.click_scroll("English")
            self.wait_text("Your account")
            self.click("← Back")
        self.wait_text("Home")

    def tab(self, name):
        self.hide_keyboard()
        self.click(name)

    def market(self):
        self.tab("Markets")
        self.wait_text("Market charts")
        self.wait_text("BTC/USDT Perp")
        self.find_scroll("Price candles and volume", contains=True)
        self.top()
        self.click("BTCUSDT · BINANCE  ▾")
        self.wait_text("Find a market")
        self.click_scroll("ETHUSDT")
        self.wait_text("ETH/USDT Perp")
        self.find_scroll("Price candles and volume", contains=True)
        self.snapshot("market-selection")
        self.top()
        self.click("ETHUSDT · BINANCE  ▾")
        self.click_scroll("BTCUSDT")
        self.wait_text("BTC/USDT Perp")

    def seed_photo(self):
        path = self.output / self.asset_name
        chart_png(path)
        self.adb("shell", "mkdir", "-p", "/sdcard/Pictures/CannectSmoke")
        self.adb("push", path, self.device_asset)
        self.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + self.device_asset)
        self.wait(lambda: self.asset_name in self.adb("shell", "content", "query", "--uri", "content://media/external/images/media", "--projection", "_display_name", "--where", "_display_name='" + self.asset_name + "'"), "Generated PNG did not appear in MediaStore.")

    def choose_photo(self):
        self.click_scroll("Choose chart image")
        def thumbnail():
            nodes = self.nodes()
            direct = [node for node in nodes if self.asset_name in node.get("text", "") or self.asset_name in node.get("content-desc", "")]
            if direct: return direct[0]
            images = [node for node in nodes if "thumbnail" in node.get("resource-id", "") or "Photo taken" in node.get("content-desc", "") or "사진 촬영" in node.get("content-desc", "")]
            if not images:
                images = [node for node in nodes if node.get("class") == "android.widget.ImageView" and node.get("package") != PACKAGE
                          and self.bounds(node)[2] - self.bounds(node)[0] > 100 and self.bounds(node)[3] - self.bounds(node)[1] > 100]
            return images[0] if images else None
        self.tap(self.wait(thumbnail, "Android Photo Picker did not expose the seeded fixture photo."))
        selected = self.visible("Add")
        if selected is not None: self.tap(selected)
        # Android deliberately normalizes picked image names instead of exposing provider names.
        self.wait_text("Selected chart preview")
        self.wait_text("chart.png")
        self.wait_text("640 × 360", contains=True)

    def check_guest_result(self):
        self.find_scroll("Input chart · MAGMAUSDT · 1d")
        self.find_scroll("Pattern source · DB data with the last segment from the image")
        self.find_scroll("1 similar patterns")

    def guest(self):
        self.require_connected()
        self.seed_photo()
        self.tab("Search")
        self.wait_text("Pattern search")
        self.choose_photo()
        before = self.request_count("POST", "/api/v1/public/chart-search")
        self.click_scroll("Find similar patterns")
        self.request_after("POST", "/api/v1/public/chart-search", before)
        self.check_guest_result()
        self.snapshot("guest-search-result")
        self.click_scroll("View matched chart range")
        self.wait_text("Market charts")
        self.find_scroll("View recent data")
        self.snapshot("matched-market-range")
        # Returning through the Search tab is the app's explicit return route.
        self.tab("Search")
        self.check_guest_result()
        self.snapshot("guest-result-preserved")

    def login(self):
        if self.authenticated: return
        self.require_connected()
        self.click("Sign in")
        self.wait_text("Your account")
        before = self.request_count("POST", "/api/v1/auth/mobile/exchange")
        self.click("Continue with Google")
        def callback():
            value = self.control("/__test__/callback").get("url")
            if value: return value
            nodes = self.nodes()
            for label in ("Continue without an account", "Use without an account", "Accept & continue", "No thanks", "계정 없이 사용", "동의 및 계속", "아니요"):
                node = next((item for item in nodes if self.matches(item, label)), None)
                if node is not None:
                    self.tap(node)
                    break
            return None
        value = self.wait(callback, "The browser did not reach the local fixture OAuth provider.")
        parsed = urllib.parse.urlsplit(value)
        query = urllib.parse.parse_qs(parsed.query)
        if parsed.scheme != "com.wcwdfu.cannect" or parsed.netloc != "auth" or parsed.path != "/callback" or not query.get("code") or not query.get("state"):
            raise SmokeFailure("Fixture callback was not a valid Cannect login return URI.")
        self.secrets.update([value, *query["code"], *query["state"]])
        self.adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-c", "android.intent.category.BROWSABLE", "-d", value, "-p", PACKAGE)
        self.request_after("POST", "/api/v1/auth/mobile/exchange", before)
        self.wait(lambda: self.control().get("authenticated") is True, "PKCE exchange did not establish a fixture session.")
        self.wait_text("QA Trader")
        self.wait_text("Edit profile")
        self.authenticated = True
        self.snapshot("oauth-pkce-session")
        self.click("← Back")

    def rotate_draft(self, expected):
        self.adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        self.adb("shell", "settings", "put", "system", "user_rotation", "1")
        self.wait(lambda: (self.nodes() and self.width > self.height), "Emulator did not rotate to landscape.")
        self.find_scroll(expected, contains=True)
        self.snapshot("draft-landscape")
        self.adb("shell", "settings", "put", "system", "user_rotation", "0")
        self.wait(lambda: (self.nodes() and self.height > self.width), "Emulator did not return to portrait.")
        self.find_scroll(expected, contains=True)

    def community(self):
        self.login()
        self.tab("Community")
        self.wait_text("Read the market together")
        self.click("Write a post")
        self.wait_text("Share your thoughts")
        title = "Smoke post " + self.run_id
        body = "Fixture-only smoke body."
        self.fill_edit(0, title)
        self.fill_edit(1, body)
        self.rotate_draft(body)
        self.tab("Markets")
        self.wait_text("You have unsaved changes")
        self.click("Stay")
        self.find_scroll(body, contains=True)
        before = self.request_count("POST", "/api/v1/community/posts")
        self.click_scroll("Save post")
        self.request_after("POST", "/api/v1/community/posts", before)
        self.wait_text(title)
        self.snapshot("community-created")
        self.click_scroll("Add comment")
        self.fill_edit(0, "Fixture-only smoke comment.")
        before = self.request_count("POST", r"/api/v1/community/posts/\d+/comments")
        self.click("Save")
        self.request_after("POST", r"/api/v1/community/posts/\d+/comments", before)
        self.find_scroll("Fixture-only smoke comment.")
        self.top()
        before = self.request_count("PUT", r"/api/v1/community/posts/\d+/bookmark")
        self.click_scroll("Save")
        self.request_after("PUT", r"/api/v1/community/posts/\d+/bookmark", before)
        self.wait_text("Saved")
        self.snapshot("community-comment-bookmark")
        self.top()
        self.click("Back to posts")
        self.top()
        self.click_scroll("Market discussion fixture")
        self.click_scroll("Report")
        self.wait_text("Report content")
        self.click_scroll("Other")
        self.fill_edit(0, "Fixture-only moderation test.")
        before = self.request_count("POST", r"/api/v1/community/posts/\d+/reports")
        self.click("Send report")
        self.request_after("POST", r"/api/v1/community/posts/\d+/reports", before)
        self.wait_text("Report received")
        self.snapshot("community-report-receipt")
        self.click("Done")
        self.click_scroll("Block author")
        before = self.request_count("PUT", r"/api/v1/community/blocks/8")
        self.click("Block")
        self.request_after("PUT", r"/api/v1/community/blocks/8", before)
        self.wait_text("Read the market together")
        self.horizontal_click("Blocked users", "My posts")
        self.wait_text("QA Author")
        before = self.request_count("DELETE", r"/api/v1/community/blocks/8")
        self.click("Unblock")
        self.request_after("DELETE", r"/api/v1/community/blocks/8", before)
        self.wait_text("You have not blocked anyone.")
        self.snapshot("community-unblocked")
        self.click("Back to posts")

    def journal(self):
        self.login()
        self.tab("Journal")
        self.wait_text("Trading journal")
        self.click_scroll("Fixture memo")
        self.wait_text("Trade details") if self.visible("Trade details") is not None else self.wait_text("← Back to trades")
        self.find_scroll("Trade notes")
        memo = "Fixture memo edited " + self.run_id
        self.fill_edit(0, memo)
        self.tab("Home")
        self.wait_text("Leave trade details?")
        self.click("Stay")
        self.find_scroll(memo, contains=True)
        before = self.request_count("PATCH", r"/api/v1/trading-journal/episodes/301/memo")
        self.click_scroll("Save notes")
        self.request_after("PATCH", r"/api/v1/trading-journal/episodes/301/memo", before)
        self.wait_text("Notes saved.")
        self.snapshot("journal-memo-saved")
        self.top()
        self.click("← Back to trades")
        self.click_scroll(memo)
        self.find_scroll(memo, contains=True)
        self.snapshot("journal-memo-reloaded")
        self.top()
        self.click("← Back to trades")

    def settings_retry(self):
        self.top()
        self.click("QA Trade" if self.authenticated else "Sign in")
        self.wait_text("Your account")
        label = self.find_scroll("Dark mode")
        label_y = (self.bounds(label)[1] + self.bounds(label)[3]) // 2
        def theme_switches():
            # Compose exposes this toggle as a checkable View on current Android.
            return [node for node in self.nodes() if node.get("checkable") == "true" and self.bounds(node)[1] <= label_y <= self.bounds(node)[3]]
        switches = theme_switches()
        if len(switches) != 1: raise SmokeFailure("Expected exactly one checkable control beside Dark mode.")
        switch_bounds = self.bounds(switches[0])
        def labels_switch(node):
            left, top, right, bottom = self.bounds(node)
            return node.get("content-desc") == "Dark mode" and switch_bounds[0] <= left <= right <= switch_bounds[2] and switch_bounds[1] <= top <= bottom <= switch_bounds[3]
        if not any(labels_switch(node) for node in self.last_nodes): raise SmokeFailure("Dark mode toggle is missing its localized accessibility label on itself or within its bounds.")
        checked = switches[0].get("checked")
        self.tap(switches[0])
        self.wait(lambda: any(node.get("checked") != checked for node in theme_switches()), "Theme toggle did not change state.")
        self.snapshot("theme-toggled")
        self.click_scroll("한국어")
        self.top()
        self.wait_text("내 계정")
        self.click_scroll("English")
        self.top()
        self.wait_text("Your account")
        self.snapshot("language-restored")
        self.click("← Back")
        self.tab("Markets")
        self.wait_text("Market charts")
        self.find_scroll("Price candles and volume", contains=True)
        self.find_scroll("Refresh")
        # Inject a candle failure only after initial catalog/candles have loaded.
        self.control(payload={"error": True})
        before = self.request_count("GET", r"/api/v1/market/candles(?:/latest)?")
        self.click_scroll("Refresh")
        self.request_after("GET", r"/api/v1/market/candles(?:/latest)?", before)
        self.find_scroll("Retry chart")
        self.snapshot("server-503-visible")
        self.control(payload={"error": False})
        self.click("Retry chart")
        self.find_scroll("Price candles and volume", contains=True)
        self.top()
        self.wait_text("BTC/USDT Perp")
        self.snapshot("server-retry-recovered")

    def crash_log(self):
        value = self.adb("logcat", "-d", "-v", "threadtime", "AndroidRuntime:E", "*:S")
        redacted = self.redact(value)
        (self.output / "crash-logcat.txt").write_text(redacted, encoding="utf-8")
        return re.search(r"Process:\s*" + re.escape(PACKAGE) + r"(?:,|\s)", value) is not None

    def failure_artifacts(self):
        if not self.installed: return
        try:
            # Never screenshot the external OAuth browser or its address bar.
            self.launch()
            self.wait(lambda: any(node.get("package") == PACKAGE for node in self.nodes()), "Fixture app was not foregrounded for diagnostics.", timeout=8)
            self.snapshot("failure-" + self.current_flow)
            xml = ET.Element("hierarchy")
            for node in self.nodes(): xml.append(ET.Element("node", {key: self.redact(value) for key, value in node.attrib.items()}))
            (self.output / "failure-ui.xml").write_text(ET.tostring(xml, encoding="unicode"), encoding="utf-8")
        except Exception: pass
        try: self.crash_log()
        except Exception: pass

    def restore(self):
        if not self.installed: return
        try: self.control(payload={"error": False})
        except Exception: pass
        for name, value in self.rotation_settings.items():
            try:
                if value == "null": self.adb("shell", "settings", "delete", "system", name)
                else: self.adb("shell", "settings", "put", "system", name, value)
            except Exception: pass

    def run(self, flows):
        android_ui.SERIAL = self.args.serial
        android_ui.adb = self.adb
        status, failure = "passed", None
        try:
            self.setup()
            for flow in flows:
                self.current_flow = flow
                print("Running fixture UI flow: " + flow, flush=True)
                getattr(self, flow)()
                if self.crash_log(): raise SmokeFailure("The fixture app crashed; see redacted crash-logcat.txt.")
                self.passed_flows.append(flow)
                self.trace("flow passed")
        except Exception as error:
            status, failure = "failed", self.redact(self.current_action + ": " + str(error))
            self.failure_artifacts()
        finally:
            self.restore()
            summary = {"status": status, "fixture": MARKER, "package": PACKAGE, "serial": self.args.serial, "flows": flows, "passedFlows": self.passed_flows, "steps": self.steps, "failure": failure, "apkSha256": hashlib.sha256(self.apk.read_bytes()).hexdigest() if self.apk.is_file() else None}
            (self.output / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
        print("Fixture UI smoke " + status + ". Artifacts: " + str(self.output), flush=True)
        if failure: print(failure, file=sys.stderr)
        return 0 if status == "passed" else 1


def main():
    if hasattr(sys.stdout, "reconfigure"): sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"): sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", required=True, help="Explicit Android emulator serial, e.g. emulator-5554; physical devices are refused.")
    parser.add_argument("--fixture-apk", required=True, help="APK built by :androidApp:assembleFixture; the dedicated fixture package is required.")
    parser.add_argument("--fixture-url", default="http://127.0.0.1:18080", help="Loopback fixture server, fixed port 18080.")
    parser.add_argument("--flows", default=",".join(FLOWS), help="Comma-separated subset of " + ",".join(FLOWS))
    parser.add_argument("--output", help="Artifact directory; default androidApp/build/ui-smoke/<UTC timestamp>.")
    parser.add_argument("--adb", help="Override Android SDK adb executable.")
    parser.add_argument("--aapt", help="Override Android SDK aapt executable.")
    args = parser.parse_args()
    flows = [value.strip() for value in args.flows.split(",") if value.strip()]
    if not flows or any(value not in FLOWS for value in flows): parser.error("Unknown or empty --flows selection.")
    try: return Smoke(args).run(flows)
    except (SmokeFailure, OSError, ValueError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        print("Fixture smoke preflight refused: " + str(error), file=sys.stderr)
        return 2


if __name__ == "__main__": raise SystemExit(main())
