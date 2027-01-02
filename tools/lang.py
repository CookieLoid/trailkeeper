"""Keeps the translations complete. The English text in the code and the data is the key, so a text that changes needs a new translation.

  python tools/lang.py missing <folder>   writes what still needs translating to <folder>/<language>-ui.json and -content.json, numbered
  python tools/lang.py add <nl|fr|de> <ui|content> <numbered.json> <translated.json>   adds translations: {"0": "...", "1": "..."}
  python tools/lang.py check              says what is missing, left over or has other numbers than the English text
"""
import json, os, re, sys
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main')
LANGS = ('nl', 'fr', 'de')
def load(p): return json.load(open(p, encoding='utf8'))
def save(p, v): json.dump(v, open(p, 'w', encoding='utf8', newline='\n'), ensure_ascii=False, indent=0)
def asset(n): return os.path.join(ROOT, 'assets', n)
def unique(l): return list(dict.fromkeys(s for s in l if s.strip()))

def ui():
    """Every text in tr("...") or key("...") in the code."""
    out = []
    for d, _, files in sorted(os.walk(os.path.join(ROOT, 'java'))):
        for f in sorted(files):
            t = open(os.path.join(d, f), encoding='utf8').read()
            for m in re.finditer(r'\b(?:tr|key)\(\s*"((?:[^"\\]|\\.)*)"', t):
                if re.search(r'(?<!\\)\$', m[1]): sys.exit(f'{f}: use {{0}} instead of a template in {m[1]}')
                out.append(re.sub(r'\\(.)', lambda e: {'n': '\n'}.get(e[1], e[1]), m[1]))
    return unique(out)
def content():
    g, l, s, out = load(asset('guide.json')), load(asset('laws.json')), load(asset('symbols.json')), []
    out.append(g['checked'])
    for a in g['articles']:
        out += [a['group'], a['title'], a['intro'], *a['keys']]
        for p in a['parts']: out += [p['title'], *p['points']]
    for p in g['packs']:
        out += [p['title'], p['detail']]
        for i in p['items']: out += i.split('|', 1)
    out += s['groups']
    for x in s['symbols']: out += [x['name'], x['about']]
    out.append(l['checked'])
    for c in l['countries']: out += [c['name'], c['short'], *c['can'], *c['cannot'], c.get('note', '')]
    return unique(out)
def file(lang, kind): return asset(f'lang/{lang}{"" if kind == "ui" else "-content"}.json')
def have(lang, kind): return load(file(lang, kind)) if os.path.exists(file(lang, kind)) else {}
def numbers(t): return sorted(re.sub(r'[.,\s\u202f\u00a0](?=\d{3}\b)', '', t) and re.findall(r'\d+', re.sub(r'(?<=\d)[.,\u202f\u00a0 ](?=\d{3}\b)', '', t)))
def odd(en, t):
    if not t.strip(): return 'empty'
    if sorted(re.findall(r'\{\d\}', en)) != sorted(re.findall(r'\{\d\}', t)): return 'other placeholders'
    if numbers(en) != numbers(t): return 'other numbers'

if __name__ == '__main__':
    what = sys.argv[1] if len(sys.argv) > 1 else 'check'; texts = dict(ui=ui(), content=content())
    if what == 'missing':
        for lang in LANGS:
            for k, l in texts.items():
                h = have(lang, k); todo = [s for s in l if s not in h]; print(lang, k, len(todo), 'missing')
                save(os.path.join(sys.argv[2], f'{lang}-{k}.json'), {str(i): s for i, s in enumerate(todo)})
    elif what == 'add':
        lang, kind, a, b = sys.argv[2:6]; en, t, h = load(a), load(b), have(lang, kind)
        for i, s in en.items():
            if i not in t: print('not translated', i, s[:60]); continue
            p = odd(s, t[i])
            if p: print(f'{p} at {i}\n  {s}\n  {t[i]}')
            h[s] = t[i]
        save(file(lang, kind), {s: h[s] for s in texts[kind] if s in h})
    else:
        bad = 0
        for lang in LANGS:
            for k, l in texts.items():
                h = have(lang, k); m = [s for s in l if s not in h]; o = [s for s in h if s not in l]; n = [(s, h[s], odd(s, h[s])) for s in l if s in h and odd(s, h[s])]
                print(lang, k, len(l), 'texts,', len(m), 'missing,', len(o), 'left over,', len(n), 'odd'); bad += len(m) + len(o)
                for s in m[:5]: print('   missing:', s[:90])
                for s, t, p in n: print(f'   {p}: {s[:90]} -> {t[:90]}')
        sys.exit(1 if bad else 0)
