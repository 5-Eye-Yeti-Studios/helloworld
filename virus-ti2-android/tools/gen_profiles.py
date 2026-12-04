#!/usr/bin/env python3
"""Builds the parameter sheets of the hardware profiles that are driven by CC / NRPN:

  app/src/main/assets/ultranova.json   Novation UltraNova (MIDI implementation + user guide)
  app/src/main/assets/microfreak.json  Arturia MicroFreak (manual, MIDI CC list)
  app/src/main/assets/generic_cc.json  any synth: CC 0..127

Same layout as virus_ti2.json (lists / params / tabs), plus per parameter:
  "cc": n            sent as Control Change n
  "nr": [msb, lsb]   sent as NRPN msb:lsb (data entry MSB only)
  "o":  n            display offset (64 = show 0 at the centre)
  "g":  [lo, hi]     range the preset generator picks from

Keys (page*128 + index) are only used inside the app: CCs live on page 112,
NRPN MSB 0 on page 113, MSB 1 on page 110 and MSB 2 on page 114.
Usage: gen_profiles.py <assets dir>
"""
import json, os, sys

OUT = sys.argv[1] if len(sys.argv) > 1 else 'app/src/main/assets'
NR_PAGE = {0: 113, 1: 110, 2: 114}


class Sheet:
    def __init__(self):
        self.lists, self.params, self.tabs = {}, [], []
        self.by_name = {}

    def lst(self, name, items):
        self.lists[name] = items
        return name

    def add(self, name, cc=None, nr=None, mn=0, mx=127, df=0, t='', bip=False, off=None, gen=None):
        if cc is not None:
            page, idx = 112, cc
        else:
            page, idx = NR_PAGE[nr[0]], nr[1]
        key = page * 128 + idx
        assert key not in [p['p'] * 128 + p['i'] for p in self.params], name
        p = {'p': page, 'i': idx, 'n': name, 'min': mn, 'max': mx, 'def': df}
        if t: p['t'] = t
        if bip:
            p['bip'] = True
            if off is None and not t: off = 64
        if off: p['o'] = off
        if cc is not None: p['cc'] = cc
        else: p['nr'] = list(nr)
        if gen: p['g'] = list(gen)
        self.params.append(p)
        self.by_name[name] = key
        return name

    def tab(self, name, *sections):
        self.tabs.append({'n': name, 's': [{'n': sn, 'k': [self.by_name[x] for x in names]} for sn, names in sections]})

    def write(self, fn, meta):
        d = {'meta': meta, 'lists': self.lists, 'params': self.params, 'tabs': self.tabs}
        json.dump(d, open(os.path.join(OUT, fn), 'w'), separators=(',', ':'))
        print(fn, len(self.params), 'params', [(t['n'], len(t['s'])) for t in self.tabs], file=sys.stderr)


