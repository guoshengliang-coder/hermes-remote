#!/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_DIR="$ROOT/android"
GRADLE_FILE="$ANDROID_DIR/app/build.gradle.kts"
ANDROID_README="$ANDROID_DIR/README.md"

read_version() {
  python3 - "$GRADLE_FILE" "$1" <<'PY'
import re
import sys

text = open(sys.argv[1], encoding="utf-8").read()
key = sys.argv[2]
pattern = rf'^val\s+{re.escape(key)}\s*=\s*(?:"([^"]+)"|(\d+))\s*$'
match = re.search(pattern, text, re.MULTILINE)
if not match:
    raise SystemExit(f"missing {key} in {sys.argv[1]}")
print(match.group(1) or match.group(2))
PY
}

VERSION_NAME="$(read_version appVersionName)"
VERSION_CODE="$(read_version appVersionCode)"
EXPECTED_CERT_SHA256="$(python3 - "$GRADLE_FILE" <<'PY'
import re
import sys

text = open(sys.argv[1], encoding="utf-8").read()
match = re.search(
    r'expectedDebugCertificateSha256\s*=\s*"([0-9A-Fa-f]+)"',
    text,
    re.MULTILINE,
)
if not match:
    raise SystemExit("missing expectedDebugCertificateSha256 in build.gradle.kts")
print(match.group(1).lower())
PY
)"
ARTIFACT="$ANDROID_DIR/app/build/outputs/apk/distribution/debug/Hermes-Remote-${VERSION_NAME}-debug.apk"
REQUIRE_MISSIONGO_CONFIG="${APK_REQUIRE_MISSIONGO_CONFIG:-1}"
# This is always a distribution gate. Plain Gradle is the credential-free development path.
[[ "$REQUIRE_MISSIONGO_CONFIG" == 1 ]] || {
  python3 "$ROOT/scripts/lib/android_release_error.py" configuration invalid_distribution_mode
  exit 1
}

python3 - "$ANDROID_README" "$VERSION_NAME" <<'PY'
import sys

path, version = sys.argv[1:]
text = open(path, encoding="utf-8").read()
required = [
    f"Version {version}",
    f"Hermes-Remote-{version}-debug.apk",
]
missing = [value for value in required if value not in text]
if missing:
    raise SystemExit(f"android/README.md missing release references: {', '.join(missing)}")
PY

git -C "$ROOT" diff --check
# Verify the actual Gradle configuration, with its property-file/environment precedence, before
# unit tests or compilation. No configuration-cache reuse and no credential-bearing diagnostics.
if ! (
  cd "$ANDROID_DIR"
  ./gradlew :app:verifyMissionGoConfiguration --no-configuration-cache --console=plain > /dev/null 2>&1
); then
  python3 "$ROOT/scripts/lib/android_release_error.py" configuration gradle_configuration_check_failed
  exit 1
fi
if ! (
  cd "$ANDROID_DIR"
  ./gradlew :app:verifyPushConfiguration --no-configuration-cache --console=plain > /dev/null 2>&1
); then
  python3 "$ROOT/scripts/lib/android_release_error.py" push gradle_configuration_check_failed
  exit 1
fi
(
  cd "$ANDROID_DIR"
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:verifyMissionGoConfiguration :app:verifyPushConfiguration --no-configuration-cache --console=plain
)
# Assigned only after both the Gradle check AND the artifact-level check below pass.

if [[ ! -f "$ARTIFACT" ]]; then
  echo "Versioned artifact missing: $ARTIFACT" >&2
  exit 1
fi

SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
AAPT="$(python3 - "$SDK_ROOT" <<'PY'
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "build-tools"
candidates = sorted(root.glob("*/aapt"), reverse=True)
if not candidates:
    raise SystemExit(f"aapt not found under {root}")
print(candidates[0])
PY
)"
APKSIGNER="${AAPT%/aapt}/apksigner"
BADGING="$(mktemp)"
SIGNING="$(mktemp)"
trap 'rm -f "$BADGING" "$SIGNING"' EXIT
"$AAPT" dump badging "$ARTIFACT" > "$BADGING"

