import sys, os
from PIL import Image, ImageDraw, ImageFont, ImageFilter
B = sys.argv[1]
FONT = '/home/user/helloworld/ios/Resources/Fonts/PressStart2P-Regular.ttf'
SHOTS = [  # (file, caption) in store order
    ('L01-chord-harp', 'Strum chords on the chord harp'),
    ('L11-noodle-forge', 'Hum an idea: get a song in key'),
    ('L13-surf', 'Surf: tap strings on a fretboard'),
    ('L07-synth', 'Original synths, deep sound design'),
    ('L02-arrangement', 'Arrange your song, scene by scene'),
    ('L06-drums', 'Beats, sequencers and drum kits'),
    ('L04-clip-launcher', '3 audio tracks with live monitoring'),
    ('L09-effects', 'Grow your own effects'),
]
def frame(src, cap, W, H, out):
    bg = Image.new('RGB', (W, H)); d = ImageDraw.Draw(bg)
    for y in range(H):  # forest green, darker at the top
        t = y / H; d.line([(0, y), (W, y)], fill=(int(12 + 18 * t), int(34 + 40 * t), int(26 + 22 * t)))
    capH = int(H * 0.2)
    size = 46
    while True:
        f = ImageFont.truetype(FONT, size)
        if d.textlength(cap, font=f) < W * 0.9 or size < 20: break
        size -= 2
    tw = d.textlength(cap, font=f)
    d.text(((W - tw) / 2 + 4, (capH - size) / 2 + 14), cap, font=f, fill=(0, 0, 0))
    d.text(((W - tw) / 2, (capH - size) / 2 + 10), cap, font=f, fill=(255, 214, 102))
    im = Image.open(src).convert('RGB')
    # trim black edges (a phone's camera cutout leaves a black strip)
    g = im.convert('L').point(lambda v: 255 if v > 18 else 0); bb = g.getbbox()
    if bb: im = im.crop(bb)
    mw, mh = int(W * 0.92), H - capH - int(H * 0.05)
    s = min(mw / im.width, mh / im.height); im = im.resize((int(im.width * s), int(im.height * s)), Image.LANCZOS)
    x, y = (W - im.width) // 2, capH + (mh - im.height) // 2
    sh = Image.new('L', (W, H), 0); ImageDraw.Draw(sh).rounded_rectangle([x + 10, y + 14, x + im.width + 10, y + im.height + 14], 24, fill=170)
    bg.paste((0, 0, 0), mask=sh.filter(ImageFilter.GaussianBlur(14)))
    m = Image.new('L', im.size, 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, im.width - 1, im.height - 1], 22, fill=255)
    bg.paste(im, (x, y), m)
    bg.save(out, 'PNG', optimize=True)
for kind, W, H in (('phone', 1920, 1080), ('tablet', 1920, 1200)):
    os.makedirs(f'{B}/out/{kind}', exist_ok=True)
    n = 0
    for name, cap in SHOTS:
        src = f'{B}/raw/{kind}/{name}.jpg'
        if not os.path.exists(src): print('missing', kind, name); continue
        n += 1; frame(src, cap, W, H, f'{B}/out/{kind}/{n:02d}-{name[4:]}.png')
    print(kind, n)
