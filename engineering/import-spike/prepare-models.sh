#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p reports
for kind in fast best; do
  if [[ "$kind" == fast ]]; then
    rev=65727574dfcd264acbb0c3e07860e4e9e9b22185
    blob=c8d129c67821c1592cac46836686b057ecc203dc
    size=1432056
    sha=e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729
  else
    rev=e2aad9b983032bb1beff9133104a67cdbb87ca4d
    blob=4b687c7d54c86cf6219aebe781b47284fd5d41f0
    size=12603724
    sha=ab9d157d8e38ca00e7e39c7d5363a5239e053f5b0dbdb3167dde9d8124335896
  fi
  dst="probe/build/generated/spike-assets/$kind/ara.traineddata"
  mkdir -p "$(dirname "$dst")"
  curl --fail --silent --show-error --location --max-time 120 --max-filesize 15000000 \
    "https://raw.githubusercontent.com/tesseract-ocr/tessdata_$kind/$rev/ara.traineddata" -o "$dst"
  test "$(stat -c '%s' "$dst")" = "$size"
  test "$(git hash-object "$dst")" = "$blob"
  printf '%s  %s\n' "$sha" "$dst" | sha256sum -c -
  printf '%s upstream=%s blob=%s bytes=%s\n' "$kind" "$rev" "$blob" "$size" | tee -a reports/models.txt
  sha256sum "$dst" | tee -a reports/models.txt
done
