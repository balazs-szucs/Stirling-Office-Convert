Footnote and endnote structure fixture (PDF to DOCX).

input.pdf (2 pages, Letter, Helvetica):
- Page 1: body lines with superscript references 1 and 2; separator rule at
  y=700; footnotes at y=720/738 in 9pt type (first note baseline 20pt below
  the rule, about two line heights).
- Page 2: body lines (different wording) with superscript references 1 and 2;
  an "Endnotes" heading at y=400; endnotes at y=430/448 in 9pt type.

Before the fix (origin/main): 0 footnote/endnote references and no
footnotes.xml or endnotes.xml part. The wide-gap footnotes fell back to plain
paragraphs and endnotes were never detected.

After the fix: word/footnotes.xml holds entries 1 and 2, word/endnotes.xml
holds entries 3 and 4, each part carries separator and
continuationSeparator entries (ids -1 and 0), and every
w:footnoteReference / w:endnoteReference id in document.xml resolves to an
entry in its part. Settings gain footnotePr/endnotePr, document rels and
content types gain the new parts. Note texts appear only in the note parts,
not in the body.

Validation of output.docx:
- python-docx opens it; raw XML id resolution checked for both parts.
- LibreOffice (soffice headless, DOCX to PDF) renders the footnotes at the
  page foot with markers 1 and 2 and the endnotes at the end of the document
  with roman markers i and ii, texts intact.
- The SOC DOCX reader (topdf module, OfficeToPdf) re-reads the file and the
  rendered PDF text contains all four note texts.

Limits: endnote detection needs an "Endnotes" (or "End notes") heading line,
sequential markers, and a matching superscript reference above the heading on
the same page. Endnotes whose references sit on earlier pages stay plain
paragraphs (the streaming build cannot rewrite earlier pages), with no text
lost. Footnotes with no separator rule at all also stay plain.

In-code test: FootnoteEndnoteStructureTest (PDFBox-built equivalents,
zip/XML assertions, plain-document stability control).
