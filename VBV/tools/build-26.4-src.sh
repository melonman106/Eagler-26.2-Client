#!/usr/bin/env bash
# Make an Eaglercraft 26.4.1 source project with the 26.4-SRC patcher.
#
# Usage:
#   build-26.4-src.sh <26.4-SRC checkout> <output project directory>
#
# <26.4-SRC checkout> is a clone of https://github.com/melonman106/26.4-SRC at
# the commit pinned in .github/workflows/compile-26.4.1-fast.yml; the input hashes
# below match that commit. The script
# refreshes the build folders inside that checkout, checks the pinned inputs,
# ports the 26.2 source patches to 26.4.1, runs the patcher create-dev step,
# seeds the 26.4.1 resources, applies the 26.4 web overlay, updates the Gradle
# library versions, copies the audio archives into the web targets, and moves
# the finished Gradle project to <output project directory>.
#
# Set JAVA17_HOME (or JAVA_HOME_17_X64) to a Java 17 JDK and JAVA25_HOME (or
# JAVA_HOME_25_X64) to a Java 25 JDK. Python 3, unzip and gzip must be on PATH.
set -Eeuo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <26.4-SRC checkout> <output project directory>" >&2
  exit 2
fi

if [ ! -d "$1" ]; then echo "error: 26.4-SRC checkout not found: $1" >&2; exit 1; fi
SRC_REPO=$(cd "$1" && pwd)
mkdir -p "$(dirname "$2")"
OUT_PARENT=$(cd "$(dirname "$2")" && pwd)
OUT_DIR="$OUT_PARENT/$(basename "$2")"
case "$OUT_DIR" in
  /|//) echo "error: output path must not be the filesystem root" >&2; exit 1 ;;
  "$SRC_REPO"|"$SRC_REPO"/*)
    echo "error: output path must be outside the 26.4-SRC checkout: $OUT_DIR" >&2
    exit 1 ;;
esac

if [ ! -f "$SRC_REPO/patcher/java-cli/build.sh" ] || [ ! -d "$SRC_REPO/inputs" ] \
   || [ ! -f "$SRC_REPO/tools/port_26_4.py" ]; then
  echo "error: $SRC_REPO is not a 26.4-SRC checkout" >&2
  exit 1
fi

JAVA17="${JAVA17_HOME:-${JAVA_HOME_17_X64:-}}"
JAVA25="${JAVA25_HOME:-${JAVA_HOME_25_X64:-}}"
if [ -z "$JAVA17" ] || [ ! -x "$JAVA17/bin/java" ]; then
  echo "error: set JAVA17_HOME or JAVA_HOME_17_X64 to a Java 17 JDK" >&2
  exit 1
fi
if [ -z "$JAVA25" ] || [ ! -x "$JAVA25/bin/java" ]; then
  echo "error: set JAVA25_HOME or JAVA_HOME_25_X64 to a Java 25 JDK" >&2
  exit 1
fi

if [ -e "$OUT_DIR" ]; then
  echo "error: output path already exists: $OUT_DIR" >&2
  exit 1
fi

# Pinned inputs and hashes from the 26.4-SRC workflow.
MC_26_4_SHA1="c51ee711a01fe08367403248f57ab6be85b372ac"
MC_26_4_SHA256="32a48281531d930e37901a7dda4bfa945f4ad92cbd3bd00308bfcc63a52809a1"
MC_26_4_VERSION_JSON_SHA1="2e78ccd27d8b41f8450ba452a9d47689ee544578"
MC_26_4_VERSION_JSON_SHA256="357e97fcea9159ae972397c8dcc6936b54725a203f9058f92cff145f87b4fcf2"
MC_26_2_SHA256="40896ee9f1e2bec3c934daac7e93d41e9e3d9c2f8ae0ca366d52ffbfd1afa290"
SETUP_KIT_SHA256="d8e7240fba804249eae5706a6641b3fbd783a4c09923d31d4ee4c6386a273587"
BUNDLE_26_2_SHA256="1d7de4b80e60e1dd8516ad658c644dacac51ea5e8e042fa50e4a935be8af8631"
SKELETON_SHA256="b4aaa8441cd90b77e9f3a9d687a00b29327b291233d605cf3b7bea5c0f573044"
SOUNDS_EPK_SHA256="94bc8bfcf4132c52c6d5f61f3f92e50532a6fad1f5bc901ee25a462db8ba4fc6"
MUSIC_EPK_SHA256="f01cdaf62a9686438998b11ffed5407a1b890e14960c63f71b57401d02216a4e"
EAGLER_TOOLS_SHA256="b511e114967ae8302c851d2bab995f63c8d29706bc784dba83be0d8ff8df8b15"
ASSETS_EPK_GZ_SHA256="1a63ef45775125b52ac4a3d1c1e30266346383731546f9c437a379e5443e49a3"
ASSETS_EPK_SHA256="a312c2302e50e3cc9dd532df5416fbdfdf50a39a1482f0c180c1096939a22b9e"
LANG_EPK_SHA256="20b74ccddfbc3eb1c406d93cc526e633a6338357de1d968848121aaf255b226b"

log() { echo "[26.4-src $(date +%H:%M:%S)] $*"; }
check_sha256() { printf '%s  %s\n' "$1" "$2" | sha256sum -c -; }

cd "$SRC_REPO"
export PATH="$JAVA17/bin:$JAVA25/bin:$PATH"

# Only generated build folders inside the 26.4-SRC checkout are refreshed.
log "refreshing build folders in $SRC_REPO"
rm -rf "$SRC_REPO/build-inputs" "$SRC_REPO/kit" "$SRC_REPO/build" \
       "$SRC_REPO/project-26.4" "$SRC_REPO/create-dev.log" "$SRC_REPO/compile.log"

log "checking pinned inputs"
mkdir -p build-inputs kit build/port build-inputs/26.4-epk
cp inputs/client-26.2.jar build-inputs/client-26.2.jar
cp inputs/client-26.4.jar build-inputs/client-26.4.jar
cp inputs/26.4.1.json build-inputs/26.4.1.json
check_sha256 "$MC_26_2_SHA256" build-inputs/client-26.2.jar
check_sha256 "$MC_26_4_SHA256" build-inputs/client-26.4.jar
echo "$MC_26_4_SHA1  build-inputs/client-26.4.jar" | sha1sum -c -
check_sha256 "$MC_26_4_VERSION_JSON_SHA256" build-inputs/26.4.1.json
echo "$MC_26_4_VERSION_JSON_SHA1  build-inputs/26.4.1.json" | sha1sum -c -

cp inputs/Eaglercraft-26.2-u2-Setup.jar build-inputs/u2-setup.jar
check_sha256 "$SETUP_KIT_SHA256" build-inputs/u2-setup.jar
unzip -q -o build-inputs/u2-setup.jar portable-kit.zip -d build-inputs
unzip -q -o build-inputs/portable-kit.zip -d kit
check_sha256 "$BUNDLE_26_2_SHA256" kit/source-patch-bundle.zip
check_sha256 "$SKELETON_SHA256" kit/project-skeleton-v5-teavm-runtime-verified.zip
check_sha256 "$SOUNDS_EPK_SHA256" kit/inputs/sounds.epk
check_sha256 "$MUSIC_EPK_SHA256" kit/inputs/music.epk

check_sha256 "$ASSETS_EPK_GZ_SHA256" inputs/26.4-epk/assets.epk.gz
gzip -dc inputs/26.4-epk/assets.epk.gz > build-inputs/26.4-epk/assets.epk
check_sha256 "$ASSETS_EPK_SHA256" build-inputs/26.4-epk/assets.epk
check_sha256 "$LANG_EPK_SHA256" inputs/26.4-epk/lang.tmp.epk
cp inputs/26.4-epk/lang.tmp.epk build-inputs/26.4-epk/lang.tmp.epk

log "building the patcher CLI"
(cd patcher/java-cli && chmod +x build.sh run.sh && ./build.sh)

log "porting the 26.2 source patches to 26.4.1 (decompile and merge)"
python3 tools/port_26_4.py \
  --client-26-2 build-inputs/client-26.2.jar \
  --client-26-4 build-inputs/client-26.4.jar \
  --bundle-26-2 kit/source-patch-bundle.zip \
  --resolutions tools/26.4-resolutions.zip \
  --vineflower kit/inputs/vineflower-1.12.0.jar \
  --java17 "$JAVA17/bin/java" \
  --heap-mib 4096 \
  --work build/port \
  --out-bundle build-inputs/26.4-source-patch-bundle.zip \
  --patcher-dir patcher/java-cli/src/main/java/com/eaglercraft/patcher \
  --report build/port/port-report.json 2>&1 | tee build/port/port.log
BUNDLE_SHA=$(python3 -c "import json; print(json.load(open('build/port/port-report.json'))['bundle']['sha256'])")
python3 - <<'PY'
import json
report = json.load(open('build/port/port-report.json'))
merge = report['merge']
resolutions = report.get('resolutions', {})
print('[26.4-src] port summary: conflicts=%d resolved=%d markers_left=%d bundle_files=%s' % (
    merge.get('conflict_count', 0),
    resolutions.get('files_applied', 0),
    len(resolutions.get('remaining_conflict_marker_files', [])),
    report['bundle']['counts']))
PY

log "rebuilding the patcher CLI with the 26.4.1 pins"
(cd patcher/java-cli && ./build.sh)

log "extracting the 26.4 EPK assets"
cp inputs/EaglerBinaryTools.jar build-inputs/EaglerBinaryTools.jar
check_sha256 "$EAGLER_TOOLS_SHA256" build-inputs/EaglerBinaryTools.jar
mkdir -p build/26.4-epk/assets-extracted
"$JAVA17/bin/java" -Xmx2g -jar build-inputs/EaglerBinaryTools.jar epkdecompiler \
  build-inputs/26.4-epk/assets.epk build/26.4-epk/assets-extracted >/dev/null
log "extracted $(find build/26.4-epk/assets-extracted -type f | wc -l) asset files"

log "creating the 26.4.1 source project (create-dev)"
"$JAVA25/bin/java" -Xmx2g -jar patcher/java-cli/build/eaglercraft-26.2-java-cli.jar create-dev \
  --jar build-inputs/client-26.4.jar \
  --output project-26.4 \
  --vineflower kit/inputs/vineflower-1.12.0.jar \
  --java17 "$JAVA17/bin/java" \
  --patch-bundle build-inputs/26.4-source-patch-bundle.zip \
  --expected-bundle-sha256 "$BUNDLE_SHA" \
  --project-skeleton kit/project-skeleton-v5-teavm-runtime-verified.zip \
  --expected-skeleton-sha256 "$SKELETON_SHA256" \
  --timeout-seconds 900 2>&1 | tee create-dev.log
test -f project-26.4/receipt.json
test -d project-26.4/game/src/main/java

log "seeding the 26.4.1 resources"
res=project-26.4/game/src/main/resources
mkdir -p "$res/assets"
unzip -q -o build-inputs/client-26.4.jar 'assets/*' 'data/*' 'pack.png' 'version.json' -d "$res"
cp -a build/26.4-epk/assets-extracted/assets/. "$res/assets/"
cp build-inputs/26.4-epk/lang.tmp.epk "$res/lang.tmp.epk"

log "applying the 26.4 web overlay and the 26.4.1 Gradle library versions"
python3 tools/apply_26_4_web_overlay.py --project project-26.4 --archive tools/26.4-web-overlay.zip
python3 tools/update_gradle_deps.py build-inputs/26.4.1.json project-26.4/game/build.gradle.kts

log "copying the game audio into the web targets"
mkdir -p project-26.4/target_teavm/build/web project-26.4/target_teavm_wasm_gc/build/web
cp kit/inputs/sounds.epk project-26.4/target_teavm/build/web/sounds.epk
cp kit/inputs/music.epk project-26.4/target_teavm/build/web/music.epk
cp kit/inputs/sounds.epk project-26.4/target_teavm_wasm_gc/build/web/sounds.epk

mv project-26.4 "$OUT_DIR"
log "source project ready: $OUT_DIR"
log "Java files: $(find "$OUT_DIR/game/src/main/java" -name '*.java' | wc -l); resources: $(find "$OUT_DIR/game/src/main/resources" -type f | wc -l)"
