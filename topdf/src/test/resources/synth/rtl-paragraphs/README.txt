RTL/bidi paragraph handling in DOCX to PDF conversion.

input.docx holds one paragraph per case (Letter page, 1 inch margins, text
width 72..540 pt). Logical run order is stated first; the expected visual
order follows the Unicode bidi algorithm with the paragraph direction as
base, confirmed against LibreOffice 26.8 rendered headless (soffice
--convert-to pdf) with pdftotext -bbox word positions.

Cases, in order:
1. w:bidi, no jc: Arabic then "WORLDONE". Right-aligned by default; Arabic
   chunk at the right edge, English to its left.
2. w:bidi + jc=left: same right-aligned result (mirrored alignment).
3. w:bidi + jc=right: left-aligned; English at the left edge.
4. w:bidi + jc=center: centred.
5. LTR paragraph, Arabic run with w:rtl between English runs: chunks stay in
   logical order, Arabic in the middle.
6. LTR paragraph, Arabic run without w:rtl: same placement as case 5.
7. w:bidi mixed: Arabic, "12.50", Arabic, "NINEMARK". Visual right to left:
   first Arabic, the number (digits left to right), second Arabic, marker.
8. w:bidi Hebrew, "TENMARK", Hebrew: Hebrew chunks at both ends, marker in
   the middle.
9. w:bidi + ind-left 1440 twips: indented from the right (start) edge.
10. w:bidi + ind-right 1440 twips: flush right, indent at the far end.
11. LTR paragraph, English run with w:rtl: no reordering.
12. w:bidi + firstLine 720 twips: first line inset from the right edge.
13. w:bidi, Arabic then ". SIXTEEN": the period ends at the visual left end
    of the Arabic chunk.
14. LTR paragraph starting with an Arabic run: Arabic chunk at the left.
15. w:bidi, Arabic-Indic digits between Arabic words: digits chunk reads
    right to left as a chunk, placed between the two Arabic words.
16. w:bidi + jc=start: right-aligned.
17. w:bidi + jc=end: left-aligned.
18. LTR paragraph, jc=right (control): right-aligned.
19. w:bidi + jc=both, long mixed paragraph wrapping to two lines: first line
    justified edge to edge, last line starts at the right edge.
20. w:bidi + ind-left 1440 / hanging 720 twips: first line inset 720 twips
    from the right edge.

output.pdf is input.docx rendered by this converter. Regenerate with the
project CLI: office-convert input.docx -o output.pdf --overwrite
Behavioural coverage lives in RtlParagraphsTest (in-code synthetic
documents, including style-carried w:bidi, list labels, leading numbers in
an RTL paragraph, tabs, mirrored parentheses, and SmartArt a:pPr rtl).
