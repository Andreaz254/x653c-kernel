#!/usr/bin/env python3
"""Build the three palette overlays, os.makeli.theme.<red|green|blue>.
usage: palette.py <out folder>      env: SDK, SIGNING
They set the spare framework colours that patch.py points the apps at, and
the title bar and accent colours of plain Android apps."""
import os, shutil, subprocess, sys
SDK = os.environ.get('SDK', os.path.expanduser('~/AppData/Local/Android/Sdk'))
SIGN = os.environ.get('SIGNING', os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../../x653c-os-signing'))
BT = SDK + '/build-tools/34.0.0/'
EXE, BAT = ('.exe', '.bat') if os.name == 'nt' else ('', '')
#          accent    top bar   background  card
THEMES = {'red':   ('ff3b4e', '4a0f18', '0a0607', '1a1013'),
          'green': ('00e676', '003d20', '050a07', '0c1a13'),
          'blue':  ('40a0ff', '0d2f55', '05080d', '0d1622')}
def run(*a): subprocess.run(a, check=True, stdout=subprocess.DEVNULL)
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
for name, (acc, bar, bg, card) in THEMES.items():
    dim = ''.join('%02x' % (int(acc[i:i+2], 16) * 7 // 10) for i in (0, 2, 4))
    c = {'car_body1_light': 'e8ecf4', 'car_card_dark': card, 'car_dark_blue_grey_700': bg, 'car_grey_100': '9aa3b5',
         'car_grey_50': acc, 'car_grey_900': bar, 'car_user_switcher_user_image_bgcolor': '2a303c',
         'car_user_switcher_user_image_fgcolor': '000000',
         'primary_material_light': acc, 'primary_material_settings': bar, 'primary_material_settings_light': acc,
         'primary_dark_material_light': dim, 'primary_dark_material_settings': bar, 'primary_dark_material_settings_light': dim,
         'primary_dark_material_light_light_status_bar': acc, 'material_deep_teal_500': dim, 'material_deep_teal_200': acc,
         'notification_material_background_color': bg, 'system_notification_accent_color': acc, 'notification_primary_text_color_light': 'e8ecf4',
         'notification_secondary_text_color_light': '9aa3b5', 'notification_default_color_light': '9aa3b5'}
    pkg = 'os.makeli.theme.' + name; w = os.path.join(out, 'work'); shutil.rmtree(w, ignore_errors=True); os.makedirs(w + '/res/values')
    open(w + '/AndroidManifest.xml', 'w').write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s" android:versionCode="3">'
        '<uses-sdk android:minSdkVersion="28" android:targetSdkVersion="28"/><overlay android:targetPackage="android" android:category="makeli.theme" android:priority="1"/>'
        '<application android:hasCode="false" android:label="MAKELI %s"/></manifest>' % (pkg, name))
    open(w + '/res/values/colors.xml', 'w').write('<resources>' + ''.join('<color name="%s">#ff%s</color>' % x for x in c.items()) + '</resources>')
    run(BT + 'aapt2' + EXE, 'compile', '--dir', w + '/res', '-o', w + '/r.zip')
    run(BT + 'aapt2' + EXE, 'link', '-o', w + '/u.apk', '-I', SDK + '/platforms/android-34/android.jar', '--manifest', w + '/AndroidManifest.xml', w + '/r.zip')
    run(BT + 'zipalign' + EXE, '-f', '4', w + '/u.apk', w + '/a.apk')
    run(BT + 'apksigner' + BAT, 'sign', '--ks', SIGN + '/console.p12', '--ks-pass', 'file:' + SIGN + '/password.txt', '--v4-signing-enabled', 'false',
        '--out', os.path.join(out, 'Makeli%s.apk' % name.title()), w + '/a.apk')
    shutil.rmtree(w)
