#!/usr/bin/env python3
"""Fail closed unless the APK is installable over BAG's public release, verified and 16 KiB ready."""
import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile


def tool(name):
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    # A fixed stable SDK avoids unexpected changes to apksigner CLI output.
    binary = sdk / "build-tools" / os.environ.get("BAG_VERIFY_BUILD_TOOLS", "36.0.0") / name
    if not binary.is_file():
        raise RuntimeError(f"Android build tool not found: {binary}")
    return str(binary)


def output(*args):
    return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT)


def verify_native(apk):
    with zipfile.ZipFile(apk) as z:
        names = [n for n in z.namelist() if n.startswith("lib/") and n.endswith(".so")]
        allowed = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}
        for n in names:
            assert n.split("/")[1] in allowed, f"Unexpected ABI: {n}"
            if n.split("/")[1] not in {"arm64-v8a", "x86_64"}:
                continue
            data = z.read(n)
            assert data[:4] == b"\x7fELF" and data[4] == 2 and data[5] == 1, f"Invalid 64-bit ELF: {n}"
            eh = struct.unpack_from("<HHIQQQIHHHHHH", data, 16)
            offset, size, count = eh[4], eh[8], eh[9]
            loads = [struct.unpack_from("<IIQQQQQQ", data, offset + i * size) for i in range(count)]
            alignments = [p[-1] for p in loads if p[0] == 1]
            assert alignments and min(alignments) >= 16384, f"Not 16 KiB compatible: {n} {alignments}"
        assert all(any(n.startswith(f"lib/{abi}/") for n in names) for abi in allowed), "Required ABI missing"


def main():
    apk, tag, expected_cert = Path(sys.argv[1]), sys.argv[2], sys.argv[3].lower()
    assert re.fullmatch(r"v\d+\.\d+\.\d+", tag), "Invalid stable Android tag"
    assert apk.name == f"BAG-{tag}.apk"
    badging = output(tool("aapt"), "dump", "badging", str(apk))
    m = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    assert m and m[1] == "app.bag.messenger" and m[3] == tag[1:], "Wrong Android package or versionName"
    code = int(m[2])
    assert code > 22, "Must be newer than v0.9.3"
    assert "application-debuggable" not in badging, "Refusing debuggable release"
    sig = output(tool("apksigner"), "verify", "--verbose", "--print-certs", str(apk))
    certs = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)", sig)
    assert [c.lower() for c in certs] == [expected_cert], f"Wrong signing certificate or unreadable signer output; expected {expected_cert}, detected {certs}; cannot upgrade existing installations"
    subprocess.check_call([tool("zipalign"), "-c", "-P", "16", "4", str(apk)])
    verify_native(apk)
    size = apk.stat().st_size
    assert 0 < size <= 300 * 1024 * 1024, "Unexpected APK size"
    with apk.open("rb") as stream:
        sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
    meta = {
        "schema": 1, "packageName": m[1], "tag": tag,
        "versionName": m[3], "versionCode": code, "apk": apk.name,
        "size": size, "sha256": sha256, "signerSha256": expected_cert,
    }
    apk.with_suffix(".json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    apk.with_suffix(".sha256").write_text(f"{sha256}  {apk.name}\n", encoding="utf-8")
    print(json.dumps(meta))


if __name__ == "__main__":
    main()
