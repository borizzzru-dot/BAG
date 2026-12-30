#!/usr/bin/env python3
"""Exercise real app language selector, navigation, privacy and restart on disposable Android emulator."""
import base64
from contextlib import suppress
import json
import re
import sys
import time
from smoke_android_chat import PACKAGE, adb, shell, find, tap, back, scroll_find, nodes, bounds_for_tag, capture, OUT

def assert_exact(text):
    find(text)
    assert any(text in n.get("text", "").split("\n") for n in nodes()), f"Expected literal UI text: {text}"

def enter_settings():
    tap("Settings")
    scroll_find("Language")
    tap("Language")

def main():
    if shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("Refusing to modify non-emulator device")
    if len(sys.argv) != 2:
        raise SystemExit("Specify debug APK")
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
            {"id": "test1", "me": False, "text": "Сообщение", "t": now-2000, "st": "DELIVERED"},
            {"id": "test2", "me": True, "text": "Untranslated user text", "t": now, "st": "DELIVERED"}]},
        "settings": {"server": "wss://127.0.0.1:1", "pal": "garden", "theme": "LIGHT", "ka": False,
                     "au": False, "nm": False, "nc": False},
        "accountServer": "wss://127.0.0.1:1",
    }
    payload = base64.b64encode(json.dumps(fake).encode()).decode()
    shell(f"run-as {PACKAGE} sh -c 'printf %s {payload} | base64 -d > files/bag_state.json'")
    assert json.loads(adb("exec-out", "run-as", PACKAGE, "cat", "files/bag_state.json")) == fake
    # Match the six established smoke phases' known-good disposable emulator
    # startup: stop after writing the verified fixture and enter its actual chat.
    shell("am", "force-stop", PACKAGE)
    for permission in ("CAMERA", "RECORD_AUDIO", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        shell("pm", "grant", PACKAGE, "android.permission." + permission)
    adb("logcat", "-c")
    print(shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", "--es", "chat", "smoke_peer"), flush=True)
    try:
        find("Untranslated user text", timeout=35)
    except AssertionError:
        # Known emulator first-boot launcher ANR only; never suppress BAG ANRs.
        find("Pixel Launcher isn't responding", timeout=4)
        tap("Close app")
        find("Untranslated user text", timeout=35)
    find("Прикрепить")
    assert_exact("Сообщение")
    assert_exact("Untranslated user text")
    back()
    # Russian remains default for existing installations. Assert the actual
    # chat-list route and its seeded peer, not merely a successfully started activity.
    assert_exact("Чаты")
    find("Smoke Peer", timeout=35)
    tap("Настройки")
    scroll_find("Язык")
    tap("Язык")
    assert_exact("Язык приложения")
    tap("English")
    assert_exact("App language")
    capture("language-english")
    back()
    assert_exact("Settings")
    tap("Profile")
    assert_exact("Account")
    tap("Account")
    assert_exact("Server (advanced)")
    back()
    tap("Chats")
    tap("Smoke Peer")
    find("Attach")
    assert_exact("Сообщение")  # a literal Russian user message identical to a translated app label
    assert_exact("Untranslated user text")
    capture("language-english-chat")
    back()
    tap("Settings")
    scroll_find("About")
    tap("About")
    logo = bounds_for_tag("bag-about-logo")
    for _ in range(10):
        shell("input", "tap", str((logo[0]+logo[2])//2), str((logo[1]+logo[3])//2))
    scroll_find("Developer")
    assert_exact("Developer")
    tap("Developer")
    find("Developer password")
    assert not any(n.get("text") in ("Show key", "KLIPY API: key") for n in nodes()), "Hidden section bypassed authentication"
    capture("language-english-developer")
    # Full process death, not just recomposition: read back app-created preference, relaunch.
    shell("am", "force-stop", PACKAGE)
    prefs = adb("exec-out", "run-as", PACKAGE, "cat", "shared_prefs/bag_interface.xml").decode()
    assert re.search(r'<string name="language">en</string>', prefs), prefs
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    assert_exact("Chats")
    enter_settings()
    assert_exact("App language")
    tap("Русский")
    assert_exact("Язык приложения")
    back()
    assert_exact("Настройки")
    shell("am", "force-stop", PACKAGE)
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
    assert_exact("Чаты")
    tap("Smoke Peer")
    assert_exact("Untranslated user text")
    capture("language-russian-after-restart")
    print("OK: Russian and English app UI, Account/Developer, untranslated chat texts and persistence after process death")
    shell("am", "force-stop", PACKAGE)

if __name__ == "__main__":
    try:
        main()
    except Exception:
        # Preserve the actual failed viewport for diagnosis, including failures
        # before the first successful screen capture.
        with suppress(Exception):
            capture("language-failure")
        with suppress(Exception):
            shell("uiautomator", "dump", "/sdcard/bag-smoke-language.xml")
            (OUT / "language-failure-ui.xml").write_bytes(adb("exec-out", "cat", "/sdcard/bag-smoke-language.xml"))
        with suppress(Exception):
            (OUT / "language-failure-activity.txt").write_text(shell("dumpsys", "activity", "activities"), encoding="utf-8")
        raise
