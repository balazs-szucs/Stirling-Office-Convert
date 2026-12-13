Synth scanned-page margin crop (FD289)
======================================

input.pdf  - two letter pages, each a full-page 612x792 8-bit DeviceGray
             Flate image placed at 612x792pt ("q 612 0 0 792 0 0 cm /Im1 Do Q"),
             i.e. at identity scale so renders compare pixel-for-pixel.
             Page 1 has pure-white borders around a text block whose ink
             bounding box is 465x567 (x 100..564, y 129..695).
             Page 2 has a black frame touching every edge, so nothing may
             be cropped there. Size: 37,467 bytes.
output.pdf - input.pdf after PdfOptimizer.optimize(..., Options.defaults()):
             page 1's image is trimmed to 465x567 with a compensating
             "q <a> 0 0 <d> <e> <f> cm /Im1 Do Q" inserted in the content,
             page 2's image stays 612x792. Size: 33,161 bytes.
             Both pages render pixel-identically to the input at 72dpi
             (asserted by MarginCropTest, and checked 0-diff in MuPDF).

Probe measurements (1700x2200 synthetic text page, ink box 1257x1338,
white left/right 249/194px, top/bottom 427/435px; sizes in bytes):

    encoding          full frame   trimmed    change
    Flate 8-bit         99,229      94,318     -5.0%
    Flate 1-bit         31,872      29,146     -8.6%
    CCITT Group 4       24,610      24,320     -1.2%
    JBIG2 (generic)     12,983      12,904     -0.6%

White margins are almost free under every good encoder, and a Flate
re-encode of a trimmed bilevel scan (29,146) is larger than the JBIG2
(12,983) or CCITT (24,610) original, so :optimize only crops images it
can decode losslessly from generalized filters (Flate/LZW/RunLength/
ASCIIHex/ASCII85/Brotli) and only keeps a crop when the trimmed Flate
encoding is smaller than the stream it replaces. JBIG2/CCITT/DCT/JPX
images are left exactly as they are. Crops also require a single
axis-aligned placement that is the first thing painted on its page;
rotated, mirrored, form-contained or background-painted placements
are left alone.

To regenerate input.pdf: render the two 612x792 gray pages described
above (page 1: text block inside pure-white borders; page 2: same text
plus a black frame on all four edges), zlib-compress the raw samples,
and wrap each with the shown content stream at letter size.
