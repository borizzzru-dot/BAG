#!/usr/bin/env python3
"""Debug-only emulator smoke test with synthetic chat state; never use a real device."""
from pathlib import Path
import json
import io
import wave
import base64
import re
import subprocess
import struct
import zlib
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "app.bag.messenger"
OUT = Path("build/smoke")
OUT.mkdir(parents=True, exist_ok=True)

# Synthetic 60s 120x160 H.264 baseline MP4. Never contains user media.
SMOKE_CHAT_VIDEO = base64.b64decode("AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAAIZnJlZQAAEtZtZGF0AAACbwYF//9r3EXpvebZSLeWLNgg2SPu73gyNjQgLSBjb3JlIDE2NCByMzEwOCAzMWUxOWY5IC0gSC4yNjQvTVBFRy00IEFWQyBjb2RlYyAtIENvcHlsZWZ0IDIwMDMtMjAyMyAtIGh0dHA6Ly93d3cudmlkZW9sYW4ub3JnL3gyNjQuaHRtbCAtIG9wdGlvbnM6IGNhYmFjPTAgcmVmPTMgZGVibG9jaz0xOjA6MCBhbmFseXNlPTB4MToweDExMSBtZT1oZXggc3VibWU9NyBwc3k9MSBwc3lfcmQ9MS4wMDowLjAwIG1peGVkX3JlZj0xIG1lX3JhbmdlPTE2IGNocm9tYV9tZT0xIHRyZWxsaXM9MSA4eDhkY3Q9MCBjcW09MCBkZWFkem9uZT0yMSwxMSBmYXN0X3Bza2lwPTEgY2hyb21hX3FwX29mZnNldD0tMiB0aHJlYWRzPTUgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAgYmZyYW1lcz0wIHdlaWdodHA9MCBrZXlpbnQ9MjUga2V5aW50X21pbj0yIHNjZW5lY3V0PTQwIGludHJhX3JlZnJlc2g9MCByY19sb29rYWhlYWQ9MjUgcmM9Y3JmIG1idHJlZT0xIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTE6MS4wMACAAAAAUWWIhAR8RigADEjHAAFtaOAAIfMnJycnJycnXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXgAAAAAdBmjgI+BRgAAAAB0GaVAI+BRgAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAAAHQZsgEfAowAAAAAdBm0AR8CjAAAAAB0GbYBHwKMAAAAAHQZuAEfAowAAAAAdBm6AR8CjAAAAAB0GbwBHwKMAAAAAHQZvgEfAowAAAAAdBmgAR8CjAAAAAB0GaIBHwKMAAAAAHQZpAEfAowAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAFFliIIBTxGKAAOJscAAaAo4AAi7ycnJycnJyddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddeAAAAAHQZo4CPgUYAAAAAdBmlQCPgUYAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAB0GbIBHwKMAAAAAHQZtAEfAowAAAAAdBm2AR8CjAAAAAB0GbgBHwKMAAAAAHQZugEfAowAAAAAdBm8AR8CjAAAAAB0Gb4BHwKMAAAAAHQZoAEfAowAAAAAdBmiAR8CjAAAAAB0GaQBHwKMAAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAABRZYiEBTxGKAAOJscAAaAo4AAi7ycnJycnJyddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddeAAAAAB0GaOAj4FGAAAAAHQZpUAj4FGAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAAdBmyAR8CjAAAAAB0GbQBHwKMAAAAAHQZtgEfAowAAAAAdBm4AR8CjAAAAAB0GboBHwKMAAAAAHQZvAEfAowAAAAAdBm+AR8CjAAAAAB0GaABHwKMAAAAAHQZogEfAowAAAAAdBmkAR8CjAAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAUWWIggFPEYoAA4mxwABoCjgACLvJycnJycnJ1111111111111111111111111111111111111111111111111111111111111111111111114AAAAAdBmjgI+BRgAAAAB0GaVAI+BRgAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAAAHQZsgEfAowAAAAAdBm0AR8CjAAAAAB0GbYBHwKMAAAAAHQZuAEfAowAAAAAdBm6AR8CjAAAAAB0GbwBHwKMAAAAAHQZvgEfAowAAAAAdBmgAR8CjAAAAAB0GaIBHwKMAAAAAHQZpAEfAowAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAFFliIQFPEYoAA4mxwABoCjgACLvJycnJycnJ1111111111111111111111111111111111111111111111111111111111111111111111114AAAAAHQZo4CPgUYAAAAAdBmlQCPgUYAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAB0GbIBHwKMAAAAAHQZtAEfAowAAAAAdBm2AR8CjAAAAAB0GbgBHwKMAAAAAHQZugEfAowAAAAAdBm8AR8CjAAAAAB0Gb4BHwKMAAAAAHQZoAEfAowAAAAAdBmiAR8CjAAAAAB0GaQBHwKMAAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAABRZYiCAU8RigADibHAAGgKOAAIu8nJycnJycnXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXgAAAAB0GaOAj4FGAAAAAHQZpUAj4FGAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAAdBmyAR8CjAAAAAB0GbQBHwKMAAAAAHQZtgEfAowAAAAAdBm4AR8CjAAAAAB0GboBHwKMAAAAAHQZvAEfAowAAAAAdBm+AR8CjAAAAAB0GaABHwKMAAAAAHQZogEfAowAAAAAdBmkAR8CjAAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAUWWIhAU8RigADibHAAGgKOAAIu8nJycnJycnXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXgAAAAAdBmjgI+BRgAAAAB0GaVAI+BRgAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAAAHQZsgEfAowAAAAAdBm0AR8CjAAAAAB0GbYBHwKMAAAAAHQZuAEfAowAAAAAdBm6AR8CjAAAAAB0GbwBHwKMAAAAAHQZvgEfAowAAAAAdBmgAR8CjAAAAAB0GaIBHwKMAAAAAHQZpAEfAowAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAFFliIIBTxGKAAOJscAAaAo4AAi7ycnJycnJyddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddeAAAAAHQZo4CPgUYAAAAAdBmlQCPgUYAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAB0GbIBHwKMAAAAAHQZtAEfAowAAAAAdBm2AR8CjAAAAAB0GbgBHwKMAAAAAHQZugEfAowAAAAAdBm8AR8CjAAAAAB0Gb4BHwKMAAAAAHQZoAEfAowAAAAAdBmiAR8CjAAAAAB0GaQBHwKMAAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAABRZYiEBTxGKAAOJscAAaAo4AAi7ycnJycnJyddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddeAAAAAB0GaOAj4FGAAAAAHQZpUAj4FGAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAAdBmyAR8CjAAAAAB0GbQBHwKMAAAAAHQZtgEfAowAAAAAdBm4AR8CjAAAAAB0GboBHwKMAAAAAHQZvAEfAowAAAAAdBm+AR8CjAAAAAB0GaABHwKMAAAAAHQZogEfAowAAAAAdBmkAR8CjAAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAUWWIggFPEYoAA4mxwABoCjgACLvJycnJycnJ1111111111111111111111111111111111111111111111111111111111111111111111114AAAAAdBmjgI+BRgAAAAB0GaVAI+BRgAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAAAHQZsgEfAowAAAAAdBm0AR8CjAAAAAB0GbYBHwKMAAAAAHQZuAEfAowAAAAAdBm6AR8CjAAAAAB0GbwBHwKMAAAAAHQZvgEfAowAAAAAdBmgAR8CjAAAAAB0GaIBHwKMAAAAAHQZpAEfAowAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAFFliIQFPEYoAA4mxwABoCjgACLvJycnJycnJ1111111111111111111111111111111111111111111111111111111111111111111111114AAAAAHQZo4CPgUYAAAAAdBmlQCPgUYAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEfAowAAAAAdBmwAR8CjAAAAAB0GbIBHwKMAAAAAHQZtAEfAowAAAAAdBm2AR8CjAAAAAB0GbgBHwKMAAAAAHQZugEfAowAAAAAdBm8AR8CjAAAAAB0Gb4BHwKMAAAAAHQZoAEfAowAAAAAdBmiAR8CjAAAAAB0GaQBHwKMAAAAAHQZpgEfAowAAAAAdBmoAR8CjAAAAAB0GaoBHwKMAAAAAHQZrAEfAowAAAAAdBmuAR8CjAAAAAB0GbABHwKMAAAABRZYiCAU8RigADibHAAGgKOAAIu8nJycnJycnXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXgAAAAB0GaOAj4FGAAAAAHQZpUAj4FGAAAAAdBmmAR8CjAAAAAB0GagBHwKMAAAAAHQZqgEfAowAAAAAdBmsAR8CjAAAAAB0Ga4BHwKMAAAAAHQZsAEfAowAAAAAdBmyAR8CjAAAAAB0GbQBHwKMAAAAAHQZtgEfAowAAAAAdBm4AR8CjAAAAAB0GboBHwKMAAAAAHQZvAEfAowAAAAAdBm+AR8CjAAAAAB0GaABHwKMAAAAAHQZogEfAowAAAAAdBmkAR8CjAAAAAB0GaYBHwKMAAAAAHQZqAEfAowAAAAAdBmqAR8CjAAAAAB0GawBHwKMAAAAAHQZrgEPAowAAAAAZBmwA/wKMAAAgAbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAA6mAAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAByt0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAA6mAAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAHgAAACgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAOpgAAAAAAABAAAAAAajbWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAAAoAAAJYABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAAGTm1pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAABg5zdGJsAAAAunN0c2QAAAAAAAAAAQAAAKphdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAHgAoABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGlieDI2NAAAAAAAAAAAAAAAGP//AAAAMGF2Y0MBQsAK/+EAGGdCwArZAgV5fARAAAADAEAAAAMCg8SJkgEABWjLg8sgAAAAEHBhc3AAAAABAAAAAQAAABRidHJ0AAAAAAAAAoEAAAAAAAAAGHN0dHMAAAAAAAAAAQAAASwAAAgAAAAAQHN0c3MAAAAAAAAADAAAAAEAAAAaAAAAMwAAAEwAAABlAAAAfgAAAJcAAACwAAAAyQAAAOIAAAD7AAABFAAAABxzdHNjAAAAAAAAAAEAAAABAAABLAAAAAEAAATEc3RzegAAAAAAAAAAAAABLAAAAsgAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAABVAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAAVQAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAFUAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAABVAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAAVQAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAFUAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAABVAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAAVQAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAFUAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAABVAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAAVQAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACwAAAAsAAAALAAAACgAAABRzdGNvAAAAAAAAAAEAAAAwAAAAYXVkdGEAAABZbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAsaWxzdAAAACSpdG9vAAAAHGRhdGEAAAABAAAAAExhdmY2MS43LjEwMw==")

def adb(*args, data=None):
    return subprocess.check_output(["adb", "-e", *args], input=data, stderr=subprocess.STDOUT)

def shell(*args):
    return adb("shell", *args).decode("utf-8", errors="replace")

def capture(name):
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))

