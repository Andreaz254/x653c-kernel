/*
 * Novatek NT36525B HD+ (720x1600) video-mode panel for the Infinix X653C.
 *
 * The phone ships with one of two panel modules, told apart by a voltage on
 * AUXADC channel 2:  "txd_mt" (301..1349 mV) and "tm_tm" (<= 300 mV).
 * There is no public source for the stock drivers (nt36525b_hdp_dsi_vdo_
 * {txd_mt,tm_tm}_x653c); everything below was recovered from the stock
 * 4.9.117 kernel binary, see reference/lcm/stock_lcm_tables.c and tools/.
 *
 * Power: an OCP2131 bias chip on I2C (DT node "mediatek,i2c_lcd_bias",
 * bus 6 addr 0x3e) plus ENP/ENN enable GPIOs and the reset GPIO, all driven
 * through disp_dts_gpio pinctrl states.
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2.
 */

#define LOG_TAG "LCM"

#include <linux/string.h>
#include <linux/kernel.h>
#include <linux/module.h>
#include <linux/i2c.h>
#include <linux/of.h>
#include "lcm_drv.h"
#include "disp_dts_gpio.h"

#define LCM_LOGI(fmt, args...)  pr_info("[KERNEL/"LOG_TAG"] x653c: "fmt, ##args)

extern int IMM_GetOneChannelValue(int dwChannel, int data[4], int *rawdata);

static struct LCM_UTIL_FUNCS lcm_util;

#define MDELAY(n)	(lcm_util.mdelay(n))
#define dsi_set_cmdq_V2(cmd, count, ppara, force_update) \
	lcm_util.dsi_set_cmdq_V2(cmd, count, ppara, force_update)

#define FRAME_WIDTH		720
#define FRAME_HEIGHT		1600
#define LCM_PHYSICAL_WIDTH_UM	67930
#define LCM_PHYSICAL_HEIGHT_UM	150960

#define REGFLAG_DELAY		0xFFFC
#define REGFLAG_END_OF_TABLE	0xFFFD

/*
 * disp_dts_gpio states. MediaTek's enum names for 7/8 do not match the
 * pinctrl names they select (see disp_dts_gpio.c), so name them here by
 * what they really do.
 */
#define GPIO_RST_LOW	DTS_GPIO_STATE_LCM_RST_OUT0	/* 3 lcm_rst_out0_gpio */
#define GPIO_RST_HIGH	DTS_GPIO_STATE_LCM_RST_OUT1	/* 4 lcm_rst_out1_gpio */
#define GPIO_ENP_LOW	DTS_GPIO_STATE_LCD_BIAS_ENN	/* 7 lcd_bias_enp0_gpio */
#define GPIO_ENP_HIGH	DTS_GPIO_STATE_LCD_BIAS_ENP	/* 8 lcd_bias_enp1_gpio */
#define GPIO_ENN_LOW	DTS_GPIO_STATE_LCD_BIAS_ENN0	/* 9 lcd_bias_enn0_gpio */
#define GPIO_ENN_HIGH	DTS_GPIO_STATE_LCD_BIAS_ENN1	/* 10 lcd_bias_enn1_gpio */

struct LCM_setting_table {
	unsigned int cmd;
	unsigned char count;
	unsigned char para_list[64];
};

/* ---- command tables, recovered from the stock kernel ---- */

