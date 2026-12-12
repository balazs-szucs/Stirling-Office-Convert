#!/usr/bin/env python3
"""Builds input.epub for the EPUB table-caption fixture. Run: python3 build_fixture.py"""
import zipfile
from pathlib import Path

HERE = Path(__file__).parent

CONTAINER = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

OPF = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="uid">urn:uuid:11111111-2222-3333-4444-555555555555</dc:identifier>
<dc:title>Caption Fixture Book</dc:title><dc:creator>Caption Probe</dc:creator>
<dc:language>en</dc:language></metadata>
<manifest>
<item id="c1" href="text/one.xhtml" media-type="application/xhtml+xml"/>
</manifest>
<spine><itemref idref="c1"/></spine>
</package>"""

ONE = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>One</title></head><body>
<h1>Chapter One</h1>
<table><caption>Table 1 - apples</caption>
<tr><td>cellone</td><td>celltwo</td></tr></table>
<table><caption style="caption-side:bottom">Table 2 - pears</caption>
<tr><td>cellthree</td></tr></table>
<p>afterwards</p>
<table><caption>firstcap</caption><caption>secondcap</caption>
<tr><td>xcell</td></tr></table>
</body></html>"""

FILES = {
    "META-INF/container.xml": CONTAINER.encode(),
    "OEBPS/content.opf": OPF.encode(),
    "OEBPS/text/one.xhtml": ONE.encode(),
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
