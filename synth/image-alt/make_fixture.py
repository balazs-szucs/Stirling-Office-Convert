#!/usr/bin/env python3
"""Build the image-alt synth fixtures (stdlib only, hand-written PDF/EPUB).

alt-carriers.pdf -- one picture per alt carrier a PDF producer can emit:
  page 1  /Figure <</Alt (Bar chart of quarterly growth)>> BDC .. Do .. EMC
          (WCAG PDF1 property-list alternative)
  page 2  /Span <</ActualText (Wordmark set as a picture)>> BDC .. Do .. EMC
  page 3  /Figure <</MCID 0>> BDC .. Do .. EMC with a Figure structure
          element carrying /Alt (Diagram of the water cycle), the form
          Adobe Acrobat's Tags panel writes.
alt-book.epub -- one chapter whose <img> carries
  alt="Bar chart of quarterly growth".

Expected after conversion (see README.md): every alt string above reaches
the EPUB <img alt="..."> (PDF -> EPUB) and the PDF /Figure /Alt property
list (EPUB -> PDF).
"""
import struct
import zlib
import zipfile

MARKED_ALT = "Bar chart of quarterly growth"
ACTUAL_ALT = "Wordmark set as a picture"
STRUCT_ALT = "Diagram of the water cycle"


def esc(text):
    return text.replace("\\", r"\\").replace("(", r"\(").replace(")", r"\)")


def text_line(font, size, x, y, text):
    return f"BT /{font} {size} Tf {x} {y} Td ({esc(text)}) Tj ET\n"


def page_content(title, carrier):
    out = [text_line("F1", 24, 72, 700, title)]
    for i in range(1, 13):
        out.append(text_line("F2", 12, 72, 660 - (i - 1) * 16,
                             f"{title} body line {i} explains the steps in order."))
    # cm: place the 30x20 image at 160x110 pt, lower-left (72, 300)
    draw = "q 160 0 0 110 72 300 cm /Im1 Do Q\n"
    if carrier == 0:
        body = f"/Figure <</Alt ({esc(MARKED_ALT)})>> BDC\n{draw}EMC\n"
    elif carrier == 1:
        body = f"/Span <</ActualText ({esc(ACTUAL_ALT)})>> BDC\n{draw}EMC\n"
    else:
        body = f"/Figure <</MCID 0>> BDC\n{draw}EMC\n"
    return ("".join(out) + body).encode("ascii")


def build_pdf(path):
    img_w, img_h = 30, 20
    pixels = bytes((200, 100, 40) * img_w * img_h)
    objects = []  # (number, body bytes)

    def obj(num, body):
        objects.append((num, body if isinstance(body, bytes) else body.encode("ascii")))

    kids = " ".join(f"{3 + i} 0 R" for i in range(3))
    obj(1, "<< /Type /Catalog /Pages 2 0 R /StructTreeRoot 7 0 R >>")
    obj(2, f"<< /Type /Pages /Kids [{kids}] /Count 3 >>")
    for i, title in enumerate(["Marked Page", "Actual Page", "Struct Page"]):
        extra = " /StructParents 0" if i == 2 else ""
        obj(3 + i, f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
                   f"/Resources 6 0 R /Contents {12 + i} 0 R{extra} >>")
        content = page_content(title, i)
        obj(12 + i, b"<< /Length %d >>\nstream\n%s\nendstream" % (len(content), content))
    obj(6, "<< /Font << /F1 8 0 R /F2 9 0 R >> /XObject << /Im1 10 0 R >> "
           "/ProcSet [/PDF /Text /ImageC] >>")
    obj(7, "<< /Type /StructTreeRoot /K 11 0 R "
           "/ParentTree << /Nums [0 [11 0 R]] >> /ParentTreeNextKey 1 >>")
    obj(8, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    obj(9, "<< /Type /Font /Subtype /Type1 /BaseFont /Times-Roman >>")
    obj(10, b"<< /Type /XObject /Subtype /Image /Width %d /Height %d "
            b"/ColorSpace /DeviceRGB /BitsPerComponent 8 /Length %d >>\nstream\n"
            % (img_w, img_h, len(pixels)) + pixels + b"\nendstream")
    obj(11, f"<< /Type /StructElem /S /Figure /P 7 0 R /Pg 5 0 R /K 0 "
            f"/Alt ({esc(STRUCT_ALT)}) >>")

    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = {}
    for num, body in sorted(objects):
        offsets[num] = len(out)
        out += f"{num} 0 obj\n".encode("ascii") + body + b"\nendobj\n"
    xref = len(out)
    size = max(offsets) + 1
    out += f"xref\n0 {size}\n".encode("ascii")
    out += b"0000000000 65535 f \n"
    for num in range(1, size):
        out += f"{offsets[num]:010d} 00000 n \n".encode("ascii")
    out += (f"trailer\n<< /Size {size} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n").encode("ascii")
    with open(path, "wb") as f:
        f.write(out)


def png(width=60, height=80):
    def chunk(tag, data):
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    raw = b"".join(b"\x00" + bytes((30, 90, 200)) * width for _ in range(height))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw))
            + chunk(b"IEND", b""))


def build_epub(path):
    container = ('<?xml version="1.0"?><container version="1.0" '
                 'xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
                 '<rootfile full-path="OEBPS/content.opf" '
                 'media-type="application/oebps-package+xml"/></rootfiles></container>')
    opf = ('<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0">'
           '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Alt Book</dc:title>'
           '<dc:creator>A. Writer</dc:creator></metadata><manifest>'
           '<item id="c1" href="one.xhtml" media-type="application/xhtml+xml"/>'
           '<item id="fig" href="figure.png" media-type="image/png"/></manifest>'
           '<spine><itemref idref="c1"/></spine></package>')
    chapter = ('<?xml version="1.0" encoding="utf-8"?>'
               '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter</title></head><body>'
               '<h1>Chapter One</h1><p>Opening line of the chapter introduces the figure below.</p>'
               f'<p><img src="figure.png" alt="{MARKED_ALT}"/></p>'
               '<p>Closing line of the chapter follows the figure.</p></body></html>')
    with zipfile.ZipFile(path, "w") as z:
        z.writestr(zipfile.ZipInfo("mimetype"), "application/epub+zip",
                   compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", container)
        z.writestr("OEBPS/content.opf", opf)
        z.writestr("OEBPS/one.xhtml", chapter)
        z.writestr("OEBPS/figure.png", png())


if __name__ == "__main__":
    build_pdf("alt-carriers.pdf")
    build_epub("alt-book.epub")
    print("wrote alt-carriers.pdf alt-book.epub")
    print("expected alts:", MARKED_ALT, "|", ACTUAL_ALT, "|", STRUCT_ALT)
