FD527 - FileAttachment annotations (page annotations, not the catalog)

input.pdf
  One-page PDF, generated with PDFBox. Its page carries one
  /Subtype /FileAttachment annotation (paperclip icon, /Contents
  "Attached notes") whose /FS is an indirect filespec:
    /Type /Filespec /F (notes.txt) /UF (notes.txt)
    /EF << /F <stream> /UF <same stream> >>
  The embedded stream (/Type /EmbeddedFile, /Subtype /text#2Fplain)
  decodes to exactly these 37 bytes:
    FD527 attachment payload\nsecond line\n
  There is deliberately no catalog /Names << /EmbeddedFiles ... >>
  name tree and no catalog /AF: this fixture is about the annotation
  path only (the catalog AF/EF case is FD459's topic).

output.docx
  Produced by PdfToDocx.convert(input.pdf) after the FD527 fix.
  The attachment is carried as a package part:
    word/embeddings/notes.txt          (the 37 payload bytes)
    [Content_Types].xml                Override for /word/embeddings/notes.txt, text/plain
    word/_rels/document.xml.rels       rIdAttach1, oleObject -> embeddings/notes.txt
  The page text ("File attachment demo", "See attached notes.") is in
  word/document.xml as usual. Conversions timestamps make the DOCX bytes
  differ between runs, so tests assert parts and payloads, not hashes.

Expected behaviour covered by FileAttachmentAnnotTest / FileAttachmentOptimizeTest:
  PDF -> DOCX   attachment as word/embeddings/<name>; no warning naming it.
  PDF -> EPUB   attachment as OEBPS/attachments/<name> plus a manifest item in
                OEBPS/content.opf (media type from the EF stream /Subtype, else
                by extension); no warning naming it.
  PDF -> HTML   (and other DocSink formats with nowhere for a file) a named
                warning: File attachment '<name>' was left out of the output,
                and the conversion reports partial.
  attachment with no /EF stream, an unreadable stream, or a payload over
                64 MiB is named as left out with the reason, on every format.
  attachment file names are reduced to a package-safe base name, so
                "../../evil.txt" lands as embeddings/evil.txt.
  PDF -> PDF    the optimizer (optimize module) keeps the annotation and its
                /FS -> /EF stream byte-for-byte; FileAttachmentOptimizeTest
                rebuilds this shape in memory and checks /F and /UF payloads.

Before the fix, PDF -> DOCX and PDF -> EPUB dropped the payload silently:
no embedding part, no manifest item, no warning, partial=false.
