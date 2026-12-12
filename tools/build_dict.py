#!/usr/bin/env python3
"""
构建页间内置离线词典与考试词表（app/src/main/assets/dict/）。

数据来源（均为开源）：
  - ECDICT  https://github.com/skywind3000/ECDICT  (MIT)          → 英汉释义、音标、IELTS / GRE 标签、词形变化
  - KyleBing/english-vocabulary  https://github.com/KyleBing/english-vocabulary (BSD-3-Clause)
                                                                  → CET-4 / CET-6 / 考研 / 托福 / 高中 / 初中 / SAT 词表与常用短语
  - mahavivo/english-wordlists  https://github.com/mahavivo/english-wordlists
                                                                  → 英语专业四/八级（TEM-4 / TEM-8）大纲词汇：仅取词头（未星标=四级，全部=八级），释义统一来自 ECDICT

用法：python3 tools/build_dict.py /workspace/dict-src
"""
import csv, gzip, json, os, re, sys

src = sys.argv[1] if len(sys.argv) > 1 else '/workspace/dict-src'
out = os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main', 'assets', 'dict')
os.makedirs(out, exist_ok=True)
csv.field_size_limit(10**9)
WORD_RE = re.compile(r"^[A-Za-z][A-Za-z'\-\. ]*[A-Za-z\.]$|^[A-Za-z]$")

def norm(w): return w.strip().lower()

# ---------- 词表 ----------
banks = {}
kyle = os.path.join(src, 'english-vocabulary', 'json')
kyle_phrases = {}
for bid, fn in [('cet4', '3-CET4-顺序.json'), ('cet6', '4-CET6-顺序.json'), ('kaoyan', '5-考研-顺序.json'), ('toefl', '6-托福-顺序.json'),
                ('gaozhong', '2-高中-顺序.json'), ('chuzhong', '1-初中-顺序.json'), ('sat', '7-SAT-顺序.json')]:
    data = json.load(open(os.path.join(kyle, fn), encoding='utf-8'))
    seen, words = set(), []
    for x in data:
        w = x['word'].strip()
        if WORD_RE.match(w) and norm(w) not in seen: seen.add(norm(w)); words.append(w)
        for p in x.get('phrases') or []:
            ph = (p.get('phrase') or '').strip(); tr = (p.get('translation') or '').strip()
            if ph and tr and ' ' in ph and WORD_RE.match(ph) and len(ph.split()) <= 4: kyle_phrases.setdefault(norm(ph), (ph, tr))
    banks[bid] = words

tem_all, tem4 = [], []
seen8, seen4 = set(), set()
for line in open(os.path.join(src, 'english-wordlists', '英语专业四八级词汇表.txt'), encoding='utf-8'):
    line = line.strip()
    if not line: continue
    star = line.startswith('*')
    head = line.lstrip('*').split(' [')[0].strip()
    for w in [h.strip() for h in head.split(',')]:
        if not w or not WORD_RE.match(w): continue
        if norm(w) not in seen8: seen8.add(norm(w)); tem_all.append(w)
        if not star and norm(w) not in seen4: seen4.add(norm(w)); tem4.append(w)
banks['tem4'] = tem4; banks['tem8'] = tem_all

# ---------- ECDICT ----------
rows = {}
ielts, gre = [], []
with open(os.path.join(src, 'ECDICT', 'ecdict.csv'), newline='', encoding='utf-8') as f:
    for r in csv.DictReader(f):
        w = r['word'].strip()
        if not WORD_RE.match(w) or len(w) > 40: continue
        tags = (r['tag'] or '').split()
        if 'ielts' in tags: ielts.append(w)
        if 'gre' in tags: gre.append(w)
        k = norm(w)
        prev = rows.get(k)
        if prev is None or (prev['word'] != k and w == k): rows[k] = r   # 同词不同大小写：优先小写词条
banks['ielts'] = sorted(set(ielts), key=str.lower); banks['gre'] = sorted(set(gre), key=str.lower)

listed = set(norm(w) for ws in banks.values() for w in ws)
def ival(s):
    try: return int(s)
    except: return 0

def keep(k, r):
    if not (r['translation'] or '').strip(): return False
    if ' ' in k: return k in listed or ival(r['collins']) > 0 or r['oxford'] == '1'
    if k in listed: return True
    frq, bnc = ival(r['frq']), ival(r['bnc'])
    return (0 < frq <= 50000) or (0 < bnc <= 50000) or ival(r['collins']) > 0 or r['oxford'] == '1' or bool((r['tag'] or '').strip())

def compact(tr):
    lines = [l.strip() for l in tr.replace('\\n', '\n').split('\n') if l.strip()]
    main = [l for l in lines if not l.startswith('[网络]')] or lines[:1]
    res = []
    for l in main[:4]:
        l = l.replace('\t', ' ')
        res.append(l if len(l) <= 80 else l[:80].rstrip('；;，, ') + '…')
    return ' | '.join(res)

entries, forms = {}, {}
for k, r in rows.items():
    if keep(k, r): entries[k] = r
# 词形：p 过去式 d 过去分词 i 现在分词 3 三单 s 复数 r 比较级 t 最高级；0 指向原形
for k, r in list(entries.items()):
    for part in (r['exchange'] or '').split('/'):
        if ':' not in part: continue
        t, v = part.split(':', 1)
        v = norm(v)
        if t in 'pdi3srt' and v and v != k and WORD_RE.match(v): forms.setdefault(v, k)
        if t == '0' and v and v != k and v in entries: forms.setdefault(k, v)

n_entries = 0
with gzip.open(os.path.join(out, 'ecdict-core.tsv.gz'), 'wt', encoding='utf-8', compresslevel=9) as g:
    g.write('# ECDICT (MIT) https://github.com/skywind3000/ECDICT · word\tphonetic\ttranslation\tcollins\toxford\n')
    for k in sorted(entries):
        r = entries[k]
        g.write('\t'.join([k, (r['phonetic'] or '').replace('\t', ' '), compact(r['translation']), str(ival(r['collins'])), '1' if r['oxford'] == '1' else '0']) + '\n')
        n_entries += 1
    # KyleBing 词表短语（BSD-3）：ECDICT 未收录时补充
    n_ph = 0
    for k, (ph, tr) in sorted(kyle_phrases.items()):
        if k in entries: continue
        g.write('\t'.join([k, '', 'phr. ' + tr.replace('\t', ' ')[:80], '0', '0']) + '\n'); n_ph += 1
with gzip.open(os.path.join(out, 'forms.tsv.gz'), 'wt', encoding='utf-8', compresslevel=9) as g:
    for f_, l in sorted(forms.items()):
        if f_ in entries and f_ not in forms: continue
        g.write(f_ + '\t' + l + '\n')
meta = {}
for bid, ws in banks.items():
    with gzip.open(os.path.join(out, 'bank-' + bid + '.txt.gz'), 'wt', encoding='utf-8', compresslevel=9) as g:
        g.write('\n'.join(ws) + '\n')
    meta[bid] = len(ws)
covered = {bid: sum(1 for w in ws if norm(w) in entries or norm(w) in forms) for bid, ws in banks.items()}
json.dump({'entries': n_entries, 'phrasesFromLists': n_ph, 'forms': len(forms), 'banks': meta, 'covered': covered}, open(os.path.join(out, 'manifest.json'), 'w'), ensure_ascii=False, indent=1)
print(json.dumps({'entries': n_entries, 'phrases': n_ph, 'forms': len(forms), 'banks': meta, 'covered': covered}, ensure_ascii=False))
