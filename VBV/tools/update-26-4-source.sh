#!/usr/bin/env bash
# Refresh the ready-to-compile VBV/26-4-SOURCE snapshot from a generated Eaglercraft 26.4.1 project.
#
# Usage:
#   update-26-4-source.sh <generated project directory> [snapshot directory]
#
# <generated project directory> is the output of VBV/tools/build-26.4-src.sh followed by
# VBV/patch/apply_vbv_patch_26_4.py. The snapshot gets everything the project holds except the
# decompiled sources (source/), receipt.json, vineflower.log, both sounds.epk archives and build
# output, .gradle and node_modules. target_teavm/build/web/music.epk is kept because the fast
# compile workflow builds from the snapshot without the patcher. Always set VBV_CLIENT_VERSION
# when you generate the project (2.0.0 for the snapshot) so the build stamp in
# target_teavm*/src/web/index.html matches the snapshot's version.
set -Eeuo pipefail

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
  echo "usage: $0 <generated project directory> [snapshot directory]" >&2
  exit 2
fi

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$SCRIPT_DIR/../.." && pwd)
if [ ! -d "$1" ]; then echo "error: generated project not found: $1" >&2; exit 1; fi
GEN=$(cd "$1" && pwd)
if [ "$#" -eq 2 ]; then
  if [ ! -d "$2" ]; then echo "error: snapshot directory not found: $2" >&2; exit 1; fi
  SNAP=$(cd "$2" && pwd)
else
  SNAP="$REPO/VBV/26-4-SOURCE"
fi

case "$SNAP" in
  /|//) echo "error: snapshot path must not be the filesystem root" >&2; exit 1 ;;
esac
if [ "$GEN" = "$SNAP" ] || [ "${GEN#"$SNAP"/}" != "$GEN" ] || [ "${SNAP#"$GEN"/}" != "$SNAP" ]; then
  echo "error: the generated project and the snapshot must be separate directories" >&2
  exit 1
fi
for required in game/src/main/java target_teavm/build/web/music.epk; do
  if [ ! -e "$GEN/$required" ]; then
    echo "error: $GEN is not a generated 26.4.1 project (missing $required)" >&2
    exit 1
  fi
done
if [ ! -f "$SNAP/game/build.gradle.kts" ] || [ ! -f "$SNAP/package.json" ]; then
  echo "error: $SNAP is not the VBV/26-4-SOURCE snapshot" >&2
  exit 1
fi

STAGE=$(mktemp -d "${TMPDIR:-/tmp}/vbv-26-4-source.XXXXXX")
LOG="${STAGE}.rsync"
CHANGED_LOG="${STAGE}.changed"
trap 'rm -rf "$STAGE" "$LOG" "$CHANGED_LOG"' EXIT

# First matching rsync rule wins: the music archive stays, every other build output is left out.
rsync -a \
  --include '/target_teavm/' \
  --include '/target_teavm/build/' \
  --include '/target_teavm/build/web/' \
  --include '/target_teavm/build/web/music.epk' \
  --exclude '/target_teavm/build/**' \
  --exclude '/source/' \
  --exclude '/receipt.json' \
  --exclude '/vineflower.log' \
  --exclude 'build/' \
  --exclude '.gradle/' \
  --exclude 'node_modules/' \
  --exclude '__pycache__/' \
  --exclude 'sounds.epk' \
  "$GEN/" "$STAGE/"

for required in game/src/main/java target_teavm/build/web/music.epk target_teavm/src/web/index.html target_teavm_wasm_gc/src/web/index.html; do
  if [ ! -e "$STAGE/$required" ]; then
    echo "error: the generated project is missing $required after pruning" >&2
    exit 1
  fi
done
for forbidden in source receipt.json vineflower.log target_teavm/build/web/sounds.epk target_teavm_wasm_gc/build/web/sounds.epk; do
  if [ -e "$STAGE/$forbidden" ]; then
    echo "error: a pruned path is still staged: $forbidden" >&2
    exit 1
  fi
done

echo "Replacing $SNAP with the generated project"
# --checksum compares file contents, so timestamp-only differences are not reported
# as changes. --delete-excluded makes the snapshot match the rules above exactly:
# anything the snapshot should not hold (a stray sounds.epk, source/ or build/ folder)
# is removed.
rsync -a --checksum --delete --delete-excluded --itemize-changes "$STAGE/" "$SNAP/" > "$LOG"
awk '/^\*deleting/ || /^[<>]f/ || /^cL/' "$LOG" > "$CHANGED_LOG"
CHANGED=$(grep -c . "$CHANGED_LOG" || true)
if [ "$CHANGED" -eq 0 ]; then
  echo "The snapshot already matches the generated project."
  exit 0
fi
echo "The snapshot changed ($CHANGED paths):"
head -n 60 "$CHANGED_LOG"
if [ "$CHANGED" -gt 60 ]; then
  echo "... $CHANGED paths in total"
fi
echo "Review the result with: git -C \"$REPO\" status --short VBV/26-4-SOURCE"
