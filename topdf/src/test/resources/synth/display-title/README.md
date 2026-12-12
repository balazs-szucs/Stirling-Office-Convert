# display-title: titled documents display their title

Branch: `fix/exp-a11y-display-title` (from `origin/main`).

## Inputs
- `input.html`: HTML torture page with `<title>A11y Torture Document</title>`.
- `input.docx`: DOCX torture package with core title `DOCX Torture Title`.

## Expected output (human check)
Both output PDFs carry catalog `/ViewerPreferences << /DisplayDocTitle true >>`
(check with `mutool show output-html.pdf trailer`, a PDF inspector, or
`veraPDF --flavour ua1`: rule 7.1 test 10 passes). Viewers then show the document
title instead of the file name. Untitled documents get no ViewerPreferences entry.

The documents are still untagged (no structure tree), so the other PDF/UA rules
(MarkInfo, structure hierarchy, artifact/tagged content) still fail, this slice
only fixes the title-display rule.

## Regenerate
```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :cli:jar
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/display-title/input.html -o synth/display-title/output-html.pdf --overwrite
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/display-title/input.docx -o synth/display-title/output-docx.pdf --overwrite
```
Regression test: `topdf/src/test/java/stirling/software/officeconvert/topdf/A11yViewerPrefsTest.java`.
