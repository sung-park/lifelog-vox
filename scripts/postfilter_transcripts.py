#!/usr/bin/env python3
"""Post-STT hallucination/noise filter for lifelog-vox transcripts.

Reads whisper-cli text output (batch/txt/*.txt), detects repetition-loop
hallucinations and near-silence garbage, and writes cleaned transcripts plus
per-chunk decisions to batch/filtered/.

Decisions:
  keep - real content, only trivial consecutive-duplicate cleanup
  trim - loop-heavy but has >=TRIM_MIN usable unique lines before/around loops
  drop - too short, or loops dominate with too little usable content

Note: the trim/drop gate is an ABSOLUTE usable-line count (TRIM_MIN), not a
ratio of total lines — loop chunks have hundreds of repeated lines, so a
ratio gate (>=20%) false-dropped chunks with 30-50 real lines (found in
2026-12-06 manual review: 191828, 185828, 152824, 113714).

Usage: python3 scripts/postfilter_transcripts.py
Then run the LLM stage over batch/filtered/*.txt (see batch_transcribe.sh).
"""
import glob
import json
import os
import re
from collections import Counter

ROOT = '/Users/sung-park/Projects/lifelog-vox/exports'
TXT_DIR = os.path.join(ROOT, 'batch', 'txt')
OUT_DIR = os.path.join(ROOT, 'batch', 'filtered')

MIN_LINES = 3          # fewer usable lines -> drop
REPEAT_RATIO = 0.5     # >=50% duplicate lines -> loop-heavy
MAX_GLOBAL = 8         # one line appearing >=8 times -> loop-heavy
MAX_RUN = 6            # same line >=6 times consecutively -> loop-heavy
TRIM_MIN = 8           # loop-heavy but >=8 usable lines -> trim (absolute,
                       # not a ratio: loops inflate the denominator)


def norm(line: str) -> str:
    """Strip timestamps/punctuation/spacing for duplicate comparison."""
    s = re.sub(r'^\[[^\]]*\]\s*', '', line)
    s = re.sub(r'[\s.,!?""\'()\[\]{}\-_~…·]+', '', s)
    return s.lower()


def analyze(lines):
    norms = [norm(l) for l in lines if norm(l)]
    n = len(norms)
    if n == 0:
        return {'n': 0, 'uniq': 0, 'ratio': 1.0, 'max_run': 0, 'max_count': 0,
                'counts': Counter(), 'norms': []}
    counts = Counter(norms)
    max_run = run = 1
    prev = None
    for x in norms:
        run = run + 1 if x == prev else 1
        max_run = max(max_run, run)
        prev = x
    top_count = counts.most_common(1)[0][1]
    return {'n': n, 'uniq': len(counts), 'ratio': 1 - len(counts) / n,
            'max_run': max_run, 'max_count': top_count, 'counts': counts,
            'norms': norms}


def clean(lines, a):
    """Collapse consecutive dupes to 1; cap globally-repeated lines at 2."""
    out, prev = [], None
    for l in lines:
        k = norm(l)
        if k and k == prev:
            continue
        if k and a['counts'][k] >= MAX_GLOBAL and \
                sum(1 for o in out if norm(o) == k) >= 2:
            continue
        out.append(l.rstrip())
        prev = k if k else None
    return out


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    decisions = {}
    stats = Counter()
    for path in sorted(glob.glob(os.path.join(TXT_DIR, '*.txt'))):
        chunk = os.path.basename(path)[:-4]
        lines = open(path, encoding='utf-8', errors='replace').read().splitlines()
        lines = [l for l in lines if l.strip()]
        a = analyze(lines)

        if a['n'] < MIN_LINES:
            decision, reason = 'drop', f'too_short({a["n"]}lines)'
        elif a['ratio'] >= REPEAT_RATIO or a['max_count'] >= MAX_GLOBAL \
                or a['max_run'] >= MAX_RUN:
            cleaned = clean(lines, a)
            usable = len([l for l in cleaned if norm(l)])
            if usable >= TRIM_MIN:
                decision, reason = 'trim', \
                    f'loop(ratio={a["ratio"]:.2f},run={a["max_run"]},top={a["max_count"]})'
            else:
                decision, reason = 'drop', \
                    f'loop_dominant(ratio={a["ratio"]:.2f},top={a["max_count"]})'
            lines = cleaned
        else:
            decision, reason = 'keep', 'ok'
            lines = clean(lines, a)

        decisions[chunk] = {'decision': decision, 'reason': reason,
                            'n_lines': a['n'], 'kept_lines': len(lines),
                            'repeat_ratio': round(a['ratio'], 3),
                            'max_run': a['max_run'], 'max_count': a['max_count']}
        stats[decision] += 1
        with open(os.path.join(OUT_DIR, f'{chunk}.txt'), 'w',
                  encoding='utf-8') as f:
            f.write('\n'.join(lines) + '\n')

    with open(os.path.join(OUT_DIR, 'decisions.json'), 'w',
              encoding='utf-8') as f:
        json.dump(decisions, f, ensure_ascii=False, indent=1)

    print(f"total={sum(stats.values())} keep={stats['keep']} "
          f"trim={stats['trim']} drop={stats['drop']}")
    print('\nworst offenders (drop/trim by repeat_ratio):')
    ranked = sorted(decisions.items(),
                    key=lambda kv: -kv[1]['repeat_ratio'])[:10]
    for c, d in ranked:
        print(f"  {c}  {d['decision']:4}  ratio={d['repeat_ratio']:.2f} "
              f"top={d['max_count']:3} run={d['max_run']:3}  {d['reason']}")


if __name__ == '__main__':
    main()