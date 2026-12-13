Synthetic DOCX probe for w:contextualSpacing in the DOCX to PDF conversion.

input.docx holds consecutive one-word paragraphs in Liberation Sans at 10 pt,
each pair isolated by a spacer paragraph with no spacing. Output gaps are
word y positions in output.pdf, rendered from input.docx by the converter.
The line pitch is the gap between PlainOne and PlainTwo, which have no
spacing. Every other pair gap is the pitch plus the extra stated here.

SameOne to SameTwo: both paragraphs carry w:contextualSpacing and both are
in style Alpha, with 12 pt space after the first and 12 pt space before the
second. Extra 0 pt.
UpperOne to UpperTwo: only the first carries w:contextualSpacing. It has
6 pt space after and the second has 18 pt space before, both style Alpha.
Extra 12 pt, the 18 pt before less the 6 pt after that contextual spacing
took.
LowerOne to LowerTwo: only the second carries w:contextualSpacing. It has
12 pt space before, the first has 12 pt space after, both style Alpha.
Extra 12 pt from the first paragraph space after.
DiffOne to DiffTwo: both carry w:contextualSpacing with 12 pt spacing, but
the styles differ (Alpha then Beta). Extra 12 pt.
CtrlOne to CtrlTwo: neither carries w:contextualSpacing, both style Alpha
with 12 pt spacing. Extra 12 pt.
SpacedOne to SpacedTwo: style Spaced defines 12 pt space before and after
plus w:contextualSpacing, and both paragraphs use that style. Extra 0 pt.

Converted with the :topdf converter after the contextual spacing fix.
