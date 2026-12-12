#!/usr/bin/env python3
import os, subprocess
from PIL import Image, ImageDraw

BASE = os.path.expanduser("~/jpdfium-output/office-convert-sweep/subagents/pj22-ghostscript")
WORK = os.path.join(BASE, "work", "imggen")
os.makedirs(WORK, exist_ok=True)

def run(*args):
    print("+", " ".join(args))
    r = subprocess.run(args, capture_output=True, text=True)
    print(r.stdout[-2000:], r.stderr[-2000:])
    return r

# gradient RGB 64x64
img = Image.new("RGB", (64, 64))
px = img.load()
for y in range(64):
    for x in range(64):
        px[x, y] = (x * 4, y * 4, 128)
img.save(os.path.join(WORK, "grad.png"))
# gray gradient
g = Image.new("L", (64, 64))
gp = g.load()
for y in range(64):
    for x in range(64):
        gp[x, y] = x * 4
g.save(os.path.join(WORK, "gray.png"))

run("opj_compress", "-i", os.path.join(WORK, "grad.png"), "-o", os.path.join(WORK, "lossless.j2k"), "-I")
run("opj_compress", "-i", os.path.join(WORK, "grad.png"), "-o", os.path.join(WORK, "lossy.j2k"), "-r", "8")
run("opj_compress", "-i", os.path.join(WORK, "gray.png"), "-o", os.path.join(WORK, "gray.j2k"), "-I")

# raw RGB 64x64 for subsampled 1x1:2x2:2x2
raw = bytearray()
for y in range(64):          # comp0 plane 64x64 (1x1)
    for x in range(64):
        raw.append(x*4)
for y in range(32):          # comp1 plane 32x32 (2x2), value at (2x,2y)
    for x in range(32):
        raw.append((2*y)*4)
for y in range(32):          # comp2 plane 32x32 const 200
    for x in range(32):
        raw.append(200)
open(os.path.join(WORK, "rgb.raw"), "wb").write(bytes(raw))
run("opj_compress", "-i", os.path.join(WORK, "rgb.raw"), "-o", os.path.join(WORK, "sub420.j2k"),
    "-F", "64,64,3,8,u@1x1:2x2:2x2", "-I")

