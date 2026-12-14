Synthetic fixture for XMP /Metadata stream trimming in :optimize (FD245).

input.pdf (9,991 bytes) is hand-built with the test RawPdf helper (see
XmpTrimTest.synthInput(), which rebuilds these exact bytes):

  1  Catalog          -> /Metadata 5
  2  Pages            -> Kids [3, 4]
  3  Page 1           -> /Metadata 6
  4  Page 2           -> /Metadata 7
  5  catalog XMP      pretty-printed packet, 2,000-space xpacket padding
  6  page 1 XMP       the same pretty packet again
  7  page 2 XMP       the same packet with different serialisation whitespace
                     (no inter-tag whitespace, wider attribute runs, extra
                     blank lines after the packet)
  8  orphan XMP       an unreferenced /Type/Metadata stream whose producer is
                     "OrphanProducer"; nothing points at it

Every packet carries the same descriptive properties (dc:title with a
deliberately space-laden literal, dc:description with an embedded newline,
pdf:Producer, xmp:CreatorTool).

output.pdf (1,741 bytes) is PdfOptimizer.optimize(input, Options.defaults())
run on input.pdf. After optimisation:

  * the catalog stream stays unfiltered, with its whitespace compacted;
  * page 1 and page 2 share one FlateDecode stream, because their packets
    differ only in serialisation whitespace and compact to identical bytes;
  * the orphan stream is pruned (nothing in the output mentions
    "OrphanProducer");
  * every property still parses to the same value: XmpTrimTest compares the
    parsed XMP of input and output (elements, attributes and text,
    ignoring whitespace-only text between elements) and requires the
    output file to be under half the input size.

To regenerate: rebuild synthInput() and re-run the optimizer with default
options over the results, then re-check the sizes above.
