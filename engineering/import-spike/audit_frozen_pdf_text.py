#!/usr/bin/env python3
"""Synthetic-only diagnostics. Never run a parser on an unpinned file here.

The v4 work is independent. This probe only identifies ambiguous Identity-H
glyph runs missed by layout checks; it never accepts or emits candidate rows.
It assumes pypdf is installed on the host; never bundle it in the Android APK.
"""
from collections import Counter
from contextlib import redirect_stderr
from hashlib import sha256
from io import BytesIO, StringIO
import json
from pathlib import Path
import re
import subprocess

from pypdf import PdfReader
from pypdf.generic import ContentStream, TextStringObject

ROOT = Path(__file__).parent / "fixtures" / "regression"
WEASY_SHA = "174da824f9bc05659d20c5e29f7ba4dc21ee254d9b02402f314be710c00e914a"
BFCHAR = re.compile(rb"beginbfchar(.*?)endbfchar", re.S)
PAIR = re.compile(rb"<([0-9a-fA-F]{4})>\s*<([0-9a-fA-F]*)>")


def profile(font):
    if font.get("/Encoding") != "/Identity-H" or "/ToUnicode" not in font:
        return None
    cmap = font["/ToUnicode"].get_data()
    # This deliberately handles only the known frozen fixture profile. No
    # assumption is made about general CMaps, marked content, or bfrange.
    if b"beginbfrange" in cmap:
        return None
    mappings = {}
    for block in BFCHAR.findall(cmap):
        for src, dst in PAIR.findall(block):
            key = bytes.fromhex(src.decode("ascii"))
            value = bytes.fromhex(dst.decode("ascii")).decode("utf-16-be")
            if key in mappings and mappings[key] != value:
                return None
            mappings[key] = value
    return mappings or None


def audit_weasy():
    file = ROOT / "weasy-arabic.pdf"
    blob = file.read_bytes()
    if len(blob) != 13892 or sha256(blob).hexdigest() != WEASY_SHA:
        raise ValueError("Unknown regression input: refusing to parse")
    pdf = PdfReader(BytesIO(blob))
    if pdf.is_encrypted or len(pdf.pages) != 2:
        raise ValueError("Unexpected synthetic PDF structure")
    pages = []
    for number, page in enumerate(pdf.pages, 1):
        resources = page["/Resources"]["/Font"]
        fonts = {name: profile(ref.get_object()) for name, ref in resources.items()}
        counts = Counter()
        current = None
        for operands, operator in ContentStream(page.get_contents(), pdf).operations:
            if operator == b"Tf":
                current = fonts.get(operands[0])
                continue
            if operator not in (b"Tj", b"TJ"):
                continue
            if current is None:
                counts["unsupported_runs"] += 1
                continue
            items = operands[0] if operator == b"TJ" else operands
            # ContentStream returns byte strings or strings that retain the original bytes.
            chunks = [item.original_bytes if isinstance(item, TextStringObject) else bytes(item)
                      for item in items if isinstance(item, (TextStringObject, bytes))]
            if any(len(chunk) % 2 for chunk in chunks):
                counts["unmapped_runs"] += 1
                continue
            tokens = [current.get(chunk[i:i+2]) for chunk in chunks for i in range(0, len(chunk), 2)]
            if None in tokens or "" in tokens:
                counts["unmapped_runs"] += 1
            words = [part for part in tokens if part and len(part) > 1]
            if any(a != b and b.startswith(a) for a in words for b in words):
                counts["overlapping_cluster_runs"] += 1
        if counts["unmapped_runs"] or counts["overlapping_cluster_runs"] or counts["unsupported_runs"]:
            decision = "REVIEW_REQUIRED"
        else:
            # Absence of these flags does not validate orientation/role/bounds.
            decision = "NOT_EVALUATED"
        pages.append({"page": number, **dict(counts), "decision": decision})
    return pages


def compare_render_and_text():
    """Recheck observed synthetic row data with independent extraction engines."""
    file = ROOT / "weasy-arabic.pdf"
    blob = file.read_bytes()
    if sha256(blob).hexdigest() != WEASY_SHA:
        raise ValueError("Unknown regression input: refusing to parse")
    # Only count leading-zero IDs and note whether header was duplicated. Do
    # not strip lines or merge glyph mappings to manufacture passing output.
    result = subprocess.run(
        ["pdftotext", "-layout", "-", "-"], input=blob, capture_output=True, timeout=15, check=True,
    ).stdout.decode("utf-8").split("\f")
    pdf = PdfReader(BytesIO(blob))
    with redirect_stderr(StringIO()):
        text_by_page = [p.extract_text(extraction_mode="layout") for p in pdf.pages]
    assert len(result) == 3 and not result[-1].strip() and len(text_by_page) == 2
    for page, (poppler, pypdf) in enumerate(zip(result, text_by_page), 1):
        identifier = f"0000{6+page}"
        assert identifier in poppler and identifier in pypdf
        assert "كشف تجريكشف تجريبي" in pypdf
    return {"independent_engines": ["Poppler", "pypdf"], "requested_ids_observed": 2,
            "exact_arabic_regression": "NOT_PASSED", "writes": 0}


if __name__ == "__main__":
    report = audit_weasy()
    assert len(report) == 2
    assert all(p["decision"] == "REVIEW_REQUIRED" and p.get("overlapping_cluster_runs", 0) > 0 for p in report)
    print(json.dumps({"pages": report, **compare_render_and_text()}, indent=2))
