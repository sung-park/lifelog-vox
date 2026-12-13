#!/usr/bin/env python3
"""Re-extract chunk meaning with v2 prompt (glossary + extraction priority + persona schema).

Input : batch/filtered/decisions.json (keep/trim chunks) + batch/filtered/<chunk>.txt
Output: batch/llm_v2/<chunk>.json  (resume-safe: existing files are skipped)
Note  : fixed prompt block stays byte-identical across chunks (prefix-cache friendly);
        chunk-specific fields are placed after the transcript header, at the tail.

Usage: python3 -I scripts/reextract_v2.py
"""
import json
import os
import urllib.request
from datetime import datetime, timedelta

ROOT = '/Users/sung-park/Projects/lifelog-vox/exports'
TPL = os.path.join(ROOT, 'batch', 'prompt_template_v2.txt')
OUT = os.path.join(ROOT, 'batch', 'llm_v2')
API = 'http://localhost:11434/api/generate'
MODEL = 'qwen4:35b-a3b-nvfp4'


def time_range(cid):
    dt = datetime.strptime(cid, '%Y%m%d_%H%M%S')
    end = dt + timedelta(minutes=10)
    return f"{dt.month:02d}-{dt.day:02d} {dt:%H:%M}~{end:%H:%M}"


def main():
    os.makedirs(OUT, exist_ok=True)
    decisions = json.load(
        open(os.path.join(ROOT, 'batch', 'filtered', 'decisions.json'),
             encoding='utf-8'))
    tpl = open(TPL, encoding='utf-8').read()
    targets = sorted(k for k, v in decisions.items()
                     if v['decision'] in ('keep', 'trim'))
    n_ok = n_fail = n_skip = 0
    for i, cid in enumerate(targets, 1):
        out_path = os.path.join(OUT, f'{cid}.json')
        if os.path.exists(out_path):
            n_skip += 1
            continue
        txt = open(os.path.join(ROOT, 'batch', 'filtered', f'{cid}.txt'),
                   encoding='utf-8').read()
        prompt = (tpl.replace('{chunk_id}', cid)
                     .replace('{time_range}', time_range(cid))
                     .replace('{transcript}', txt))
        req = {"model": MODEL, "stream": False, "format": "json",
               "keep_alive": "30m", "prompt": prompt,
               "options": {"temperature": 0.2}}
        try:
            r = urllib.request.urlopen(
                urllib.request.Request(API, data=json.dumps(req).encode()),
                timeout=900)
            resp = json.load(r)
            try:
                body = json.loads(resp['response'])
            except (KeyError, json.JSONDecodeError):
                body = {"_raw": resp.get('response', '')}
            with open(out_path, 'w', encoding='utf-8') as f:
                json.dump(body, f, ensure_ascii=False, indent=1)
            n_ok += 1
            print(f"[{i}/{len(targets)}] {cid} ok", flush=True)
        except Exception as e:
            n_fail += 1
            print(f"[{i}/{len(targets)}] {cid} FAIL {e}", flush=True)
    print(f"done ok={n_ok} fail={n_fail} skipped={n_skip}", flush=True)


if __name__ == '__main__':
    main()