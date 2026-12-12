# catalog-xmp compress fixture (SOC)

One page ("Compress me please") whose catalog `/Metadata` stream is a
32,156-byte stored (uncompressed) XMP packet built from 400 repetitions of
one `rdf:Description` element. Everything else in the file is tiny, so the
size change isolates the catalog-metadata technique.

| file | bytes |
|---|---|
| input.pdf | 32,876 |
| compressed.pdf (SOC `PdfOptimizer`, `alwaysRewrite`) | 968 |

Saving: 31,908 bytes (−97.1%). The catalog XMP stream goes from 32,156 stored
bytes to 305 FlateDecode bytes; the decoded packet is byte-identical
(verified with pikepdf). `qpdf --check` passes on both files.

Regenerate the output:

```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :optimize:test \
  --tests "stirling.software.officeconvert.optimize.MetadataStreamsTest"
```

The committed test builds this shape in memory; this fixture is the
human-openable version. The output was produced by `PdfOptimizer.optimize`
with `Options.defaults().alwaysRewrite(true)` on the input above.
