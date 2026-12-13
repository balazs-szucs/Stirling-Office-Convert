Synthetic PANOSE tie-break fixture for stirling.software.officeconvert.extract.PanoseFontResolverTest.

input.pdf embeds a renamed copy of PDFBox's Liberation Sans whose OS/2 table carries serif-style
PANOSE-1 digits (02 02 06 03 05 04 05 02 03 04, the digits Times New Roman ships) and whose
'l', 'I', 'i' and 'L' outlines are emptied, so the glyph-shape serif check can reach no verdict.
The font's family names ("PanoseProbeZZZZ" / "PanoseProbeZZZ") are known to nobody, so name
rules alone would call it a sans. The embedded PANOSE is the only evidence left, and the resolver
must classify the text as Times New Roman. Extraction still yields the shown line.

output.txt is the extracted text of input.pdf's single page.
