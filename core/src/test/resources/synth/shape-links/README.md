# shape-links - PDF link annotations become PPTX shape hyperlinks

Human-openable fixture for `fix/exp-pptx-shape-links`.

- `input.pdf` - LibreOffice PDF export of a 2-slide deck whose second slide has
  link annotations over a shape, a picture and a table (plus run links).
- `output.pptx` - produced by Stirling Office Convert (`office-convert input.pdf -o output.pptx`).

Expected in `output.pptx` slide 2: the picture (`p:pic`) and the table
(`p:graphicFrame` named `Table …`) carry `a:hlinkClick` on their `p:cNvPr`
pointing at the annotation targets, instead of dropping shape-level links and
keeping only the run links. An internal (GoTo) annotation becomes
`ppaction://hlinksldjump` to the target slide.

Unzip `output.pptx` and inspect `ppt/slides/slide2.xml` and its `.rels`, or
open it in PowerPoint/LibreOffice Impress and hover the picture/table.
