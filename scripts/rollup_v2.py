#!/usr/bin/env python3
"""Day-level rollup: merge v2 chunk JSONs into contiguous event blocks per day.

Input : batch/llm_v2/<chunk>.json (keep/trim extractions)
Output: batch/llm_v2/rollup_<YYYYMMDD>.json  (resume-safe)
Merging rule (from user): chunks that continue the same activity/movement/
conversation are merged into one event block; 10-minute granularity seams removed.

Usage: python3 -I scripts/rollup_v2.py
"""
import glob
import json
import os
from collections import defaultdict

ROOT = '/Users/sung-park/Projects/lifelog-vox/exports'
IN_DIR = os.path.join(ROOT, 'batch', 'llm_v2')
OUT_DIR = IN_DIR
API = 'http://localhost:11434/api/generate'
MODEL = 'qwen4:35b-a3b-nvfp4'

PROMPT = """너는 라이프로그 후처리 도구다. 같은 날 10분 청크별로 추출한 JSON들이 시간순으로져 있다.
직전 청크와 같은 활동·이동·대화가 이어지면 하나의 이벤트 블록으로 병합하라.
병합 시 가장 이른 time_range의 시작과 가장 늦은 끝을 합친 구간으로 하고, 중복 내용은 하나로 정리하라.
영상재생음(배경 미디어)은 각 이벤트의 background_media에만 남기고 사건 요약에는 섞지 마라.
JSON만 출력(마크다운 금지):
{"date": "<YYYY-MM-DD>", "events": [{"time_range": "...", "activity": "...", "user_utterances_summary": "...", "tone_and_traits": "...", "family_or_external_context": "...", "background_media": ["..."], "confidence_notes": "..."}], "day_summary": "하루 전체 3~5문장"}

## 청크 JSON (시간순)
{chunks}
"""


def main():
    days = defaultdict(list)
    for p in sorted(glob.glob(os.path.join(IN_DIR, '2*.json'))):
        cid = os.path.basename(p)[:-5]
        days[cid[:8]].append((cid, p))
    for date in sorted(days):
        out_path = os.path.join(OUT_DIR, f'rollup_{date}.json')
        if os.path.exists(out_path):
            print(f'{date} skip (exists)', flush=True)
            continue
        parts = []
        for cid, p in days[date]:
            try:
                parts.append(json.dumps(json.load(open(p, encoding='utf-8')),
                                        ensure_ascii=False))
            except (json.JSONDecodeError, OSError):
                parts.append(json.dumps({"chunk_id": cid, "_raw": None}))
        prompt = PROMPT.replace('{chunks}', '\n'.join(parts))
        req = {"model": MODEL, "stream": False, "format": "json",
               "keep_alive": "30m", "prompt": prompt,
               "options": {"temperature": 0.2}}
        try:
            import urllib.request
            r = urllib.request.urlopen(
                urllib.request.Request(API, data=json.dumps(req).encode()),
                timeout=1800)
            resp = json.load(r)
            try:
                body = json.loads(resp['response'])
            except (KeyError, json.JSONDecodeError):
                body = {"_raw": resp.get('response', '')}
            with open(out_path, 'w', encoding='utf-8') as f:
                json.dump(body, f, ensure_ascii=False, indent=1)
            print(f'{date} ok ({len(days[date])} chunks)', flush=True)
        except Exception as e:
            print(f'{date} FAIL {e}', flush=True)


if __name__ == '__main__':
    main()