# Verifies the package identity and reports the minSdk the APK itself declares, so publication
# metadata always describes the real archive instead of a constant.
MIN_SDK="$(python3 "$ROOT/scripts/lib/apk_badging.py" "$BADGING" com.hermes.remote "$VERSION_NAME" "$VERSION_CODE")"

"$APKSIGNER" verify --print-certs "$ARTIFACT" > "$SIGNING"
ACTUAL_CERT_SHA256="$(python3 "$ROOT/scripts/lib/apk_signing.py" "$SIGNING")"
if [[ "$ACTUAL_CERT_SHA256" != "$EXPECTED_CERT_SHA256" ]]; then
  echo "APK signing certificate mismatch: got $ACTUAL_CERT_SHA256, expected $EXPECTED_CERT_SHA256" >&2
  exit 1
fi
# The in-app feedback entry is invisible unless the APK carries both MissionGo values. Read the
# generated BuildConfig that fed this compilation, then prove both constants are present in the
# artifact. Passing either credential on argv would expose it through the process list.
BUILD_CONFIG="$ANDROID_DIR/app/build/generated/source/buildConfig/debug/com/hermes/client/BuildConfig.java"
python3 "$ROOT/scripts/lib/apk_feedback.py" "$ARTIFACT" "$BUILD_CONFIG"
python3 "$ROOT/scripts/lib/apk_push.py" "$ARTIFACT" "$BUILD_CONFIG" "${AAPT%/aapt}/dexdump"
MISSIONGO_CONFIGURED=true

if command -v shasum >/dev/null 2>&1; then
  SHA_LINE="$(shasum -a 256 "$ARTIFACT")"
else
  SHA_LINE="$(sha256sum "$ARTIFACT")"
fi
SHA256="${SHA_LINE%% *}"
# Keep the release gate portable across macOS (local builds) and Linux (CI).
BYTES="$(python3 - "$ARTIFACT" <<'PY'
import os
import sys

print(os.stat(sys.argv[1]).st_size)
PY
)"

echo
echo "APK_RELEASE_OK"
echo "VERSION_NAME=$VERSION_NAME"
echo "VERSION_CODE=$VERSION_CODE"
echo "ARTIFACT=$ARTIFACT"
echo "MIN_SDK=$MIN_SDK"
echo "BYTES=$BYTES"
echo "CERT_SHA256=$ACTUAL_CERT_SHA256"
echo "SHA256=$SHA256"
echo "MISSIONGO_CONFIGURED=$MISSIONGO_CONFIGURED"

if [[ -n "${APK_RELEASE_METADATA_FILE:-}" ]]; then
  umask 077
  python3 - "$APK_RELEASE_METADATA_FILE" "$VERSION_NAME" "$VERSION_CODE" "$ARTIFACT" "$BYTES" "$ACTUAL_CERT_SHA256" "$SHA256" "$MIN_SDK" "$MISSIONGO_CONFIGURED" <<'PY'
import json, os, sys, tempfile
target, name, code, artifact, size, cert, sha, min_sdk, missiongo_configured = sys.argv[1:]
directory = os.path.dirname(os.path.abspath(target))
fd, temporary = tempfile.mkstemp(dir=directory, prefix='.apk-release-', text=True)
try:
    with os.fdopen(fd, 'w', encoding='utf-8') as stream:
        json.dump({'gate':'APK_RELEASE_OK','versionName':name,'versionCode':int(code),'artifact':artifact,'sizeBytes':int(size),'certificateSha256':cert,'sha256':sha,'minSdk':int(min_sdk),'fcmConfigured':True,'missionGoConfigured':missiongo_configured == 'true'}, stream)
        stream.write('\n')
    os.replace(temporary, target)
finally:
    if os.path.exists(temporary): os.unlink(temporary)
PY
fi
