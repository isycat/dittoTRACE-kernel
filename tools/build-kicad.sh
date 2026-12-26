#!/usr/bin/env bash
# Makes the kicad-cli that tools/compare-with-kicad.py holds the kernel against: KiCad at upstream/PIN with
# tools/kicad-timings.patch. The folder it is given gets the sources in kicad/ and the program at build/kicad/kicad-cli.
# Wants Ninja, CMake, a C++ compiler, glslang and the SPIR-V tools, and KiCad's libraries. Takes about 90 minutes on four cores.
set -euo pipefail
[ $# = 1 ] || { echo "Usage: tools/build-kicad.sh <folder>"; exit 2; }
root="$(cd "$(dirname "$0")/.." && pwd)"
pin="$(cat "$root/upstream/PIN")"
mkdir -p "$1"
cd "$1"
if [ ! -d kicad ]; then
    git init -q kicad
    git -C kicad fetch --depth 1 https://gitlab.com/kicad/code/kicad.git "$pin"
    git -C kicad checkout -q FETCH_HEAD
    git -C kicad apply "$root/tools/kicad-timings.patch"
fi
cmake -S kicad -B build -G Ninja -DCMAKE_BUILD_TYPE=Release -DOCC_INCLUDE_DIR=/usr/include/opencascade \
    -DKICAD_BUILD_QA_TESTS=OFF -DKICAD_INSTALL_DEMOS=OFF -DKICAD_UPDATE_CHECK=OFF -DKICAD_USE_SENTRY=OFF
ninja -C build kicad-cli pcbnew_kiface eeschema_kiface
