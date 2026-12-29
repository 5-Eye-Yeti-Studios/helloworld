import sys, os, re, shutil, html, zipfile, glob
B = sys.argv[1]; PLAY = '/home/user/helloworld/android/play'
md = open(f'{PLAY}/listing.md').read()
def section(h):
    m = re.search(r'^## ' + re.escape(h) + r'.*?\n(.*?)(?=^## |\Z)', md, re.S | re.M); return m.group(1).strip()
title = re.search(r'\*\*App name \(30 max\):\*\* (.+)', md).group(1).strip()
short = section('Short description'); full = section('Full description'); new = section("What's new")
assert len(title) <= 30 and len(short) <= 80 and len(full) <= 4000 and len(new) <= 500, (len(title), len(short), len(full), len(new))
K = f'{B}/Leshy-Groove-Studio-listing'; shutil.rmtree(K, ignore_errors=True)
for d in ('1-text', '2-graphics', '3-screenshots/phone', '3-screenshots/tablet'): os.makedirs(f'{K}/{d}')
T = {'1-title.txt': title, '2-short-description.txt': short, '3-full-description.txt': full, '4-whats-new.txt': new,
     '5-details.txt': '''Category: Music & Audio
Tags (Store settings > App tags, up to 5): Music creation, Synthesizer, Sequencer, Audio recording, Musical instrument
Developer name: 5iY studios
Contact email: 5iyetistudios@gmail.com
Website: https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/support
Privacy policy: https://5-eye-yeti-studios.github.io/5-Eye-Yeti-Music-App/privacy-policy
Contains ads: No
In-app purchases: Yes (one-time "full" product; create it after the first upload)
'''}
for n, t in T.items(): open(f'{K}/1-text/{n}', 'w', newline='\r\n').write(t + '\n')
shutil.copy(f'{PLAY}/icon-512.png', f'{K}/2-graphics/app-icon-512.png')
shutil.copy(f'{PLAY}/feature-graphic-1024x500.png', f'{K}/2-graphics/feature-graphic-1024x500.png')
for k in ('phone', 'tablet'):
    for f in sorted(glob.glob(f'{B}/out/{k}/*.png')): shutil.copy(f, f'{K}/3-screenshots/{k}/')
shutil.copy(f'{PLAY}/listing.md', f'{K}/listing-notes.md')
open(f'{K}/README.txt', 'w', newline='\r\n').write(f'''LESHY GROOVE STUDIO: Google Play listing kit
Play Console > Grow users > Store presence > Store listings > Default store listing

App name ........... 1-text/1-title.txt  ({len(title)}/30)
Short description .. 1-text/2-short-description.txt  ({len(short)}/80)
Full description ... 1-text/3-full-description.txt  ({len(full)}/4000)
App icon ........... 2-graphics/app-icon-512.png  (512 x 512)
Feature graphic .... 2-graphics/feature-graphic-1024x500.png  (1024 x 500)
Phone screenshots .. 3-screenshots/phone  (1920 x 1080, upload in number order)
Tablet screenshots . 3-screenshots/tablet  (1920 x 1200; use the same set for 7-inch and 10-inch tablets)

When you upload a release (Testing > Closed testing > Create release):
Release notes ...... 1-text/4-whats-new.txt  ({len(new)}/500)

Other answers (category, tags, contact, privacy policy): 1-text/5-details.txt
mockup.html / mockup.png: a preview of how it fits together (an approximation, not Google's exact layout).
''')
# the mockup
def para(t):
    out = []
    for block in t.split('\n\n'):
        lines = block.split('\n')
        if len(lines) == 1 and lines[0].isupper(): out.append(f'<h4>{html.escape(lines[0])}</h4>'); continue
        if lines[0].isupper(): out.append(f'<h4>{html.escape(lines[0])}</h4>'); lines = lines[1:]
        if all(l.startswith('•') for l in lines): out.append('<ul>' + ''.join(f'<li>{html.escape(l[1:].strip())}</li>' for l in lines) + '</ul>')
        else: out.append('<p>' + '<br>'.join(html.escape(l) for l in lines) + '</p>')
    return '\n'.join(out)
