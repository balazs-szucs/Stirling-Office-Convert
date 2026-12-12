#!/usr/bin/env python3
"""Generate the office->PDF metadata-dates torture package.

torture.docx carries docProps/core.xml with:
  dc:title Torture, dc:creator Ann Example, dc:description (no dc:subject),
  cp:lastModifiedBy Bob Editor, dcterms:created 1999-01-02T03:04:05+05:30,
  dcterms:modified 2020-06-07T08:09:10.5Z (fractional seconds).
Before the fix both PDF dates were stamped with the conversion time and
created/modified/description were dropped entirely.

The matching output PDF (torture-out.pdf) is produced by the branch test
DocumentInfoDatesTest.officeDatesSurviveIntoThePdfInfoDictionary with
-Dghfeat.synthOut=<path> (PdfOutput + DocumentInfo.read, the same writeInfo
path the docx converter uses).
"""
import zipfile

RELS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

CORE = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://pyc.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
<dc:title>Torture</dc:title><dc:creator>Ann Example</dc:creator>
<dc:description>Description fallback subject</dc:description>
<cp:lastModifiedBy>Bob Editor</cp:lastModifiedBy>
<cp:keywords>alpha; beta</cp:keywords>
<dcterms:created xsi:type="dcterms:W3CDTF">1999-01-02T03:04:05+05:30</dcterms:created>
<dcterms:modified xsi:type="dcterms:W3CDTF">2020-06-07T08:09:10.5Z</dcterms:modified>
</cp:coreProperties>"""

# NOTE: core.xml above uses the real dcterms namespace at write time below.
CORE = CORE.replace("http://pyc.org/dc/terms/", "http://purl.org/dc/terms/")

DOCUMENT = """<?xml version="1.0" encoding="UTF-8"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>metadata torture body</w:t></w:r></w:p></w:body></w:document>"""

CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="xml" ContentType="application/xml"/>
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
</Types>"""

with zipfile.ZipFile("torture.docx", "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("[Content_Types].xml", CONTENT_TYPES)
    z.writestr("_rels/.rels", RELS)
    z.writestr("docProps/core.xml", CORE)
    z.writestr("word/document.xml", DOCUMENT)
print("wrote torture.docx")
