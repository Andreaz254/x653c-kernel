/*
 * X653C: /proc/rlkdevinfo, Transsion's hardware-info file.
 *
 * Transsion's vendor HALs read this file to see which parts are fitted. The
 * fingerprint HAL (android.hardware.biometrics.fingerprint@2.1-service)
 * looks for "sunwave", "chipone" or "cdfinger" in it to pick its vendor
 * library; without the file it fails with "get_fingerprint_vendor fopen
 * fail". Transsion's implementation is not published, so this rebuilds it
 * from the stock kernel: drivers call app_get_<part>_name("...") and the
 * file prints one "[PART=name]" line per part, "no" when unset.
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 2 as
 * published by the Free Software Foundation.
 */

#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/module.h>
#include <linux/proc_fs.h>
#include <linux/seq_file.h>
#include <linux/spinlock.h>
#include <linux/string.h>

#define NAME_LEN 64

enum { LCM, CTP, BACK_CAM, FRONT_CAM, MAIN2_CAM, G_SENSOR, ALS, PS, M_SENSOR,
       FINGERPRINT, NR_PARTS };

/* same order and labels as the stock kernel */
static const char *const labels[NR_PARTS] = {
	"LCM", "CTP", "BACK_CAMERA", "FRONT_CAMERA", "MAIN2_CAMERA",
	"G_SENSOR", "ALS_SENSOR", "PS_SENSOR", "M_SENSOR", "FINGERPRINT",
};

static char names[NR_PARTS][NAME_LEN];
static DEFINE_SPINLOCK(names_lock);

static void set_name(int part, const char *name)
{
	unsigned long flags;

	if (!name)
		return;
	spin_lock_irqsave(&names_lock, flags);
	strlcpy(names[part], name, NAME_LEN);
	spin_unlock_irqrestore(&names_lock, flags);
}

#define SETTER(fn, part) \
	void fn(char *name) { set_name(part, name); } \
	EXPORT_SYMBOL(fn)

SETTER(app_get_lcm_name, LCM);
SETTER(app_get_ctp_name, CTP);
SETTER(app_get_back_sensor_name, BACK_CAM);
SETTER(app_get_front_sensor_name, FRONT_CAM);
SETTER(app_get_main2_sensor_name, MAIN2_CAM);
SETTER(app_get_g_sensor_name, G_SENSOR);
SETTER(app_get_als_sensor_name, ALS);
SETTER(app_get_ps_sensor_name, PS);
SETTER(app_get_m_sensor_name, M_SENSOR);
SETTER(app_get_fingerprint_name, FINGERPRINT);

static int rlkdevinfo_proc_show(struct seq_file *m, void *v)
{
	char buf[NAME_LEN];
	unsigned long flags;
	int i;

	for (i = 0; i < NR_PARTS; i++) {
		spin_lock_irqsave(&names_lock, flags);
		strlcpy(buf, names[i][0] ? names[i] : "no", NAME_LEN);
		spin_unlock_irqrestore(&names_lock, flags);
		seq_printf(m, "[%s=%s]\n", labels[i], buf);
	}
	return 0;
}

static int rlkdevinfo_proc_open(struct inode *inode, struct file *file)
{
	return single_open(file, rlkdevinfo_proc_show, NULL);
}

static const struct file_operations rlkdevinfo_proc_fops = {
	.open = rlkdevinfo_proc_open,
	.read = seq_read,
	.llseek = seq_lseek,
	.release = single_release,
};

static int __init rlkdevinfo_init(void)
{
	if (!proc_create("rlkdevinfo", 0444, NULL, &rlkdevinfo_proc_fops))
		return -ENOMEM;
	return 0;
}
fs_initcall(rlkdevinfo_init);

MODULE_DESCRIPTION("X653C /proc/rlkdevinfo");
MODULE_LICENSE("GPL v2");
