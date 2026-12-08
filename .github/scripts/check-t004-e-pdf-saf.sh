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
