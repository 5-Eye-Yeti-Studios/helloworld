#!/usr/bin/env python3
"""Builds the app's parameter table from gearmulator's parameter descriptions
(GPLv3, https://github.com/dsp56300/gearmulator).
Usage: gen_params.py <parameterDescriptions_C.json> <out.json>
Works with the Virus A/B/C file (osirusJucePlugin) and the TI file."""
import json, re, sys

src, out = sys.argv[1], sys.argv[2]
s = open(src).read()
s = s.replace("'\"'", '"\\""')
s = re.sub(r'(?m)\s//[^\n"]*$', '', s)
s = re.sub(r',(\s*[\]}])', r'\1', s)
d = json.loads(s)
ps = d['parameterdescriptions']
regions = {r['id']: r for r in d['regions'] if 'parameters' in r}

# group descriptions by (page, index); first one that is not a mode-specific "X/Y" alt wins
by_key = {}
for p in ps:
    by_key.setdefault((p['page'], p['index']), []).append(p)

def primary(lst):
    pub = [p for p in lst if p.get('isPublic', True) and not p['name'].startswith('deprecated')]
    if not pub:
        return None
    ctx = set(regions.get('vocoder', {}).get('parameters', [])) | set(regions.get('inputFollower', {}).get('parameters', []))
    def score(p):
        return ('/' in p['name']) + 2 * (p['name'] in ctx)
    return sorted(pub, key=score)[0]

name_to_key = {}
for p in ps:
    name_to_key[p['name']] = (p['page'], p['index'])

def is_bip(p, t):
    return bool(p.get('isBipolar', False) or t in ('signed', 'biPolarPercent', 'signedMidOff', 'pan', 'panPercent', 'signedNorm', 'keyfollowBase', 'octaveSigned'))

