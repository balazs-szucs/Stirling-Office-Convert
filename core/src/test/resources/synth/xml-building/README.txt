Synthetic fixture for DOCX XML building (FD127).

input.pdf: 20 LETTER pages generated with PDFBox (Helvetica/Helvetica-Bold).
Each page has a bold heading ("Synth chapter page N") and 40 body lines
("Page N line M plain advice & checks <carefully>"); every seventh line is
bold red. Page 3 carries a ruled 3-column table over lines 10-14, and an
orange/blue raster image is drawn on pages 2, 7, 12 and 17. Document title
"Xml Building Synth", author "FD127 fixture".

output.docx: input.pdf converted to DOCX with the fixed timestamp property
stirling.officeconvert.sourceDateEpoch=1700000000, so every part is byte
stable. XmlBuildingTest converts input.pdf again under the same fixed epoch
and compares every zip part byte for byte (zip metadata excluded).

Regenerate by recreating the PDF above with the same fonts, positions and
texts, then converting it with that property set.
