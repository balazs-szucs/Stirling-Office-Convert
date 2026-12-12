# Non-linear spine documents (`linear="no"`)

Bug: `EpubBook.read` put every spine `itemref` into the PDF reading order,
including `linear="no"` auxiliary documents (glossaries, companion pages,
nav copies). Those pages appeared inline between chapters.

Fix: after the existing manifest/path validation (a spine reference to a
missing manifest item still fails rather than returning a partial book),
skip `linear="no"` itemrefs. They contribute no pages; links to them lose
their href but keep their link text, as links to non-spine documents already
did.

`input.epub` is EPUBCheck-clean: chapter one links to a glossary page whose
spine entry is `linear="no"` (the link keeps the content reachable, as
EPUBCheck requires). `output.pdf` with the fix contains Chapter One
(including the word "glossary") and Chapter Two on two pages, and no
`AUXILIARYSECRET` glossary text. Regression test:
`EpubToPdfTest.auxiliarySpineDocumentsStayOutOfTheReadingOrder`.
