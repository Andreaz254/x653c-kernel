`ramdisk-magisk.cpio` is the ramdisk of the phone's current boot partition (Magisk-patched; boot SHA-1
1752e323cdb2dc010f7342d3b273b29d399c5e20). Packing it with a new kernel keeps Magisk root.

Stock boot.img header (v1): base 0x40000000, kernel_offset 0x8000, ramdisk_offset 0x11b00000,
second_offset 0xf00000, tags_offset 0x7880000, pagesize 2048, os 9.0.0 / 2021-09,
board "CY-X653C-H6114-", cmdline "bootopt=64S3,32S1,32S1 buildvariant=user".
The kernel section is zImage with the base DTB appended (zImage-dtb).