used_lists = set()
params = []
key_ok = set()
for (page, idx), lst in sorted(by_key.items()):
    p = primary(lst)
    if p is None:
        continue
    t = p.get('toText', '')
    if t in ('', 'unsignedZero', None):
        t = ''
    if t:
        used_lists.add(t)
    alts = [q['name'] for q in lst if q is not p and q.get('isPublic', True)]
    lo, hi = p.get('min', 0), p.get('max', 127)
    params.append({
        'p': page, 'i': idx, 'n': p['name'].strip(), 'min': lo, 'max': hi,
        'def': max(lo, min(hi, p.get('default', (lo + hi + 1) // 2 if is_bip(p, t) else lo))), 't': t,
        'bip': is_bip(p, t),
        'alt': [a for a in alts if not a.startswith('deprecated')],
    })
    key_ok.add((page, idx))

lists = {}
for name in sorted(used_lists | {'ascii', 'category'}):
    v = d['valuelists'].get(name)
    if v is None:
        continue
    if isinstance(v, dict):
        items = sorted((int(k), str(x)) for k, x in v.items())
        lists[name] = {'v': [a for a, _ in items], 'l': [b.strip() for _, b in items]}
    else:
        lists[name] = [str(x).strip().replace('^', '°') for x in v]

CONTEXT_REGIONS = ('vocoder', 'inputFollower', 'filterBank', 'chorus', 'delay')
labels = {}
def keys_of(region_ids, extra=(), drop=()):
    keys = []
    for rid in region_ids:
        if rid not in regions:
            continue
        for n in regions[rid]['parameters']:
            k = name_to_key.get(n)
            if k and k in key_ok and k not in keys and n not in drop:
                keys.append(k)
                if rid in CONTEXT_REGIONS:
                    labels[k] = n
    for n in extra:
        k = name_to_key.get(n)
        if k and k in key_ok and k not in keys:
            keys.append(k)
    return keys

arp_main = [n for n in regions['arp']['parameters'] if not n.startswith('Step ')]
CONTEXT_REGIONS = CONTEXT_REGIONS + ('delayReverb',)

TABS = [
    ('OSC', [('Osc 1', ['oscA'], []), ('Osc 2', ['oscB'], []), ('Osc 3', ['oscC'], []),
             ('Mix', ['oscCommon', 'noise'], []), ('Unison', ['unison'], [])]),
    ('FILTER', [('Filter 1', ['filterA'], []), ('Filter 2', ['filterB'], []),
                ('Routing', ['filterCommon'], [])]),
    ('ENV', [('Filter Env', ['envFilter'], []), ('Amp Env', ['envAmp'], []),
             ('Env 3', ['env3'], []), ('Env 4', ['env4'], [])]),
    ('LFO', [('LFO 1', ['lfoA'], []), ('LFO 2', ['lfoB'], []), ('LFO 3', ['lfoC'], [])]),
    ('MOD', [('Slot %d' % (i + 1), ['assign' + c], []) for i, c in enumerate('ABCDEF')]),
    ('FX', [('Chorus', ['chorus'], []), ('Phaser', ['phaser'], []), ('Distortion', ['distortion'], []),
            ('EQ', ['eq'], []), ('Character', ['bassBoost'], []),
            ('Delay', ['delay'], []), ('Reverb', ['reverb'], []), ('Delay/Reverb', ['delayReverb'], []),
            ('Filter Bank', ['filterBank'], []), ('Atomizer', ['atomizer'], []), ('Punch', ['punch'], [])]),
    ('ARP', [('Arp', [], arp_main)]),
    ('VOICE', [('Amp', ['amp'], ['Portamento Time', 'Panorama', 'Channel Volume', 'Balance']),
               ('Common', ['common'], ['Clock Tempo', 'Category1', 'Category2']),
               ('Input', ['input'], []), ('Vocoder', ['vocoder'], []),
               ('Follower', ['inputFollower'], []),
               ('Soft Knobs', [], ['Soft Knob-1 Single', 'Soft Knob-2 Single', 'Soft Knobs/Destination 3',
                                   'Soft Knob1 ShortName', 'Soft Knob2 ShortName', 'Soft Knob3 ShortName'])]),
]

tabs = []
placed = set()
for tname, secs in TABS:
    out_secs = []
    for sname, rids, extra in secs:
        labels.clear()
        ks = keys_of(rids, extra) if rids else keys_of([], extra)
        if not ks:
            continue
        ks = [k for k in ks if k[0] != 111 or k[1] >= 96]  # arp steps get their own editor
        placed.update(ks)
        # split big sections into pages of <= 12 knobs
        for n in range(0, len(ks), 12):
            chunk = ks[n:n + 12]
            label = sname if n == 0 else sname + ' +' * (n // 12)
            sec = {'n': label, 'k': [a * 128 + b for a, b in chunk]}
            if any(k in labels for k in chunk):
                sec['l'] = [labels.get(k, '') for k in chunk]
            out_secs.append(sec)
    tabs.append({'n': tname, 's': out_secs})

# global + multi pages
glob = [(p['p'], p['i']) for p in params if p['p'] == 115]
multi = [(p['p'], p['i']) for p in params if p['p'] == 114]
gsecs = []
for label, ks in (('Global', glob), ('Multi Part', multi)):
    for n in range(0, len(ks), 12):
        gsecs.append({'n': label + ' +' * (n // 12), 'k': [a * 128 + b for a, b in ks[n:n + 12]]})
tabs.append({'n': 'GLOBAL', 's': gsecs})
placed.update(glob); placed.update(multi)

leftover = [(p['p'], p['i'], p['n']) for p in params if (p['p'], p['i']) not in placed
            and not (p['p'] == 111 and p['i'] < 96)
            and not (p['p'] == 110 and 115 <= p['i'] <= 118)]  # editor-panel selectors
print('not placed:', leftover, file=sys.stderr)
if leftover:
    tabs[-2]['s'].append({'n': 'Extra', 'k': [a * 128 + b for a, b, _ in leftover]})

json.dump({'lists': lists, 'params': params, 'tabs': tabs}, open(out, 'w'), separators=(',', ':'))
print('params', len(params), 'lists', len(lists), 'tabs', [(t['n'], len(t['s'])) for t in tabs], file=sys.stderr)
