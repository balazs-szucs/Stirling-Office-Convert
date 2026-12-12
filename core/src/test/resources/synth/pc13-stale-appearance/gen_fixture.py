# pc13 synthesized probe (after pdfcraft #7867's flatten_stale_appearance.pdf):
# Tx widget /V (fresh value words) disagrees with stored /AP /N (stale drawn words);
# /AcroForm sets /NeedAppearances true, so viewers show /V, not the stored stream.
objs = []
def obj(body): objs.append(body if isinstance(body, bytes) else body.encode())
obj("<< /Type /Catalog /Pages 2 0 R /AcroForm 7 0 R >>")
obj("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Annots [6 0 R] >>")
obj(b"<< /Length 0 >>\nstream\n\nendstream")
obj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
obj("<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /V (fresh value words) /DA (0 g /F1 12 Tf) /Rect [72 600 332 630] /F 4 /AP << /N 8 0 R >> >>")
obj("<< /Fields [6 0 R] /NeedAppearances true /DA (0 g /F1 12 Tf) /DR << /Font << /F1 5 0 R >> >> >>")
ap = b"BT /F1 12 Tf 0 g 4 10 Td (stale drawn words) Tj ET"
obj(b"<< /Type /XObject /Subtype /Form /BBox [0 0 260 30] /Resources << /Font << /F1 5 0 R >> >> /Length " + str(len(ap)).encode() + b" >>\nstream\n" + ap + b"\nendstream")
out = bytearray(b"%PDF-1.4\n")
offs = []
for i, body in enumerate(objs, 1):
    offs.append(len(out))
    out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"
xref = len(out)
out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode()
for o in offs: out += f"{o:010d} 00000 n \n".encode()
out += f"trailer\n<< /Size {len(objs)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
from pathlib import Path
here = Path(__file__).parent
(here/"input.pdf").write_bytes(out)
(here/"expected.txt").write_text("fresh value words\n")
print("wrote", here/"input.pdf", len(out))
