#!/usr/bin/env bash
# Re-vendor the pet-core Java client (MIT, Preponderous-Software/pet-core) from a checkout.
# Usage: vendor/pet-core/update.sh [/path/to/pet-core]   (the files are copied verbatim, never edited)
set -euo pipefail
SRC="${1:-/root/pet-core}"
HERE="$(cd "$(dirname "$0")" && pwd)"
rm -f "$HERE"/src/*.java
cp "$SRC"/clients/java/src/main/java/preponderous/petcore/*.java "$HERE/src/"
[ -f "$SRC/LICENSE" ] && cp "$SRC/LICENSE" "$HERE/LICENSE"
git -C "$SRC" rev-parse HEAD > "$HERE/PIN"
(cd "$HERE" && sha256sum src/*.java > SHA256SUMS)
echo "vendored pet-core $(cat "$HERE/PIN")"
