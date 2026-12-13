# Builds SynthVar.ttf (axes wght 100-900/400, wdth 50-150/100, opsz 12-48/24; block glyphs, printable ASCII).
# Run with fontTools 4.x: writes masters/ under /tmp/fd604 and SynthVar.ttf beside them; see README.txt.
from fontTools.fontBuilder import FontBuilder
from fontTools.designspaceLib import DesignSpaceDocument, AxisDescriptor, SourceDescriptor
from fontTools.varLib import build as varbuild
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib.tables._g_l_y_f import Glyph
import os

OUT_DIR="/tmp/fd604/masters"
os.makedirs(OUT_DIR, exist_ok=True)

def base_adv(ch):
    if ch==' ': return 300
    if ch in 'iljtfI.,:;\'|!': return 280
    if ch in 'mwMW': return 900
    if ch.isupper(): return 700
    if ch.isdigit(): return 600
    return 550

order=[".notdef"]; cmap={}; names={}
for c in range(32,127):
    ch=chr(c)
    name="uni%04X"%c
    names[ch]=name; order.append(name); cmap[c]=name

def rect_glyph(x0,x1,y0,y1):
    pen=TTGlyphPen(order)
    pen.moveTo((x0,y0)); pen.lineTo((x1,y0)); pen.lineTo((x1,y1)); pen.lineTo((x0,y1)); pen.closePath()
    return pen.glyph()

def make_master(path, wght, wdth, opsz, family="SynthVar"):
    fb=FontBuilder(unitsPerEm=1000, isTTF=True)
    fb.setupGlyphOrder(order)
    metrics={}; glyphs={}
    for ch in [chr(c) for c in range(32,127)]:
        name=names[ch]; b=base_adv(ch)
        adv = b * wdth/100.0
        adv *= 1 + (wght-400)/500*0.06
        if opsz<24: adv *= 1 + ((24-opsz)/12)*0.04
        else: adv *= 1 - ((opsz-24)/24)*0.02
        adv=int(round(adv))
        bearing=int(round(60*wdth/100.0))
        metrics[name]=(adv,bearing)
        if ch==' ':
            g=Glyph(); g.numberOfContours=0; glyphs[name]=g; continue
        stroke = max(8, 40 + (wght-400)/500*60)
        y1=700 if opsz>=24 else 650
        x0=bearing; x1=max(x0+stroke, adv-bearing)
        glyphs[name]=rect_glyph(x0,x1,0,y1)
    metrics[".notdef"]=(600,60)
    glyphs[".notdef"]=rect_glyph(60,540,0,700)
    fb.setupCharacterMap(cmap)
    fb.setupGlyf(glyphs)
    fb.setupHorizontalMetrics(metrics)
    fb.setupHorizontalHeader(ascent=800, descent=-200)
    fb.setupNameTable({"familyName":family,"styleName":"Regular","uniqueFontIdentifier":"SynthVar","fullName":family+" Regular","psName":family+"-Regular","version":"1.0"})
    fb.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200)
    fb.setupPost()
    fb.font.save(path)
    return path

specs=[("base",400,100,24),("wght100",100,100,24),("wght900",900,100,24),("wdth50",400,50,24),("wdth150",400,150,24),("opsz12",400,100,12),("opsz48",400,100,48)]
paths={}
for tag,wght,wdth,opsz in specs:
    p=os.path.join(OUT_DIR,tag+".ttf"); make_master(p,wght,wdth,opsz); paths[tag]=p; print("made",p)

ds=DesignSpaceDocument()
for tag,amin,adef,amax,name in [("wght",100,400,900,"Weight"),("wdth",50,100,150,"Width"),("opsz",12,24,48,"Optical Size")]:
    ax=AxisDescriptor(); ax.name=name; ax.tag=tag; ax.minimum=amin; ax.maximum=amax; ax.default=adef; ds.addAxis(ax)
locs={"base":{"Weight":400,"Width":100,"Optical Size":24},"wght100":{"Weight":100,"Width":100,"Optical Size":24},"wght900":{"Weight":900,"Width":100,"Optical Size":24},"wdth50":{"Weight":400,"Width":50,"Optical Size":24},"wdth150":{"Weight":400,"Width":150,"Optical Size":24},"opsz12":{"Weight":400,"Width":100,"Optical Size":12},"opsz48":{"Weight":400,"Width":100,"Optical Size":48}}
for tag,loc in locs.items():
    s=SourceDescriptor(); s.path=os.path.abspath(paths[tag]); s.location=loc
    if tag=="base": s.copyInfo=True; s.copyFeatures=True
    ds.addSource(s)
ds_path="/tmp/fd604/synth.designspace"
ds.write(ds_path)
print("ds written")
result=varbuild(ds_path)
print("result", type(result), len(result) if isinstance(result,tuple) else "")
font=result[0] if isinstance(result,tuple) else result
font.save("/tmp/fd604/SynthVar.ttf"); print("saved SynthVar.ttf")
