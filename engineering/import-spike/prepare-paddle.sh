#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
out=paddle/build/generated/model-assets
mkdir -p "$out"
rev=14aaedcd75825982689ecf5cd64ab33ee083215a
base="https://huggingface.co/PaddlePaddle/arabic_PP-OCRv5_mobile_rec_onnx/resolve/$rev"
curl --fail --location --retry 2 --max-time 180 --max-filesize 15000000 --proto '=https' --proto-redir '=https' "$base/inference.onnx" -o "$out/model.onnx"
printf '%s  %s\n' 799113ebf267fbe742deb99eb36e8d42c9ddc5291ceacf92add41b4d52a59110 "$out/model.onnx" | sha256sum -c -
curl --fail --location --retry 2 --max-time 60 --max-filesize 65536 --proto '=https' --proto-redir '=https' "$base/inference.yml" -o "$out/inference.yml"
python3 - "$out" <<'PY'
import json, pathlib, re, sys, yaml
out=pathlib.Path(sys.argv[1])
cfg=yaml.safe_load((out/'inference.yml').read_text())
assert cfg['Global']['model_name']=='arabic_PP-OCRv5_mobile_rec'
assert cfg['PostProcess']['name']=='CTCLabelDecode'
chars=cfg['PostProcess']['character_dict']
assert 100<len(chars)<2000 and all(isinstance(x,str) and 0<len(x)<=8 for x in chars)
# Preserve exact dictionary order, including repeated entries; model shape must match.
assert len(chars)==747 and ' ' not in chars, 'unexpected dictionary for pinned CTC model'
# The published PaddleX decoder appends one space; CTC blank remains emission 0.
chars=chars+[' ']
(out/'dictionary.json').write_text(json.dumps(chars,ensure_ascii=False))
source=pathlib.Path('probe/src/ocrTest/java/com/hader/spike/OcrProbeTest.java').read_text()
corpus={}
for field in ('names','heldout'):
    raw=re.search(r'String\[\] '+field+r'=\{(.*?)\};',source,re.S).group(1)
    corpus[field]=re.findall(r'"([^"]+)"',raw)
    assert len(corpus[field])==20 and len(set(corpus[field]))==20
assert not set(corpus['names']) & set(corpus['heldout'])
(out/'corpus.json').write_text(json.dumps(corpus,ensure_ascii=False))
(out/'inference.yml').unlink()
PY
sha256sum "$out/"* 
wc -c "$out/"*