static struct LCM_setting_table txd_mt_init_setting[] = {
	{0xFF, 1, {0x20} }, {0xFB, 1, {0x01} },
	{0x03, 1, {0x54} }, {0x05, 1, {0xB1} }, {0x07, 1, {0x6E} }, {0x08, 1, {0xCB} },
	{0x0E, 1, {0x87} }, {0x0F, 1, {0x69} }, {0x69, 1, {0xA9} }, {0x88, 1, {0x00} },
	{0x95, 1, {0xD7} }, {0x96, 1, {0xD7} },
	{0xFF, 1, {0x23} }, {0xFB, 1, {0x01} },
	{0x12, 1, {0xB4} }, {0x15, 1, {0xE9} }, {0x16, 1, {0x0B} },
	{0xFF, 1, {0x24} }, {0xFB, 1, {0x01} },
	{0x00, 1, {0x05} }, {0x01, 1, {0x00} }, {0x02, 1, {0x1F} }, {0x03, 1, {0x1E} },
	{0x04, 1, {0x20} }, {0x05, 1, {0x00} }, {0x06, 1, {0x00} }, {0x07, 1, {0x00} },
	{0x08, 1, {0x00} }, {0x09, 1, {0x0F} }, {0x0A, 1, {0x0E} }, {0x0B, 1, {0x00} },
	{0x0C, 1, {0x00} }, {0x0D, 1, {0x0D} }, {0x0E, 1, {0x0C} }, {0x0F, 1, {0x04} },
	{0x10, 1, {0x00} }, {0x11, 1, {0x00} }, {0x12, 1, {0x00} }, {0x13, 1, {0x00} },
	{0x14, 1, {0x00} }, {0x15, 1, {0x00} }, {0x16, 1, {0x05} }, {0x17, 1, {0x00} },
	{0x18, 1, {0x1F} }, {0x19, 1, {0x1E} }, {0x1A, 1, {0x20} }, {0x1B, 1, {0x00} },
	{0x1C, 1, {0x00} }, {0x1D, 1, {0x00} }, {0x1E, 1, {0x00} }, {0x1F, 1, {0x0F} },
	{0x20, 1, {0x0E} }, {0x21, 1, {0x00} }, {0x22, 1, {0x00} }, {0x23, 1, {0x0D} },
	{0x24, 1, {0x0C} }, {0x25, 1, {0x04} }, {0x26, 1, {0x00} }, {0x27, 1, {0x00} },
	{0x28, 1, {0x00} }, {0x29, 1, {0x00} }, {0x2A, 1, {0x00} }, {0x2B, 1, {0x00} },
	{0x2F, 1, {0x06} }, {0x30, 1, {0x30} }, {0x33, 1, {0x30} }, {0x34, 1, {0x06} },
	{0x37, 1, {0x74} }, {0x3A, 1, {0x98} }, {0x3B, 1, {0xA6} }, {0x3D, 1, {0x52} },
	{0x4D, 1, {0x12} }, {0x4E, 1, {0x34} }, {0x51, 1, {0x43} }, {0x52, 1, {0x21} },
	{0x55, 1, {0x42} }, {0x56, 1, {0x34} }, {0x5A, 1, {0x98} }, {0x5B, 1, {0xA6} },
	{0x5C, 1, {0x00} }, {0x5D, 1, {0x00} }, {0x5E, 1, {0x08} }, {0x60, 1, {0x80} },
	{0x61, 1, {0x90} }, {0x64, 1, {0x11} }, {0x92, 1, {0xB3} }, {0x93, 1, {0x0A} },
	{0x94, 1, {0x0E} }, {0xAB, 1, {0x00} }, {0xAD, 1, {0x00} }, {0xB0, 1, {0x05} },
	{0xB1, 1, {0xAF} },
	{0xFF, 1, {0x25} }, {0xFB, 1, {0x01} },
	{0x0A, 1, {0x82} }, {0x0B, 1, {0x25} }, {0x0C, 1, {0x01} }, {0x17, 1, {0x82} },
	{0x18, 1, {0x06} }, {0x19, 1, {0x0F} },
	{0xFF, 1, {0x26} }, {0xFB, 1, {0x01} },
	{0x00, 1, {0xA0} },
	{0xFF, 1, {0x27} }, {0xFB, 1, {0x01} },
	{0x13, 1, {0x00} }, {0x15, 1, {0xB4} }, {0x1F, 1, {0x55} }, {0x26, 1, {0x0F} },
	{0xC0, 1, {0x18} }, {0xC1, 1, {0xF2} }, {0xC2, 1, {0x00} }, {0xC3, 1, {0x00} },
	{0xC4, 1, {0xF2} }, {0xC5, 1, {0x00} }, {0xC6, 1, {0x00} },
	{0xFF, 1, {0x10} }, {0xFB, 1, {0x01} },
	{0xBA, 1, {0x02} },			/* 3 DSI lanes */
	{0x35, 1, {0x00} },			/* tearing effect on */
	{0x29, 0, {} },				/* display on */
	{REGFLAG_DELAY, 10, {} },
	{0x11, 0, {} },				/* sleep out */
	{REGFLAG_DELAY, 140, {} },
	{REGFLAG_END_OF_TABLE, 0x00, {} },
};

static struct LCM_setting_table tm_tm_init_setting[] = {
	{0xFF, 1, {0xD0} }, {0xFB, 1, {0x01} },
	{0x05, 1, {0x07} }, {0x09, 1, {0xF0} }, {0x28, 1, {0x70} },
	{0xFF, 1, {0x10} },
	{0x29, 0, {} },
	{REGFLAG_DELAY, 10, {} },
	{0x11, 0, {} },
	{REGFLAG_DELAY, 140, {} },
	{REGFLAG_END_OF_TABLE, 0x00, {} },
};

