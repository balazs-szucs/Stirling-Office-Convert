Stripped-font text (synth trio: input.pdf, output.txt, this README)

input.pdf (2619 bytes) is a one-page PDF made for this fixture with pikepdf.
Its F1 font objects (Type0, Identity-H, Adobe-Identity-UCS ToUnicode map,
CIDFontType2 descendant, /W widths, FontFile2) are copied unchanged from
F16 in cc-stream problem 0147654.pdf ("D3 ECO / D3-5 ECO - 83325240",
Craemer GmbH, Producer FPDF 1.82). That embedded subset program is only
868 bytes: it has no cmap, post or OS/2 table and every glyph except
.notdef has zero contours, while advances and the ToUnicode map are intact.
The page shows, in that font, the codes for "D3 ECO / D3-5 ECO", and in
Helvetica "Body text in a normal font" as a control.

Before the fix, PDF-to-text conversion omitted the F1 line entirely:
UnicodeRecovery treated every glyph as blank (empty outline) and rewrote
each character as a space. pdftotext, MuPDF and PDFBox all read the line
from the ToUnicode map. After the fix the blank-outline rule is not
applied to a font that has no outlines at all, and both lines come out
(output.txt, generated with the fixed converter, LF line endings).

Source file for provenance: 0147654.pdf in the CC-MAIN-2021-31 cc-stream
problem corpus (zip0147), decrypted with qpdf --password="" for analysis;
the fixture itself is not encrypted and contains no page images.
