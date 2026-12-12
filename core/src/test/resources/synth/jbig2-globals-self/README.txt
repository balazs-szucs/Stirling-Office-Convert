JBIG2Globals self-reference (synthesized)
=========================================

input.pdf  - 1-page PDF (612x792) whose only content draws a 128x96
             JBIG2Decode image XObject. The image's /DecodeParms dict
             (obj 6) sets /JBIG2Globals to the image stream itself
             (5 0 R), plus bogus Predictor/Colors/Columns values.
             Synthesized with pikepdf (fuzzrender lane 2 variant 6);
             mutool reports "cyclic reference when loading JBIG2
             globals" and degrades gracefully.
output.docx - produced from input.pdf by the fixed build. The broken
             image is left out; the page otherwise converts.

Bug: PDFBox JBIG2Filter.decode loads /JBIG2Globals by decoding that
stream, which (the stream being the image itself, JBIG2Decode-filtered
with the same DecodeParms) loads the globals again, recursing until
StackOverflowError. On origin/main the whole conversion failed
("Page 1 could not be read", caused by StackOverflowError) for txt and
docx (and, in the fuzzrender sweep, epub and pptx too).

Fix: ImageBudget.jbig2Bytes detects a cycle in the JBIG2Globals chain
(by COS identity, following only JBIG2Decode-filtered streams, the
ones PDFBox would recurse through) and charges the image as
undecodable (step 0), so every decode site that gates on
ImageBudget.fitted/affordable leaves the image out. codedBytes also
catches StackOverflowError as a safety net.

Regression test: core/src/test/java/stirling/software/officeconvert/
extract/Jbig2GlobalsCycleTest.java (in-code synthesized PDF: self-cycle,
pair cycle, and a legitimate separate-globals image that must still
decode; all fail with StackOverflowError on origin/main).
