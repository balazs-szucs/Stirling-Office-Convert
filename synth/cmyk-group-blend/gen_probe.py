"""Generate synth CMYK-group-blend probe: DeviceCMYK luminosity soft masks over blue fills on white."""
import sys

def stream(data: bytes):
    return b"<< /Length %d >>\nstream\n%s\nendstream" % (len(data), data)

def mask_form(matrix_xy, content: bytes):
    head = ("<< /Type /XObject /Subtype /Form /BBox [0 0 200 200] /Matrix [1 0 0 1 %d %d] "
            "/Resources << >> /Group << /Type /Group /S /Transparency /CS /DeviceCMYK /I true /K false >> "
            "/Length %d >>\nstream\n" % (matrix_xy[0], matrix_xy[1], len(content))).encode()
    return head + content + b"\nendstream"

objs = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 200] /Resources << /ExtGState << /GS1 7 0 R /GS2 8 0 R >> >> /Contents 4 0 R >>",
    stream(b"1 1 1 rg 0 0 400 200 re f /GS1 gs 0 0 1 rg 0 0 200 200 re f /GS2 gs 0 0 1 rg 200 0 200 200 re f"),
    mask_form((0, 0), b"0 0 0 0.5 k 0 0 200 200 re f"),
    mask_form((200, 0), b"0 0 0 1 k 0 0 200 200 re f"),
    b"<< /Type /ExtGState /SMask << /Type /Mask /S /Luminosity /G 5 0 R >> >>",
    b"<< /Type /ExtGState /SMask << /Type /Mask /S /Luminosity /G 6 0 R >> >>",
]
out = bytearray(b"%PDF-1.5\n%\xe2\xe3\xcf\xd3\n")
offsets = []
for i, o in enumerate(objs, 1):
    offsets.append(len(out)); out += b"%d 0 obj\n%s\nendobj\n" % (i, o)
xref = len(out); n = len(objs) + 1
out += b"xref\n0 %d\n0000000000 65535 f \n" % n
for off in offsets: out += b"%010d 00000 n \n" % off
out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (n, xref)
path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/pd07/probeB2.pdf"
open(path, "wb").write(bytes(out)); print("wrote", path, len(out))
