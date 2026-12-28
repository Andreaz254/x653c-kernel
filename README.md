# Infinix X653C kernel

Custom kernel port for the Infinix X653C (MT6761 / Helio A22, 32-bit ARM, Linux 4.9.117), built on the
MediaTek base source [android_kernel_mediatek_mt6761-62-4.9](https://github.com/mediatek-android-development/android_kernel_mediatek_mt6761-62-4.9).

**Only for the X653C with Android 9.** Flash from TWRP, keep a copy of your own boot partition, and expect that
things can break: this is a hobby project without any warranty. Finished kernels are under Releases.
The boot menu and the MAKELI system on top of Android are described in [os/README.md](os/README.md).

| Path | What |
|---|---|
| `.github/workflows/build.yml` | Builds `zImage-dtb` (Actions → Build kernel → Run workflow) |
| `scripts/prepare-source.sh` | Fixes the base source (Python 2 script, dt-bindings link, mt6761→mt6765 driver links) |
| `configs/x653c_stock.config` | The phone's stock `/proc/config.gz` |
| `configs/x653c_ksu.config` | KernelSU options, appended when `ksu` is ticked |
| `overlay/` | New files copied into the kernel tree at the same path (board .dts/.dws, panel drivers) |
| `patches/` | Changes to existing kernel files, applied in name order |

Config choices: `reference` (MediaTek reference board, builds, **do not flash**) and `stock` (X653C, being ported).

## Device tree

`overlay/arch/arm/boot/dts/mt6761.dts` (base, appended to zImage) and `x653c_h6114go.dts` (board overlay, dtbo) are
decompiled from the phone's stock boot.img DTB and dtbo partition. Built with the kernel's own `dtc_overlay`, they
reproduce the stock blobs byte for byte (SHA-1 9d3f864f… and 97438267…).

## Root: Magisk or KernelSU

- `ksu` unticked: `boot-x653c.img` = kernel + the Magisk ramdisk (`boot/ramdisk-magisk.cpio`).
- `ksu` ticked: `boot-x653c-ksu.img` = kernel with KernelSU built in + an empty ramdisk, like the stock
  boot.img (legacy system-as-root). Patch 0004 is reversed, so LK's `skip_initramfs` works as on stock.

KernelSU comes from [rsuntk/KernelSU](https://github.com/rsuntk/KernelSU), pinned in both workflows. It is the
only fork with a 32-bit ARM kernel hook (`KSU_TAMPER_SYSCALL_TABLE`) and an armv7 `ksud`. The kernel only trusts a
manager APK signed v2-only with our certificate: its size and SHA-256 are in `build.yml`. The key is kept outside
the repo and in the secrets `KSU_KEYSTORE_B64`/`KSU_KEYSTORE_PASS`. Install the `ksu-manager-armv7` artifact
and open it once to install `ksud`.

Tested on 24 Dec 2026: KernelSU 32733 shows "Working", `su` gives `u:r:ksu:s0` with SELinux enforcing, and Zygisk Next
detects KernelSU. Wi-Fi, BT and the other `x653c_conn` drivers load. The boot animation ends at 27 s.
