#!/usr/bin/env python3
"""Make MAKELI colour overlays (Android 9 runtime resource overlays).

usage: make.py <folder with target apks> <out folder> [package ...]
Reads each target's colours with aapt2 and writes one overlay per package and
theme: os.makeli.theme.<package>.<red|green|blue>. Only colours change.
env: SDK, SIGNING (folder with console.p12 and password.txt)
"""
import colorsys, concurrent.futures as cf, os, re, shutil, subprocess, sys

SDK = os.environ.get('SDK', os.path.expanduser('~/AppData/Local/Android/Sdk'))
HERE = os.path.dirname(os.path.abspath(__file__))
SIGN = os.environ.get('SIGNING', os.path.join(HERE, '../../../x653c-os-signing'))
BT = SDK + '/build-tools/34.0.0/'
EXE, BAT = ('.exe', '.bat') if os.name == 'nt' else ('', '')
ANDROID = SDK + '/platforms/android-28/android.jar'
if not os.path.exists(ANDROID): ANDROID = SDK + '/platforms/android-34/android.jar'
THEMES = {'red': 'ff3b4e', 'green': '00e676', 'blue': '40a0ff'}

# Top panels: filled with the theme colour, so names matter more than the value.
PANEL = re.compile(r'(action_?bar|tool_?bar|title_?bar|header)_?(bg|background)(_color)?$|^os_(actionbar|statusbar)_(bg|background)_color$|^os_statusbar_bg_color$')
# Meaning would be lost: errors, warnings, SIM and call colours, user colours.
KEEP = re.compile(r'error|alert|warn|delete|dullred|_red|red_|^red|battery_?(low|crit)|low_battery|sim_|incall|call_|answer|decline|hang|rose_gold|golden|yellow|orange|user_icon|avatar|letter|chart|gradient|widget_|wallpaper|scrim|shadow|logo|google|suw_|car_|tv_|recents_tv|holo|color_picker|mask')
# Framework colours that shape the title bars of plain Android apps.
FRAMEWORK = {
    'primary_material_light': 1.0, 'primary_material_settings': 1.0, 'primary_material_settings_light': 1.0,
    'primary_dark_material_light': .45, 'primary_dark_material_settings': .45, 'primary_dark_material_settings_light': .45,
    'primary_dark_material_light_light_status_bar': 1.0,
    'material_deep_teal_500': .8, 'material_deep_teal_200': 1.0, 'material_deep_teal_100': 1.0, 'material_deep_teal_300': 1.0,
}

def run(*a):
    r = subprocess.run(a, capture_output=True, text=True, encoding='utf8', errors='replace')
    if r.returncode: raise SystemExit('%s\n%s%s' % (' '.join(a[:4]), r.stdout[-1500:], r.stderr[-1500:]))
    return r.stdout

def colours(apk):
    """name -> 'aarrggbb' for plain colours of the default configuration."""
    out, name = {}, None
    for l in run(BT + 'aapt2' + EXE, 'dump', 'resources', apk).splitlines():
        m = re.match(r'\s+resource 0x[0-9a-f]+ (\w+)/(\S+)', l)
        if m: name = m[2] if m[1] == 'color' else None; continue
        m = re.match(r'\s+\(\) #([0-9a-f]{6,8})$', l)
        if name and m: out[name] = m[1].rjust(8, 'f')
    return out

def scale(rgb, f): return ''.join('%02x' % min(255, round(int(rgb[i:i+2], 16) * f)) for i in (0, 2, 4))

def recolour(name, argb, accent):
    a, rgb = argb[:2], argb[2:]
    if PANEL.search(name): return 'ff' + accent
    if KEEP.search(name): return None
    r, g, b = (int(rgb[i:i+2], 16) / 255 for i in (0, 2, 4))
    h, l, s = colorsys.rgb_to_hls(r, g, b)
    if max(r, g, b) - min(r, g, b) < .22: return None      # greys stay
    ah, al, as_ = colorsys.rgb_to_hls(*(int(accent[i:i+2], 16) / 255 for i in (0, 2, 4)))
    # A dark original usually carries white text: stay a little darker than the accent.
    n = colorsys.hls_to_rgb(ah, al * .82 if l < .35 else max(al, min(l, .8)), as_)
    return a + ''.join('%02x' % round(x * 255) for x in n)

def build(apk, pkg, theme, out):
    acc = THEMES[theme]
    if pkg == 'android': vals = {n: 'ff' + scale(acc, f) for n, f in FRAMEWORK.items()}
    else:
        vals = {n: recolour(n, v, acc) for n, v in COL[pkg].items()}
        vals = {n: v for n, v in vals.items() if v}
    if not vals: return None
    name = 'os.makeli.theme.%s.%s' % (pkg, theme)
    w = os.path.join(out, 'work', name); shutil.rmtree(w, ignore_errors=True); os.makedirs(w + '/res/values')
    with open(w + '/AndroidManifest.xml', 'w') as f:
        f.write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s" android:versionCode="%d">'
                '<uses-sdk android:minSdkVersion="28" android:targetSdkVersion="28"/>'
                '<overlay android:targetPackage="%s" android:priority="1"/>'
                '<application android:hasCode="false" android:label="MAKELI %s"/></manifest>' % (name, VERSION, pkg, theme))
    with open(w + '/res/values/colors.xml', 'w') as f:
        f.write('<resources>\n' + ''.join('<color name="%s">#%s</color>\n' % x for x in sorted(vals.items())) + '</resources>\n')
    run(BT + 'aapt2' + EXE, 'compile', '--dir', w + '/res', '-o', w + '/r.zip')
    run(BT + 'aapt2' + EXE, 'link', '-o', w + '/u.apk', '-I', ANDROID, '--manifest', w + '/AndroidManifest.xml', w + '/r.zip')
    run(BT + 'zipalign' + EXE, '-f', '4', w + '/u.apk', w + '/a.apk')
    run(BT + 'apksigner' + BAT, 'sign', '--ks', SIGN + '/console.p12', '--ks-pass', 'file:' + SIGN + '/password.txt',
        '--v4-signing-enabled', 'false', '--out', os.path.join(out, name + '.apk'), w + '/a.apk')
    return name, len(vals)

if __name__ == '__main__':
    src, out = sys.argv[1:3]
    VERSION = int(os.environ.get('VERSION', '1'))
    pkgs = sys.argv[3:] or sorted(f[:-4] for f in os.listdir(src) if f.endswith('.apk'))
    os.makedirs(out, exist_ok=True)
    with cf.ThreadPoolExecutor(3) as ex:
        COL = dict(zip(pkgs, ex.map(lambda p: colours(os.path.join(src, p + '.apk')), pkgs)))
        for r in ex.map(lambda x: build(os.path.join(src, x[0] + '.apk'), *x, out), [(p, t) for p in pkgs for t in THEMES]):
            if r and r[0].endswith('.red'): print(r[1], r[0][:-4])
    shutil.rmtree(os.path.join(out, 'work'))
