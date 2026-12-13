# text-emphasis

Synthetic fixtures for FD692 text-emphasis marks. Inputs: `input.html`
(CSS `text-emphasis`) and `input.docx` (Word `w:em`); expected output for
the HTML input after the fix: `fixed-output.pdf` (1 page).

HTML lines, top to bottom:

- plain `漢字漢字` — control, no marks
- `text-emphasis:dot` — a filled dot over each character
- `text-emphasis:open circle under red` — a red open circle under each
- sesame under, through the `text-emphasis-style`/`-position` longhands
- filled triangles over `ABCDEF`
- open double-circles over `あいうえお`
- a CSS string mark (`"・"`) over `山川山川`
- dots over `強調`, cleared by `text-emphasis:none` on `無印`

DOCX paragraphs, top to bottom: plain, `w:em dot`, `w:em comma`,
`w:em circle` (an open ring), `w:em underDot`, and `w:em none`.

Before the fix both inputs converted with every mark silently dropped:
no part of the CSS properties or of `w:em` was read. Marks are now drawn
per character above the run's ascent or below its descent, in the mark's
own colour when one is set, and they do not change the line height.

Behavioural coverage lives in `DocxEmphasisTest` (mark shapes, positions,
colours, `none` clearing an inherited mark, the CSS shorthand and
longhands, and these two fixture inputs) and in `CssTest` (the shorthand
expansion and the longhands reaching the run style).

Vertical writing (`text-emphasis-position:right|left`) is read as `over`:
the DOCX line model lays text out on horizontal lines only.
