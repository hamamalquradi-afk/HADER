#!/usr/bin/env bash
set -euo pipefail
mkdir -p draft-qa
for label in first repeat; do
  path="draft-qa/student-template-${label}.pdf"
  adb pull "/sdcard/Download/hader-qa-template-${label}.pdf" "$path"
  test -s "$path"
  python3 - "$path" <<'PY'
import sys
from pathlib import Path
p = Path(sys.argv[1])
b = p.read_bytes()
assert b.startswith(b"%PDF-") and b.rstrip().endswith(b"%%EOF") and 1024 < len(b) < 1000000
print(p.name, len(b), "bytes")
PY
  sha256sum "$path"
done | tee draft-qa/pdf-saf-sha256.txt
test "$(adb shell 'if [ -e /sdcard/Download/hader-qa-template-cancel.pdf ]; then echo present; else echo absent; fi' | tr -d '\r')" = absent

for label in first repeat; do
  path="draft-qa/import-errors-${label}.csv"
  adb pull "/sdcard/Download/hader-qa-errors-${label}.csv" "$path"
  python3 - "$path" <<'PY'
import csv, io, sys
from pathlib import Path
b=Path(sys.argv[1]).read_bytes()
rows=list(csv.reader(io.StringIO(b.decode("utf-8"),newline="")))
assert rows==[["source_row","source_page","error_category","validation_reason","resolution_status"],["2","","invalid_name","اسم ناقص أو غير صالح","unselected_needs_review"]]
assert b.endswith(b"\r\n")
print(sys.argv[1], len(b), "bytes")
PY
  sha256sum "$path"
done | tee draft-qa/errors-saf-sha256.txt
cmp draft-qa/import-errors-first.csv draft-qa/import-errors-repeat.csv
test "$(adb shell 'if [ -e /sdcard/Download/hader-qa-errors-cancel.csv ]; then echo present; else echo absent; fi' | tr -d '\r')" = absent
