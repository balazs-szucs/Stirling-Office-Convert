# Title-page running head + footer page stub (PDF -> TXT)

Open `input.pdf`: 4 pages. Page 1 is a title page (big unique heading, no
running head). Pages 2-4 carry the running head `Quarterly Running Head`.
Every page footer has the steady text `Quarterly Report confidential` plus a
right-aligned `Page N of 4`.

Open `output.txt` (= `expected.txt`):

- The title page comes first, with no running head above it.
- `Quarterly Running Head` appears once, after page 1's body and before
  page 2's body.
- The footer text appears once at the end, with no dangling `Page  of` stub
  (the page-number fields are dropped in plain text).
- Each body paragraph keeps its two visual lines.

MuPDF repeats the head and footer on every page (with page numbers), so
token-sequence similarity against MuPDF is 0.803 after the fix (0.796
before; the gain is the removed `Page`/`of` stub tokens and the head moving
to its page-2 position). Furniture is de-duplicated by design in this
converter's text output.
