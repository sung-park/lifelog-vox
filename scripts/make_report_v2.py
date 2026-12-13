#!/usr/bin/env python3
"""Render v2 pipeline outputs (rollup JSONs + filter decisions) into
exports/batch/REPORT_v2.md — a human-readable timeline report.

Usage: python3 -I scripts/make_report_v2.py
"""
import glob
import json
import os
from collections import Counter

ROOT = '/Users/sung-park/Projects/lifelog-vox/exports'
BATCH = os.path.join(ROOT, 'batch')
OUT = os.path.join(BATCH, 'REPORT_v2.md')


def fmt_list(items):
    if not items:
        return '-'
    if isinstance(items, str):
        return items
    return '\n'.join(f'- {i}' for i in items if i)


def main():
    decisions = json.load(open(os.path.join(BATCH, 'filtered',
                                            'decisions.json'),
                               encoding='utf-8'))
    stats = Counter(v['decision'] for v in decisions.values())
    n_txt = len(glob.glob(os.path.join(BATCH, 'txt', '*.txt')))
    rolls = sorted(glob.glob(os.path.join(BATCH, 'llm_v2',
                                          'rollup_*.json')))

    lines = []
    lines.append('# 라이프로그 v2 후처리 리포트')
    lines.append('')
    lines.append(f'- 전사 {n_txt}청크 → 필터 keep {stats["keep"]} / '
                 f'trim {stats["trim"]} / drop {stats["drop"]}')
    lines.append(f'- v2 의미추출 {len(glob.glob(os.path.join(BATCH, "llm_v2", "2*.json")))}청크 '
                 f'+ 일 단위 롤업 {len(rolls)}개')
    lines.append('- 파이프라인: whisper-cpp → postfilter → reextract_v2 '
                 '(고정사전+추출우선순위) → rollup_v2 (이벤트 병합)')
    lines.append('')

    for rp in rolls:
        r = json.load(open(rp, encoding='utf-8'))
        date = os.path.basename(rp)[7:15]
        dd = f'{date[4:6]}-{date[6:8]}'
        evs = r.get('events', [])
        lines.append(f'## {dd} ({len(evs)}개 이벤트)')
        lines.append('')
        if r.get('day_summary'):
            lines.append(f'> {r["day_summary"]}')
            lines.append('')
        for e in evs:
            lines.append(f'### {e.get("time_range", "?")}')
            lines.append(f'**활동**: {e.get("activity", "-")}')
            u = e.get('user_utterances_summary')
            if u:
                lines.append(f'**사용자 발화**: {u}')
            t = e.get('tone_and_traits')
            if t:
                lines.append(f'**말투·성향**: {t}')
            fc = e.get('family_or_external_context')
            if fc:
                lines.append(f'**가족·외부 맥락**: {fc}')
            bm = e.get('background_media')
            if bm:
                lines.append(f'**배경 미디어**: {fmt_list(bm)}')
            cn = e.get('confidence_notes')
            if cn:
                lines.append(f'**주의**: {cn}')
            lines.append('')

    with open(OUT, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines))
    print(f'wrote {OUT} ({len(lines)} lines)')


if __name__ == '__main__':
    main()