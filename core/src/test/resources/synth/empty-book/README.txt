Empty-book fixture (FD434): PDF -> EPUB/AZW3 must refuse a truncated PDF whose
salvaged pages have no readable content, instead of emitting an empty book.

input.pdf
  Truncated synthetic PDF, cut mid-stream. It is byte-identical to the first 476 bytes
  of a valid 3-page synthetic PDF (objects: 1=/Pages with kids 2,3,4; 2,3,4=/Page
  with /Contents 5,6,7; 5,6,7=content streams headed Chapter 1/2/3; 8=resources
  with font F0; 9=/Catalog; then a correct xref/trailer). The cut falls inside
  object 5's stream, inside its "(Chapter 1..." showing string. There is no xref,
  trailer or %%EOF, and the streams of pages 2-3 are absent entirely.
  Opening it salvages a 3-page document (PdfFiles repairs: salvaged copy) whose
  pages yield no text, pictures or tables.

Expected behaviour
  PDF -> EPUB and PDF -> AZW3 refuse with an IOException reporting that the PDF
  has no readable content; no output file is created. This is the behaviour
  asserted by PdfToEbookEmptyBookTest (and by the stream-based ebook overloads).
  DOCX and the other PDF outputs are unchanged: they still convert the salvaged
  document (as blank pages), matching their pre-existing salvage semantics.
  A salvaged PDF that does yield content, and any valid PDF, still convert.

output.epub
  Control only: the EPUB produced by converting the intact, pre-truncation
  synthetic PDF (same objects and chapter text, complete xref/trailer).
  It is NOT produced from input.pdf. It is kept here as the valid-conversion
  control: a well-formed book whose chapters carry the Chapter 1/2/3 markers.
  PdfToEbookEmptyBookTest unzips it and checks those markers, so the committed
  control cannot silently rot into the empty book this fixture guards against.
