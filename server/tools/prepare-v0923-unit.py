#!/usr/bin/env python3
"""Prepare (do not install) a BAG systemd drop-in without printing credentials."""
import pathlib
import re
import shlex
import sys

src = pathlib.Path("/etc/systemd/system/bag.service.d/turn.conf")
dst = pathlib.Path("/root/bag-stage-v0923/zz-bag-v0923.conf")
matches = []
for line in src.read_text().splitlines():
    line = line.strip()
    if not line.startswith("Environment="):
        continue
    for item in shlex.split(line[len("Environment="):]):
        if item.startswith("TURN_URLS="):
            matches.append(item[len("TURN_URLS="):])
if len(matches) != 1:
    sys.exit("Cannot uniquely identify the existing TURN URL list; no changes made")
urls = [x.strip() for x in matches[0].split(",") if x.strip()]
if not urls or not all(re.fullmatch(r"turns?:[A-Za-z0-9.-]+:\d+(?:\?transport=(?:udp|tcp))?", x) for x in urls):
    sys.exit("Unrecognized existing TURN endpoint format; no changes made")
extra = "turns:bag.al29bag.site:5349?transport=tcp"
if extra not in urls:
    urls.append(extra)
# Only BAG-specific settings, existing master secret and service drop-ins remain untouched.
body = "[Service]\nExecStart=\nExecStart=/opt/bag/node-v22.24.0-linux-x64/bin/node server.js\nStateDirectoryMode=0700\nEnvironment=\"TURN_URLS=" + ",".join(urls) + "\"\n"
if dst.exists():
    sys.exit("Staged drop-in already exists; no changes made")
with dst.open("x") as f:
    f.write(body)
dst.chmod(0o600)
print("Prepared", dst.name, "with", len(urls), "TURN URLs; nothing installed")
