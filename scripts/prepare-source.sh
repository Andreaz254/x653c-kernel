#!/bin/bash
# Prepare the MediaTek MT6761 4.9 base source for building.
# Usage: scripts/prepare-source.sh <kernel-src-dir> <this-repo-dir>
set -euo pipefail
K=$(realpath "$1")
R=$(realpath "$2")
cd "$K"

# 1. DrvGen.py is Python 2; make it use whatever "python" is on PATH (py2 in CI).
sed -i '1s|^#!.*python.*|#!/usr/bin/env python|' tools/dct/DrvGen.py

# 2. The DTS files include <dt-bindings/...>, which needs this symlink.
mkdir -p arch/arm/boot/dts/include
ln -sfn ../../../../../include/dt-bindings arch/arm/boot/dts/include/dt-bindings

# 3. MT6761 reuses the MT6765 drivers. The upload lost the mt6761 -> mt6765
#    links, so recreate one for every mt6765 driver dir lacking an mt6761 sibling.
find drivers -type d -name mt6765 | while read -r d; do
  p=$(dirname "$d")
  if [ ! -e "$p/mt6761" ]; then
    ln -sn mt6765 "$p/mt6761"
    echo "symlink: $p/mt6761 -> mt6765"
  fi
done

# 4. New files for the X653C (board .dts/.dws, panel drivers, ...) live in
#    overlay/ with the same paths as in the kernel tree.
if [ -n "$(find "$R/overlay" -type f ! -name .gitkeep)" ]; then
  echo "copying overlay/"
  (cd "$R/overlay" && find . -type f ! -name .gitkeep -exec cp --parents -v {} "$K" \;)
fi

# 5. Changes to existing files are kept as patches, applied in name order.
for p in "$R"/patches/*.patch; do
  [ -e "$p" ] || continue
  echo "applying $(basename "$p")"
  git apply --verbose "$p"
done
