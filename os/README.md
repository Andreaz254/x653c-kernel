# MAKELI OS (X653C, Android 9 base)

The phone's own Android 9 system with our kernel, a terminal home screen and
Kali. Hardware support stays as it is; the interface and tools are ours.

- `console/`: the MAKELI app. Home screen (clock, gauges, pinned apps, dock,
  app drawer, recoloured icons) and Terminal (Termux terminal-view/-emulator
  0.118.0, Apache 2.0), with red/green/blue themes.
  `bash os/console/build.sh` builds it with the Android SDK tools. The signing
  key is outside the repo (`../x653c-os-signing`).
  `KeyboardService` is a full PC keyboard for any app.
- `theme/`: makes the system apps follow the red/green/blue palette. `patch.py`
  edits the apps in `apps.txt`, `palette.py` builds the overlays, `install.sh`
  installs or undoes both from TWRP. Patched apps are not in the repo.
- `lock/nolock`: removes a broken screen lock.
- `../boot/menu/`: boot menu inside the kernel image. It starts other systems from
  the card or a flash drive, from a copy in memory, or installed in the free space
  of the system partition. `test.sh` tries this on a PC (workflow "Boot menu").
- `kali/install.sh`: unpacks the official Kali NetHunter armhf system to
  `/data/local/nhsystem/kali-armhf`. The `kali` command in the console enters it.
- `users/`: LSPosed module: second user opened by its own pattern, theme per
  user, popup windows, OTG switch in the side panel.
- `live/`: Linux images the boot menu starts from the card or a flash drive.
  `build.sh` makes alpine, debian, void, openwrt, kali and windows-style (Kali's base
  with a Windows 10 look, not Windows). Big ones are in the release `kali-live`.
  `wifi.c` starts the phone's own Wi-Fi without Android, `wifi` connects,
  `makeli-report` saves the messages of a session on the drive.
- `../configs/x653c_kali.config`: kernel options for Kali.
- `../tools/logo_extract.py`, `logo_pack.py`: boot logo pictures (720x1600).

Status: the above runs on the phone unless named here. Not done: Metasploit, lock screen
colours, a few Settings icons. Not confirmed on the phone yet: copy to memory and
install in the boot menu, joining a Wi-Fi network in the live systems, USB Wi-Fi
adapters.
