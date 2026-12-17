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
