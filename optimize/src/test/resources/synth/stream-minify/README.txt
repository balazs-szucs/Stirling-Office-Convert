Synthetic stream-minify pair for the :optimize content minifier.

input.pdf (13859 bytes) was built in code with the test RawPdf helper:
one page (MediaBox 200x200, Helvetica F1) whose single uncompressed
content stream is

  - a bloated unit repeated 25 times,
  - one inline image,
  - the same bloated unit repeated 25 more times.

The bloated unit pads every token with runs of spaces, tabs and blank
lines, carries a "% stream minify synth padding comment" comment, writes
numbers longhand (1.0000, 00020.500, -00020.00), shows the literal string
(hello   wide   world), and shows a TJ array
[(a) -00020.00 (b   c) <48656C6C6F>] exercising string re-encoding and
TJ adjacency.

The inline image is BI /W 16 /H 16 /CS /G /BPC 8 with its header numbers
padded (00016, 0008), one space after ID, a 256-byte payload holding the
byte values 0..255 in order (so it contains spaces, newlines, a CR, NUL
and every other byte), then padding whitespace and EI.

output.pdf (1053 bytes) is PdfOptimizer.optimize(input, output,
Options.defaults()) run on input.pdf: the DEFAULT effort path, not a
hand-written file. The decoded page content stream shrinks from 13285
bytes to 5718 bytes under minification alone; the file shrinks further
because the previously stored stream is now FlateDecode.

Checks (StreamMinifyTest.synthStreamMinifyTrioRendersSameAndShrinks):
output.pdf is smaller than input.pdf, both render pixel-identical page
images, extracted text is identical, and the 256-byte gradient payload
occurs byte-for-byte in both decoded content streams.

Probe measurements behind the change (synthetic bloated streams,
zlib/Deflate sizes, raw stream to minified stream):
  plain text stream   decoded 17700 -> 6961; Flate level 9: 306 -> 151
  inline-image stream decoded 35873 -> 14269 (was unminified before,
                      the minifier bailed on BI/ID/EI);
                      Flate level 9: 829 -> 548
                      Flate level 1: 1027 -> 610
Whitespace-heavy but token-poor padding compresses almost away on its
own; the measurable win comes from the mix of comments, longhand
numbers and varied tokens in real bloated producers.
