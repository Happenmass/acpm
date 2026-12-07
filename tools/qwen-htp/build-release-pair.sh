#!/usr/bin/env bash
# Build the universal release APK with multi-SoC QAIRT runtimes and no bundled Qwen weights.
set -euo pipefail
out=${1:?Usage: build-release-pair.sh OUTPUT_DIRECTORY [Gradle options]}
shift
mkdir -p "$out"
out=$(cd "$out" && pwd)
root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"
./gradlew :sample:assembleRelease "$@" -PagentBackends=pi,codex -PspeechHtp
apk=sample/build/outputs/apk/release/sample-release-unsigned.apk
python3 - "$apk" <<'PYTHON'
import json, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    manifest = json.loads(apk.read("assets/qwen-htp-manifest.json"))
    if manifest.get("schemaVersion") != 2:
        raise SystemExit("Expected schemaVersion 2 in qwen-htp-manifest.json")
    if any(name.startswith("assets/speech-models/qwen/") for name in apk.namelist()):
        raise SystemExit("Release APK must not bundle Qwen weights")
PYTHON
cp "$apk" "$out/android-agent-sdk-unsigned.apk"
