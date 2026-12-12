# xmp-metadata: generated PDFs carry an XMP metadata stream

Branch: `fix/exp-a11y-xmp-metadata` (from `origin/main`).

## Inputs
- `input.html`: HTML torture page with title/author metadata.
- `input.docx`: DOCX torture package with core title/creator/language.

## Expected output (human check)
Both output PDFs have a catalog `/Metadata` stream (`/Type /Metadata`,
`/Subtype /XML`) whose packet mirrors the document information: `dc:title`,
`dc:creator`, `dc:language` (docx), `pdf:Producer`, `xmp:CreatorTool` and
creation/modification dates from the same instant as the PDF Info dates.
Check with `mutool show output-docx.pdf trailer` + a PDF inspector, or
`veraPDF --flavour ua1`: rule 7.1 test 8 (metadata stream) passes. The
documents remain untagged, so the structure-related UA rules still fail.
Two honest interactions, both verified with veraPDF: (1) clause 5 now fails
because a metadata stream without a PDF/UA identification schema
(`pdfuaid:part`) is checked, the packet deliberately does not claim UA
conformance the document does not have; (2) on the HTML output, 7.2/33
(metadata language) fails while the catalog has no `/Lang`, the companion
catalog-lang branch supplies it.

## Regenerate
```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :cli:jar
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/xmp-metadata/input.html -o synth/xmp-metadata/output-html.pdf --overwrite
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/xmp-metadata/input.docx -o synth/xmp-metadata/output-docx.pdf --overwrite
```
Regression test: `topdf/src/test/java/stirling/software/officeconvert/topdf/A11yXmpTest.java`.