# ------------------------------------------------------------------ UltraNova
def ultranova():
    s = Sheet()
    waves = ['Sine', 'Triangle', 'Sawtooth'] + ['Saw%d:%dPW' % (9 - i, 1 + i) for i in range(9)] + ['PW', 'Square',
             'BassCamp', 'Bass_FM', 'EP_Dull', 'EP_Bell', 'Clav', 'DoubReed', 'Retro', 'StrnMch1', 'StrnMch2',
             'Organ_1', 'Organ_2', 'EvilOrg', 'HiStuff', 'Bell_FM1', 'Bell_FM2', 'DigBell1', 'DigBell2', 'DigBell3',
             'DigBell4', 'DigiPad'] + ['Wtable%d' % i for i in range(1, 37)] + ['AudioInL', 'AudioInR']
    assert len(waves) == 72
    W = s.lst('unWave', waves)
    F = s.lst('unFilter', ['LP6NoRes', 'LP12', 'LP18', 'LP24', 'BP6/6', 'BP12/12', 'BP6/12', 'BP12/6', 'BP6/18',
                           'BP18/6', 'HP6NoRes', 'HP12', 'HP18', 'HP24'])
    D = s.lst('unDrive', ['Diode', 'Valve', 'Clipper', 'XOver', 'Rectify', 'BitsDown', 'RateDown'])
    R = s.lst('unRouting', ['Bypass', 'Single', 'Series', 'Parallel', 'Paral2', 'Drum'])
    P = s.lst('unPoly', ['Mono', 'MonoAG', 'Poly1', 'Poly2', 'Mono2'])
    L = s.lst('unLfo', ['Sine', 'Triangle', 'Sawtooth', 'Square', 'Rand S/H', 'Time S/H', 'PianoEnv'] +
              ['Seq %d' % i for i in range(1, 8)] + ['Altern %d' % i for i in range(1, 9)] +
              ['Chromat', 'Major', 'Major 7', 'Minor 7', 'MinArp 1', 'MinArp 2', 'Diminish', 'DecMinor',
               'Minor3rd', 'Pedal', '4ths', '4ths x12', '1625 Maj', '1625 Min', '2511'])
    MS = s.lst('unModSrc', ['Direct', 'ModWheel', 'AftTouch', 'Express', 'Velocity', 'Keyboard', 'Lfo1+', 'Lfo1+/-',
                            'Lfo2+', 'Lfo2+/-', 'Lfo3+', 'Lfo3+/-', 'Env1Amp', 'Env2Filt', 'Env3', 'Env4', 'Env5', 'Env6'])
    OFFON = s.lst('offOn', ['Off', 'On'])

    osc_cc = {1: 19, 2: 29, 3: 41}
    for o in (1, 2, 3):
        b = osc_cc[o]
        # Osc 2 skips CC 32 (bank LSB) and 38 (data entry LSB)
        cc = [b, b + 1, b + 2, b + 3, b + 4, b + 5, b + 6, b + 7, b + 8] if o != 2 else [29, 30, 31, 33, 34, 35, 36, 37, 39]
        s.add('Osc%d Wave' % o, cc=cc[0], mx=71, df=2, t=W, gen=(0, 69))
        s.add('Osc%d WT Interpolate' % o, cc=cc[1], df=127)
        s.add('Osc%d PW/Index' % o, cc=cc[2], df=64, bip=True, gen=(20, 108))
        s.add('Osc%d Virtual Sync' % o, cc=cc[3], gen=(0, 70))
        s.add('Osc%d Hardness' % o, cc=cc[4], df=127, gen=(30, 127))
        s.add('Osc%d Density' % o, cc=cc[5], gen=(0, 90))
        s.add('Osc%d Density Detune' % o, cc=cc[6], gen=(0, 60))
        s.add('Osc%d Semitone' % o, cc=cc[7], df=64, bip=True)
        s.add('Osc%d Cents' % o, cc=cc[8], df=64, bip=True, gen=(54, 74))
    s.add('Unison Voices', cc=14, mx=7, df=0, gen=(0, 3))
    s.add('Unison Detune', cc=15, gen=(0, 60))
    s.add('Osc Drift', cc=16, gen=(0, 40))
    s.add('Osc Start Phase', cc=17)
    s.add('Poly Mode', cc=3, mx=4, df=2, t=P)
    s.add('Portamento', cc=5, gen=(0, 30))
    s.add('Pre-Glide', cc=9, df=64, bip=True)

    s.add('Osc1 Level', cc=51, df=127, gen=(70, 127))
    s.add('Osc2 Level', cc=52, gen=(0, 120))
    s.add('Osc3 Level', cc=53, gen=(0, 100))
    s.add('Ring 1*3 Level', cc=54, gen=(0, 40))
    s.add('Ring 2*3 Level', cc=55, gen=(0, 40))
    s.add('Noise Level', cc=56, gen=(0, 30))
    s.add('Pan', cc=10, df=64, bip=True)
    s.add('FX Dry:Wet', cc=8, df=64, bip=True, gen=(30, 100))
    s.add('Stereo Width', cc=103, df=64)

    s.add('Filter1 Frequency', cc=74, df=127, gen=(30, 110))
    s.add('Filter1 Resonance', cc=71, gen=(0, 90))
    s.add('Filter1 Env2 Amount', cc=79, df=64, bip=True, gen=(50, 120))
    s.add('Filter1 Tracking', cc=69, df=127)
    s.add('Filter1 Type', cc=68, mx=13, df=3, t=F, gen=(0, 13))
    s.add('Filter1 Drive', cc=63, gen=(0, 60))
    s.add('Filter1 Drive Type', cc=65, mx=6, t=D, gen=(0, 6))
    s.add('Filter1 Q Normalise', cc=78, df=64)
    s.add('Filter2 Frequency', cc=83, df=127, gen=(30, 127))
    s.add('Filter2 Resonance', cc=85, gen=(0, 80))
    s.add('Filter2 Env2 Amount', cc=87, df=64, bip=True)
    s.add('Filter2 Tracking', cc=84, df=127)
    s.add('Filter2 Type', cc=82, mx=13, df=3, t=F)
    s.add('Filter2 Drive', cc=80)
    s.add('Filter2 Drive Type', cc=81, mx=6, t=D)
    s.add('Filter2 Q Normalise', cc=86, df=64)
    s.add('Filter Routing', cc=60, mx=5, df=1, t=R)
    s.add('Filter Balance', cc=61, df=64, bip=True)

    s.add('Amp Attack', cc=73, df=2, gen=(0, 70))
    s.add('Amp Decay', cc=75, df=90, gen=(20, 110))
    s.add('Amp Sustain', cc=70, df=127, gen=(40, 127))
    s.add('Amp Release', cc=72, df=40, gen=(5, 90))
    s.add('Amp Velocity', cc=108, df=64, bip=True)
    s.add('Filt Env Attack', nr=(0, 1), df=2, gen=(0, 80))
    s.add('Filt Env Decay', nr=(0, 2), df=75, gen=(20, 115))
    s.add('Filt Env Sustain', nr=(0, 3), df=35, gen=(0, 110))
    s.add('Filt Env Release', nr=(0, 4), df=45, gen=(5, 90))
    s.add('Filt Env Velocity', nr=(0, 0), df=64, bip=True)
    s.add('Env3 Delay', nr=(0, 14))
    s.add('Env3 Attack', nr=(0, 15), df=10)
    s.add('Env3 Decay', nr=(0, 16), df=70)
    s.add('Env3 Sustain', nr=(0, 17), df=64)
    s.add('Env3 Release', nr=(0, 18), df=40)

    for n, base in ((1, 70), (2, 79), (3, 88)):
        s.add('Lfo%d Wave' % n, nr=(0, base), mx=36, t=L, gen=(0, 6))
        s.add('Lfo%d Rate' % n, nr=(0, base + 6), df=68, gen=(20, 100))
        s.add('Lfo%d Phase' % n, nr=(0, base + 1))
        s.add('Lfo%d Slew' % n, nr=(0, base + 2))
        s.add('Lfo%d Delay' % n, nr=(0, base + 4))
    s.add('Vibrato Rate', cc=76, df=64)
    s.add('Vibrato Depth', cc=77)

    for i, cc in enumerate((91, 92, 93, 94, 95)):
        s.add('FX Slot%d Level' % (i + 1), cc=cc, gen=(0, 90) if i < 2 else None)
    s.add('FX Feedback', nr=(0, 98))
    s.add('Delay1 Time', nr=(1, 6), df=64, gen=(20, 110))
    s.add('Delay1 Feedback', nr=(1, 8), df=64, gen=(10, 100))
    s.add('Delay1 Width', nr=(1, 9), df=127)
    s.add('Reverb1 Decay', nr=(1, 19), df=90, gen=(30, 120))
    s.add('Reverb1 Damping', nr=(1, 20), df=64)
    s.add('Chorus1 Rate', nr=(1, 25), df=20, gen=(5, 60))
    s.add('Chorus1 Feedback', nr=(1, 27), df=64, bip=True)
    s.add('Chorus1 Depth', nr=(1, 28), df=64, gen=(20, 110))
    s.add('Chorus1 Delay', nr=(1, 29), df=64)
    s.add('Dist1 Type', nr=(1, 0), mx=6, t=D)
    s.add('Dist1 Comp', nr=(1, 1), df=100)
    s.add('EQ Bass', nr=(0, 105), df=64, bip=True)
    s.add('EQ Mid', nr=(0, 107), df=64, bip=True)
    s.add('EQ Treble', nr=(0, 109), df=64, bip=True)
    s.add('Pan Mod Rate', cc=88)
    s.add('Pan Mod Depth', cc=90)

    s.add('Arp On', nr=(1, 61), mx=1, t=OFFON)
    s.add('Arp Mode', nr=(1, 65))
    s.add('Arp Pattern', nr=(1, 66), mx=32, off=-1)
    s.add('Arp Rate Sync', nr=(1, 63))
    s.add('Arp Octaves', nr=(1, 62), mx=5)
    s.add('Arp Gate', nr=(1, 64), df=64)
    s.add('Arp Velocity', nr=(1, 67))

    mods = []
    for m in range(4):
        b = 83 + m * 5
        mods.append(('Mod %d' % (m + 1), [
            s.add('Mod%d Source1' % (m + 1), nr=(1, b), mx=17, t=MS),
            s.add('Mod%d Source2' % (m + 1), nr=(1, b + 1), mx=17, t=MS),
            s.add('Mod%d Depth' % (m + 1), nr=(1, b + 3), df=64, bip=True),
            s.add('Mod%d Destination' % (m + 1), nr=(1, b + 4)),
        ]))

    osc = lambda o: ['Osc%d %s' % (o, x) for x in ('Wave', 'PW/Index', 'Virtual Sync', 'Hardness', 'Density',
                                                     'Density Detune', 'Semitone', 'Cents', 'WT Interpolate')]
    s.tab('OSC', ('Osc 1', osc(1)), ('Osc 2', osc(2)), ('Osc 3', osc(3)),
          ('Voice', ['Poly Mode', 'Unison Voices', 'Unison Detune', 'Osc Drift', 'Osc Start Phase', 'Portamento', 'Pre-Glide']))
    s.tab('MIX', ('Mixer', ['Osc1 Level', 'Osc2 Level', 'Osc3 Level', 'Ring 1*3 Level', 'Ring 2*3 Level', 'Noise Level']),
          ('Output', ['Pan', 'FX Dry:Wet', 'Stereo Width', 'Pan Mod Rate', 'Pan Mod Depth']))
    filt = lambda f: ['Filter%d %s' % (f, x) for x in ('Frequency', 'Resonance', 'Env2 Amount', 'Tracking', 'Type',
                                                         'Drive', 'Drive Type', 'Q Normalise')]
    s.tab('FILTER', ('Filter 1', filt(1)), ('Filter 2', filt(2)), ('Routing', ['Filter Routing', 'Filter Balance']))
    s.tab('ENV', ('Amp', ['Amp Attack', 'Amp Decay', 'Amp Sustain', 'Amp Release', 'Amp Velocity']),
          ('Filter', ['Filt Env Attack', 'Filt Env Decay', 'Filt Env Sustain', 'Filt Env Release', 'Filt Env Velocity']),
          ('Env 3', ['Env3 Delay', 'Env3 Attack', 'Env3 Decay', 'Env3 Sustain', 'Env3 Release']))
    lfo = lambda n: ['Lfo%d %s' % (n, x) for x in ('Wave', 'Rate', 'Phase', 'Slew', 'Delay')]
    s.tab('LFO', ('LFO 1', lfo(1)), ('LFO 2', lfo(2)), ('LFO 3', lfo(3)), ('Vibrato', ['Vibrato Rate', 'Vibrato Depth']))
    s.tab('FX', ('Slots', ['FX Slot1 Level', 'FX Slot2 Level', 'FX Slot3 Level', 'FX Slot4 Level', 'FX Slot5 Level', 'FX Feedback']),
          ('Delay', ['Delay1 Time', 'Delay1 Feedback', 'Delay1 Width']),
          ('Reverb', ['Reverb1 Decay', 'Reverb1 Damping']),
          ('Chorus', ['Chorus1 Rate', 'Chorus1 Depth', 'Chorus1 Feedback', 'Chorus1 Delay']),
          ('Distortion', ['Dist1 Type', 'Dist1 Comp']), ('EQ', ['EQ Bass', 'EQ Mid', 'EQ Treble']))
    s.tab('ARP', ('Arpeggiator', ['Arp On', 'Arp Mode', 'Arp Pattern', 'Arp Rate Sync', 'Arp Octaves', 'Arp Gate', 'Arp Velocity']))
    s.tab('MOD', *mods)
    s.write('ultranova.json', {'source': 'Novation UltraNova MIDI implementation & user guide'})


