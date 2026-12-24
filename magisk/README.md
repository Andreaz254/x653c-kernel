# Magisk / KernelSU modules for the custom kernel

- `x653c_conn/`: overlays /vendor/lib/modules with connectivity drivers built
  for our kernel (workflow artifact `modules/*.ko`; copy them into
  `x653c_conn/system/vendor/lib/modules/`). Also add the phone's own
  /vendor/lib/modules/fpsgo.ko after
  `python scripts/fix-module-layout.py fpsgo.ko Module.symvers fpsgo-out.ko`
  (proprietary blob, not in the repo). Remove it when going back to the
  stock kernel. Its service.sh detaches module mounts at shutdown so /data
  unmounts cleanly (otherwise every boot runs a ~110 s fsck). Under
  KernelSU without a metamodule, post-fs-data.sh binds the .ko files itself.
- `x653c_klog/`: records dmesg from early boot to /data/local/tmp/klogs.
  Pull with `adb pull /data/local/tmp/klogs`.

Install by copying a folder to /data/adb/modules/<id>/ as root and rebooting.
Both Magisk and KernelSU use /data/adb/modules. KernelSU 2.x mounts module
files only through a metamodule; modules that add new system files need one.