static struct LCM_setting_table suspend_setting[] = {
	{0x28, 0, {} },				/* display off */
	{REGFLAG_DELAY, 20, {} },
	{0x10, 0, {} },				/* sleep in */
	{REGFLAG_DELAY, 120, {} },
	{REGFLAG_END_OF_TABLE, 0x00, {} },
};

static void push_table(struct LCM_setting_table *table)
{
	for (; table->cmd != REGFLAG_END_OF_TABLE; table++) {
		if (table->cmd == REGFLAG_DELAY)
			MDELAY(table->count);
		else
			dsi_set_cmdq_V2(table->cmd, table->count,
					table->para_list, 1);
	}
}

/* ---- panel variant, from the ID voltage on AUXADC channel 2 ---- */

enum panel_variant { PANEL_UNKNOWN, PANEL_TXD_MT, PANEL_TM_TM };
static enum panel_variant panel;

static enum panel_variant detect_panel(void)
{
	int data[4] = { 0 }, raw = 0, mv;

	if (panel != PANEL_UNKNOWN)
		return panel;
	if (IMM_GetOneChannelValue(2, data, &raw) < 0) {
		/* AUXADC not ready yet: assume txd_mt, try again next time */
		LCM_LOGI("panel id adc read failed, assuming txd_mt\n");
		return PANEL_TXD_MT;
	}
	mv = data[0] * 1000 + data[1] * 10;
	if (mv <= 300)
		panel = PANEL_TM_TM;
	else
		panel = PANEL_TXD_MT;	/* 301..1349 mV; also the fallback */
	LCM_LOGI("panel id %d mV (raw %d) -> %s\n", mv, raw,
		 panel == PANEL_TM_TM ? "tm_tm" : "txd_mt");
	return panel;
}

/* ---- OCP2131 display bias (AVDD/AVEE), I2C ---- */

static struct i2c_client *ocp2131_client;

static int ocp2131_write(u8 reg, u8 val)
{
	u8 buf[2] = { reg, val };
	int ret;

	if (!ocp2131_client) {
		LCM_LOGI("ocp2131 not probed, cannot write 0x%02x\n", reg);
		return -ENODEV;
	}
	ret = i2c_master_send(ocp2131_client, buf, 2);
	if (ret < 0)
		LCM_LOGI("ocp2131 write 0x%02x=0x%02x failed %d\n", reg, val, ret);
	return ret;
}

static int ocp2131_probe(struct i2c_client *client,
			 const struct i2c_device_id *id)
{
	ocp2131_client = client;
	LCM_LOGI("ocp2131 bias on i2c-%d 0x%02x\n",
		 client->adapter->nr, client->addr);
	return 0;
}

static int ocp2131_remove(struct i2c_client *client)
{
	ocp2131_client = NULL;
	return 0;
}

static const struct of_device_id ocp2131_of_match[] = {
	{ .compatible = "mediatek,i2c_lcd_bias" },
	{},
};

static const struct i2c_device_id ocp2131_id[] = {
	{ "ocp2131", 0 },
	{},
};

static struct i2c_driver ocp2131_driver = {
	.driver = {
		.name = "ocp2131",
		.of_match_table = ocp2131_of_match,
	},
	.probe = ocp2131_probe,
	.remove = ocp2131_remove,
	.id_table = ocp2131_id,
};

static int __init ocp2131_init(void)
{
	return i2c_add_driver(&ocp2131_driver);
}
module_init(ocp2131_init);

/* ---- LCM driver ---- */

static void lcm_set_util_funcs(const struct LCM_UTIL_FUNCS *util)
{
	memcpy(&lcm_util, util, sizeof(struct LCM_UTIL_FUNCS));
}

