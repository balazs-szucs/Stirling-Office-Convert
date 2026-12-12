#!/usr/bin/env python3
"""Synthesize eb16 EPUBs: belongs-to-collection refinements + nav page-list (+ rtl spine variant)."""
import zipfile, pathlib
OUT = pathlib.Path(__file__).resolve().parent
OUT.mkdir(parents=True, exist_ok=True)

def xhtml(body, rtl=False):
    d = ' dir="rtl" lang="he"' if rtl else ' lang="en"'
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!DOCTYPE html>\n<html xmlns="http://www.w3.org/1999/xhtml" '
            'xmlns:epub="http://www.idpf.org/2007/ops"' + d + '>'
            '<head><title>t</title></head><body>' + body + '</body></html>')

def epub(path, opf, files):
    with zipfile.ZipFile(path, "w") as z:
        z.writestr(zipfile.ZipInfo("mimetype"), "application/epub+zip", compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml",
            '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>'
            '</rootfiles></container>')
        z.writestr("OEBPS/content.opf", opf)
        for k, v in files.items():
            z.writestr(k, v)
    print(path, path.stat().st_size)

FILLER = "<p>" + ("The tide went out and the harbour bells rang over the water. " * 30) + "</p>"

# ---------- A: LTR, two collections (first positioned 2, second unpositioned), page-list i ii 1 2 3
opf_a = '''<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">urn:isbn:9780000000022</dc:identifier>
<dc:title id="t1">The Salt Meridian</dc:title>
<meta refines="#t1" property="title-type">main</meta>
<dc:creator>A. Writer</dc:creator>
<dc:language>en</dc:language>
<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
<meta property="belongs-to-collection" id="col-series">Chronicles of the Ninth Tide</meta>
<meta refines="#col-series" property="group-position">2</meta>
<meta property="belongs-to-collection" id="col-shortlist">Mariner Shortlist 2027</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="cover" href="text/cover.xhtml" media-type="application/xhtml+xml"/>
<item id="front" href="text/front.xhtml" media-type="application/xhtml+xml"/>
<item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
<item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
</manifest>
<spine><itemref idref="cover"/><itemref idref="front"/><itemref idref="c1"/><itemref idref="c2"/></spine>
</package>'''

nav_a = xhtml(
  '<nav epub:type="toc" id="toc"><h1>Contents</h1><ol>'
  '<li><a href="text/ch1.xhtml#c1start">Part One: Departure</a><ol>'
  '<li><a href="text/ch1.xhtml#alpha">Alpha Section</a></li></ol></li>'
  '<li><a href="text/ch2.xhtml#c2start">Part Two: Return</a></li></ol></nav>'
  '<nav epub:type="page-list" hidden="hidden"><h2>Page List</h2><ol>'
  '<li><a href="text/cover.xhtml#pg-cover">Cover</a></li>'
  '<li><a href="text/front.xhtml#pg-i">i</a></li>'
  '<li><a href="text/front.xhtml#pg-ii">ii</a></li>'
  '<li><a href="text/ch1.xhtml#pg1">1</a></li>'
  '<li><a href="text/ch1.xhtml#pg2">2</a></li>'
  '<li><a href="text/ch2.xhtml#pg3">3</a></li></ol></nav>')

files_a = {
 "OEBPS/nav.xhtml": nav_a,
 "OEBPS/text/cover.xhtml": xhtml('<p><span epub:type="pagebreak" id="pg-cover">Cover</span></p><h1>Printed Cover</h1><p>Cover body.</p>'),
 "OEBPS/text/front.xhtml": xhtml(
   '<h1>Preface</h1><p><span epub:type="pagebreak" id="pg-i">i</span> Preface begins.</p>' + FILLER +
   '<p style="page-break-before:always"><span epub:type="pagebreak" id="pg-ii">ii</span> Second preface page.</p>' + FILLER),
 "OEBPS/text/ch1.xhtml": xhtml(
   '<h1 id="c1start">Chapter One, Heading Text</h1>'
   '<p><span epub:type="pagebreak" id="pg1">1</span> Opening of the first printed page.</p>' + FILLER +
   '<p id="alpha">Alpha paragraph target.</p>' + FILLER +
   '<p style="page-break-before:always"><span epub:type="pagebreak" id="pg2">2</span> Second printed page.</p>' + FILLER),
 "OEBPS/text/ch2.xhtml": xhtml(
   '<h1 id="c2start">Chapter Two, Heading Text</h1>'
   '<p><span epub:type="pagebreak" id="pg3">3</span> Third printed page opens part two.</p>' + FILLER),
}
epub(OUT / "ltr-series.epub", opf_a, files_a)

# ---------- B: RTL spine, Hebrew text, arabic-indic page-list labels, one positioned collection
HE = "הים נסוג והפעמונים בנמל צלצלו מעל המים. "
filler_he = "<p>" + HE * 30 + "</p>"
opf_b = '''<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">urn:isbn:9780000000039</dc:identifier>
<dc:title id="t1">חציית היבשה</dc:title>
<meta refines="#t1" property="title-type">main</meta>
<dc:creator>מחברת בדויה</dc:creator>
<dc:language>he</dc:language>
<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
<meta property="belongs-to-collection" id="col-he">מסעות היבשה</meta>
<meta refines="#col-he" property="group-position">3</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
<item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
</manifest>
<spine page-progression-direction="rtl"><itemref idref="c1"/><itemref idref="c2"/></spine>
</package>'''

nav_b = xhtml(
  '<nav epub:type="toc" id="toc"><h1>תוכן העניינים</h1><ol>'
  '<li><a href="text/ch1.xhtml#c1start">חלק ראשון</a></li>'
  '<li><a href="text/ch2.xhtml#c2start">חלק שני</a></li></ol></nav>'
  '<nav epub:type="page-list" hidden="hidden"><h2>רשימת עמודים</h2><ol>'
  '<li><a href="text/ch1.xhtml#pg1">١</a></li>'
  '<li><a href="text/ch1.xhtml#pg2">٢</a></li>'
  '<li><a href="text/ch2.xhtml#pg3">٣</a></li></ol></nav>', rtl=True)

files_b = {
 "OEBPS/nav.xhtml": nav_b,
 "OEBPS/text/ch1.xhtml": xhtml(
   '<h1 id="c1start">פרק ראשון</h1>'
   '<p><span epub:type="pagebreak" id="pg1">١</span> ' + HE + '</p>' + filler_he +
   '<p style="page-break-before:always"><span epub:type="pagebreak" id="pg2">٢</span> ' + HE + '</p>' + filler_he, rtl=True),
 "OEBPS/text/ch2.xhtml": xhtml(
   '<h1 id="c2start">פרק שני</h1>'
   '<p><span epub:type="pagebreak" id="pg3">٣</span> ' + HE + '</p>' + filler_he, rtl=True),
}
epub(OUT / "rtl-series.epub", opf_b, files_b)
print("done")
