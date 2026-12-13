# glossary-guards

Fixture for FD535: glossary parts and subdocuments must not leak into the main document.

`input.docx` traps, all in one package:

1. `word/styles.xml` defines Normal at 12pt (sz 24). `word/glossary/styles.xml` defines it at 36pt (sz 72)
   and is referenced only from the glossary part's own relationships — in a canonical file like this the
   glossary must not affect the body at all.
2. Adversarial twist: `word/_rels/document.xml.rels` also names the glossary styles **first** as the main
   document's styles relationship, and names `word/glossary/document.xml` as the default header.
3. The glossary document part holds the paragraph `GLOSSARYSECRET`.
4. The body holds `MAINBODY`, `BEFORE`, a `<w:subDoc>` whose relationship is external
   (`file:///evil/sub.docx`), and `AFTER`. A decoy part `word/subdoc.xml` holding `WRONGFILE` sits in the
   package for anything that resolves the subdocument by name.

Expected conversion (`output.pdf`, and `DocxGlossaryGuardsTest`):

- one page with `MAINBODY` at the document's 12pt, plus `BEFORE` and `AFTER`
- no `GLOSSARYSECRET`, no `WRONGFILE`
- warnings:
  - `Left out a glossary part named as the document's styles: glossary parts hold building blocks, not document definitions`
  - `A header or footer stored in the glossary part was not shown`
  - `A subdocument was not shown: its content is in a separate file`
  - `Skipped active content: subdocuments (not loaded)`
- the result is marked truncated (content was left out)

Before the fix, trap 2 styled `MAINBODY` at 36pt from the glossary styles, trap 2's header showed
`GLOSSARYSECRET` on the page, and a `w:subDoc` with a missing or mistyped relationship was dropped with
no warning at all.