static void lcm_get_params(struct LCM_PARAMS *params)
{
	memset(params, 0, sizeof(struct LCM_PARAMS));

	params->type = LCM_TYPE_DSI;
	params->width = FRAME_WIDTH;
	params->height = FRAME_HEIGHT;
	params->physical_width = LCM_PHYSICAL_WIDTH_UM / 1000;
	params->physical_height = LCM_PHYSICAL_HEIGHT_UM / 1000;
	params->physical_width_um = LCM_PHYSICAL_WIDTH_UM;
	params->physical_height_um = LCM_PHYSICAL_HEIGHT_UM;
	params->lcm_if = LCM_INTERFACE_DSI0;
	params->lcm_cmd_if = LCM_INTERFACE_DSI0;

	params->dsi.mode = BURST_VDO_MODE;
	params->dsi.LANE_NUM = LCM_THREE_LANE;
	params->dsi.data_format.color_order = LCM_COLOR_ORDER_RGB;
	params->dsi.data_format.trans_seq = LCM_DSI_TRANS_SEQ_MSB_FIRST;
	params->dsi.data_format.padding = LCM_DSI_PADDING_ON_LSB;
	params->dsi.data_format.format = LCM_DSI_FORMAT_RGB888;
	params->dsi.PS = LCM_PACKED_PS_24BIT_RGB888;

	params->dsi.vertical_sync_active = 2;
	params->dsi.vertical_backporch = 254;
	params->dsi.vertical_frontporch = 10;
	params->dsi.vertical_active_line = FRAME_HEIGHT;
	params->dsi.horizontal_sync_active = 4;
	params->dsi.horizontal_backporch = 90;
	params->dsi.horizontal_frontporch = 90;
	params->dsi.horizontal_active_pixel = FRAME_WIDTH;
	params->dsi.HS_TRAIL = 15;

	params->dsi.PLL_CLOCK = 430;
	params->dsi.ssc_disable = 1;
	params->dsi.ssc_range = 4;
	params->dsi.clk_lp_per_line_enable = 0;

	/*
	 * Stock enables the ESD check (reg 0x0A must read 0x9C) on txd_mt.
	 * Keep it off until the port is known good, so a mismatch cannot
	 * trap the panel in a reset loop.
	 */
	params->dsi.esd_check_enable = 0;
	params->dsi.customization_esd_check_enable = 0;
	params->dsi.lcm_esd_check_table[0].cmd = 0x0A;
	params->dsi.lcm_esd_check_table[0].count = 1;
	params->dsi.lcm_esd_check_table[0].para_list[0] = 0x9C;
}

static void lcm_bias_on(void)
{
	disp_dts_gpio_select_state(GPIO_ENP_HIGH);
	MDELAY(5);
	disp_dts_gpio_select_state(GPIO_ENN_HIGH);
	ocp2131_write(0x00, 0x14);	/* VPOS */
	MDELAY(1);
	ocp2131_write(0x01, 0x14);	/* VNEG */
	MDELAY(1);
	ocp2131_write(0x03, 0x03);
	/* stock also wrote 0xFF=0x80 (commit to the chip's EEPROM): skipped */
	MDELAY(15);
}

static void lcm_init_power(void)
{
	lcm_bias_on();
}

/*
 * The NT36525B is also the touch controller: for double tap to wake the touch
 * driver needs the bias supply left on while the screen is off (as on stock).
 */
#ifdef CONFIG_TOUCHSCREEN_NT36xxx
extern bool nvt_ts_gesture_latch(void);
extern void nvt_ts_gesture_prepare(void);
#else
static inline bool nvt_ts_gesture_latch(void) { return false; }
static inline void nvt_ts_gesture_prepare(void) { }
#endif

static bool bias_is_off;

static void lcm_resume_power(void)
{
	if (!bias_is_off)
		return;
	lcm_bias_on();
	bias_is_off = false;
}

static void lcm_suspend_power(void)
{
	if (nvt_ts_gesture_latch()) {
		LCM_LOGI("bias stays on for double tap to wake\n");
		return;
	}
	bias_is_off = true;
	disp_dts_gpio_select_state(GPIO_ENN_LOW);
	MDELAY(5);
	disp_dts_gpio_select_state(GPIO_ENP_LOW);
}

static void lcm_init(void)
{
	disp_dts_gpio_select_state(GPIO_RST_HIGH);
	MDELAY(10);
	disp_dts_gpio_select_state(GPIO_RST_LOW);
	MDELAY(10);
	disp_dts_gpio_select_state(GPIO_RST_HIGH);
	MDELAY(15);

	push_table(detect_panel() == PANEL_TM_TM ?
		   tm_tm_init_setting : txd_mt_init_setting);
}

static void lcm_suspend(void)
{
	/* the touch firmware ignores it once the panel sleeps */
	nvt_ts_gesture_prepare();
	push_table(suspend_setting);
}

static void lcm_resume(void)
{
	lcm_init();
}

static unsigned int lcm_compare_id(void)
{
	detect_panel();
	return 1;	/* one driver covers both modules */
}

struct LCM_DRIVER nt36525b_hdp_dsi_vdo_x653c_lcm_drv = {
	.name = "nt36525b_hdp_dsi_vdo_x653c_drv",
	.set_util_funcs = lcm_set_util_funcs,
	.get_params = lcm_get_params,
	.init = lcm_init,
	.suspend = lcm_suspend,
	.resume = lcm_resume,
	.init_power = lcm_init_power,
	.suspend_power = lcm_suspend_power,
	.resume_power = lcm_resume_power,
	.compare_id = lcm_compare_id,
};
