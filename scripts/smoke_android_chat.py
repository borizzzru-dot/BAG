#!/usr/bin/env python3
"""Debug-only emulator smoke test with synthetic chat state; never use a real device."""
from pathlib import Path
import json
import base64
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "app.bag.messenger"
OUT = Path("build/smoke")
OUT.mkdir(parents=True, exist_ok=True)

def adb(*args, data=None):
    return subprocess.check_output(["adb", "-e", *args], input=data, stderr=subprocess.STDOUT)

def shell(*args):
    return adb("shell", *args).decode("utf-8", errors="replace")

def capture(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))

def nodes():
    shell("uiautomator", "dump", "/sdcard/bag-smoke.xml")
    xml = adb("exec-out", "cat", "/sdcard/bag-smoke.xml")
    return ET.fromstring(xml).iter("node")

def find(label, timeout=25):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            fallback = None
            for node in nodes():
                values = [node.get("text", ""), node.get("content-desc", "")]
                if label in values or any(label in value.split("\n") for value in values):
                    return node
                if fallback is None and any(label in value for value in values):
                    fallback = node
            if fallback is not None:
                return fallback
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        time.sleep(0.8)
    raise AssertionError(f"UI did not show: {label}")

def tap(label):
    node = find(label)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def back():
    shell("input", "keyevent", "4")

def tap_tab(label, current):
    try:
        node = find(label, timeout=5)
    except AssertionError:
        # Move the horizontal attachment strip, not the vertically scrolling body.
        cur = find(current)
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", cur.attrib["bounds"]))
        y = (y1 + y2) // 2
        dimensions = re.findall(r"(\d+)x(\d+)", shell("wm", "size"))
        width = int(dimensions[-1][0])
        shell("input", "swipe", str(width * 9 // 10), str(y),
              str(width // 5), str(y), "300")
        node = find(label)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def main():
    # Hard gate: only run on an emulator; it must be a CI disposable emulator.
    if shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("Refusing to modify a non-emulator device")
    if len(sys.argv) != 2:
        raise SystemExit("Specify debug APK path")
    adb("install", "-r", sys.argv[1])
    shell("am", "force-stop", PACKAGE)
    shell("pm", "clear", PACKAGE)
    shell("run-as", PACKAGE, "mkdir", "-p", "files")
    now = int(time.time() * 1000)
    fake = {
        "profile": {"name": "Smoke User", "id": "smoke_user", "token": "local-only-not-a-secret"},
        "contacts": [{"id": "smoke_peer", "name": "Smoke Peer"}],
        "chats": [{"id": "smoke_peer", "t": now}],
        "messages": {"smoke_peer": [
            {"id": "test1", "me": False, "text": "Smoke incoming", "t": now-2000, "st": "DELIVERED"},
            {"id": "test2", "me": True, "text": "Smoke outgoing", "t": now, "st": "DELIVERED"}]},
        "settings": {"server": "wss://127.0.0.1:1", "pal": "garden",
                     "theme": "LIGHT", "ka": False, "au": False, "nm": False, "nc": False},
        "accountServer": "wss://127.0.0.1:1",
    }
    # Write via an explicit remote shell, and read the exact fixture back.
    # exec-in may return successfully without forwarding all stdin on some adb versions.
    payload = json.dumps(fake).encode()
    encoded = base64.b64encode(payload).decode("ascii")
    shell(f"run-as {PACKAGE} sh -c 'printf %s {encoded} | base64 -d > files/bag_state.json'")
    actual = adb("exec-out", "run-as", PACKAGE, "cat", "files/bag_state.json")
    assert json.loads(actual) == fake, "synthetic fixture was not persisted"
    shell("am", "force-stop", PACKAGE)
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", "--es", "chat", "smoke_peer")
    try:
        find("Smoke incoming")
        find("Smoke outgoing")
        capture("chat")
        tap("Прикрепить")
        find("Галерея")
        find("Файл")
        capture("attachments")
        tap("Файл")
        find("Внутреннее хранилище")
        capture("files")
        tap_tab("Геопозиция", "Файл")
        find("Моя геопозиция")
        capture("location")
        tap_tab("Статья", "Геопозиция")
        find("Заголовок")
        capture("article")
        tap_tab("Контакт", "Статья")
        find("Телефонная книга")
        capture("contacts")
        tap_tab("Музыка", "Контакт")
        find("Выбрать музыку")
        capture("music")
        back()
        find("Прикрепить")
        tap("Эмодзи")
        find("Стикеры")
        find("GIF")
        capture("emoji")
        tap("Стикеры")
        capture("stickers")
        back()
        # The real chat still works after dismissing both panels.
        find("Smoke outgoing")
        capture("chat-after-back")
        back()
        tap("Настройки")
        tap("Разрешения")
        find("Микрофон")
        find("Камера")
        capture("permissions")
    except Exception:
        capture("failure")
        (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "400"))
        raise
    print("OK: synthetic chat, attachments, emoji sheets, navigation and permissions screen.")
    shell("am", "force-stop", PACKAGE)

if __name__ == "__main__":
    main()
