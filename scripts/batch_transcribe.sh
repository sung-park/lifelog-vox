#!/bin/bash
# lifelog-vox batch post-processing: m4a -> wav -> whisper STT -> local LLM meaning extraction
# Usage: bash scripts/batch_transcribe.sh
set -u
ROOT=/Users/sung-park/Projects/lifelog-vox/exports
MODEL=$ROOT/models/ggml-large-v3-turbo-q5_0.bin
PROMPT_TPL=$ROOT/batch/prompt_template.txt
LOG=$ROOT/batch/progress.log
API=http://localhost:11434/api/generate
mkdir -p "$ROOT/batch/wav" "$ROOT/batch/txt" "$ROOT/batch/llm"
: > "$ROOT/batch/skipped.txt"

# ---- Stage A: STT every m4a chunk (resume-safe) ----
for f in "$ROOT"/files/audio_chunks/*.m4a; do
  b=$(basename "$f" .m4a)
  [ -f "$ROOT/batch/txt/$b.txt" ] && continue
  echo "[$(date +%H:%M:%S)] STT $b" >> "$LOG"
  if afconvert -f WAVE -d LEI16@16000 -c 1 "$f" "$ROOT/batch/wav/$b.wav" 2>>"$LOG"; then
    whisper-cli -m "$MODEL" -f "$ROOT/batch/wav/$b.wav" -l ko -t 8 -otxt -oj -of "$ROOT/batch/txt/$b" >>"$LOG" 2>&1
  fi
  rm -f "$ROOT/batch/wav/$b.wav"
done
echo "[$(date +%H:%M:%S)] STT stage done" >> "$LOG"

# ---- Stage B: LLM meaning extraction (gate: transcript >= 100 chars) ----
for t in "$ROOT"/batch/txt/*.txt; do
  b=$(basename "$t" .txt)
  [ -f "$ROOT/batch/llm/$b.json" ] && continue
  chars=$(python3 -I -c "import sys;print(len(open(sys.argv[1],encoding='utf-8',errors='replace').read()))" "$t")
  if [ "$chars" -lt 100 ]; then
    echo "$b $chars" >> "$ROOT/batch/skipped.txt"
    continue
  fi
  echo "[$(date +%H:%M:%S)] LLM $b ($chars chars)" >> "$LOG"
  python3 -I - "$t" "$PROMPT_TPL" > /tmp/vox_req.json <<'PYEOF'
import json, sys
txt = open(sys.argv[1], encoding='utf-8', errors='replace').read()
tpl = open(sys.argv[2], encoding='utf-8').read()
prompt = tpl.replace('{transcript}', txt)
print(json.dumps({"model": "qwen4:35b-a3b-nvfp4", "stream": False,
                  "prompt": prompt, "options": {"temperature": 0.2}}))
PYEOF
  curl -s --max-time 900 "$API" -d @/tmp/vox_req.json -o "$ROOT/batch/llm/$b.json"
done
rm -f /tmp/vox_req.json
echo "[$(date +%H:%M:%S)] LLM stage done" >> "$LOG"