def assert_live_camera():
    """Check central preview pixels on the fixed portrait Pixel 7 smoke device."""
    # Do not keep dumping accessibility while the 15-second recording is running.
    raw = adb("exec-out", "screencap")
    w, h, fmt = struct.unpack_from("<III", raw)
    if fmt not in (1, 2):
        raise AssertionError(f"Unexpected screencap pixel format: {fmt}")
    offset = len(raw) - w * h * 4
    samples = []
    for i in (40, 45, 50, 55, 60):
        x = w * i // 100
        for j in (40, 45, 50, 55):
            y = h * j // 100
            samples.append(raw[offset + (y*w+x)*4:offset + (y*w+x)*4+3])
    assert any(max(pixel) > 35 for pixel in samples if len(pixel) == 3), "Locked camera preview remains black"

def assert_glass_corner_mask(label):
    """A rounded tile must not shade the square corners beyond its own outline."""
    x1, y1, x2, y2 = bounds(label)
    raw = adb("exec-out", "screencap")
    w, h, fmt = struct.unpack_from("<III", raw)
    assert fmt in (1, 2)
    offset = len(raw) - w*h*4
    def pixel(x,y):
        x=min(w-1,max(0,x)); y=min(h-1,max(0,y))
        return raw[offset+(y*w+x)*4:offset+(y*w+x)*4+3]
    d=max(2,min(x2-x1,y2-y1)//40)
    delta=[]
    for x,y,sx,sy in [(x1,y1,1,1),(x2-1,y1,-1,1),(x1,y2-1,1,-1),(x2-1,y2-1,-1,-1)]:
        inside=pixel(x+sx*d,y+sy*d)
        outside=pixel(x-sx*d,y-sy*d)
        delta.append(max(abs(a-b) for a,b in zip(inside,outside)))
    print(f"Glass corner mask {label}: {delta}",flush=True)
    # One curved highlight in the backdrop may cross one sample. Three measured
    # corners must still match their immediate exterior background.
    assert sum(v<=24 for v in delta)>=3, f"Rectangular glass corner shadow: {label}, {delta}"

def locked_controls(timeout=7):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        visible = list(nodes())
        labels = {v for n in visible for v in (n.get("text"), n.get("content-desc")) if v}
        if any("Запись закреплена" in v for v in labels) and any("Готово" in v for v in labels):
            for n in visible:
                if "Отменить" in (n.get("text"), n.get("content-desc")):
                    return tuple(map(int, re.findall(r"\d+", n.attrib["bounds"])))
        time.sleep(.2)
    raise AssertionError("Locked recording controls did not appear")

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

def bounds(label):
    return tuple(map(int, re.findall(r"\d+", find(label).attrib["bounds"])))

def tap(label):
    x1, y1, x2, y2 = bounds(label)
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

def tap_camera_control(tokens, timeout=18):
    """Find the AOSP camera control by resource-id or accessibility label."""
    deadline = time.monotonic()+timeout
    while time.monotonic() < deadline:
        try:
            for n in nodes():
                labels = [n.get("resource-id","").rsplit("/",1)[-1].lower(),
                          n.get("content-desc","").lower(), n.get("text","").lower()]
                if any(token in label for token in tokens for label in labels) and n.get("enabled") != "false":
                    x1,y1,x2,y2=map(int,re.findall(r"\d+",n.attrib["bounds"]))
                    if x2 > x1 and y2 > y1:
                        shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))
                        return
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        time.sleep(.5)
    raise AssertionError(f"Native camera control missing: {tokens}")


def capture_camera_into_preview():
    tap("Прикрепить")
    tap("Сделать фото")
    tap_camera_control(("shutter_button", "capture_button", "take photo", "take picture", "shutter"))
    try:
        find("Предпросмотр", timeout=4)
    except AssertionError:
        tap_camera_control(("done_button", "review_done", "confirm_button", "use photo", "done", "ok"))
        find("Предпросмотр", timeout=30)
    find("Отправить медиа")


