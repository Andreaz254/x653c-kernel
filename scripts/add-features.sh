#!/bin/bash
# Add out-of-tree features to the prepared kernel source (stock config builds).
# Usage: scripts/add-features.sh <kernel-src-dir>
# Fetched by commit hash (git verifies the content) or by SHA-256.
#   exFAT      arter97/exfat-linux, Samsung's mainline driver for 4.9+
#   WireGuard  the official wireguard-linux-compat (3.10 - 5.5)
#   zstd       lib/zstd + crypto glue from Linux 4.18 (zram compressor)
set -euo pipefail
K=$(realpath "$1")
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT

fetch() { # <name> <repo> <commit>
  git init -q "$W/$1"
  git -C "$W/$1" remote add origin "$2"
  git -C "$W/$1" fetch -q --depth=1 origin "$3"
}

fetch exfat https://github.com/arter97/exfat-linux 034f47d607c441e7fb5be3eb71d7a289ef76bc0c
git -C "$W/exfat" checkout -q FETCH_HEAD
mkdir "$K/fs/exfat"
cp "$W"/exfat/{Kconfig,Makefile,LICENSE,*.c,*.h} "$K/fs/exfat/"
# Before 4.18 inode times are struct timespec. On 64-bit that is the same type
# as timespec64, which is all the "4.9 support" upstream covers; not on ARM32.
sed -i 's/struct timespec64/struct timespec/g' "$K"/fs/exfat/*.[ch]
sed -i '/^source "fs\/fat\/Kconfig"/a source "fs/exfat/Kconfig"' "$K/fs/Kconfig"
sed -i '/^obj-$(CONFIG_FAT_FS)/a obj-$(CONFIG_EXFAT_FS)	+= exfat/' "$K/fs/Makefile"

fetch wg https://git.zx2c4.com/wireguard-linux-compat 3d3c92b4711b42169137b2ddf42ed4382e2babdf
git -C "$W/wg" checkout -q FETCH_HEAD
cp -r "$W/wg/src" "$K/net/wireguard"
# Later 4.9 stable releases define this; 4.9.117 does not. compat.h is
# force-included in every WireGuard file.
sed -i '0,/^#include <linux\/version.h>$/s//&\n\n#ifndef fallthrough\n#define fallthrough do {} while (0)\n#endif/' "$K/net/wireguard/compat/compat.h"
grep -q '^#define fallthrough' "$K/net/wireguard/compat/compat.h"
sed -i '/^obj-$(CONFIG_NETFILTER)/a obj-$(CONFIG_WIREGUARD)	+= wireguard/' "$K/net/Makefile"
sed -i '/^if INET$/a source "net/wireguard/Kconfig"' "$K/net/Kconfig"

# Single files, checked against scripts/zstd-linux-4.18.sha256 (a git fetch
# of the whole kernel tree for 20 files is slow).
SUMS=$(dirname "$(realpath "$0")")/zstd-linux-4.18.sha256
mkdir "$W/linux"
while read -r _ f; do
  printf 'url = "https://raw.githubusercontent.com/torvalds/linux/v4.18/%s"\noutput = "%s"\n' "$f" "$f"
done < "$SUMS" > "$W/curl.cfg"
(cd "$W/linux" && curl -sSfL --retry 5 --create-dirs --parallel -K "$W/curl.cfg" && sha256sum -c --quiet "$SUMS")
cp -r "$W"/linux/{lib,include,crypto} "$K/"
# Built in, the two upstream objects would both contain the common code and
# clash at link time. CRYPTO_ZSTD always selects both: make them one object.
cat > "$K/lib/zstd/Makefile" <<'M'
obj-$(CONFIG_ZSTD_COMPRESS) += zstd_lib.o

ccflags-y += -O3

zstd_lib-y := fse_compress.o huf_compress.o compress.o \
	      huf_decompress.o decompress.o \
	      entropy_common.o fse_decompress.o zstd_common.o
M
# 4.9 has no scomp API (4.10): keep only the plain compressor, which zram uses.
python3 - "$K/crypto/zstd.c" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p).read()
def cut(pattern, repl=''):
    global s
    s, n = re.subn(pattern, repl, s, flags=re.S)
    assert n == 1, (n, pattern)
cut(r'#include <crypto/internal/scompress\.h>\n')
cut(r'static void \*zstd_alloc_ctx\(.*?\n}\n\n')
cut(r'static void zstd_free_ctx\(.*?\n}\n\n')
cut(r'static int zstd_scompress\(.*?\n}\n\n')
cut(r'static int zstd_sdecompress\(.*?\n}\n\n')
cut(r'static struct scomp_alg scomp = \{.*?\n};\n\n')
cut(r'static int __init zstd_mod_init\(void\)\n\{.*?\n}\n',
    'static int __init zstd_mod_init(void)\n{\n\treturn crypto_register_alg(&alg);\n}\n')
cut(r'\tcrypto_unregister_scomp\(&scomp\);\n')
assert 'scomp' not in s, 'scomp code left'
open(p, 'w').write(s)
PY
sed -i '0,/^config LZ4_DECOMPRESS$/s//config XXHASH\n\ttristate\n\nconfig ZSTD_COMPRESS\n\tselect XXHASH\n\ttristate\n\nconfig ZSTD_DECOMPRESS\n\tselect XXHASH\n\ttristate\n\nconfig LZ4_DECOMPRESS/' "$K/lib/Kconfig"
cat >> "$K/lib/Makefile" <<'M'

obj-$(CONFIG_XXHASH)	+= xxhash.o
obj-$(CONFIG_ZSTD_COMPRESS) += zstd/
M
sed -i 's/^config CRYPTO_LZ4HC$/config CRYPTO_ZSTD\n\ttristate "Zstd compression algorithm"\n\tselect CRYPTO_ALGAPI\n\tselect ZSTD_COMPRESS\n\tselect ZSTD_DECOMPRESS\n\thelp\n\t  This is the zstd algorithm (backport from 4.18).\n\n&/' "$K/crypto/Kconfig"
echo 'obj-$(CONFIG_CRYPTO_ZSTD) += zstd.o' >> "$K/crypto/Makefile"

# Fail here, not in a silently feature-less kernel, if an anchor ever moves.
grep -q 'fs/exfat/Kconfig' "$K/fs/Kconfig"
grep -q 'exfat/' "$K/fs/Makefile"
grep -q 'wireguard/' "$K/net/Makefile"
grep -q 'net/wireguard/Kconfig' "$K/net/Kconfig"
grep -q '^config ZSTD_COMPRESS' "$K/lib/Kconfig"
grep -q '^config CRYPTO_ZSTD' "$K/crypto/Kconfig"
echo "features added: exfat wireguard zstd"