# ------------------------------------------------------------------ MicroFreak
def microfreak():
    s = Sheet()
    # CC 9 ranges per oscillator type (firmware 5); the middle of each range is sent
    types = [(0, 11, 'Basic Waves'), (12, 16, 'SuperWave'), (17, 22, 'Wavetable'), (23, 27, 'Harmo'),
             (28, 33, 'Karplus Str'), (34, 38, 'V. Analog'), (39, 44, 'Waveshaper'), (45, 49, 'Two Op FM'),
             (50, 55, 'Formant'), (56, 60, 'Chords'), (61, 66, 'Speech'), (67, 71, 'Modal'), (72, 77, 'Noise'),
             (78, 82, 'Bass'), (83, 88, 'SawX'), (89, 93, 'Harm'), (94, 99, 'WaveUser'), (100, 104, 'Sample'),
             (105, 110, 'Scan Grains'), (111, 115, 'Cloud Grains'), (116, 121, 'Hit Grains'), (122, 127, 'Vocoder')]
    T = s.lst('mfType', {'v': [(a + b) // 2 for a, b, _ in types], 'l': [n for _, _, n in types]})
    s.add('Osc Type', cc=9, df=5, t=T, gen=(0, 60))
    s.add('Wave', cc=10, df=0, gen=(0, 127))
    s.add('Timbre', cc=12, df=64, gen=(10, 117))
    s.add('Shape', cc=13, df=64, gen=(10, 117))
    s.add('Glide', cc=5, gen=(0, 25))
    s.add('Cutoff', cc=23, df=127, gen=(30, 115))
    s.add('Resonance', cc=83, df=0, gen=(0, 100))
    s.add('Filter Amount', cc=26, df=64, bip=True, gen=(50, 120))
    s.add('Attack', cc=105, df=0, gen=(0, 60))
    s.add('Decay/Release', cc=106, df=50, gen=(15, 110))
    s.add('Sustain', cc=29, df=127, gen=(0, 127))
    s.add('Cyc Rise', cc=102, df=40, gen=(0, 100))
    s.add('Cyc Fall', cc=103, df=60, gen=(0, 110))
    s.add('Cyc Hold', cc=28, df=64, gen=(0, 127))
    s.add('Cyc Amount', cc=24, df=0, gen=(0, 90))
    s.add('LFO Rate', cc=93, df=50, gen=(10, 100))
    s.add('LFO Rate Sync', cc=94, df=64)
    s.add('Arp/Seq Rate', cc=91, df=64)
    s.add('Arp/Seq Rate Sync', cc=92, df=64)
    s.add('Spice', cc=2, df=0)
    HOLD = s.lst('mfHold', {'v': [0, 127], 'l': ['Off', 'On']})
    s.add('Hold', cc=64, df=0, t=HOLD)
    s.tab('OSC', ('Oscillator', ['Osc Type', 'Wave', 'Timbre', 'Shape', 'Glide']))
    s.tab('FILTER', ('Filter', ['Cutoff', 'Resonance', 'Filter Amount']))
    s.tab('ENV', ('Envelope', ['Attack', 'Decay/Release', 'Sustain']),
          ('Cycling Env', ['Cyc Rise', 'Cyc Fall', 'Cyc Hold', 'Cyc Amount']))
    s.tab('LFO', ('LFO', ['LFO Rate', 'LFO Rate Sync']), ('Arp / Seq', ['Arp/Seq Rate', 'Arp/Seq Rate Sync']))
    s.tab('PLAY', ('Keyboard', ['Spice', 'Hold', 'Glide']))
    s.write('microfreak.json', {'source': 'Arturia MicroFreak manual, MIDI CC list'})


# ------------------------------------------------------------------ any synth
def generic():
    s = Sheet()
    gm = {1: 'Mod Wheel', 2: 'Breath', 4: 'Foot', 5: 'Portamento', 7: 'Volume', 8: 'Balance', 10: 'Pan',
          11: 'Expression', 64: 'Sustain', 65: 'Porta On', 66: 'Sostenuto', 67: 'Soft', 68: 'Legato',
          70: 'Variation', 71: 'Resonance', 72: 'Release', 73: 'Attack', 74: 'Cutoff', 75: 'Decay',
          76: 'Vib Rate', 77: 'Vib Depth', 78: 'Vib Delay', 84: 'Porta Ctrl', 91: 'Reverb', 92: 'Tremolo',
          93: 'Chorus', 94: 'Detune', 95: 'Phaser'}
    skip = {0, 6, 32, 38, 96, 97, 98, 99, 100, 101} | set(range(120, 128))
    df = {7: 100, 10: 64, 11: 127, 74: 127, 71: 0}
    names = {}
    for cc in range(128):
        if cc in skip: continue
        names[cc] = s.add(('CC %d %s' % (cc, gm[cc])) if cc in gm else 'CC %d' % cc, cc=cc, df=df.get(cc, 0),
                          bip=cc in (8, 10), gen=(20, 110) if cc in (71, 72, 73, 74, 75) else None)
    s.tab('SOUND', ('Sound', [names[c] for c in (74, 71, 73, 75, 72, 70, 76, 77, 78)]),
          ('FX', [names[c] for c in (91, 92, 93, 94, 95)]),
          ('Mix', [names[c] for c in (1, 2, 4, 5, 7, 8, 10, 11)]))
    rest = [c for c in sorted(names) if c not in (74, 71, 73, 75, 72, 70, 76, 77, 78, 91, 92, 93, 94, 95, 1, 2, 4, 5, 7, 8, 10, 11)]
    for i in range(0, len(rest), 32):
        chunk = rest[i:i + 32]
        s.tab('CC %d+' % chunk[0], *[('%d-%d' % (c[0], c[-1]), [names[x] for x in c]) for c in
                                      [chunk[j:j + 16] for j in range(0, len(chunk), 16)]])
    s.write('generic_cc.json', {'source': 'General MIDI controller numbers'})


ultranova()
microfreak()
generic()
