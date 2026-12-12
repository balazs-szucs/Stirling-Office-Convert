#!/usr/bin/env python3
"""Synth knockout-group probe PDFs (pd06).

Page 612x792. Yellow background painted outside the group.
Group form XObject placed at (100,100), BBox 0 0 200 200:
  element 1: opaque red   0 0 100 100 re f
  element 2: blue /ca 0.5 50 50 100 100 re f   (overlaps element 1 in 50..100)
  element 3: opaque green 0 150 50 50 re f     (disjoint; must survive knockout)

Variants differ only in the group attribute dictionary:
  iso-ko.pdf    /I true  /K true
  noniso-ko.pdf /I false /K true
  non-ko.pdf    /I true  /K false

Sample points (PDF coords -> image coords at 72dpi, y_img = 792 - y_pdf):
  overlap center  (175,175) -> (175,617)
  red only        (125,125) -> (125,667)
  blue only       (225,225) -> (225,567)
  green disjoint  (125,275) -> (125,517)
Overrides only element 3's rect for iso text/stroke cases are built in the
Java test; this probe covers fill/fill.
"""
import pathlib

HERE = pathlib.Path(__file__).parent


def make(path: pathlib.Path, isolated: bool, knockout: bool) -> None:
    group_stream = (
        b"1 0 0 rg 0 0 100 100 re f\n"
        b"q /GS2 gs 0 0 1 rg 50 50 100 100 re f Q\n"
        b"0 1 0 rg 0 150 50 50 re f\n"
    )
    i_flag = b"true" if isolated else b"false"
    k_flag = b"true" if knockout else b"false"
    objs: list[bytes] = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
        b"/Contents 4 0 R /Resources << /XObject << /G1 5 0 R >> >> >>",
        b"<< /Length %d >>\nstream\n" % len(
            b"1 1 0 rg 0 0 612 792 re f q 1 0 0 1 100 100 cm /G1 Do Q\n"
        )
        + b"1 1 0 rg 0 0 612 792 re f q 1 0 0 1 100 100 cm /G1 Do Q\nendstream",
        b"<< /Type /XObject /Subtype /Form /BBox [0 0 200 200] "
        b"/Matrix [1 0 0 1 0 0] /Group << /Type /Group /S /Transparency "
        b"/I " + i_flag + b" /K " + k_flag + b" /CS /DeviceRGB >> "
        b"/Resources << /ExtGState << /GS2 6 0 R >> >> "
        b"/Length %d >>\nstream\n" % len(group_stream)
        + group_stream
        + b"endstream",
        b"<< /Type /ExtGState /ca 0.5 /CA 0.5 >>",
    ]
    out = bytearray(b"%PDF-1.5\n")
    offsets = []
    for i, body in enumerate(objs, start=1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n" % (len(objs) + 1)
    out += b"0000000000 65535 f \n"
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (
        len(objs) + 1,
        xref,
    )
    path.write_bytes(bytes(out))


for name, iso, ko in [
    ("iso-ko.pdf", True, True),
    ("noniso-ko.pdf", False, True),
    ("non-ko.pdf", True, False),
]:
    make(HERE / name, iso, ko)
    print("wrote", HERE / name)
