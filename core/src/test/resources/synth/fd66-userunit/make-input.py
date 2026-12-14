import pikepdf, os
OUT = os.path.dirname(os.path.abspath(__file__))
os.makedirs(OUT + "/outputs", exist_ok=True)

def text(x, y, label, size=12):
    return f"BT /F1 {size} Tf 1 0 0 1 {x} {y} Tm ({label}) Tj ET"

def rect(x, y, w, h, r, g, b):
    return f"{r} {g} {b} rg {x} {y} {w} {h} re f"

pdf = pikepdf.Pdf.new()
font = pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Font, Subtype=pikepdf.Name.Type1,
                                             BaseFont=pikepdf.Name.Helvetica, Encoding=pikepdf.Name.WinAnsiEncoding))
pages = pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Pages, Kids=pikepdf.Array(), Count=3))
pdf.Root.Pages = pages

def addpage(boxes, items, rotate=None, uu=None):
    p = pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Page))
    for k, v in boxes.items():
        p["/" + k] = pikepdf.Array(v)
    if rotate is not None:
        p.Rotate = rotate
    if uu is not None:
        p.UserUnit = uu
    p.Resources = pikepdf.Dictionary(Font=pikepdf.Dictionary(F1=font))
    p.Contents = pdf.make_indirect(pikepdf.Stream(pdf, ("\n".join(items) + "\n").encode()))
    p.Parent = pages
    pages.Kids.append(p)
    return p

# Page 1: UserUnit 2 with an inset CropBox. Crop is 300x400 user units -> 600x800 pt displayed.
addpage(dict(MediaBox=[0, 0, 400, 500], CropBox=[50, 50, 350, 450]),
        [rect(60, 60, 50, 30, 1, 0, 0),
         text(100, 400, "UU2 CROP PAGE", 16),
         text(10, 10, "OUTSIDE CROP", 12)], uu=2.0)

# Page 2: UserUnit 0.5, Rotate 270, CropBox inset. Crop 1024x1384 user units -> 512x692 pt, rotated 692x512.
addpage(dict(MediaBox=[0, 0, 1224, 1584], CropBox=[100, 100, 1124, 1484]),
        [text(200, 1400, "UU05 ROT270 PAGE", 24),
         text(10, 10, "OUTSIDE CROP", 12)], rotate=270, uu=0.5)

# Page 3: UserUnit 1.5 fractional, fractional MediaBox. 408x528 user units -> 612x792 pt displayed.
addpage(dict(MediaBox=[0, 0, 408, 528]),
        [rect(0, 0, 408, 20, 0, 0, 1),
         text(48, 460, "UU15 FRACTIONAL PAGE", 16)], uu=1.5)

pdf.save(OUT + "/input.pdf")
print("wrote", OUT + "/input.pdf")
