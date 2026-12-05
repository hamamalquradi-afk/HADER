"""Build synthetic PDF assets once, then both Android jobs consume identical bytes."""
from pathlib import Path
import hashlib, subprocess
from reportlab.pdfgen import canvas
from reportlab.lib.pdfencrypt import StandardEncryption
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from weasyprint import HTML
import reportlab, weasyprint
out=Path("probe/build/generated/shared-pdf-assets")
out.mkdir(parents=True,exist_ok=True)
# WeasyPrint/Pango shaping, two fonts, two pages, exact known template.
def page(font, name, uid):
    return f"""<section style="font-family:{font}">
<div class="anchor">كشف تجريبي</div>
<div class="name">{name}</div><div class="id">{uid}</div><div class="grade">98</div>
<div class="signature">SIGNATURE-IGNORE</div>
<div class="mixed">مادة Alpha</div></section>"""
html="""<!doctype html><html lang="ar"><meta charset="utf-8"><style>
@page {size:720pt 420pt;margin:0} html,body {margin:0}
section {width:720pt;height:420pt;position:relative;break-after:page;font-size:20pt}
section:last-child {break-after:auto}
section div {position:absolute;white-space:nowrap;line-height:1.2}
.anchor {left:370pt;top:20pt;width:330pt;direction:rtl;text-align:right}
.name {left:260pt;top:100pt;width:440pt;direction:rtl;text-align:right}
.id {left:135pt;top:100pt;direction:ltr}
.grade {left:25pt;top:100pt;direction:ltr}
.signature {left:25pt;top:190pt;font-size:12pt;direction:ltr}
.mixed {left:260pt;top:250pt;width:440pt;direction:rtl;text-align:right}
</style>"""+page("'Noto Naskh Arabic'","طالب نموذج ألف","00007")+page("'DejaVu Sans'","طالبة نموذج باء","00008")
HTML(string=html).write_pdf(str(out/"weasy-arabic.pdf"))
# Independent ReportLab producer, different font and deliberately overflowing
# grade word. Merged day cell covers two time rows. Only artificial data.
pdfmetrics.registerFont(TTFont("DejaVu", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"))
c=canvas.Canvas(str(out/"reportlab-grid.pdf"),pagesize=(720,420),invariant=1)
c.setFont("DejaVu",20)
for x in (10,120,250,580,710):c.line(x,180,x,340)
c.line(10,340,710,340);c.line(10,260,580,260);c.line(10,180,710,180)
c.drawString(20,310,"98")
c.drawString(135,310,"00009")
c.drawString(270,310,"SYNTHETIC ALPHA")
c.drawString(590,260,"SAT")
c.drawString(20,230,"GRADE-OVERFLOW")
c.drawString(135,230,"00010")
c.drawString(270,230,"SYNTHETIC BETA")
c.showPage();c.save()
c=canvas.Canvas(str(out/"encrypted.pdf"),pagesize=(720,420),encrypt=StandardEncryption("synthetic-password","synthetic-owner",canPrint=0),invariant=1)
c.drawString(30,300,"SYNTHETIC");c.save()
(out/"corrupt.pdf").write_bytes(b"%PDF-1.7\nThis is not a valid document\n")
(out/"producers.txt").write_text(f"ReportLab={reportlab.Version}\nWeasyPrint={weasyprint.__version__}\n"+subprocess.check_output(["fc-match","Noto Naskh Arabic"],text=True)+subprocess.check_output(["fc-match","DejaVu Sans"],text=True))
(out/"SHA256SUMS").write_text("".join(f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n" for p in sorted(out.glob("*.pdf"))))
