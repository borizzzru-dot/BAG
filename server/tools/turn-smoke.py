#!/usr/bin/env python3
"""Local coturn smoke test. Never prints the shared REST secret or ephemeral password."""
import base64
import hashlib
import hmac
import pathlib
import re
import subprocess
import sys
import time

def main():
    if len(sys.argv) != 2:
        print("Usage: turn-smoke.py SERVER_ADDRESS")
        return 2
    host = sys.argv[1]
    config = pathlib.Path("/etc/turnserver.conf").read_text()
    match = re.search(r"^static-auth-secret\s*=\s*(.+)$", config, re.M)
    if not match:
        print("REST authentication unavailable")
        return 2
    secret = match.group(1).strip().encode()
    user = str(int(time.time()) + 300) + ":bag-smoke"
    password = base64.b64encode(hmac.new(secret, user.encode(), hashlib.sha1).digest()).decode()
    ok = True
    for name, port, flags in (
        ("TLS/TCP", "5349", ["-t", "-S"]),
        ("plain TCP", "3478", ["-t"]),
        ("UDP", "3478", []),
    ):
        args = ["turnutils_uclient", *flags, "-y", "-n", "5", "-m", "2",
                "-p", port, "-u", user, "-w", password, host]
        try:
            r = subprocess.run(args, text=True, capture_output=True, timeout=25)
        except subprocess.TimeoutExpired:
            print(name, "timeout")
            ok = False
            continue
        # Only report numerical test counters; never dump arbitrary process output.
        out = r.stdout + "\n" + r.stderr
        sent = re.findall(r"tot_send_msgs\s*=\s*(\d+)", out)
        received = re.findall(r"tot_recv_msgs\s*=\s*(\d+)", out)
        lost = re.findall(r"total lost packets\s*[:=]?\s*(\d+)", out, re.I)
        valid = r.returncode == 0 and bool(sent and received) and int(sent[-1]) > 0 and sent[-1] == received[-1]
        print(name, "exit", r.returncode, "sent", sent[-1:] or "unknown", "received", received[-1:] or "unknown", "lost", lost[-1:] or "unknown")
        ok &= valid
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
