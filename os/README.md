# MAKELI OS (X653C, Android 9 base)

The phone's own Android 9 system with our kernel, a terminal home screen and
Kali. Hardware support stays as it is; the interface and tools are ours.

- `console/`: the MAKELI app. Home screen (clock, gauges, pinned apps, dock,
  app drawer, recoloured icons) and Terminal (Termux terminal-view/-emulator
  0.118.0, Apache 2.0), with red/green/blue themes.
  `bash os/console/build.sh` builds it with the Android SDK tools. The signing
  key is outside the repo (`../x653c-os-signing`).
- `kali/install.sh`: unpacks the official Kali NetHunter armhf system to
  `/data/local/nhsystem/kali-armhf`. The `kali` command in the console enters it.
- `../configs/x653c_kali.config`: kernel options for Kali.
- `../tools/logo_extract.py`, `logo_pack.py`: boot logo pictures (720x1600).

Status: home screen, terminal, Kali and the Kali kernel run on the phone. Not
done: Kali tools, status bar/quick settings/Settings colours, lock screen,
keyboard. USB Wi-Fi adapters are untested.
