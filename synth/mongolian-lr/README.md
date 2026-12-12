# Mongolian vertical-lr (chr13)

`input.pdf`: horizontal heading plus three upright-stacked Mongolian
columns (identity text matrices, glyphs stepping down the page) whose
columns progress left to right, CSS `writing-mode: vertical-lr` as
printed by a vertical text engine (cf. Chrome print-to-PDF, which
instead rotates the frame; see the chr13 report).

Expected: the columns lift into one left-to-right vertical block,
DOCX `vert="mongolianVert"`, PPTX `mongolianVert`, ODT/ODP
`writing-mode="tb-lr"`, reading column 1, then 2, then 3.
`expected.txt` is the plain-text extraction; `output.txt` is the
same text produced by the patched converter.

Covered by `WorldScriptsTest.mongolianStackedColumnsBecomeLeftToRightVerticalText`
and `WorldScriptsTest.verticalLrEastAsianColumnsReadLeftToRight`.
