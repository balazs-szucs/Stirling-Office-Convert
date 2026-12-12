#!/usr/bin/env python3
"""Image and text knockout variants (pd06), isolated /K true groups.

image-ko.pdf: red fill 0 0 100 100, then 2x2 solid-blue image with constant
  alpha SMask 128 placed 50 50 100 100 (overlap center pdf 175,175).
text-ko.pdf: red fill 0 0 200 100, then blue /ca 0.5 Helvetica 72pt "MMMM"
  at form (10,10) (page coords 110.., glyph ink inside the red).
Both on the yellow page background, group at 100,100.
"""
import pathlib

HERE = pathlib.Path(__file__).parent


def assemble(objs: list[bytes]) -> bytes:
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
    return bytes(out)


def stream_obj(dict_extra: bytes, data: bytes) -> bytes:
    return (
        b"<< /Length %d %s >>\nstream\n" % (len(data), dict_extra)
        + data
        + b"\nendstream"
    )


def make(group_body: bytes, group_resources: bytes, extra_objs: list[bytes]) -> list[bytes]:
    contents = b"1 1 0 rg 0 0 612 792 re f q 1 0 0 1 100 100 cm /G1 Do Q\n"
    group_dict = (
        b"/Type /XObject /Subtype /Form /BBox [0 0 200 200] "
        b"/Matrix [1 0 0 1 0 0] /Group << /Type /Group /S /Transparency "
        b"/I true /K true /CS /DeviceRGB >> /Resources " + group_resources
    )
    return [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
        b"/Contents 4 0 R /Resources << /XObject << /G1 5 0 R >> >> >>",
        stream_obj(b"", contents),
        stream_obj(group_dict, group_body),
    ] + extra_objs


# ---- image variant -------------------------------------------------------
img_data = bytes([0, 0, 255] * 4)  # 2x2 solid blue
mask_data = bytes([128] * 4)
group_body = b"1 0 0 rg 0 0 100 100 re f\nq 100 0 0 100 50 50 cm /Im Do Q\n"
objs = make(
    group_body,
    b"<< /XObject << /Im 6 0 R >> >>",
    [
        stream_obj(
            b"/Type /XObject /Subtype /Image /Width 2 /Height 2 "
            b"/ColorSpace /DeviceRGB /BitsPerComponent 8 /SMask 7 0 R",
            img_data,
        ),
        stream_obj(
            b"/Type /XObject /Subtype /Image /Width 2 /Height 2 "
            b"/ColorSpace /DeviceGray /BitsPerComponent 8",
            mask_data,
        ),
    ],
)
(HERE / "image-ko.pdf").write_bytes(assemble(objs))
print("wrote image-ko.pdf")

# Image with ca 0.5 and no SMask: shape 1 inside the rect, alpha 0.5.
group_body = b"1 0 0 rg 0 0 100 100 re f\nq /GS2 gs 100 0 0 100 50 50 cm /Im Do Q\n"
objs = make(
    group_body,
    b"<< /XObject << /Im 6 0 R >> /ExtGState << /GS2 7 0 R >> >>",
    [
        stream_obj(
            b"/Type /XObject /Subtype /Image /Width 2 /Height 2 "
            b"/ColorSpace /DeviceRGB /BitsPerComponent 8",
            img_data,
        ),
        b"<< /Type /ExtGState /ca 0.5 /CA 0.5 >>",
    ],
)
(HERE / "image-ca-ko.pdf").write_bytes(assemble(objs))
print("wrote image-ca-ko.pdf")

# ---- text variant --------------------------------------------------------
group_body = (
    b"1 0 0 rg 0 0 200 100 re f\n"
    b"q /GS2 gs 0 0 1 rg BT /F1 72 Tf 10 10 Td (MMMM) Tj ET Q\n"
)
objs = make(
    group_body,
    b"<< /ExtGState << /GS2 6 0 R >> /Font << /F1 7 0 R >> >>",
    [
        b"<< /Type /ExtGState /ca 0.5 /CA 0.5 >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica "
        b"/Encoding /WinAnsiEncoding >>",
    ],
)
(HERE / "text-ko.pdf").write_bytes(assemble(objs))
print("wrote text-ko.pdf")
