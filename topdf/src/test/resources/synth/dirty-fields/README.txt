Dirty DOCX fields to PDF: the dirty/updateFields trigger refreshes computable fields

input.docx is a synthetic Word document (core properties: creator "Ann Example",
modified 2021-03-04T13:05:00Z, created 2020-01-02T03:04:05Z; no updateFields setting).
Each line holds one field with a deliberately stale cached result:

  cleanDate    complex DATE \@ "yyyy-MM-dd"     cached STALECLEANDATE
  dirtyDate    complex DATE \@ "yyyy-MM-dd"     cached STALEDIRTYDATE, w:dirty="true" on begin fldChar
  dirtySep     complex DATE \@ "yyyy"           cached STALEDIRTYSEP, w:dirty="true" on separate fldChar
  cleanAuthor  fldSimple AUTHOR                 cached STALECLEANAUTHOR
  dirtyAuthor  fldSimple AUTHOR                 cached STALEDIRTYAUTHOR, w:dirty="true" on fldSimple
  dirtyMissing fldSimple DOCPROPERTY "NoSuchProp" cached KEEPMISSINGCACHED, w:dirty="true"
  cleanPage    complex PAGE                     cached 98
  cleanPages   fldSimple NUMPAGES               cached 97
  dirtyPageref complex PAGEREF _Target \h       cached 99, w:dirty="true"

Expected behaviour (Word semantics, and this converter):

- w:dirty="true" on a fldChar (begin or separate) or on a fldSimple, and separately the
  document setting <w:updateFields w:val="true"/>, are the two refresh triggers. A triggered
  field whose value this converter can compute from stored document properties (the
  FieldValues family: DATE, TIME, CREATEDATE, SAVEDATE, PRINTDATE, AUTHOR, TITLE, SUBJECT,
  KEYWORDS, COMMENTS, LASTSAVEDBY, REVNUM, TEMPLATE, NUMWORDS, NUMCHARS, EDITTIME, FILENAME,
  DOCPROPERTY) shows the recomputed value instead of its stale cached result. So dirtyDate
  shows 2021-03-04 and dirtyAuthor shows Ann Example, while the clean fields keep their
  cached text word for word.
- A triggered field whose value cannot be computed (dirtyMissing: no such custom property)
  keeps its cached result; a refresh never blanks a field.
- PAGE, NUMPAGES and SECTIONPAGES are volatile: they are recomputed against this document's
  own pagination whether or not they are marked dirty (cleanPage shows 1, cleanPages shows
  the page count, not 98/97).
- PAGEREF, TOC and other fields this converter cannot compute keep their cached result even
  when dirty or when updateFields is set (dirtyPageref shows 99). Recomputing them would need
  a second layout pass after pagination is known, which the single-pass renderer does not do;
  the same applies to IF, to EQ/AUTONUM fields that already carry a result, and to HYPERLINK
  field targets. A field with no cached result at all still computes where a value is known,
  triggered or not, as before.

output.pdf is the converter output for input.docx. The same behaviour, including the
updateFields=true and updateFields=false settings and a dirty DATE in a header, is locked in
by DocxDirtyFieldsTest.
