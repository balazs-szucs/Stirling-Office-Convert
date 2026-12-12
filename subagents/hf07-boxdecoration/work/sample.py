import subprocess, sys
from PIL import Image
for v in ["slice","clone","webkit"]:
    subprocess.run(["pdftoppm","-png","-r","50",f"frag-{v}.pdf",f"px-{v}"],check=True)
    for p in [1,2]:
        im = Image.open(f"px-{v}-{p}.png").convert("RGB")
        w,h = im.size
        # scan columns: box left border x ~ margin. sample horizontal strip near top and bottom edges
        def has_magenta(y):
            row = [im.getpixel((x,y)) for x in range(w)]
            return sum(1 for r,g,b in row if r>200 and g<80 and b>200)
        def has_green(y):
            row = [im.getpixel((x,y)) for x in range(w)]
            return sum(1 for r,g,b in row if g>200 and r<80 and b<80)
        # find magenta rows
        rows = [(y, has_magenta(y)) for y in range(h)]
        mag_rows = [y for y,c in rows if c>20]
        print(v, "page",p,"size",w,h,"magenta rows(min,max,count):", (min(mag_rows),max(mag_rows),len(mag_rows)) if mag_rows else None,
              "green@mid:", has_green(h//2))
