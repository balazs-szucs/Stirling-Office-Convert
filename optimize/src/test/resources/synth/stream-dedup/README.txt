Stream dedup synth (FD251)
===========================

input.pdf (8275 bytes, PDF 1.4, built by hand):
  4 pages with inline Helvetica resources.
  Pages 1-3 have separate content stream objects (7, 8, 9 0 R) whose
  decoded bytes are identical (3640 bytes: the same rectangle+text block
  repeated 40 times), stored three ways:
    page 1: no filter
    page 2: /FlateDecode at zlib level 9
    page 3: /FlateDecode at zlib level 1
  Page 4 has its own different content (2960 bytes decoded, plain).

output.pdf (889 bytes):
  Produced by PdfOptimizer.optimize(input, output, alwaysRewrite(true)).
  Pages 1-3 now reference one shared content stream object; page 4 keeps
  its own. Only two content streams remain (object streams and the
  cross-reference stream excluded). Rendering is identical to input.pdf.

What this pins down:
  * Deduplication keys on the fully decoded bytes and the content role
    (page-start vs other contents), not on the encoded bytes, so mixed
    plain/Flate encodings of the same decoded content still share.
  * Dictionaries must agree apart from encoding entries (/Length,
    /Filter, /DecodeParms, /DP, /DL are recomputed for the shared form);
    see StreamDedupTest.incompatibleDictionariesAreNotShared.
  * A stream that is not first in a /Contents array is rewritten under
    different assumptions and is never shared with the first element;
    see StreamDedupTest.secondContentsArrayElementIsNotSharedWithTheFirst.

Regenerate output.pdf by running the optimizer on input.pdf with
alwaysRewrite(true); do not hand-edit either PDF.
