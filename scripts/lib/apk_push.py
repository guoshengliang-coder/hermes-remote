"""Verify the four Android Firebase constants without exposing dex contents or input values."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from android_release_error import report_error


def verified(apk, config, dexdump):
    source = Path(config).read_text(encoding="utf-8")
    expected = {}
    for name in ("FCM_API_KEY", "FCM_PROJECT_ID", "FCM_APP_ID", "FCM_SENDER_ID"):
        match = re.search(rf'^\s*public static final String {name} = "([^"]+)";\s*$', source, re.M)
        if not match:
            return False
        value = match[1]
        if not value.strip() or os.getenv("HERMES_" + name, value).strip() != value:
            return False
        expected[name] = value

    actual = {}
    # Stream the dump. Never include tool output, even on failure.
    with subprocess.Popen([dexdump, apk], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as proc:
        inside = False
        field = None
        for data in proc.stdout:
            line = data.decode("utf-8", errors="replace")
            key, _, raw = line.partition(":")
            key, raw = key.strip(), raw.strip()
            if key == "Class descriptor":
                inside = raw == "'Lcom/hermes/client/BuildConfig;'"
                field = None
            elif inside and key == "name":
                field = raw.strip("'")
            elif inside and key == "value" and field in expected:
                actual[field] = json.loads(raw)
                field = None
        return proc.wait() == 0 and actual == expected


if __name__ == "__main__":
    try:
        ok = verified(*sys.argv[1:])
    except (OSError, ValueError, TypeError, subprocess.SubprocessError):
        ok = False
    if not ok:
        report_error("push", "check_failed")
        sys.exit(1)
    print("FCM_CONFIG_OK")
