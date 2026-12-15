#!/usr/bin/env python3
"""Regenerate Better CQUPT icons with Python 3 and ImageMagick."""
import os
from pathlib import Path
from shutil import which
import subprocess

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'android/app/src/main/res'
# Windows ships an unrelated disk utility named convert.exe.
MAGICK = which('magick') or (which('convert') if os.name != 'nt' else None)
if not MAGICK:
    raise SystemExit('Install ImageMagick and add magick to PATH before regenerating icons.')
ART = '''
  <circle cx="54" cy="54" r="32" fill="none" stroke="#254b3c" stroke-width="0.7"/>
  <path d="M26 68 A32 32 0 0 1 32 31 M76 31 A32 32 0 0 1 85 62" fill="none" stroke="#64dc9d" stroke-opacity="0.55" stroke-width="1.3" stroke-linecap="round"/>
  <path d="M54 29 Q55 29 56 31 L78 69 Q79 72 76 72 H32 Q29 72 30 69 L52 31 Q53 29 54 29Z" fill="url(#green)"/>
  <path d="M54 31 L54 71 H32 Q30 71 32 68Z" fill="#b5ffcb" fill-opacity="0.17"/>
  <path d="M54 33 L35 66" fill="none" stroke="#d9ffe4" stroke-opacity="0.8" stroke-width="1.3" stroke-linecap="round"/>
  <path d="M54 46 L64 64 H44Z" fill="#112f25"/>
  <path d="M47 62 L54 49 L61 62" fill="none" stroke="#77edaa" stroke-opacity="0.5" stroke-width="0.6"/>
  <path d="M39 79 H61 M45 83 H56" fill="none" stroke="#4ade80" stroke-opacity="0.55" stroke-width="1.4" stroke-linecap="round"/>
  <path d="M77 24 V30 M74 27 H80" fill="none" stroke="#bcffd5" stroke-width="1" stroke-linecap="round"/>
  <circle cx="27" cy="53" r="1.3" fill="#7bf2ac"/>
'''
DEFS = '''<defs>
  <linearGradient id="bg" x1="0%" y1="0%" x2="100%" y2="100%"><stop stop-color="#19382b"/><stop offset="1" stop-color="#0f171b"/></linearGradient>
  <linearGradient id="green" x1="0%" y1="0%" x2="80%" y2="100%"><stop stop-color="#b0ffb9"/><stop offset="0.5" stop-color="#4ade80"/><stop offset="1" stop-color="#16a765"/></linearGradient>
</defs>'''

def svg(foreground=False):
    background = '' if foreground else '<rect width="108" height="108" fill="url(#bg)"/>'
    # The launcher foreground stays inside the adaptive safe area. The preview uses a larger mark.
    art = ART if foreground else '<g transform="translate(54 54) scale(1.3) translate(-54 -54)">' + ART + '</g>'
    return '<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 108 108">' + DEFS + background + art + '</svg>\n'

def save(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)

def png(source, destination, size, transparent=False):
    destination.parent.mkdir(parents=True, exist_ok=True)
    args = [MAGICK, '-background', 'none' if transparent else '#0f171b', str(source), '-resize', f'{size}x{size}']
    if not transparent:
        args.extend(['-alpha', 'off'])
    output = ('PNG32:' if transparent else 'PNG24:') + str(destination)
    subprocess.run([*args, '-strip', output], check=True)

assets = ROOT / 'assets'
save(assets / 'icon.svg', svg())
save(assets / 'icon-foreground.svg', svg(True))
png(assets / 'icon.svg', assets / 'icon-preview.png', 512)
for density, foreground_size in [('mdpi', 108), ('hdpi', 162), ('xhdpi', 216), ('xxhdpi', 324), ('xxxhdpi', 432)]:
    folder = RES / f'mipmap-{density}'
    png(assets / 'icon-foreground.svg', folder / 'better_cqupt_foreground.png', foreground_size, True)

adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/better_cqupt_icon_background" />
    <foreground android:drawable="@mipmap/better_cqupt_foreground" />
    <monochrome android:drawable="@drawable/better_cqupt_monochrome" />
</adaptive-icon>
'''
save(RES / 'mipmap-anydpi-v26/better_cqupt_launcher.xml', adaptive)
save(RES / 'values/better_cqupt_icon.xml', '<?xml version="1.0" encoding="utf-8"?>\n<resources><color name="better_cqupt_icon_background">#13251e</color></resources>\n')
save(RES / 'drawable/better_cqupt_monochrome.xml', '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="M54,29 L79,72 L29,72 Z M54,46 L44,64 L64,64 Z" />
</vector>
''')
print('Generated SVG, preview and Android density/adaptive icons.')
