Synthetic XLSX -> PDF fixture: cell comments, threaded comments and data validations.

input.xlsx (generated with openpyxl; the threadedComments and persons parts
were added to the package by hand, in the parts and relationships Excel
writes for threaded comments):
  - A2 "ALPHA" has a legacy comment by Ann Author ("Alpha legacy note:
    verify the invoice total.").
  - D2 is empty and has a legacy comment by Ann Author ("Empty-cell legacy
    note.").
  - C2 "Open" has a threaded comment by Bob Reviewer ("Threaded root: chase
    the supplier reply.") with a reply by Ann Author ("Threaded reply:
    supplier confirmed Tuesday.").
  - C3 "Closed" has a threaded comment marked done (resolved: "Resolved old
    threaded note that should stay out.").
  - B2:B4 has a decimal data validation (0 to 100, with input prompt and
    error alert) and C2:C4 has a list data validation (Open, Closed,
    Pending, with input prompt).

output.pdf is input.xlsx converted by this project (XlsxRenderer).

Rendering choice for comments: a note cell gets Excel's red triangle in its
top-right corner, printed on the page, and the note text in a closed PDF
text annotation anchored on the same corner (title = author, one entry per
threaded reply). The floating comment boxes Excel can show on screen are
not painted, as they cover cells and are not printed under Excel's default
settings. A resolved (done) threaded comment is left out, as Excel hides
it, and a legacy comment that merely mirrors a threaded root is not
duplicated. Comment text itself never appears as printed page text, and no
warning is raised for it.

Data validations are an editing aid: the printed sheet shows the resulting
cell values only, so input prompts, the validation list and error alerts
print nowhere and raise no warning either (checked in CellNotesTest).

CellNotesTest.synthXlsxNotesConvertsAsItsGoldenPdf converts input.xlsx
again, compares the extracted text of every page with output.pdf, and
checks the PDF text annotations (3 notes: A2 and D2 legacy, C2 threaded;
the resolved C3 note absent), the printed red corner triangles, and that
neither comment text nor validation prompts appear as page text.
