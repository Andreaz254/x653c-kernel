# Infinix X653C kernel

Custom kernel port for the Infinix X653C (MT6761 / Helio A22, 32-bit ARM, Linux 4.9.117), built on the
MediaTek base source [android_kernel_mediatek_mt6761-62-4.9](https://github.com/mediatek-android-development/android_kernel_mediatek_mt6761-62-4.9).

| Path | What |
|---|---|
| `.github/workflows/build.yml` | Builds `zImage-dtb` (Actions → Build kernel → Run workflow) |
| `scripts/prepare-source.sh` | Fixes the base source (Python 2 script, dt-bindings link, mt6761→mt6765 driver links) |
| `configs/x653c_stock.config` | The phone's stock `/proc/config.gz` |
| `overlay/` | New files copied into the kernel tree at the same path (board .dts/.dws, panel drivers) |
| `patches/` | Changes to existing kernel files, applied in name order |

Config choices: `reference` (MediaTek reference board, builds, **do not flash**) and `stock` (X653C, being ported).

## Device tree

`overlay/arch/arm/boot/dts/mt6761.dts` (base, appended to zImage) and `x653c_h6114go.dts` (board overlay, dtbo) are
decompiled from the phone's stock boot.img DTB and dtbo partition. Built with the kernel's own `dtc_overlay`, they
reproduce the stock blobs byte for byte (SHA-1 9d3f864f… and 97438267…).
