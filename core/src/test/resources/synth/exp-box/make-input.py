import pikepdf, os
OUT=os.path.dirname(os.path.abspath(__file__))
os.makedirs(OUT+"/outputs", exist_ok=True)
def text(x,y,label,size=14):
    return f"BT /F1 {size} Tf 1 0 0 1 {x} {y} Tm ({label}) Tj ET"
def rect(x,y,w,h,r,g,b):
    return f"{r} {g} {b} rg {x} {y} {w} {h} re f"

pdf=pikepdf.Pdf.new()
font=pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Font,Subtype=pikepdf.Name.Type1,BaseFont=pikepdf.Name.Helvetica))
pages=pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Pages, Kids=pikepdf.Array(), Count=2))
pdf.Root.Pages=pages

def addpage(boxes, items, rotate=None, uu=None):
    p=pdf.make_indirect(pikepdf.Dictionary(Type=pikepdf.Name.Page))
    for k,v in boxes.items(): p["/"+k]=pikepdf.Array(v)
    if rotate is not None: p.Rotate=rotate
    if uu is not None: p.UserUnit=uu
    p.Resources=pikepdf.Dictionary(Font=pikepdf.Dictionary(F1=font))
    p.Contents=pdf.make_indirect(pikepdf.Stream(pdf, ("\n".join(items)+"\n").encode()))
    p.Parent=pages; pages.Kids.append(p); return p

# Page 1: print-shop page. MediaBox includes 36pt bleed on all sides (negative origin),
# CropBox = finished page with bleed, TrimBox = after trim marks (36pt inside crop),
# ArtBox = live matter area.
items=[
 rect(-36,-36,684,12,1,0,0),      # bleed strip bottom (red) - outside CropBox
 rect(-36,816,684,12,0,0,1),      # bleed strip top (blue) - outside CropBox
 rect(0,0,12,792,0,0.7,0),        # crop edge strip left (green) - inside CropBox
 text(72,700,"PRINT SHOP PAGE 1",16),
 text(72,660,"CropBox is the page: 612 x 792 pt",12),
 text(72,630,"TrimBox (576..756) is marked, not imposed",12),
 text(-20,-20,"IN BLEED ONLY",10),
 text(100,100,"LIVE MATTER",12),
]
addpage(dict(MediaBox=[-36,-36,648,828], CropBox=[0,0,612,792],
             BleedBox=[-36,-36,648,828], TrimBox=[36,36,576,756], ArtBox=[72,72,540,720]), items)

# Page 2: banner with UserUnit 2. MediaBox 1000x250 user units = 2000x500 pt displayed.
items2=[
 rect(0,0,1000,20,1,0.5,0),
 text(120,180,"BANNER PAGE 2 - UserUnit 2.0",24),
 text(120,120,"MediaBox 1000x250 units displays as 2000x500 pt",16),
 text(10,10,"OUTSIDE CROP",12),
]
addpage(dict(MediaBox=[0,0,1000,250], CropBox=[100,25,900,225]), items2, uu=2.0)

pdf.save(OUT+"/input.pdf")
print("wrote",OUT+"/input.pdf")
