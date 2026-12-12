# alt-harvest - human fixture

`input.docx` (built by `make_fixture.py`, hand-zipped OOXML) carries two
inline pictures:

1. `wp:docPr/@descr="Bar chart of quarterly growth"` - Word's Edit Alt Text
   pane location;
2. alt only on `pic:cNvPr/@descr="Line chart of churn by month"`.

After this change the DOCX reader harvests both into
`Drawing.Picture.altText` (with `wp:docPr/@title` as fallback), and a
picture with neither is reported as a conversion warning
("A picture has no alternative text") instead of being silently dropped.
`output.pdf` is the CLI conversion (`:cli:jar` unshrunk, headless);
`structdump.txt` is its traversal via `structdump.py`.

Residual, by design: the tagging engine does not exist yet, so the PDF
still has no StructTreeRoot (structdump above) and veraPDF UA-1 still
fails 7.1/11 - the harvested `/Alt` text is ready for the Figure element
when that engine lands (exp-a11y lane). Catalog `/Lang = en-GB` already
arrives via `dc:language` (exp-a11y catalog-lang slice).

Verify (headless):

```sh
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :topdf:test \
  --tests "stirling.software.officeconvert.topdf.docx.DocxAltTextTest" --no-build-cache
python3 make_fixture.py input.docx
python3 structdump.py output.pdf > structdump.txt
```
