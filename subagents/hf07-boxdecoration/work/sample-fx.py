import subprocess
from PIL import Image
base = "../synth/boxdecoration"
for v in ["before", "after"]:
    subprocess.run(["pdftoppm", "-png", "-r", "50", f"{base}/soc-{v}.pdf", f"fx-{v}"], check=True)
    for p in range(1, 5):
        try:
            im = Image.open(f"fx-{v}-{p}.png").convert("RGB")
        except FileNotFoundError:
            break
        w, h = im.size
        mag = []
        green = 0
        for y in range(h):
            row = [im.getpixel((x, y)) for x in range(w)]
            if sum(1 for r, g, b in row if r > 200 and g < 80 and b > 200) > 20:
                mag.append(y)
            if y == h // 2:
                green = sum(1 for r, g, b in row if g > 200 and r < 80 and b < 80)
        print(v, "page", p, "magentaRows:", mag, "greenMid:", green)