ph = ''.join(f'<img src="3-screenshots/phone/{os.path.basename(f)}">' for f in sorted(glob.glob(f'{K}/3-screenshots/phone/*.png')))
tb = ''.join(f'<img src="3-screenshots/tablet/{os.path.basename(f)}">' for f in sorted(glob.glob(f'{K}/3-screenshots/tablet/*.png')))
page = f'''<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Leshy Groove Studio: store listing preview</title><style>
body{{margin:0;background:#f4f6f3;font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#1d211e}}
.wrap{{max-width:1040px;margin:0 auto;padding:28px 24px 60px}}
.note{{font-size:13px;color:#5b655e;margin-bottom:18px}}
.hero{{border-radius:18px;overflow:hidden;display:block;width:100%;box-shadow:0 4px 18px #0002}}
.head{{display:flex;gap:22px;align-items:center;margin:26px 0 8px}}
.head img{{width:112px;height:112px;border-radius:24px;box-shadow:0 2px 8px #0003}}
h1{{font-size:30px;margin:0;line-height:1.2}} .dev{{color:#1a7f4b;font-weight:600}}
.meta{{display:flex;gap:28px;margin:16px 0;color:#444;font-size:14px}} .meta b{{display:block;font-size:15px;color:#111}}
.btn{{display:inline-block;background:#1a7f4b;color:#fff;border-radius:10px;padding:10px 46px;font-weight:600}}
.strip{{display:flex;gap:12px;overflow-x:auto;padding:6px 0 14px}} .strip img{{height:220px;border-radius:12px;box-shadow:0 2px 8px #0002}}
h2{{font-size:20px;margin:30px 0 8px}} h4{{margin:18px 0 4px;font-size:14px;letter-spacing:.06em;color:#1a7f4b}}
ul{{margin:4px 0;padding-left:22px}} li{{margin:3px 0}} .short{{font-size:18px;font-weight:500}}
.box{{background:#fff;border-radius:14px;padding:6px 22px 14px;box-shadow:0 1px 4px #0001}}
.count{{font-size:12px;color:#7a847d;font-weight:400}}
</style></head><body><div class="wrap">
<div class="note">Store listing preview for Leshy Groove Studio: an approximation of how the parts fit together, not Google's exact layout.</div>
<img class="hero" src="2-graphics/feature-graphic-1024x500.png" alt="Feature graphic">
<div class="head"><img src="2-graphics/app-icon-512.png" alt="App icon"><div><h1>{html.escape(title)}</h1><div class="dev">5iY studios</div><div style="font-size:13px;color:#555">Contains in-app purchases</div></div></div>
<div class="meta"><div><b>Music &amp; Audio</b>Category</div><div><b>No ads</b>One-time upgrade</div><div><b>Everyone</b>Rated for (after the questionnaire)</div></div>
<span class="btn">Install</span>
<h2>Phone screenshots <span class="count">({len(glob.glob(f"{K}/3-screenshots/phone/*.png"))}, 1920×1080)</span></h2><div class="strip">{ph}</div>
<h2>Tablet screenshots <span class="count">(1920×1200)</span></h2><div class="strip">{tb}</div>
<h2>About this app <span class="count">short description, {len(short)}/80</span></h2><p class="short">{html.escape(short)}</p>
<h2>Full description <span class="count">{len(full)}/4000</span></h2><div class="box">{para(full)}</div>
<h2>What's new <span class="count">release notes, {len(new)}/500</span></h2><div class="box"><p>{html.escape(new)}</p></div>
</div></body></html>'''
open(f'{K}/mockup.html', 'w').write(page)
print(K, len(title), len(short), len(full), len(new))
