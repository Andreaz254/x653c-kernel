# X653C OS (Android 9 base)

The phone's own Android 9 system with our kernel, a terminal home screen and
Kali. Hardware support stays as it is; the interface and tools are ours.

- `console/`: home screen app. Terminal (Termux terminal-view/-emulator
  0.118.0, Apache 2.0), extra keys, app drawer, red/green/blue themes.
  `bash os/console/build.sh` builds it with the Android SDK tools. The signing
  key is outside the repo (`../x653c-os-signing`).
- `kali/install.sh`: unpacks the official Kali NetHunter armhf system to
  `/data/local/nhsystem/kali-armhf`. The `kali` command in the console enters it.
- `../configs/x653c_kali.config`: kernel options for Kali.
- `../tools/logo_extract.py`, `logo_pack.py`: boot logo pictures (720x1600).

Status: the console was tested on an Android 9 emulator only. The Kali
installer, the `kali` command and the kernel options are untested.