def hold(label, ms):
    x1, y1, x2, y2 = bounds(label)
    x, y = str((x1 + x2) // 2), str((y1 + y2) // 2)
    shell("input", "swipe", x, y, x, y, str(ms))

def back():
    shell("input", "keyevent", "4")

def lock_recording(label):
    x1, y1, x2, y2 = bounds(label)
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    # Slow upward swipe starts as a hold (250ms), then crosses the lock threshold.
    shell("input", "swipe", str(x), str(y), str(x), str(max(60, y-300)), "3500")

def find_tab(label, timeout=8):
    """Tab captions are content descriptions; never confuse them with sheet headings."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            matches = []
            for n in nodes():
                if n.get("content-desc") != label:
                    continue
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.attrib["bounds"]))
                if x2-x1 >= 24 and y2-y1 >= 24:
                    matches.append((y2, n))
            if matches:
                return max(matches, key=lambda row: row[0])[1]
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        time.sleep(.4)
    raise AssertionError(f"Bottom dock tab not visible: {label}")

def media_tab_content_visible(label, dock_top, visible):
    # Android UIAutomator may export selected=false on every Compose tab even
    # when the tab has switched (including clickable=false on real buttons).
    # Confirm the exact heading AND a pane-specific element above the dock.
    markers = {
        "GIF": {"Search KLIPY", "Выбрать GIF на устройстве"},
        "Стикеры": {"С улыбкой"},
        "Эмодзи": {"Поиск категории или эмодзи"},
    }[label]
    heading = False
    pane = False
    for n in visible:
        x1,y1,x2,y2 = map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]")))
        if y2 > dock_top or y2 <= y1 or x2 <= x1:
            continue
        if n.get("text") == label:
            heading = True
        if n.get("text") in markers or n.get("content-desc") in markers:
            pane = True
    return heading and pane

def tap_media_tab(label):
    """Tap the actual bottom dock and verify a real content transition."""
    for attempt in range(3):
        node = find_tab(label, timeout=12)
        x1,y1,x2,y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
        try:
            if media_tab_content_visible(label,y1,nodes()):
                return
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            try:
                if media_tab_content_visible(label,y1,nodes()):
                    return
            except (subprocess.CalledProcessError, ET.ParseError):
                pass
            time.sleep(.25)
    raise AssertionError(f"Media dock content did not appear: {label}")

def tap_tab(label, current):
    order=["Галерея","Файл","Геопозиция","Статья","Опрос","Событие","Контакт","Музыка","Задачи"]
    forward=order.index(label)>=order.index(current) if label in order and current in order else True
    for attempt in range(5):
        try:
            node = find_tab(label, timeout=3)
            break
        except AssertionError:
            visible = []
            for n in nodes():
                if any(n.get("text")==v or n.get("content-desc")==v for v in order):
                    bs=tuple(map(int,re.findall(r"\d+",n.attrib["bounds"])))
                    if bs[2]-bs[0]>=24 and bs[3]-bs[1]>=24: visible.append(bs)
            assert visible, "No visible dock tabs"
            y=min(max(b[1] for b in visible)+25,max(b[3] for b in visible)-15)
            width=int(re.findall(r"(\d+)x(\d+)",shell("wm","size"))[-1][0])
            start,end= (width*9//10,width//5) if forward else (width//10,width*4//5)
            shell("input","swipe",str(start),str(y),str(end),str(y),"350")
    else: raise AssertionError(f"Cannot scroll to dock tab: {label}")
    x1,y1,x2,y2=map(int,re.findall(r"\d+",node.attrib["bounds"]))
    shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))

def raw_frame():
    raw = adb("exec-out", "screencap")
    w, h, fmt = struct.unpack_from("<III", raw)
    assert fmt in (1, 2), f"Unexpected screencap format {fmt}"
    return raw, w, h, len(raw) - w*h*4

def frame_pixel(frame, x, y):
    raw,w,h,offset = frame
    x=min(w-1,max(0,x)); y=min(h-1,max(0,y))
    pos=offset+(y*w+x)*4
    return raw[pos:pos+3]

def composer_band_delta(baseline, actual, composer):
    """Compare the old input capsule's pixel band with the same empty Chats list.
    Accessibility alone cannot catch a translucent, non-interactive ghost layer."""
    _,w,h,_ = baseline
    assert actual[1:3] == baseline[1:3], "Screen geometry changed during Back"
    top = max(h//2, composer[1] - h//120)
    bottom = min(h-h//60, composer[3] + h//120)
    assert bottom > top, f"Invalid sampled composer band: {composer}"
    deltas = [
        max(abs(a-b) for a,b in zip(frame_pixel(baseline,x,y),frame_pixel(actual,x,y)))
        for x in range(w//20,w*19//20,max(2,w//60))
        for y in range(top,bottom,max(2,(bottom-top)//18))
    ]
    return sum(deltas)/max(1,len(deltas)), sum(d>24 for d in deltas)/max(1,len(deltas))

def assert_chat_return_clean(baseline, composer, close, tag, ime_was_open=False):
    # Take the first visual sample before uiautomator waits for idle; a 700ms
    # crossfade can disappear by the time a normal UI dump returns.
    close()
    time.sleep(.25)
    early=raw_frame()
    capture(tag+"-back-early")
    early_mean,early_bad=composer_band_delta(baseline,early,composer)
    if not ime_was_open:
        assert early_mean <= 12 and early_bad <= .15, f"Composer ghost during Back ({tag}): mean={early_mean:.1f}, changed={early_bad:.3f}"
    # With the IME open, its independent OS exit animation may still occupy
    # the lower band in the first frame. Check visual cleanup after it settles.
    find_tab("Чаты")
    find("Smoke Peer")
    time.sleep(.35)
    visible=list(nodes())
    for node in visible:
        desc=node.get("content-desc","")
        label=node.get("text","")
        assert desc not in ("Прикрепить","Эмодзи","Отправить") and label!="Сообщение", f"Composer still composed off-route: {desc or label}"
        assert not desc.startswith(("Голосовое сообщение: нажать","Видеокружок: нажать")), f"Record button leaked off-route: {desc}"
    assert not re.search(r"mInputShown\s*=\s*true",shell("dumpsys","input_method")), "Keyboard remained open outside chat"
    settled=raw_frame()
    mean,bad=composer_band_delta(baseline,settled,composer)
    print(f"{tag}: Back pixels early={early_mean:.2f}/{early_bad:.3f}, settled={mean:.2f}/{bad:.3f}",flush=True)
    assert mean<=5 and bad<=.035, f"Stale composer pixels after Back ({tag}): mean={mean:.1f}, changed={bad:.3f}"
    capture(tag+"-back-settled")

def scroll_find(label, forward=True, *, gutter=False, max_swipes=5):
    _,w,h,_=raw_frame()
    # Glass settings include full-width horizontal sliders and a HEX editor.
    # Swipe in their outer gutter, rather than dragging a control inadvertently.
    x=max(8,w//20) if gutter else w//2
    low,high=h*3//4,h//3
    for step in range(max_swipes+1):
        try:
            return find(label, timeout=3)
        except AssertionError:
            if step==max_swipes:
                break
            y1,y2=(low,high) if forward else (high,low)
            shell("input","swipe",str(x),str(y1),str(x),str(y2),"500" if gutter else "350")
    try:
        visible = [n.get("text") or n.get("content-desc") for n in nodes()]
    except (subprocess.CalledProcessError, ET.ParseError):
        visible=[]
    print(f"Unable to scroll to {label}; last viewport labels: {visible[:70]}",flush=True)
    raise AssertionError(f"Unable to scroll to {label}")

def texture_scroll_find(label):
    return scroll_find(label, gutter=True, max_swipes=12)

def settled_attachment_handle(label, screen_h, expanded=False):
    # The anchor label changes immediately, before the 225ms size animation
    # finishes. Swipe at the real handle once its actual position is stable.
    # Do not retry gestures or substitute a click: this verifies the drag.
    prev = None
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        try:
            current = tuple(map(int, re.findall(r"\d+",find(label, timeout=3).attrib["bounds"])))
        except AssertionError:
            prev = None
            continue
        cy = (current[1]+current[3])//2
        in_anchor = cy < screen_h*.16 if expanded else .35*screen_h <= cy <= .52*screen_h
        if in_anchor and prev is not None and all(abs(a-b)<=3 for a,b in zip(prev,current)):
            density=int(re.findall(r"\d+", shell("wm", "density"))[-1])/160.0
            assert current[3]-current[1] >= 48*density-2, f"Attachment handle touch target too short: {current}"
            return current
        prev = current if in_anchor else None
        time.sleep(.25)
    raise AssertionError(f"Attachment handle {label} did not settle at its expected anchor: {prev}")

def assert_sheet_positions():
    _,w,h,_=raw_frame()
    h0=settled_attachment_handle("Развернуть панель до 100%",h)
    cy=(h0[1]+h0[3])//2
    x=(h0[0]+h0[2])//2
    print(f"Attachment expand gesture start: {h0}",flush=True)
    shell("input","swipe",str(x),str(cy),str(x),str(max(10,h//15)),"400")
    h1=settled_attachment_handle("Свернуть панель до 60%",h,expanded=True)
    cy1=(h1[1]+h1[3])//2
    x1=(h1[0]+h1[2])//2
    capture("attachments-full")
    print(f"Attachment collapse gesture start: {h1}",flush=True)
    shell("input","swipe",str(x1),str(cy1),str(x1),str(h//2),"400")
    h2=settled_attachment_handle("Развернуть панель до 100%",h)
    assert abs(h2[1]-h0[1])<h*.04, f"Sheet returned to wrong anchor: {h0},{h2}"
    capture("attachments-60")

def assert_file_sheet_stable():
    # Swipe in the File tab's scrollable body, not the dedicated dismiss handle.
    # A real reported regression repeatedly bounced after releasing the finger.
    x1,y1,x2,y2 = bounds("Внутреннее хранилище")
    tab = find_tab("Файл")
    dock = tuple(map(int,re.findall(r"\d+",tab.attrib["bounds"])))
    raw,w,h,_ = raw_frame()
    x = w//2
    start = min(dock[1]-35, y2+max(90,h//10))
    end = max(y1-35,start-h//4)
    assert end < start, "No scroll area for the file-picker gesture"
    shell("input","swipe",str(x),str(start),str(x),str(end),"350")
    time.sleep(1.2)
    first = raw_frame()
    time.sleep(0.6)
    second = raw_frame()
    # Ignore status bar, navigation bar and transient touch highlight; the sheet
    # must stop moving once the finger has been released.
    deltas = []
    for xp in range(12, 91, 8):
        for yp in range(40, 86, 4):
            a=frame_pixel(first,w*xp//100,h*yp//100)
            b=frame_pixel(second,w*xp//100,h*yp//100)
            deltas.append(max(abs(c-d) for c,d in zip(a,b)))
    assert sum(d>25 for d in deltas) <= max(2,len(deltas)//12), "File sheet continues moving after swipe"
    new_dock=tuple(map(int,re.findall(r"\d+",find_tab("Файл").attrib["bounds"])))
    assert all(abs(a-b)<=4 for a,b in zip(dock,new_dock)), (dock,new_dock)
    capture("glass-files-after-swipe")

def top_title_geometry(label):
    # Bottom dock repeats the label. The uppermost matching visible title is
    # the one whose typography must match the other three main screens.
    matches=[]
    for n in nodes():
        if n.get("text") == label:
            b=tuple(map(int,re.findall(r"\d+",n.attrib["bounds"])))
            if b[2]>b[0] and b[3]>b[1]:
                matches.append(b)
    assert matches, f"Missing toolbar title {label}"
    x1,y1,x2,y2=min(matches,key=lambda b:b[1])
    return (y1,y2-y1)

def bounds_for_tag(tag, timeout=8):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            for n in nodes():
                if n.get("resource-id", "").endswith(tag):
                    bs = tuple(map(int, re.findall(r"\d+", n.attrib["bounds"])))
                    if bs[2]>bs[0] and bs[3]>bs[1]:
                        return bs
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        time.sleep(.3)
    raise AssertionError(f"Missing measured surface: {tag}")

def assert_main_nav_geometry():
    top=bounds_for_tag("bag-main-top-bar")
    bottom=bounds_for_tag("bag-main-bottom-bar")
    ratio=(bottom[2]-bottom[0])/(top[2]-top[0])
    top_h=top[3]-top[1]
    bottom_h=bottom[3]-bottom[1]
    thickness=bottom_h/top_h
    print(f"Main navigation: top={top}, bottom={bottom}, width ratio={ratio:.3f}, thickness ratio={thickness:.3f}",flush=True)
    assert .88 <= ratio <= .92, f"Main navigation is not 90% of top bar: {ratio}"
    # Pixel roundoff only; the lower capsule now measures 115% of the upper.
    assert abs(bottom_h-top_h*1.15) <= 3, (top,bottom,thickness)
    tabs=[tuple(map(int,re.findall(r"\d+",find_tab(name).attrib["bounds"]))) for name in ("Чаты","Контакты","Настройки","Профиль")]
    assert all(bottom[0]<=b[0]<b[2]<=bottom[2] and bottom[1]<=b[1]<b[3]<=bottom[3] for b in tabs), (bottom,tabs)
    assert all(tabs[i][2] <= tabs[i+1][0] for i in range(3)), tabs
    density=int(re.findall(r"\d+", shell("wm", "density"))[-1])/160.0
    assert all(b[2]-b[0] >= 48*density-1 and b[3]-b[1] >= 48*density-1 for b in tabs), (density,tabs)

def assert_chat_panel_geometry(main_top):
    expected = main_top[3] - main_top[1]
    panel = bounds_for_tag("bag-chat-input-panel")
    action = bounds_for_tag("bag-chat-round-action")
    print(f"Chat composer: top={main_top}, input={panel}, action={action}", flush=True)
    assert abs(panel[3]-panel[1]-expected) <= 3, (main_top,panel)
    assert abs(action[3]-action[1]-expected) <= 3, (main_top,action)
    assert abs((action[2]-action[0])-(action[3]-action[1])) <= 2, action
    assert panel[2] <= action[0] and abs(panel[3]-action[3]) <= 3, (panel,action)
    density = int(re.findall(r"\d+", shell("wm", "density"))[-1])/160.0
    # Measure the actual clickable 48dp wrapper, not the decorative 24dp glyph.
    emoji = bounds_for_tag("bag-chat-emoji-action")
    attach = bounds_for_tag("bag-chat-attachment-action")
    assert panel[0] <= emoji[0] < emoji[2] <= attach[0] < attach[2] <= panel[2], (panel,emoji,attach)
    assert all(b[2]-b[0] >= 48*density-1 and b[3]-b[1] >= 48*density-1 for b in (emoji,attach,action)), (density,emoji,attach,action)
    assert attach[0]-emoji[2] >= 40*density-1, (emoji,attach)

def assert_media_dock_geometry(main_nav, draft=False):
    dock = bounds_for_tag("bag-media-dock")
    expected_w, expected_h = main_nav[2]-main_nav[0], main_nav[3]-main_nav[1]
    print(f"Media dock: main={main_nav}, media={dock}", flush=True)
    assert abs(dock[2]-dock[0]-expected_w) <= 3, (main_nav,dock)
    assert abs(dock[3]-dock[1]-expected_h) <= 3, (main_nav,dock)
    assert abs((dock[0]+dock[2])-(main_nav[0]+main_nav[2])) <= 4, (main_nav,dock)
    density=int(re.findall(r"\d+", shell("wm","density"))[-1])/160.0
    tabs=[tuple(map(int,re.findall(r"\d+",find_tab(label).attrib["bounds"]))) for label in ("Эмодзи","GIF","Стикеры")]
    assert all(dock[0]<=b[0]<b[2]<=dock[2] and dock[1]<=b[1]<b[3]<=dock[3] for b in tabs), (dock,tabs)
    assert all(b[2]-b[0]>=48*density-1 and b[3]-b[1]>=48*density-1 for b in tabs), (density,tabs)
    assert all(tabs[i][2]<=tabs[i+1][0] for i in range(2)), tabs
    if draft:
        field=bounds_for_tag("bag-media-draft-input")
        send=bounds_for_tag("bag-media-draft-send")
        assert abs(field[3]-field[1]-expected_h) <= 3, (main_nav,field)
        assert abs(send[3]-send[1]-expected_h) <= 3, (main_nav,send)
        assert field[2] <= send[0] and field[3] <= dock[1] and send[3] <= dock[1], (field,send,dock)

def assert_story_editor_opaque():
    # Fullscreen editor must cover the chat, keeping controls and footer readable.
    control_bounds = [bounds(label) for label in ("Текст","Галерея","Камера","Текст истории")]
    frame = raw_frame()
    _, w, h, _ = frame
    header = bounds("Новая история")
    publish = bounds("Опубликовать")
    assert 0 <= header[1] <= h*.20, f"Story editor did not open fullscreen: {header}, height {h}"
    assert publish[3] >= h*.86, f"Story publish button is not anchored at the bottom: {publish}"
    assert all(header[3] < c[1] < c[3] <= publish[1] for c in control_bounds), "Story controls overlap header/footer"
    ys = [(b[1]+b[3])//2 for b in control_bounds]
    pixels = [frame_pixel(frame,x,y) for y in ys for x in (w//100,w*2//100,w*97//100,w*98//100)]
    assert sum(min(p)>=185 for p in pixels)>=len(pixels)*3//4, f"Story editor is not an opaque light surface: {pixels}"
    capture("glass-story-opaque")
    # Focus the text field and verify the footer is still reachable if the
    # emulator presents its soft keyboard. No draft is created by this check.
    tap("Текст истории")
    time.sleep(0.8)
    keyboard_publish = bounds("Опубликовать")
    if keyboard_publish[3] < publish[3] - h//12 or re.search(r"mInputShown\s*=\s*true", shell("dumpsys","input_method")):
        assert keyboard_publish[3] < publish[3] - h//12, "Story footer is obscured by the keyboard"
        assert keyboard_publish[1] > bounds("Новая история")[3], "Story footer overlaps header while typing"
        capture("glass-story-keyboard")
        back()
        time.sleep(0.7)
    # Swiping inside the scrollable body must not change the sheet anchor.
    # Use the space between header and publish, never swipe the dimmed area.
    start = publish[1] - h//18
    end = header[3] + h//20
    assert start > end, "No scrollable story editor body"
    shell("input","swipe",str(w//2),str(start),str(w//2),str(end),"350")
    time.sleep(0.9)
    assert all(abs(x-y)<=4 for x,y in zip(header,bounds("Новая история"))), "Story panel moves during scroll"
    assert all(abs(x-y)<=4 for x,y in zip(publish,bounds("Опубликовать"))), "Story publish button moves during scroll"
    capture("glass-story-scrolled")

def main():
    # Hard gate: only run on an emulator; it must be a CI disposable emulator.
    if shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise SystemExit("Refusing to modify a non-emulator device")
    if len(sys.argv) not in (2, 3):
        raise SystemExit("Specify debug APK path and optional phase: garden, glass, features, media, social or klipy")
    phase = sys.argv[2] if len(sys.argv) == 3 else "all"
    assert phase in ("all", "garden", "glass", "features", "media", "social", "klipy"), phase
    adb("install", "-r", sys.argv[1])
    shell("am", "force-stop", PACKAGE)
    shell("pm", "clear", PACKAGE)
    shell("run-as", PACKAGE, "mkdir", "-p", "files")
    # Synthetic silent WAV, solely for testing local playback controls.
    waveform = io.BytesIO()
    with wave.open(waveform, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(8000)
        wav.writeframes(b"\x00" * 192000)
    header = base64.b64encode(waveform.getvalue()[:44]).decode("ascii")
    shell(f"run-as {PACKAGE} sh -c 'printf %s {header} | base64 -d > files/smoke-audio.wav; dd if=/dev/zero bs=16000 count=12 >> files/smoke-audio.wav'")
    audio_path = shell("run-as", PACKAGE, "pwd").strip() + "/files/smoke-audio.wav"
    now = int(time.time() * 1000)
    fake = {
        "profile": {"name": "Smoke User", "id": "smoke_user", "token": "local-only-not-a-secret"},
        "contacts": [{"id": "smoke_peer", "name": "Smoke Peer"},
                     {"id": "smoke_alice", "name": "Story Alice"},
                     {"id": "smoke_bob", "name": "Story Bob"}],
        "stories": [
            {"sid": "smoke_story_a1", "a": "smoke_alice", "text": "Alice first story. " + ("Synthetic story text for the timing regression. " * 5), "c": 0, "t": now-5000},
            {"sid": "smoke_story_b1", "a": "smoke_bob", "text": "Bob only story. " + ("Synthetic story text for the timing regression. " * 5), "c": 1, "t": now-4000},
            {"sid": "smoke_story_a2", "a": "smoke_alice", "text": "Alice second story. " + ("Synthetic story text for the timing regression. " * 5), "c": 2, "t": now-1000}
        ],
        "chats": [{"id": "smoke_peer", "t": now}],
        "messages": {"smoke_peer": [
            {"id": "test1", "me": False, "text": "Smoke incoming", "t": now-2000, "st": "DELIVERED"},
            {"id": "test2", "me": True, "text": "Smoke outgoing", "t": now, "st": "DELIVERED"}],
            "smoke_bob": [{"id": "smoke_audio", "me": False, "text": "", "t": now-7000, "st": "DELIVERED",
                           "att": {"k": "music", "n": "Smoke audio.wav", "m": "audio/wav", "s": 192044, "p": audio_path}}]},
        "settings": {"server": "wss://127.0.0.1:1", "pal": "garden",
                     "theme": "LIGHT", "ka": False, "au": False, "nm": False, "nc": False},
        "accountServer": "wss://127.0.0.1:1",
    }
    if phase == "features":
        # A few older synthetic rows give us a real anchor near the top and
        # retain the two known recent messages adjacent to the composer.
        older = [{"id": f"context_top_{i}", "me": False, "text": f"Context anchor {i:02d}",
                  "t": now-100000+i*1000, "st": "DELIVERED"} for i in range(10)]
        fake["messages"]["smoke_peer"] = older + fake["messages"]["smoke_peer"]
    if phase == "media":
        # Only synthetic in-app files, never real user data. The server URL is
        # loopback and inaccessible. Private paths deliberately match AttachmentStore.
        shell("run-as", PACKAGE, "mkdir", "-p", "files/att")
        private_root = shell("run-as", PACKAGE, "pwd").strip() + "/files/att/"
        def put(name, data):
            encoded = base64.b64encode(data).decode("ascii")
            shell(f"run-as {PACKAGE} sh -c 'printf %s {encoded} | base64 -d > files/att/{name}'")
            assert adb("exec-out", "run-as", PACKAGE, "cat", "files/att/" + name) == data
            return private_root + name
        def chunk(tag, data):
            return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
        png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 32, 32, 8, 2, 0, 0, 0))
        png += chunk(b"IDAT", zlib.compress((b"\x00" + b"\x38\x8e\xd2"*32)*32)) + chunk(b"IEND", b"")
        def pdf_fixture():
            doc = b"%PDF-1.4\n"
            objs = [
                b"<< /Type /Catalog /Pages 2 0 R >>",
                b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 120 120] /Resources << >> /Contents 4 0 R >>",
                b"<< /Length 0 >>\nstream\n\nendstream",
            ]
            offsets = [0]
            for k, obj in enumerate(objs, 1):
                offsets.append(len(doc))
                doc += f"{k} 0 obj\n".encode() + obj + b"\nendobj\n"
            start = len(doc)
            doc += f"xref\n0 {len(offsets)}\n0000000000 65535 f \n".encode()
            doc += b"".join(f"{i:010d} 00000 n \n".encode() for i in offsets[1:])
            doc += f"trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n".encode()
            return doc
        media = [
            ("file", "smoke-gallery-video.mp4", "video/mp4", SMOKE_CHAT_VIDEO),
            ("photo", "smoke-photo.png", "image/png", png),
            ("file", "smoke-note.txt", "text/plain", b"BAG local preview fixture"),
            ("file", "smoke-document.pdf", "application/pdf", pdf_fixture()),
            ("file", "smoke-archive.bin", "application/octet-stream", b"\x00\x01\x02\x03"),
        ]
        fake["contacts"].append({"id": "smoke_media", "name": "Smoke Media"})
        fake["chats"].append({"id": "smoke_media", "t": now-3000})
        fake["messages"]["smoke_media"] = [
            {"id": "media_" + str(i), "me": False, "text": "", "t": now+i, "st": "DELIVERED",
             "att": {"k": kind, "n": name, "m": mime, "s": len(data), "p": put(name, data)}}
            for i, (kind, name, mime, data) in enumerate(media)
        ]
        fake["messages"]["smoke_media"].append({"id": "media_pending", "me": False, "text": "", "t": now+len(media), "st": "DELIVERED",
            "att": {"k": "file", "n": "large.bin", "m": "application/octet-stream", "s": 1048576, "rh": "a"*64}})
        fake["messages"]["smoke_media"].insert(0, {
            "id": "media_big", "me": False, "text": "", "t": now-10000, "st": "DELIVERED",
            "att": {"k": "file", "n": "over-20mb.bin", "m": "application/octet-stream", "s": 21*1024*1024, "rh": "b"*64}})
    if phase == "social":
        # Synthetic, public landmark, not a real account's location. No tile
        # provider traffic: the offline card must remain useful without consent.
        fake["messages"]["smoke_peer"].append({
            "id": "smoke_location", "me": False, "text": "📍 Геопозиция\n55.755800, 37.617600\nhttps://www.openstreetmap.org/?mlat=55.755800&mlon=37.617600#map=16/55.755800/37.617600",
            "t": now + 1000, "st": "DELIVERED"})
    if phase == "klipy":
        # Debug-only synthetic provider interceptor. This preference cannot
        # activate anything in a release build and requires run-as on CI.
        prefs = b'<?xml version="1.0" encoding="utf-8"?><map><boolean name="enabled" value="true"/></map>'
        enc = base64.b64encode(prefs).decode("ascii")
        shell("run-as", PACKAGE, "mkdir", "-p", "shared_prefs")
        shell(f"run-as {PACKAGE} sh -c 'printf %s {enc} | base64 -d > shared_prefs/bag_klipy_fixture.xml'")
        fake["messages"]["smoke_peer"].append({
            "id": "fixture_klipy_in", "me": False,
            "text": "🎞 GIF · KLIPY\nhttps://static.klipy.com/ii/bag-test/fixture-wide.gif\nНазвание: Fixture GIF wide\nИсточник: Fixture creator\nKLIPY-ID: fixture-wide",
            "t": now + 1000, "st": "DELIVERED"})
    # Write via an explicit remote shell, and read the exact fixture back.
    # exec-in may return successfully without forwarding all stdin on some adb versions.
    payload = json.dumps(fake).encode()
    encoded = base64.b64encode(payload).decode("ascii")
    shell(f"run-as {PACKAGE} sh -c 'printf %s {encoded} | base64 -d > files/bag_state.json'")
    actual = adb("exec-out", "run-as", PACKAGE, "cat", "files/bag_state.json")
    assert json.loads(actual) == fake, "synthetic fixture was not persisted"
    shell("am", "force-stop", PACKAGE)
    # Synthetic camera/audio access on a disposable emulator only.
    shell("pm", "grant", PACKAGE, "android.permission.CAMERA")
    shell("pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    shell("pm", "grant", PACKAGE, "android.permission.READ_MEDIA_IMAGES")
    shell("pm", "grant", PACKAGE, "android.permission.READ_MEDIA_VIDEO")
    adb("logcat", "-c")
    print(shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", "--es", "chat", "smoke_peer"), flush=True)
    try:
        try:
            find("Smoke incoming", timeout=30)
        except AssertionError:
            # An isolated emulator may show a system launcher ANR on first boot.
            # Never suppress an ANR originating from BAG itself.
            find("Pixel Launcher isn\'t responding", timeout=4)
            tap("Close app")
            find("Smoke incoming", timeout=30)
        find("Smoke outgoing")
        if phase == "klipy":
            def fixture_counter(name):
                for attempt in range(6):
                    try:
                        xml = adb("exec-out", "run-as", PACKAGE, "cat", "shared_prefs/bag_klipy_fixture.xml")
                        parsed = ET.fromstring(xml)
                        return int(next((e.get("value") for e in parsed.findall("int") if e.get("name")==name), "0"))
                    except (subprocess.CalledProcessError, ET.ParseError):
                        time.sleep(.2)
                raise AssertionError("Cannot read debug-only provider counters")

            # A received valid URL must remain inert before express consent.
            find("Показать GIF")
            time.sleep(.5)
            assert fixture_counter("requests") == 0, "GIF fetched without consent"
            capture("klipy-unconsented-chat")
            tap("Эмодзи")
            tap_media_tab("GIF")
            find("Search KLIPY")
            find("Перед подключением к KLIPY")
            assert fixture_counter("requests") == 0, "Catalog fetched without consent"
            tap("Разрешить GIF KLIPY")
            find("Популярные")
            find("Hello")
            find("Lol")

            # A 1200x800 PNG served under .jpg must render the actual teal
            # cover. A 404 preview must still open its working collection.
            hx1,hy1,hx2,hy2 = bounds("Hello")
            for attempt in range(20):
                color = tuple(frame_pixel(raw_frame(), (hx1+hx2)//2, (hy1+hy2)//2))
                if color[1] > 90 and color[2] > 90 and color[0] < 45:
                    break
                time.sleep(.3)
            else: raise AssertionError(f"Category cover was not decoded: {color}")
            find("Открыть подборку")
            assert not any(n.get("text") == "Недоступно" for n in nodes()), "A missing cover incorrectly disables a category"
            capture("klipy-categories")
            tap("Lol")
            find("Fixture GIF wide")
            back()
            find("Hello")
            find("Lol")
            assert not any(n.get("text") == "‹ Категории" for n in nodes()), "Back did not return to categories"
            capture("klipy-back-to-categories")
            back()
            find("Прикрепить")
            assert not any(n.get("text") == "Search KLIPY" or n.get("content-desc") == "Search KLIPY" for n in nodes()), "Second Back did not close media pane"
            tap("Эмодзи")
            tap_media_tab("GIF")
            find("Hello")
            # Search submission opens the same nested results destination.
            tap("Search KLIPY")
            shell("input", "text", "hello")
            tap("Найти GIF")
            find("Fixture GIF wide")
            back()
            find("Hello")
            assert not any(n.get("text") == "‹ Категории" for n in nodes()), "Search Back did not return to categories"
            tap("Hello")
            # Match exact content description only after the actual thumbnail
            # has decoded, not the loading placeholder with a similar label.
            for attempt in range(15):
                ready = next((n for n in nodes() if n.get("content-desc") == "Fixture GIF wide"), None)
                if ready is not None: break
                time.sleep(.4)
            else: raise AssertionError("Synthetic GIF thumbnail never became ready")
            find("Fixture GIF tall")
            capture("klipy-staggered-results")
            x1,y1,x2,y2 = map(int,re.findall(r"\d+",ready.attrib["bounds"]))
            shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            find("Прикрепить", timeout=25)
            assert fixture_counter("shares") == 1, "Expected one explicit share"
            # This disposable chat starts with one incoming provider fixture and
            # no outgoing GIF. Verify one new outgoing bubble via the actual UI,
            # never deserialize the app's encrypted on-disk chat state.
            deadline = time.monotonic() + 25
            animated = []
            while time.monotonic() < deadline:
                animated = sorted({
                    tuple(map(int,re.findall(r"\d+",n.attrib["bounds"])))
                    for n in nodes() if n.get("content-desc") == "Анимированный GIF"
                }, key=lambda b: b[1])
                if len(animated) >= 2:
                    break
                time.sleep(.3)
            assert len(animated) == 2, f"Expected incoming and exactly one outgoing GIF: {animated}"
            incoming, outgoing = animated
            assert outgoing[0] > incoming[0] and outgoing[1] >= incoming[3], (incoming, outgoing)
            # The synthetic account is explicitly configured to the offline
            # loopback endpoint wss://127.0.0.1:1; healthy online has no banner.
            find("в очереди: 1")
            # Sample the newly sent drawable, not the pre-existing incoming GIF.
            bx1,by1,bx2,by2 = outgoing
            samples = []
            for _ in range(7):
                samples.append(bytes(frame_pixel(raw_frame(), (bx1+bx2)//2, (by1+by2)//2)))
                time.sleep(.16)
            assert len(set(samples)) >= 2, f"GIF is not animating: {samples}"
            labels = [v for n in nodes() for v in (n.get("text",""), n.get("content-desc",""))]
            assert not any("Название:" in v or "Источник:" in v or "https://static.klipy.com" in v or v == "GIF · KLIPY" for v in labels), labels
            capture("klipy-inline-animation")
            # Recheck after animation sampling: no asynchronous duplicate share or bubble.
            assert fixture_counter("shares") == 1, "Duplicate provider share"
            remaining = {
                tuple(map(int,re.findall(r"\d+",n.attrib["bounds"])))
                for n in nodes() if n.get("content-desc") == "Анимированный GIF"
            }
            assert len(remaining) == 2, f"Unexpected GIF bubble count: {remaining}"
            find("в очереди: 1")
            tap("Эмодзи")
            tap_media_tab("GIF")
            find("Популярные")
            tap("Отключить")
            find("Перед подключением к KLIPY")
            back()
            find("Показать GIF")
            time.sleep(.5)
            count = fixture_counter("requests")
            time.sleep(.6)
            assert fixture_counter("requests") == count, "Provider request after revoke"
            capture("klipy-revoked")
        if phase == "garden":
            # System Back from a normal chat in the existing Garden palette.
            back()
            find_tab("Чаты")
            find("Smoke Peer")
            time.sleep(.35)
            garden_list=raw_frame()
            capture("garden-list-before-chat")
            tap("Smoke Peer")
            find("Smoke outgoing")
            garden_composer=bounds("Прикрепить")
            assert_chat_return_clean(garden_list,garden_composer,back,"garden")
            tap("Smoke Peer")
            find("Smoke outgoing")
        if phase == "social":
            # Real baseline from the shared navigation in the current Garden theme.
            back()
            social_top=bounds_for_tag("bag-main-top-bar")
            social_main=bounds_for_tag("bag-main-bottom-bar")
            tap("Smoke Peer")
            find("Smoke outgoing")
            assert_chat_panel_geometry(social_top)
            for action in ("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE"):
                for mime in ("image/jpeg", "video/mp4"):
                    eligible = shell("cmd", "package", "query-activities", "--brief", "-a", action, "-t", mime)
                    assert PACKAGE in eligible, f"BAG absent from sharesheet: {action}/{mime}"
            # Both call actions are visible and aligned in the header.
            audio = bounds("Звонок")
            video = bounds("Видеозвонок")
            assert audio[2] <= video[0] and abs(audio[1]-video[1]) <= 5, (audio,video)
            find("Геопозиция")
            find("Загрузить карту")
            for n in nodes():
                assert not any(raw in n.get("text", "") for raw in ("55.755800", "37.617600")), "Raw coordinates appeared in the conversation"
            capture("location-privacy-fallback")
            tap("Прикрепить")
            find("Сделать фото")
            capture("gallery-camera-first")
            # On Android images providing a camera handler, exercise the real
            # launch/cancel lifecycle without sending a picture to anyone.
            resolved = shell("cmd", "package", "resolve-activity", "--brief",
                             "-a", "android.media.action.IMAGE_CAPTURE")
            if "No activity found" not in resolved:
                tap("Сделать фото")
                deadline = time.monotonic()+15
                while time.monotonic() < deadline:
                    foreground = shell("dumpsys", "activity", "activities")
                    if any("ResumedActivity" in line and PACKAGE not in line and "camera" in line.lower()
                           for line in foreground.splitlines()):
                        break
                    time.sleep(.5)
                else: raise AssertionError("Camera intent did not reach a camera activity")
                capture("gallery-camera-launched")
                back()
                find("Прикрепить")
                for _ in range(10):
                    leftovers = shell("run-as", PACKAGE, "ls", "cache/camera").strip()
                    if not leftovers: break
                    time.sleep(.5)
                else: raise AssertionError("Cancelled camera draft was not removed")
                # A successfully captured picture still needs an explicit BAG
                # confirmation; shutter acceptance is not a message send.
                before_camera = set(shell("run-as", PACKAGE, "ls", "files/att").splitlines())
                capture_camera_into_preview()
                find("Фото перед отправкой")
                find("Повернуть")
                find("Квадрат")
                find("Рисовать")
                capture("camera-local-preview")
                assert set(shell("run-as", PACKAGE, "ls", "files/att").splitlines()) == before_camera
                tap("Отменить отправку")
                find("Прикрепить")
                assert set(shell("run-as", PACKAGE, "ls", "files/att").splitlines()) == before_camera
                capture_camera_into_preview()
                tap("Подпись")
                shell("input","text","CameraCaption")
                back()
                tap("Отправить медиа")
                find("CameraCaption", timeout=35)
                assert set(shell("run-as", PACKAGE, "ls", "files/att").splitlines()) > before_camera
            else:
                print("Camera intent test skipped: emulator has no camera handler",flush=True)
                back()
            find("Прикрепить")
            tap("Эмодзи")
            tap("😀")
            tap("😃")
            # The selected Unicode text must exist in an editable draft above the picker.
            draft = find("😀😃")
            assert "EditText" in draft.get("class", ""), draft.attrib
            send = bounds("Отправить")
            tabs = bounds("Стикеры")
            assert send[3] <= tabs[1] and tuple(map(int,re.findall(r"\d+",draft.get("bounds",""))))[3] <= tabs[1]
            assert_media_dock_geometry(social_main, draft=True)
            capture("emoji-draft")
            tap("Отправить")
            find("Прикрепить")
            assert not any(n.get("text")=="Стикеры" or n.get("content-desc")=="Стикеры" for n in nodes()), "Picker remained open after send"
            find("😀😃")
            capture("emoji-sent")
            tap("Эмодзи")
            tap_media_tab("GIF")
            find("Search KLIPY")
            find("Каталог KLIPY не подключён")
            find("Ключ API KLIPY")
            assert_media_dock_geometry(social_main)
            capture("klipy-opt-in")
            tap("На устройстве")
            find("Выбрать GIF на устройстве")
            find("До слёз")
            capture("gif-collection")
            back()
            find("Прикрепить")
            tap("Эмодзи")
            tap_media_tab("Стикеры")
            find("С улыбкой")
            assert_media_dock_geometry(social_main)
            capture("sticker-collection")
            tap("Эмодзи")
            tap("Создать эмодзи")
            find("Название в коллекции")
            tap("Название в коллекции")
            shell("input","text","SmokeEmoji")
            back()
            scroll_find("Текст или эмодзи поверх")
            tap("Текст или эмодзи поверх")
            shell("input","text","BAG")
            back()
            find("BAG")
            tap("Сохранить")
            find("Мои")
            find("SmokeEmoji")
            capture("custom-emoji-library")
            tap("SmokeEmoji")
            find("Авторский эмодзи",timeout=30)
            find("Прикрепить")
            capture("custom-emoji-sent")
            tap("Эмодзи")
            tap("Мои")
            hold("SmokeEmoji",800)
            find("Удалить")
            tap("Удалить")
            find("Пока нет своих изображений.")
            back()
            find("Авторский эмодзи")
            find("Прикрепить")
        if phase == "features":
            # Top-row tap opens a contextual menu below the bubble. Its
            # content remains between actual header and composer on screen.
            header=bounds("Smoke Peer")
            composer=bounds("Прикрепить")
            choices=[]
            for n in nodes():
                label = re.search(r"Context anchor \d+", (n.get("text","")+" "+n.get("content-desc","")))
                if label:
                    bs=tuple(map(int,re.findall(r"\d+",n.attrib["bounds"])))
                    if bs[1] >= header[3]+8 and bs[3] <= composer[1]-8:
                        choices.append((bs[1],label.group(),bs))
            assert choices, "No visible older context anchor"
            _,label,top_anchor=min(choices)
            tap(label)
            reply=bounds("Ответить")
            assert reply[1]>=top_anchor[3] and reply[3]<=composer[1], (top_anchor,reply,composer)
            capture("context-menu-below")
            # A tap on the toolbar is outside the menu, so it only dismisses.
            shell("input","tap",str((header[0]+header[2])//2),str((header[1]+header[3])//2))
            find("Прикрепить")
            # Long-press on the bubble padding instead of on the text. The
            # bottom anchor must place the contextual menu above the bubble.
            x1,y1,x2,y2=bounds("Smoke incoming")
            x=max(1,x1-10); y=(y1+y2)//2
            shell("input","swipe",str(x),str(y),str(x),str(y),"700")
            choose=bounds("Выбрать")
            assert choose[3] <= y1 and choose[1] >= header[3], (choose,(x1,y1,x2,y2),header)
            capture("context-menu-above")
            tap("Выбрать")
            find("Выбрано: 1")
            tap("Сообщение: Smoke outgoing")
            find("Выбрано: 2")
            capture("multi-selection")
            tap("Удалить выбранные")
            find("Удалить сообщения?")
            find("Только у меня")
            assert not any(n.get("text")=="У всех участников" for n in nodes()), "Mixed incoming/outgoing selection must not offer remote deletion"
            tap("Отмена")
            # Wait until the confirmation Dialog has left the window before
            # pressing system Back; otherwise Android consumes Back in the closing dialog.
            deadline=time.monotonic()+8
            while time.monotonic()<deadline:
                if not any(n.get("text")=="Удалить сообщения?" for n in nodes()): break
                time.sleep(.2)
            else: raise AssertionError("Delete confirmation did not close")
            find("Выбрано: 2")
            time.sleep(.5)
            back()
            find("Прикрепить", timeout=12)
            find("Smoke incoming")
            find("Smoke outgoing")
            tap("Smoke outgoing")
            find("Изменить")
            back()
            find("Прикрепить")
            tap("Эмодзи")
            tap("Живые эмодзи")
            capture("animated-emoji-picker")
            # Close picker without adding a message; animation classification
            # and bounded motion are also covered by JVM tests.
            back()
            find("Прикрепить")
            tap("Прикрепить")
            assert_sheet_positions()
            tap_tab("Опрос","Галерея")
            find("Новый опрос")
            capture("poll-in-sheet")
            x1,y1,x2,y2=bounds("Развернуть панель до 100%")
            shell("input","swipe",str((x1+x2)//2),str((y1+y2)//2),str((x1+x2)//2),str(max(10,y1//7)),"400")
            find("Свернуть панель до 60%")
            tap("Задайте вопрос")
            shell("input","text","SmokePoll")
            back()
            # Scroll the editor body, not its fixed header/dock.
            _,w,h,_=raw_frame()
            scroll_find("Ответ 1")
            capture("poll-editor")
            tap("Ответ 1")
            shell("input","text","Yes")
            back()
            scroll_find("Ответ 2")
            tap("Ответ 2")
            shell("input","text","No")
            back()
            tap("Создать")
            find("SmokePoll", timeout=25)
            find("Yes")
            find("No")
            capture("poll-created")
            tap("Yes")
            find("Голосов: 1", timeout=15)
            capture("poll-voted")
        if phase == "media":
            back()
            tap("Чаты")
            tap("Smoke Media")
            find("large.bin")
            find("Загрузить")
            capture("deferred-placeholder")
            tap("large.bin")
            find("Нет связи с сервером", timeout=15)
            find("Повторить")
            capture("deferred-offline")
            tap("Закрыть просмотр")
            find("Прикрепить")
            scroll_find("smoke-archive.bin", forward=False)
            tap("smoke-archive.bin")
            find("Просмотр файла")
            find("Предпросмотр этого формата недоступен")
            capture("viewer-generic")
            tap("Закрыть просмотр")
            find("smoke-archive.bin")
            scroll_find("smoke-document.pdf", forward=False)
            tap("smoke-document.pdf")
            find("Просмотр файла")
            find("Страница 1 из 1")
            capture("viewer-pdf")
            back()
            find("smoke-document.pdf")
            scroll_find("smoke-note.txt", forward=False)
            tap("smoke-note.txt")
            find("BAG local preview fixture")
            capture("viewer-text")
            tap("Закрыть просмотр")
            find("smoke-note.txt")
            def check_media_menu(label, artifact):
                # Long press the actual attachment rather than a synthetic
                # text message; selection and deletion must be available on
                # opening, without scrolling under a tall media bubble.
                header = bounds("Smoke Media")
                composer = bounds("Прикрепить")
                hold(label, 720)
                choose = bounds("Выбрать")
                delete = bounds("Удалить")
                for action in (choose, delete):
                    assert action[1] >= header[3] and action[3] <= composer[1], (header, action, composer)
                    assert action[2] > action[0] and action[3] > action[1], action
                capture(artifact)
                back()
                find("Прикрепить")
            scroll_find("Фото", forward=False)
            check_media_menu("Фото", "photo-context-all-actions")
            tap("Фото")
            find("Просмотр изображения")
            find("2/2")
            capture("viewer-photo")
            # Swipe directly on the image to the previous local media; the
            # neighboring video must open without fetching or sharing anything.
            x1,y1,x2,y2=bounds("Просмотр изображения")
            y=(y1+y2)//2
            shell("input","swipe",str(x1+(x2-x1)//5),str(y),str(x2-(x2-x1)//5),str(y),"420")
            find("1/2")
            find("Просмотр видео")
            find("Пауза")
            capture("viewer-gallery-video")
            tap("Следующее медиа")
            find("2/2")
            find("Просмотр изображения")
            # Menu actions remain explicit under the new gallery chrome.
            tap("Действия с медиа")
            tap("Сохранить в галерею")
            time.sleep(2)
            tap("Действия с медиа")
            find("Открыть сохранённый файл", timeout=25)
            back()
            capture("viewer-saved-to-gallery")
            exported = shell("content","query","--uri","content://media/external/images/media","--projection","_display_name")
            assert "smoke-photo" in exported, "Photo was not published to the device gallery"
            back()
            find("Прикрепить")
            scroll_find("smoke-gallery-video.mp4", forward=False)
            check_media_menu("smoke-gallery-video.mp4", "video-context-all-actions")
            scroll_find("over-20mb.bin", forward=False)
            tap("over-20mb.bin")
            find("Файл больше 20 МБ. Загрузить для просмотра?")
            capture("large-download-confirmation")
            tap("Загрузить")
            find("Нет связи с сервером", timeout=15)
            find("Повторить")
            capture("large-download-offline")
            tap("Закрыть просмотр")
            find("Прикрепить")
        if phase in ("all", "garden"):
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
            tap("Прослушать: Smoke audio.wav")
            find("Пауза: Smoke audio.wav", timeout=12)
            capture("music-playing")
            tap("Пауза: Smoke audio.wav")
            find("Прослушать: Smoke audio.wav")
            capture("music")
            back()
            find("Прикрепить")
            tap("Эмодзи")
            find("Стикеры")
            find("GIF")
            capture("emoji")
            tap_media_tab("Стикеры")
            find("С улыбкой")
            capture("stickers")
            back()
            # The real chat still works after dismissing both panels.
            find("Smoke outgoing")
            capture("chat-after-back")
            # Real long press traverses the CameraX recorder into a confirmation state.
            # Never send test media over the network, cancel the recording explicitly.
            tap("Голосовое сообщение: нажать для смены режима")
            hold("Видеокружок: нажать для смены режима", 9000)
            find("Просмотр видеокружка", timeout=30)
            capture("round-video-review")
            tap("Отменить")
            find("Smoke outgoing")
            capture("round-video-cancelled")
            lock_recording("Видеокружок: нажать для смены режима")
            cancel_bounds = locked_controls()
            assert_live_camera()
            capture("round-video-locked")
            x1, y1, x2, y2 = cancel_bounds
            shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            find("Smoke outgoing")
            capture("round-video-locked-cancelled")
            back()
            story_error = None
            try:
                tap("Меню")
                tap("Статусы")
                tap("Story Alice")
                time.sleep(0.7)
                capture("story-opened")
                find("Alice first story", timeout=12)
                capture("story-first")
                find("Alice second story", timeout=25)
                capture("story-second")
                find("Bob only story", timeout=25)
                capture("story-next-author")
                find("Мой статус", timeout=20)
                tap("Добавить статус")
                find("Новая история")
                find("Предпросмотр")
                capture("story-editor")
                back()
                find("Мой статус")
            except Exception as ex:
                story_error = ex
                capture("story-failure")
                print(f"Story test failed: {ex}", flush=True)
                shell("am", "force-stop", PACKAGE)
                shell("am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity", "--es", "chat", "smoke_peer")
                find("Smoke outgoing")
            back()
            tap("Настройки")
            tap("Разрешения")
            find("Микрофон")
            find("Камера")
            capture("permissions")
            back()
            # Account is no longer a Settings item. It is a compact, full-width
            # shortcut at the bottom of Profile, and opens the same guarded account screen.
            scroll_find("О приложении")
            assert not any(n.get("text") in ("Аккаунт", "Разработчик") for n in nodes()), "Moved sections remain in Settings"
            tap("Профиль")
            find("Smoke User")
            account = bounds_for_tag("bag-profile-account")
            top = bounds_for_tag("bag-main-top-bar")
            bottom = bounds_for_tag("bag-main-bottom-bar")
            density = int(re.findall(r"\d+", shell("wm", "density"))[-1])/160.0
            _, width, height, _ = raw_frame()
            assert account[2]-account[0] >= width*.85, account
            assert 48*density-1 <= account[3]-account[1] <= 64*density+2, account
            assert top[3] < account[1] < account[3] <= bottom[1], (top, account, bottom)
            assert bottom[1] - account[3] <= 24*density+2, (account,bottom)
            # The two rows must fill the profile viewport, not leave a
            # dead zone above Account on tall Android displays.
            fav, status, calls, archive = [bounds_for_tag("bag-profile-"+x) for x in
                ("favorites", "statuses", "calls", "archive")]
            cards = [fav, status, calls, archive]
            assert max(b[3]-b[1] for b in cards)-min(b[3]-b[1] for b in cards) <= 2, cards
            assert max(b[2]-b[0] for b in cards)-min(b[2]-b[0] for b in cards) <= 2, cards
            assert fav[0]==calls[0]==account[0] and status[2]==archive[2]==account[2], (cards,account)
            gaps = [status[0]-fav[2], archive[0]-calls[2], calls[1]-fav[3],
                    archive[1]-status[3], account[1]-calls[3], account[1]-archive[3]]
            assert all(abs(g-8*density)<=2 for g in gaps), (gaps,density,cards,account)
            print("Profile grid, footer and gaps (px)", cards, account, gaps, flush=True)
            capture("profile-account-footer")
            shell("input","tap",str((account[0]+account[2])//2),str((account[1]+account[3])//2))
            find("Сервер (для опытных)")
            scroll_find("Выйти из аккаунта")
            capture("profile-account-settings")
            back()
            bounds_for_tag("bag-profile-account")
            tap("Настройки")
            scroll_find("О приложении")
            tap("О приложении")
            logo = bounds_for_tag("bag-about-logo")
            assert not any(n.get("resource-id", "").endswith("bag-about-developer") for n in nodes())
            x, y = str((logo[0]+logo[2])//2), str((logo[1]+logo[3])//2)
            for _ in range(9):
                shell("input","tap",x,y)
            scroll_find("Автоматически проверять обновления")
            _, w, h, _ = raw_frame()
            # Check at the end of the scrollable content before the tenth tap.
            shell("input","swipe",str(w-12),str(h*4//5),str(w-12),str(h//3),"350")
            assert not any(n.get("resource-id", "").endswith("bag-about-developer") for n in nodes()), "Developer shortcut revealed early"
            # Return to logo, add exactly one tap, then verify the button navigates.
            for _ in range(3):
                shell("input","swipe",str(w-12),str(h//3),str(w-12),str(h*4//5),"350")
            logo = bounds_for_tag("bag-about-logo")
            shell("input","tap",str((logo[0]+logo[2])//2),str((logo[1]+logo[3])//2))
            scroll_find("Разработчик")
            developer = bounds_for_tag("bag-about-developer")
            capture("about-developer-revealed")
            shell("input","tap",str((developer[0]+developer[2])//2),str((developer[1]+developer[3])//2))
            find("Пароль разработчика")
            find("Для проверки требуется подключение к серверу.")
            assert not any(n.get("text") in ("Показать ключ", "Копировать", "KLIPY API: ключ", "Войти по биометрии", "Отключить биометрию") for n in nodes()), "Offline non-owner developer section disclosed unlocked controls"
            back()
            find("О приложении")
            back()
            if story_error is not None:
                raise story_error
        if phase in ("all", "glass"):
            if phase == "glass":
                back()
                tap("Настройки")
            tap("Визуальная текстура")
            tap("Применить Liquid Glass")
            find("Реалистичный")
            capture("glass-texture")
            assert_glass_corner_mask("Демонстрация стекла: круг")
            assert_glass_corner_mask("Демонстрация стекла: капсула")
            realistic_frame = raw_frame()
            rx1,ry1,rx2,ry2 = bounds("Демонстрация стекла: капсула")
            tap("Мягкий")
            find("Мягкий")
            capture("glass-soft")
            assert_glass_corner_mask("Демонстрация стекла: круг")
            soft_frame = raw_frame()
            sx1,sy1,sx2,sy2 = bounds("Демонстрация стекла: капсула")
            assert all(abs(a-b)<=4 for a,b in zip((rx1,ry1,rx2,ry2),(sx1,sy1,sx2,sy2))), "Texture mode changed preview geometry"
            # Samples well inside the capsule, excluding the center icon row. The
            # translucent render modes must visibly differ, not just their radio label.
            mode_deltas=[]
            for xp in range(15,86,10):
                for yp in (23, 77):
                    x=rx1+(rx2-rx1)*xp//100; y=ry1+(ry2-ry1)*yp//100
                    a=frame_pixel(realistic_frame,x,y); b=frame_pixel(soft_frame,x,y)
                    mode_deltas.append(max(abs(c-d) for c,d in zip(a,b)))
            assert sum(d>12 for d in mode_deltas)>=4, f"Glass modes visually indistinguishable: {mode_deltas}"
            tap("Реалистичный")
            find("Реалистичный")
            texture_scroll_find("Цвет стекла")
            tap("Мята")
            # State is encrypted at rest; verify persisted settings through the
            # actual user interface across process restarts, not plaintext files.
            texture_scroll_find("#30BDA7")
            capture("glass-custom-color")
            def scale_controls():
                # Require the size label, its percentage, and the entire slider
                # in the same accessibility frame before interacting.
                _,w,h,_ = raw_frame()
                for _ in range(6):
                    visible = list(nodes())
                    label = next((n for n in visible if n.get("text")=="Размер окошек"),None)
                    slider = next((n for n in visible if n.get("content-desc")=="Размер окошек"),None)
                    if label is not None and slider is not None:
                        row = tuple(map(int,re.findall(r"\d+",label.attrib["bounds"])))
                        sb = tuple(map(int,re.findall(r"\d+",slider.attrib["bounds"])))
                        values = []
                        for n in visible:
                            value = n.get("text","")
                            if re.fullmatch(r"\d+%",value):
                                bx1,by1,bx2,by2=map(int,re.findall(r"\d+",n.attrib["bounds"]))
                                if max(row[1],by1)<min(row[3],by2):
                                    values.append(value)
                        if len(values)==1 and sb[3] < h-40 and sb[3]-sb[1]>=20:
                            return values[0],slider
                    shell("input","swipe",str(max(8,w//20)),str(h*3//4),str(max(8,w//20)),str(h//2),"450")
                raise AssertionError("Glass size label, value or slider missing")
            texture_scroll_find("Размер окошек")
            initial_size, slider = scale_controls()
            assert initial_size=="100%", "Unexpected default glass size"
            x1,y1,x2,y2=map(int,re.findall(r"\d+",slider.attrib["bounds"]))
            shell("input","tap",str(x1+(x2-x1)*4//5),str((y1+y2)//2))
            size, _ = scale_controls()
            assert size!="100%", f"Glass panel size did not change: {size}"
            capture("glass-custom-geometry")
            # Leaving the screen allows its debounced encrypted state write to finish.
            back()
            time.sleep(1.5)
            shell("am","force-stop",PACKAGE)
            shell("am","start","-W","-n",f"{PACKAGE}/.MainActivity")
            tap("Настройки")
            # Verify all three lower panels use the persisted non-default glass scale.
            assert_main_nav_geometry()
            scaled_main=bounds_for_tag("bag-main-bottom-bar")
            scaled_top=bounds_for_tag("bag-main-top-bar")
            tap("Чаты")
            tap("Smoke Peer")
            assert_chat_panel_geometry(scaled_top)
            tap("Эмодзи")
            assert_media_dock_geometry(scaled_main)
            back()
            find("Прикрепить")
            back()
            tap("Настройки")
            tap("Визуальная текстура")
            texture_scroll_find("#30BDA7")
            texture_scroll_find("Размер окошек")
            assert scale_controls()[0]==size, "Glass panel size did not survive restart"
            texture_scroll_find("Сбросить настройки стекла")
            tap("Сбросить настройки стекла")
            back()
            time.sleep(1.5)
            shell("am","force-stop",PACKAGE)
            shell("am","start","-W","-n",f"{PACKAGE}/.MainActivity")
            tap("Настройки")
            tap("Визуальная текстура")
            texture_scroll_find("HEX-цвет")
            assert not any("#30BDA7" in n.get("text","") for n in nodes()), "Glass tint did not reset"
            texture_scroll_find("Размер окошек")
            assert scale_controls()[0]=="100%", "Glass size did not reset"
            capture("glass-custom-reset")
            back()
            settings_title = top_title_geometry("Настройки")
            capture("glass-settings")
            assert_main_nav_geometry()
            tap("Чаты")
            find_tab("Чаты")
            find("Smoke Peer")
            time.sleep(.35)
            glass_list=raw_frame()
            capture("glass-list-before-chat")
            glass_main=bounds_for_tag("bag-main-bottom-bar")
            glass_top=bounds_for_tag("bag-main-top-bar")
            tap("Smoke Peer")
            assert_chat_panel_geometry(glass_top)
            tap("Эмодзи")
            assert_media_dock_geometry(glass_main)
            back()
            find("Прикрепить")
            # Header, message and composer must all own non-overlapping viewport regions.
            _, _, _, header_bottom = bounds("Smoke Peer")
            _, msg_top, _, msg_bottom = bounds("Smoke outgoing")
            glass_composer=bounds("Прикрепить")
            _, composer_top, _, _ = glass_composer
            assert header_bottom <= msg_top < msg_bottom <= composer_top, "chat overlaps glass chrome"
            capture("glass-chat")
            tap("Прикрепить")
            find("Галерея")
            capture("glass-attachments")
            tap("Файл")
            find("Внутреннее хранилище")
            find("Недавние файлы")
            assert_sheet_positions()
            assert_file_sheet_stable()
            back()
            find("Прикрепить")
            assert_chat_return_clean(glass_list,glass_composer,lambda:tap("Назад"),"glass")
            # Toolbar Back with the actual composer focused must also dismiss
            # the IME and retire its glass layer, not merely hide the icons.
            tap("Smoke Peer")
            find("Smoke outgoing")
            focus_bounds=bounds("Прикрепить")
            emoji_bounds=bounds("Эмодзи")
            # An empty BasicTextField exports an EditText node, but its separate
            # decorative placeholder "Сообщение" need not be in the UI dump.
            # Locate the actual composer edit field, not its painted text.
            left,right=emoji_bounds[2],focus_bounds[0]
            top,bottom=focus_bounds[1],focus_bounds[3]
            assert right-left>=24 and bottom>top, f"Invalid composer geometry: {emoji_bounds}, {focus_bounds}"
            candidates=[]
            for node in nodes():
                if "EditText" not in node.get("class","") and node.get("editable")!="true":
                    continue
                x1,y1,x2,y2=map(int,re.findall(r"\d+",node.attrib["bounds"]))
                overlap=max(0,min(right,x2)-max(left,x1))*max(0,min(bottom,y2)-max(top,y1))
                if overlap>0:
                    candidates.append((overlap,(x1,y1,x2,y2)))
            if candidates:
                _,(x1,y1,x2,y2)=max(candidates,key=lambda item:item[0])
                # Clamp to the composer gap in case accessibility expanded its hit bounds.
                x=(max(left,x1)+min(right,x2))//2
                y=(max(top,y1)+min(bottom,y2))//2
                print(f"Focusing composer EditText bounds {(x1,y1,x2,y2)}",flush=True)
            else:
                # On Compose/OEM versions hiding empty editable semantics, tap
                # the measured text area bounded by the two actual composer icons.
                x,y=(left+right)//2,(top+bottom)//2
                print(f"Focusing composer text area at {(x,y)}",flush=True)
            shell("input","tap",str(x),str(y))
            deadline=time.monotonic()+8
            focused=ime_shown=moved=False
            while time.monotonic()<deadline:
                visible=list(nodes())
                focused=any(
                    ("EditText" in n.get("class","") or n.get("editable")=="true") and n.get("focused")=="true"
                    for n in visible
                )
                ime_shown=bool(re.search(r"mInputShown\s*=\s*true",shell("dumpsys","input_method")))
                moved=bounds("Прикрепить")[1] < focus_bounds[1]-20
                if focused or ime_shown or moved:
                    break
                time.sleep(.25)
            print(f"Focused composer: edit focus={focused}, software IME={ime_shown}, moved={moved}",flush=True)
            assert focused or ime_shown or moved, "Composer did not acquire real input focus"
            capture("glass-composer-focused")
            assert_chat_return_clean(glass_list,glass_composer,lambda:tap("Назад"),"glass-focused",ime_was_open=ime_shown or moved)
            find("Контакты")
            capture("glass-chats")
            assert_main_nav_geometry()
            chats_title=top_title_geometry("Чаты")
            tap("Меню")
            tap("Статусы")
            find("Мой статус")
            tap("Добавить статус")
            find("Новая история")
            assert_story_editor_opaque()
            back()
            find("Мой статус")
            back()
            tap("Контакты")
            find("Пригласить друзей")
            find("Smoke Peer")
            capture("glass-contacts")
            assert_main_nav_geometry()
            contacts_title=top_title_geometry("Контакты")
            # Open the existing synthetic peer profile, not our owner profile.
            tap("Smoke Peer")
            find("@smoke_peer")
            quick=[bounds(label) for label in ("Написать","Звонок","Видео")]
            print(f"Peer quick actions: {quick}",flush=True)
            assert max(b[1] for b in quick)-min(b[1] for b in quick)<=5, quick
            assert max(b[3] for b in quick)-min(b[3] for b in quick)<=5, quick
            assert all(quick[i][2]<=quick[i+1][0] for i in range(2)), quick
            capture("glass-contact-profile-actions")
            # Tap the full displayed peer ID, then paste in the real chat
            # composer. This checks the clipboard value rather than a toast.
            tap("@smoke_peer")
            tap("Написать")
            attach=bounds("Прикрепить")
            emoji=bounds("Эмодзи")
            x,y=(emoji[2]+attach[0])//2,(attach[1]+attach[3])//2
            shell("input","tap",str(x),str(y))
            def copied_peer_in_draft(timeout):
                deadline=time.monotonic()+timeout
                while time.monotonic()<deadline:
                    try:
                        for n in nodes():
                            if ("EditText" in n.get("class","") or n.get("editable")=="true") and n.get("text")=="@smoke_peer":
                                return True
                    except (subprocess.CalledProcessError, ET.ParseError):
                        pass
                    time.sleep(.25)
                return False
            try:
                shell("input","keycombination","113","50")  # Ctrl+V
            except subprocess.CalledProcessError:
                pass
            if not copied_peer_in_draft(4):
                # Fallback for a device where the hardware shortcut is not
                # handled by the Compose IME: use the actual system Paste menu.
                attach=bounds("Прикрепить")
                emoji=bounds("Эмодзи")
                x,y=(emoji[2]+attach[0])//2,(attach[1]+attach[3])//2
                shell("input","swipe",str(x),str(y),str(x),str(y),"700")
                try:
                    find("Paste",timeout=4)
                    tap("Paste")
                except AssertionError:
                    tap("Вставить")
                assert copied_peer_in_draft(8), "Peer ID was not copied verbatim to the clipboard"
            capture("glass-contact-peer-id-pasted")
            # Keep the synthetic draft unsent and remove it before continuing.
            shell("input","keyevent","123")  # MOVE_END
            shell("input","keyevent",*(["67"]*len("@smoke_peer")))
            assert not any(n.get("text","").strip() not in ("", "Сообщение") for n in nodes()
                           if "EditText" in n.get("class","") or n.get("editable")=="true"), "Synthetic clipboard test draft did not clear"
            tap("Назад")
            find("@smoke_peer")
            back()
            find("Пригласить друзей")
            tap("Профиль")
            find("Smoke User")
            find("Ваши разделы")
            capture("glass-profile")
            assert_main_nav_geometry()
            profile_title=top_title_geometry("Профиль")
            titles=[settings_title,chats_title,contacts_title,profile_title]
            assert max(t[1] for t in titles)-min(t[1] for t in titles)<=4, f"Inconsistent main toolbar text heights: {titles}"
            tap("Звонки")
            find("Звонков пока не было")
            find("Пропущенные")
            capture("glass-calls")
            back()
            # Gallery regression: seed a real tiny synthetic MP4 in the emulator's
            # MediaStore and select it in Android's photo picker. The server fixture
            # is loopback-only, so no real recipient can receive the test message.
            clip = OUT / "BAG-smoke-video.mp4"
            # Independently generated 60-second portrait H.264 baseline test clip.
            # Its 3:4 aspect ratio differs from the initial 16:9 viewer layout;
            # rendering a thumbnail alone cannot satisfy the playback test below.
            clip.write_bytes(SMOKE_CHAT_VIDEO)
            assert 0 < clip.stat().st_size < 2_000_000
            shell("mkdir", "-p", "/sdcard/DCIM/Camera")
            adb("push", str(clip), "/sdcard/DCIM/Camera/BAG-smoke-video.mp4")
            shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
                  "-d", "file:///sdcard/DCIM/Camera/BAG-smoke-video.mp4")
            for _ in range(15):
                media = shell("content", "query", "--uri", "content://media/external/video/media", "--projection", "_display_name:duration")
                if "BAG-smoke-video.mp4" in media:
                    break
                time.sleep(1)
            else:
                raise AssertionError("Synthetic video was not indexed by MediaStore")
            tap("Чаты")
            tap("Smoke Peer")
            tap("Прикрепить")
            find("BAG-smoke-video.mp4", timeout=30)
            capture("gallery-direct-grid")
            tap("BAG-smoke-video.mp4")
            find("Отправить · 1")
            capture("gallery-selected-video")
            tap("Отправить · 1")
            find("Предпросмотр", timeout=30)
            find("Отправить медиа")
            find("Оригинал · до 100 МБ")
            capture("gallery-local-preview")
            assert not any(name.endswith(".mp4") for name in shell("run-as",PACKAGE,"ls","files/att").splitlines())
            tap("Отменить отправку")
            find("Прикрепить")
            assert not any(name.endswith(".mp4") for name in shell("run-as",PACKAGE,"ls","files/att").splitlines())
            tap("Прикрепить")
            tap("BAG-smoke-video.mp4")
            tap("Отправить · 1")
            find("Предпросмотр", timeout=30)
            tap("Подпись")
            shell("input","text","VideoCaption")
            back()
            capture("gallery-video-caption")
            tap("Отправить медиа")
            find("VideoCaption", timeout=35)
            # The newly sent local clip is visible at the end of this chat.
            # Verify a real bounded decoder starts muted, not merely its thumbnail.
            find("Автопредпросмотр видео без звука", timeout=18)
            capture("gallery-video-autoplay")
            # Direct MediaStore selection must retain the actual video bytes.
            find(".mp4", timeout=25)
            find("1:00")
            find("Без звука")
            capture("gallery-video-message")
            stored = [name for name in shell("run-as", PACKAGE, "ls", "files/att").splitlines() if name.endswith(".mp4")]
            assert len(stored) == 1, f"Expected exactly one queued video, found {stored}"
            find("в очереди: 1")
            find("Ожидает подтверждения сервера")
            imported = adb("exec-out", "run-as", PACKAGE, "cat", "files/att/" + stored[0])
            assert imported == clip.read_bytes(), "Gallery video bytes changed or were corrupted"
            tap("BAG-smoke-video.mp4")
            find("Просмотр файла")
            find("Просмотр видео", timeout=20)
            def playback_sample(expected):
                # nodes() returns a single-pass XML iterator. Materialize one coherent
                # accessibility snapshot: the elapsed timer precedes the play/pause
                # button, and repeated scans must not consume either element.
                snapshot = list(nodes())
                controls = [n for n in snapshot if n.get("content-desc") == expected]
                assert len(controls) == 1, "Playback unexpectedly changed state: " + expected
                elapsed = [n.get("content-desc","").split(": ",1)[1] for n in snapshot
                           if n.get("content-desc","").startswith("Позиция воспроизведения: ")]
                assert len(elapsed) == 1, (f"Expected one playback timer, got {elapsed}; "
                                           f"labels: {[(n.get('text'), n.get('content-desc')) for n in snapshot]}")
                mins, secs = map(int, elapsed[0].split(":"))
                return mins * 60 + secs, controls[0]
            def press_control(node):
                x1,y1,x2,y2=map(int,re.findall(r"\d+",node.attrib["bounds"]))
                shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))
            find("Пауза", timeout=12)
            t1,_ = playback_sample("Пауза")
            time.sleep(3)
            t2, pause_control = playback_sample("Пауза")
            assert t2 >= t1 + 2 and t2 >= 3, (t1,t2,"video stopped or restarted early")
            capture("viewer-video-playing")
            press_control(pause_control)
            paused, _ = playback_sample("Воспроизвести")
            time.sleep(2)
            still_paused, resume_control = playback_sample("Воспроизвести")
            assert still_paused == paused and paused >= t2, (paused,still_paused,t2)
            press_control(resume_control)
            time.sleep(2)
            resumed, _ = playback_sample("Пауза")
            assert resumed >= paused + 1, (resumed,paused,"video did not resume from current position")
            capture("viewer-video-resumed")
            tap("Закрыть просмотр")
            find("Прикрепить")
            # External app sends a genuine scoped URI grant (the adb Intent
            # parser does not reliably migrate EXTRA_STREAM to ClipData).
            from android_share_fixture import install_share_fixture, PACKAGE as GALLERY_PACKAGE
            install_share_fixture(clip, adb)
            prior_files = {name for name in shell("run-as",PACKAGE,"ls","files/att").splitlines() if name.endswith(".mp4")}
            assert len(prior_files)==1, "Expected exactly one original queued attachment"
            sender = f"{GALLERY_PACKAGE}/.ShareActivity"
            # No-grant attempt must fail closed before showing any recipients.
            print(shell("am","start","-W","-n",sender,"--ez","without_grant","true"), flush=True)
            find("Поделиться через BAG")
            find("Галерея не предоставила безопасный доступ")
            capture("external-share-invalid-grant")
            tap("Закрыть")
            # Grant from the actual independent gallery UID; then cancel once.
            print(shell("am","start","-W","-n",sender), flush=True)
            find("Поделиться через BAG")
            find("Кому отправить?", timeout=35)
            tap("Smoke Peer")
            tap("Отмена")
            assert {name for name in shell("run-as",PACKAGE,"ls","files/att").splitlines() if name.endswith(".mp4")} == prior_files
            print(shell("am","start","-W","-n",sender), flush=True)
            find("Поделиться через BAG")
            find("Кому отправить?", timeout=35)
            capture("external-share-chooser")
            tap("Smoke Peer")
            find("Отправить")
            capture("external-share-confirm")
            tap("Отправить")
            find("Прикрепить",timeout=35)
            capture("external-share-complete")
            find("в очереди: 2",timeout=25)
            added_files = {name for name in shell("run-as",PACKAGE,"ls","files/att").splitlines() if name.endswith(".mp4")} - prior_files
            assert len(added_files)==1, f"Expected one distinct shared video, found {added_files}"
            assert adb("exec-out","run-as",PACKAGE,"cat","files/att/"+next(iter(added_files))) == clip.read_bytes(), "Shared MP4 bytes changed"
            time.sleep(1.5)
            shell("am","force-stop",PACKAGE)
            shell("am","start","-W","-n",f"{PACKAGE}/.MainActivity","--es","chat","smoke_peer")
            find("BAG-smoke-video.mp4")
            find("в очереди: 2")
    except Exception:
        capture("failure")
        try:
            shell("uiautomator", "dump", "/sdcard/bag-smoke.xml")
            (OUT / "failure-ui.xml").write_bytes(adb("exec-out", "cat", "/sdcard/bag-smoke.xml"))
        except subprocess.CalledProcessError:
            pass
        (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", "-t", "4000"))
        crash = adb("logcat", "-b", "crash", "-d")
        (OUT / "crash.txt").write_bytes(crash)
        print(crash.decode("utf-8", errors="replace")[-18000:], flush=True)
        try:
            print(shell("dumpsys", "activity", "exit-info", PACKAGE)[-10000:], flush=True)
        except subprocess.CalledProcessError:
            pass
        raise
    print("OK: "+phase+" phase: "+("chat, attachments, stickers, round video cancellation, sequential stories, permissions" if phase=="garden" else "multi-selection, animated emoji picker, poll composer and voting" if phase=="features" else "in-app photo/PDF/text/general-file viewers and deferred offline card" if phase=="media" else "composer draft/send, call actions, gallery camera and location privacy" if phase=="social" else "consent-gated KLIPY categories, single direct share, inline animated GIF and revoke" if phase=="klipy" else "fullscreen story editor, attachment sheet size/scroll, matching toolbars, optical Liquid Glass and direct gallery video and viewer"))
    shell("am", "force-stop", PACKAGE)

if __name__ == "__main__":
    main()
