Invisible OCR-error glyphs under a structure-tree /Span with /ActualText.

Open input.pdf: you see only the small visible "Pg1" near the bottom.
The line near the top is drawn with text rendering mode 3 (invisible):
"Garblee wrongg textt" inside /Span << /MCID 0 >> BDC ... EMC.
That span's structure element (reached via /StructParents 1 and the
ParentTree, as in UA G2_06) carries
/ActualText (Correct replacement sentence here.).

output.txt is what the converter extracts with the fix: the /ActualText
sentence, not the garbled glyphs and not nothing. Before the fix the
merged single-glyph replacement was outweighed by the few visible "Pg1"
characters and the whole line was dropped (0-byte txt on the real file).
