#!/usr/bin/env python3
"""Scaling fixture: many pages, each with its OWN Resources dict.

Models merged chapter PDFs (per-page resources, per-page font and
CalRGB colorspace dictionaries) at 1k-10k page scale. Used to measure
the cost of seeding font text maps / calibrated colours for every
page when only a small page range is actually read.

Usage: gen_fixture.py <pages> <out.pdf>
"""
import sys

def build(n_pages, out):
    objs = []  # list of bytes, index = objnum-1

    def add(body: bytes) -> int:
        objs.append(body)
        return len(objs)

    # placeholders built in order: 1=catalog, 2=pages root; filled later
    catalog_id = add(b"")
    pages_id = add(b"")
    page_ids = []
    for i in range(n_pages):
        # per-page indirect objects -------------------------------------------------
        cid1 = add(b"<< /Type /Font /Subtype /CIDFontType2 /BaseFont /FakeOne-Bold "
                   b"/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 1000 >>")
        t0_1 = add(f"<< /Type /Font /Subtype /Type0 /BaseFont /FakeOne-Bold "
                   f"/Encoding /Identity-H /DescendantFonts [{cid1} 0 R] >>".encode())
        cid2 = add(b"<< /Type /Font /Subtype /CIDFontType2 /BaseFont /FakeTwo "
                   b"/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 900 >>")
        t0_2 = add(f"<< /Type /Font /Subtype /Type0 /BaseFont /FakeTwo "
                   f"/Encoding /Identity-V /DescendantFonts [{cid2} 0 R] >>".encode())
        cal1 = add(b"[/CalRGB << /WhitePoint [0.45 0.6 0.35] /BlackPoint [0 0 0] "
                   b"/Gamma [2.2 2.2 2.2] /Matrix [0.9 0.1 0.05 0.02 0.85 0.1 0.03 0.04 0.8] >>]")
        cal2 = add(b"[/CalRGB << /WhitePoint [0.52 0.48 0.4] /BlackPoint [0.01 0.01 0.01] "
                   b"/Gamma [1.8 1.9 2.0] /Matrix [0.8 0.05 0.02 0.04 0.9 0.06 0.01 0.03 0.85] >>]")
        res = add(f"<< /Font << /Helv << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> "
                  f"/F1 {t0_1} 0 R /F2 {t0_2} 0 R >> "
                  f"/ColorSpace << /Cs1 {cal1} 0 R /Cs2 {cal2} 0 R >> "
                  f"/ProcSet [/PDF /Text] >>".encode())
        content = (f"BT /Helv 18 Tf 72 720 Td (Chapter page {i+1:05d}) Tj ET\n"
                   f"/Cs1 cs 0.2 0.4 0.6 scn 72 600 468 72 re f\n"
                   f"/Cs2 cs 0.7 0.3 0.2 scn 72 480 468 72 re f\n").encode()
        stream = add(b"<< /Length %d >>\nstream\n" % len(content) + content + b"endstream")
        page = add(f"<< /Type /Page /Parent {pages_id} 0 R /MediaBox [0 0 612 792] "
                   f"/Resources {res} 0 R /Contents {stream} 0 R >>".encode())
        page_ids.append(page)

    objs[catalog_id - 1] = f"<< /Type /Catalog /Pages {pages_id} 0 R >>".encode()
    kids = " ".join(f"{p} 0 R" for p in page_ids)
    objs[pages_id - 1] = f"<< /Type /Pages /Kids [{kids}] /Count {n_pages} >>".encode()

    buf = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for idx, body in enumerate(objs, start=1):
        offsets.append(len(buf))
        buf += f"{idx} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(buf)
    n = len(objs) + 1
    buf += f"xref\n0 {n}\n".encode()
    buf += b"0000000000 65535 f \n"
    for off in offsets:
        buf += f"{off:010d} 00000 n \n".encode()
    buf += f"trailer\n<< /Size {n} /Root {catalog_id} 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    with open(out, "wb") as fh:
        fh.write(buf)

if __name__ == "__main__":
    build(int(sys.argv[1]), sys.argv[2])
    print(f"wrote {sys.argv[2]}")
