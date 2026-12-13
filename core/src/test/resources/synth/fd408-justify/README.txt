FD408 alignment fixture trio
=============================

input.pdf  Synthetic one-page book (letter, Helvetica): title, heading,
           a 4-line / 3-line / 2-line / 1-line body paragraph, a centred
           2-line dedication and a 3-line right-aligned block. Body
           paragraphs are justified (non-final lines stretched flush to
           the right margin at 520pt in a 72-520pt column; natural line
           widths 388-433pt, stretched space ratios 1.4-2.4x). Words are
           placed individually so the layout is exact. Generated with
           PyMuPDF (per-word insert_text); generation script kept with
           the lane report (subagents/fd408-justify/make_synth.py).

output.txt Expected alignment values per marker paragraph, as written
           to EPUB (CSS text-align; "left" = no text-align, the default)
           and DOCX (<w:jc> value). Compare with output.txt from
           JustifyFd408Test, which converts input.pdf to both formats.

RIGHTFD408 is the discriminating case: three right-aligned lines.
Paragraph grouping yields a two-line draft plus a one-line draft; both
must come out right-aligned. Before the fix the two-line draft was
written left-aligned with a large left indent (flush-left is vacuous
for a single continuation line, so the right-aligned branch in
ParagraphMeasure never fired for two-line paragraphs).
