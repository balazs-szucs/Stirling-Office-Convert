#!/usr/bin/env python3
"""Regenerates input.pdf for the FD93 annotation-flattening synth trio.

Synthetic only (no corpus file). One 400x400 page, blue background, four
annotations in separate bands (PDF coordinates, origin bottom-left):

  Redact          Rect[100 300 300 350]  AP red fill      (not allowed in PDF/A-1)
  CustomThing     Rect[100 210 300 260]  AP green fill    (unknown subtype)
  FileAttachment  Rect[100 130 300 180]  AP orange fill   (FS without EF stream)
  Stamp           Rect[100 20 300 110]   /Name/Approved   (no AP, /C red)

Run from this directory: python3 gen_fixture.py
"""
import os


def stream(dict_extra, data):
    return f"<<{dict_extra}/Length {len(data.encode())}>>stream\n{data}\nendstream".encode()


def ap(bbox, content, extra=""):
    return stream(f"/Type/XObject/Subtype/Form/BBox[{bbox}]/Resources<<>>{extra}", content)


objects = [
    b"<</Type/Catalog/Pages 2 0 R>>",
    b"<</Type/Pages/Kids[3 0 R]/Count 1>>",
    b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 400 400]/Resources<<>>/Contents 4 0 R/Annots[5 0 R 7 0 R 9 0 R 11 0 R]>>",
    stream("", "0 0 1 rg 0 0 400 400 re f"),
    b"<</Type/Annot/Subtype/Redact/Rect[100 300 300 350]/F 4/AP<</N 6 0 R>>>>",
    ap("0 0 200 50", "1 0 0 rg 0 0 200 50 re f"),
    b"<</Type/Annot/Subtype/CustomThing/Rect[100 210 300 260]/F 4/AP<</N 8 0 R>>>>",
    ap("0 0 200 50", "0 1 0 rg 0 0 200 50 re f"),
    b"<</Type/Annot/Subtype/FileAttachment/Rect[100 130 300 180]/F 4"
    b"/FS<</Type/Filespec/F(test.txt)>>/AP<</N 10 0 R>>>>",
    ap("0 0 200 50", "1 0.5 0 rg 0 0 200 50 re f"),
    b"<</Type/Annot/Subtype/Stamp/Rect[100 20 300 110]/F 4/Name/Approved/C[1 0 0]>>",
]

out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
offsets = []
for i, body in enumerate(objects, 1):
    offsets.append(len(out))
    out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"
xref = len(out)
out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f\r\n".encode()
for off in offsets:
    out += f"{off:010d} 00000 n\r\n".encode()
out += (f"trailer\n<</Size {len(objects) + 1}/Root 1 0 R"
        f"/ID[<0123456789ABCDEF0123456789ABCDEF><0123456789ABCDEF0123456789ABCDEF>]>>\n"
        f"startxref\n{xref}\n%%EOF\n").encode()

path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "input.pdf")
with open(path, "wb") as f:
    f.write(out)
print(path, len(out))
