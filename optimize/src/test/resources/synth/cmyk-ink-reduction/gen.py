#!/usr/bin/env python3
"""Synth DeviceCMYK probes for FD30 GCR/ink audit. Stdlib only.
Pages (200x200pt, rects cover 50% page area unless noted):
 P1 vector k: 0.8 0.6 0.4 0.2 k top half; 1 0.9 0.8 0 k bottom half
 P2 total ink: 1 1 1 1 k top; 0.9 0.8 0.7 0.6 k bottom (stroke+fill via /DeviceCMYK cs scn on top)
 P3 spot preservation: Separation PANTONE 185 C (alt CMYK type2 tint) 1 scn top;
    DeviceN [Cyan Magenta] tint type4? type2 2->4 bottom. Must NOT change.
 P4 image XObject DeviceCMYK 8bpc identity Decode, all px (204,153,102,51) = (.8,.6,.4,.2)
 P5 shading axial DeviceCMYK type2 C0=[1,1,1,1] C1=[0.8,0.6,0.4,0.2]
 P6 inline image /CS /CMYK unfiltered 8bpc all px (.8,.6,.4,.2), /D identity
"""
import sys

def build(objs):
    out = bytearray(b"%PDF-1.5\n%\xe2\xe3\xcf\xd3\n")
    offs = []
    for i, body in enumerate(objs, 1):
        offs.append(len(out))
        out += f"{i} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode()
    for o in offs:
        out += f"{o:010d} 00000 n \n".encode()
    out += f"trailer\n<< /Size {len(objs)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    return bytes(out)

def stream(data: bytes, extra=b""):
    return b"<< /Length %d %s >>\nstream\n" % (len(data), extra) + data + b"\nendstream"

objs = []
# 1 catalog, 2 pages, then per-page: page, content, extras...
contents = []
# P1
contents.append(b"0.8 0.6 0.4 0.2 k 0 100 200 100 re f 1 0.9 0.8 0 k 0 0 200 100 re f\n"
                b"0.5 0.5 0.5 0.5 K 10 w 0 150 180 20 re S\n")
# P2: top via cs/scn DeviceCMYK
contents.append(b"/DeviceCMYK cs 1 1 1 1 scn 0 100 200 100 re f 0.9 0.8 0.7 0.6 k 0 0 200 100 re f\n")
# P3 spots (resources added below)
contents.append(b"/SepCS cs 1 scn 0 100 200 100 re f /DevNCS cs 1 0.5 scn 0 0 200 100 re f\n")
# P4 image
contents.append(b"q 200 0 0 200 0 0 cm /Im1 Do Q\n")
# P5 shading
contents.append(b"/Sh1 sh\n")
# P6 inline image
px = bytes([204,153,102,51]*16)  # 4x4
contents.append(b"q 200 0 0 200 0 0 cm BI /W 4 /H 4 /BPC 8 /CS /CMYK /D [0 1 0 1 0 1 0 1] ID " + px + b"\nEI Q\n")

# object layout: 1 catalog, 2 pages, then pages/content/extras sequentially
objs.append(b"<< /Type /Catalog /Pages 2 0 R >>")
page_ids = []
nextid = 3
items = []
for i, c in enumerate(contents):
    pid, cid = nextid, nextid+1; nextid += 2
    page_ids.append(pid)
    items.append((pid, cid, c))
objs.append(("<< /Type /Pages /Kids [%s] /Count 6 >>" % " ".join(f"{p} 0 R" for p in page_ids)).encode())
extra_start = nextid
# extras: sep func, sep cs, devn func, devn cs, image, shading func, shading dict
sep_func, sep_cs, devn_func, devn_cs, img_id, sh_func, sh_id = (extra_start, extra_start+1, extra_start+2,
                                                               extra_start+3, extra_start+4, extra_start+5, extra_start+6)
img_px = bytes([204,153,102,51] * (40*40))
extras = {
 sep_func: b"<< /FunctionType 2 /Domain [0 1] /C0 [0 0 0 0] /C1 [0.9 0.4 0.2 0.1] /N 1 >>",
 sep_cs: f"[/Separation /PANTONE#20185#20C /DeviceCMYK {sep_func} 0 R]".encode(),
 devn_func: stream(bytes([0,0,0,0, 204,76,25,102, 25,204,51,0, 230,128,76,128]),
                      b"/FunctionType 0 /Domain [0 1 0 1] /Range [0 1 0 1 0 1 0 1] /Size [2 2] "
                      b"/BitsPerSample 8 /Encode [0 1 0 1]"),
 devn_cs: f"[/DeviceN [/Cyan /Magenta] /DeviceCMYK {devn_func} 0 R]".encode(),
 img_id: stream(img_px, f"/Type /XObject /Subtype /Image /Width 40 /Height 40 /BitsPerComponent 8 "
                        f"/ColorSpace /DeviceCMYK /Decode [0 1 0 1 0 1 0 1]".encode()),
 sh_func: b"<< /FunctionType 2 /Domain [0 1] /C0 [1 1 1 1] /C1 [0.8 0.6 0.4 0.2] /N 1 >>",
 sh_id: f"<< /ShadingType 2 /ColorSpace /DeviceCMYK /Coords [0 0 0 200] /Function {sh_func} 0 R "
        f"/Background [1 1 1 1] /Extend [true true] >>".encode(),
}
res_by_page = [
 b"<< >>",
 b"<< >>",
 f"<< /ColorSpace << /SepCS {sep_cs} 0 R /DevNCS {devn_cs} 0 R >> >>".encode(),
 f"<< /XObject << /Im1 {img_id} 0 R >> >>".encode(),
 f"<< /Shading << /Sh1 {sh_id} 0 R >> >>".encode(),
 b"<< >>",
]
maxid = extra_start + 7
# rebuild objs in id order
final = {}
final[1] = objs[0]; final[2] = objs[1]
for (pid, cid, c), res in zip(items, res_by_page):
    final[pid] = f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents {cid} 0 R /Resources {res.decode()} >>".encode()
    final[cid] = stream(c)
final.update(extras)
ordered = [final[i] for i in range(1, maxid)]
open(sys.argv[1], "wb").write(build(ordered))
print("wrote", sys.argv[1], len(ordered), "objects")
