# slide-links - PPTX hyperlink/action semantics to PDF

Human-openable fixture for `fix/exp-pptx-slide-links`.

- `input.pptx` - 2-slide deck (python-pptx + hand XML). Slide 2 carries:
  - `SHAPEEXTLINK` autoshape with a shape-level external hyperlink (`a:hlinkClick` on `p:cNvPr`),
  - `SHAPEINTLINK` autoshape with an internal slide jump (`ppaction://hlinksldjump` to slide 1),
  - `RUNEXTLINK` run with an external hyperlink,
  - `RUNINTLINK` run with an internal slide jump to slide 1,
  - a picture with a shape-level external hyperlink,
  - a table graphic frame with a shape-level external hyperlink.
- `output.pdf` - produced by Stirling Office Convert (`office-convert input.pptx -o output.pdf`).

Expected in `output.pdf` (slide 2 / PDF page 2 annotations): URI link annotations for the
external shape, run, picture and table hyperlinks, and GoTo page destinations back to page 1
for both internal slide jumps. Before the fix the internal jumps and the table-frame link
were dropped silently.

Open the PDF in a viewer and hover/click each labelled shape and run on page 2.