# CVE-2026-39919 class: 2 comps, precision 2, subsampling mismatch 1x1 vs 2x2, 128x32
# raw layout for opj: interleaved per-component planes at their subsampled sizes?
# opj raw: samples for comp0 (128x32) then comp1 (64x16), MSB packed? precision 2 raw is byte-per-sample unpacked in opj?
raw2 = bytearray()
for y in range(32):
    for x in range(128):
        raw2.append(3 if (x//16) % 2 else 0)   # comp0 2-bit values 0/3 stripes
for y in range(16):
    for x in range(64):
        raw2.append(3 if (x//8) % 2 else 1)    # comp1 subsampled
open(os.path.join(WORK, "sub2.raw"), "wb").write(bytes(raw2))
run("opj_compress", "-i", os.path.join(WORK, "sub2.raw"), "-o", os.path.join(WORK, "sub2bit.j2k"),
    "-F", "128,32,2,2,u@1x1:2x2", "-I")
# also try 3-comp variant bpp2 mismatched
raw3 = bytearray(raw2)
open(os.path.join(WORK, "sub2b.raw"), "wb").write(bytes(raw2))
run("opj_dump", "-i", os.path.join(WORK, "sub420.j2k"))
run("opj_dump", "-i", os.path.join(WORK, "sub2bit.j2k"))

# JBIG2 bilevel: stripes/checker 200x200
b = Image.new("1", (200, 200), 1)
dr = ImageDraw.Draw(b)
for x in range(0, 200, 20):
    dr.rectangle([x, 0, x+9, 99], fill=0)
for y in range(100, 200, 20):
    dr.rectangle([0, y, 199, y+9], fill=0)
b.save(os.path.join(WORK, "bilevel.png"))
r = subprocess.run(["jbig2", "-p", os.path.join(WORK, "bilevel.png")], capture_output=True)
print("jbig2 -p stdout bytes:", len(r.stdout), "stderr:", r.stderr[:500])
open(os.path.join(WORK, "bilevel.jb2"), "wb").write(r.stdout)
print("jbig2 cwd files:", os.listdir(WORK))

# ---- build PDF reusing minimal writer ----
class PDF:
    def __init__(self):
        self.objs = {}; self.n = 0
    def add(self, body):
        self.n += 1
        if isinstance(body, str): body = body.encode()
        self.objs[self.n] = body; return self.n
    def stream(self, dict_extra, data):
        if isinstance(data, str): data = data.encode()
        body = f"<< /Length {len(data)} {dict_extra} >>\nstream\n".encode() + data + b"\nendstream"
        return self.add(body)
    def write(self, path):
        out = bytearray(b"%PDF-1.5\n%\xe2\xe3\xcf\xd3\n"); off = {}
        for i in sorted(self.objs):
            off[i] = len(out); out += f"{i} 0 obj\n".encode() + self.objs[i] + b"\nendobj\n"
        xref = len(out)
        out += f"xref\n0 {self.n+1}\n0000000000 65535 f \n".encode()
        for i in range(1, self.n+1): out += f"{off[i]:010d} 00000 n \n".encode()
        out += f"trailer\n<< /Size {self.n+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
        open(path, "wb").write(bytes(out)); print("wrote", path)

def read(name):
    p = os.path.join(WORK, name)
    return open(p, "rb").read() if os.path.exists(p) else b""

pdf = PDF()
root = pdf.add("<< /Type /Catalog >>")
pages_id = pdf.add("<< /Type /Pages /Kids [] /Count 0 >>")

def image_xobject(data, w, h, bpc, cs, filt_extra=""):
    return pdf.stream(f"/Type /XObject /Subtype /Image /Width {w} /Height {h} /BitsPerComponent {bpc} /ColorSpace {cs} /Filter /JPXDecode {filt_extra}", data) if cs else None

def jpx(data, w, h, bpc, cs):
    return pdf.stream(f"/Type /XObject /Subtype /Image /Width {w} /Height {h} /BitsPerComponent {bpc} /ColorSpace /{cs} /Filter /JPXDecode", data)
def jbig2(data, w, h):
    return pdf.stream(f"/Type /XObject /Subtype /Image /Width {w} /Height {h} /BitsPerComponent 1 /ColorSpace /DeviceGray /Filter /JBIG2Decode", data)

imgs = {}
imgs["Lossless"] = jpx(read("lossless.j2k"), 64, 64, 8, "DeviceRGB")
imgs["Lossy"] = jpx(read("lossy.j2k"), 64, 64, 8, "DeviceRGB")
imgs["Sub420"] = jpx(read("sub420.j2k"), 64, 64, 8, "DeviceRGB")
jbdata = read("bilevel.jb2") or read("bilevel.png.jb2")
print("jb2 len", len(jbdata))
imgs["JB2"] = jbig2(jbdata, 200, 200)
imgs["Sub2bit"] = jpx(read("sub2bit.j2k"), 128, 32, 2, "DeviceGray")
trunc = read("lossless.j2k")[:len(read("lossless.j2k"))//2]
imgs["TruncJPX"] = jpx(trunc, 64, 64, 8, "DeviceRGB")
imgs["TruncJB2"] = jbig2(jbdata[:len(jbdata)//2] if jbdata else b"", 200, 200)
imgs["GrayLieRGB"] = jpx(read("gray.j2k"), 64, 64, 8, "DeviceRGB")

def cell(name, x, y):
    return f"q 200 0 0 200 {x} {y} cm /{name} Do Q\n"
def page(content, xobjs):
    cid = pdf.stream("", content)
    xo = " ".join(f"/{k} {v} 0 R" for k, v in xobjs.items())
    pid = pdf.add(f"<< /Type /Page /Parent {pages_id} 0 R /MediaBox [0 0 400 400] /Contents {cid} 0 R /Resources << /XObject << {xo} >> >> >>")
    return pid

p1 = page("1 1 1 rg 0 0 400 400 re f\n" + cell("Lossless",0,200) + cell("Lossy",200,200) + cell("Sub420",0,0) + cell("JB2",200,0),
          {k: imgs[k] for k in ["Lossless","Lossy","Sub420","JB2"]})
p2 = page("1 1 1 rg 0 0 400 400 re f\n" + cell("Sub2bit",0,200) + cell("TruncJPX",200,200) + cell("TruncJB2",0,0) + cell("GrayLieRGB",200,0),
          {k: imgs[k] for k in ["Sub2bit","TruncJPX","TruncJB2","GrayLieRGB"]})
pdf.objs[root] = f"<< /Type /Catalog /Pages {pages_id} 0 R >>".encode()
pdf.objs[pages_id] = f"<< /Type /Pages /Kids [{p1} 0 R {p2} 0 R] /Count 2 >>".encode()
pdf.write(os.path.join(os.path.dirname(WORK), "..", "probes", "images.pdf"))
print("sizes:", {k: len(read(f)) for k, f in [("lossless","lossless.j2k"),("lossy","lossy.j2k"),("sub420","sub420.j2k"),("sub2bit","sub2bit.j2k"),("gray","gray.j2k"),("jb2","bilevel.jb2")]})
