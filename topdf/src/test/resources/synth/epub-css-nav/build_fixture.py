#!/usr/bin/env python3
"""Builds input.epub for the EPUB fidelity fixture. Run: python3 build_fixture.py"""
import struct
import zipfile
import zlib
from pathlib import Path

HERE = Path(__file__).parent


def png(color):
    """Solid-colour 60x80 RGB PNG."""
    w, h = 60, 80
    raw = b"".join(b"\x00" + bytes(color) * w for _ in range(h))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


CONTAINER = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

# Manifest order deliberately reversed (c2, nav, c1); spine order is c1, nav(linear=no), c2.
OPF = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="uid">urn:uuid:11111111-2222-3333-4444-555555555555</dc:identifier>
<dc:title>Fidelity Fixture Book</dc:title><dc:creator>Fidelity Probe</dc:creator>
<dc:language>en</dc:language></metadata>
<manifest>
<item id="c2" href="text/two.xhtml" media-type="application/xhtml+xml"/>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="c1" href="text/one.xhtml" media-type="application/xhtml+xml"/>
<item id="n1" href="text/notes.xhtml" media-type="application/xhtml+xml"/>
<item id="shared" href="styles/shared.css" media-type="text/css"/>
<item id="screen" href="styles/screen.css" media-type="text/css"/>
<item id="print" href="styles/print.css" media-type="text/css"/>
<item id="main" href="styles/main.css" media-type="text/css"/>
<item id="imp" href="styles/imp.css" media-type="text/css"/>
<item id="green" href="images/green.png" media-type="image/png"/>
<item id="blue" href="images/blue.png" media-type="image/png"/>
<item id="real" href="images/real.png" media-type="image/png"/>
</manifest>
<spine>
<itemref idref="c1"/>
<itemref idref="nav" linear="no"/>
<itemref idref="c2"/>
<itemref idref="n1"/>
</spine>
</package>"""

NAV = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head><body>
<nav epub:type="toc"><ol>
<li><a href="text/one.xhtml">NAVLABELALPHA must not be printed as a chapter</a></li>
<li><a href="text/two.xhtml">NAVLABELBETA must not be printed as a chapter</a></li>
</ol></nav></body></html>"""

# Chapter one: embedded style first (hides .casc), linked shared sheet second (shows it again).
# The @page rule in the embedded style sizes the whole book (fixed layout).
ONE = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>One</title>
<style>
@page { size: 80mm 160mm; margin: 8mm; }
.casc { display: none; }
.bg1 { background: url(../images/green.png); width: 45pt; height: 60pt; }
</style>
<link rel="stylesheet" href="../styles/shared.css"/>
<link rel="stylesheet" media="screen" href="../styles/screen.css"/>
<link rel="stylesheet" href="../styles/main.css"/>
</head><body>
<h1>Chapter One CH1TOKEN</h1>
<p>CASC1SHOWN token: the later linked sheet re-shows this paragraph.</p>
<p class="scrT">SCRSHOWN token: the screen-only sheet must not hide this in print.</p>
<p class="impT">IMPHIDDEN token: the imported sheet hides this paragraph.</p>
<div class="bg1">Green background from an embedded style.</div>
<p><img src="missing.png" srcset="../images/real.png 1x" alt="srcset picture"/> SRCSET caption: the picture comes from srcset.</p>
<p>Chapter one body text with a footnote.<a href="notes.xhtml#fn1" epub:type="noteref" id="ref1">[1]</a></p>
</body></html>"""

# Chapter two: linked shared sheet first (re-shows .casc), embedded style second (hides it again).
TWO = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Two</title>
<link rel="stylesheet" href="../styles/shared.css"/>
<link rel="stylesheet" media="print" href="../styles/print.css"/>
<style>.casc { display: none; }</style>
</head><body>
<h1>Chapter Two CH2TOKEN</h1>
<p class="casc">CASC2HIDDEN token: the later embedded style hides this paragraph.</p>
<p class="prtT">PRTHIDDEN token: the print sheet hides this paragraph.</p>
<div style="background:url(../images/blue.png);width:45pt;height:60pt">Blue background from an inline style.</div>
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 60" width="200" height="60">
<rect x="0" y="0" width="200" height="60" fill="#cc0000"/>
<text x="10" y="38" font-size="18" fill="white">SVGTOKEN</text></svg>
<p>Chapter two body text.</p>
</body></html>"""

NOTES = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Notes</title></head><body>
<aside epub:type="footnote" id="fn1"><p>FOOTNOTETOKEN the note that chapter one points to.</p></aside>
</body></html>"""

FILES = {
    "META-INF/container.xml": CONTAINER.encode(),
    "OEBPS/content.opf": OPF.encode(),
    "OEBPS/nav.xhtml": NAV.encode(),
    "OEBPS/text/one.xhtml": ONE.encode(),
    "OEBPS/text/two.xhtml": TWO.encode(),
    "OEBPS/text/notes.xhtml": NOTES.encode(),
    "OEBPS/styles/shared.css": b".casc { display: block; }\n",
    "OEBPS/styles/screen.css": b".scrT { display: none; }\n",
    "OEBPS/styles/print.css": b".prtT { display: none; }\n",
    "OEBPS/styles/main.css": b"@import 'imp.css';\n.main { color: red; }\n",
    "OEBPS/styles/imp.css": b".impT { display: none; }\n",
    "OEBPS/images/green.png": png((0, 170, 0)),
    "OEBPS/images/blue.png": png((0, 0, 200)),
    "OEBPS/images/real.png": png((200, 120, 0)),
}


def main():
    out = HERE / "input.epub"
    with zipfile.ZipFile(out, "w") as z:
        z.writestr(zipfile.ZipInfo("mimetype"), b"application/epub+zip",
                   compress_type=zipfile.ZIP_STORED)
        for name, data in FILES.items():
            z.writestr(name, data)
    print("wrote", out)


if __name__ == "__main__":
    main()
