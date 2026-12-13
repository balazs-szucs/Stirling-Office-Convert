FD359 synth ODT (input.odt)
===========================

Hand-built with Python's zipfile/xml (see the FD359 lane report in the
JPDFium subagents/fd359-rtfodtepub tree). One-page text document with:

  meta.xml     dc:title "FD359 Test Book", dc:creator and
               meta:initial-creator "Ada Tester"
  content.xml  H1 "Chapter One Begins" with token ZEBRA359, an H2, a list,
               a table, a 120x80 PNG picture (Pictures/pixel359.png),
               and H1 "Chapter Two Ends" with token OMEGA359

The RTF twin (book359.rtf in the lane corpus) carries the same title and
author in its \info group. Calibre 9.16 ebook-convert (isolated config)
keeps both in the EPUB it writes from either input. SOC's RTF rewrite
already emitted them as core properties, so its PDF carried the title;
the ODT rewrite dropped meta.xml entirely, so the PDF had no title and
a chained PDF-to-EPUB fell back to the first heading as the book title
and lost the author.

OdfMetaInfoTest converts this fixture to PDF and asserts the Info
dictionary; two further cases build minimal ODTs in code (initial-creator
only, and no meta.xml at all).
