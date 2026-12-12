Named destination fixture (branch fix/exp-struct-named-dests).

input.html  HTML page with internal links: <a href="#target-section">, an
            element id="target-section", an <a name="named-anchor"> and
            id="top" on the heading.
output.pdf  The same page converted to PDF by the fixed converter.

Open output.pdf in a PDF viewer: the "HTMLINTERNALLINK" text is still
clickable and jumps to the target section (explicit XYZ destination on the
link annotation, as before). What is new is the catalog's /Dests table:
run `mutool show output.pdf trailer` does not show it, but
`qpdf --qdf output.pdf - | grep -A3 /Dests` (or any PDF inspector's
catalog view) shows name -> [page /XYZ ...] entries for
target-section, named-anchor and top. A reader can therefore open
output.pdf#target-section directly. The internal a_-prefixed spellings
are kept as aliases.

Survival table (internal anchor/bookmark -> PDF):

  source                       link annotation    named destination
  DOCX w:hyperlink w:anchor    explicit XYZ       /Dests[name]
  DOCX w:bookmarkStart         (target side)      /Dests[name]
  HTML a[href^="#id"]          explicit XYZ       /Dests[id]
  HTML element id / a[name]    (target side)      /Dests[id]
  no bookmarks/ids             as before          no /Dests table

The in-code check is NamedDestinationsTest (topdf module, docx package),
which converts a bookmarked DOCX and an id-linked HTML page and reads the
names back through PDFBox.
