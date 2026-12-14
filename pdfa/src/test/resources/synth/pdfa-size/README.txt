FD240 synth trio: PDF/A conversion output size

input.pdf   Plain PDF, 1 page: a line of Helvetica text and one 1200x900 RGB
            image XObject encoded as FlateDecode with NO predictor and
            deflate level 6 (the naive lossless encoding many producers
            emit), plus a document-info title and a custom XMP blob.
            2,451,697 bytes; the image stream alone is 2,442,618 bytes
            of that (99.6%), for 3,240,000 bytes of pixels.

pdfa.pdf    input.pdf converted to PDF/A-2b by this module.
            150,850 bytes (-93.8%). The image is recoded losslessly
            with a PNG row predictor + deflate (pixels byte-identical;
            see PdfaSizeTest). The XMP stream stays uncompressed, as
            it was before: only the image recompression is new.
            Checked with veraPDF: PASS 2b.

Before the FD240 change the PDF/A output was about 2,446,000 bytes for
this input (the earlier probe input differed only in its font
resource wiring): the image stream passed through unchanged and the
metadata was written raw.
Fonts are not a factor in this synth (standard-14 text is substituted
and subset), and XMP carried over is already rebuilt and trimmed for
levels below 4; the image encoding is the size.

Regenerate with FD240_REGEN=1 ./gradlew :pdfa:test --tests "*PdfaSizeTest.regenerateTrio*"
(the builder is PdfaSizeTest.buildInput; dates are fixed, but PDFBox
object numbering/IDs may vary, so byte sizes can differ slightly).

Assertions live in PdfaSizeTest: output < input/4, pixels unchanged,
predictor parameters present for >=2, metadata uncompressed at every
level (1b and 2b), and veraPDF compliance (in-process) at 1b and 2b.
