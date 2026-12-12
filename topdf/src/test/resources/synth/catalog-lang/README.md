# catalog-lang: document language reaches the PDF catalog

Branch: `fix/exp-a11y-catalog-lang` (from `origin/main`).

## Inputs
- `input.html`: HTML torture page with `<html lang="en-GB">`, a `lang="fr"` span and a `lang="de"` paragraph.
- `input-no-core-lang.docx`: DOCX with Heading styles, lists, a header-row table and a picture,
  core properties *without* `dc:language`, styles `docDefaults` language `fr-FR`.

## Expected output (human check)
Open each output PDF in a viewer and check the catalog (`mutool show out.pdf trailer` /
any PDF inspector), or run `veraPDF --flavour ua1`:
- `output-html.pdf`: catalog `/Lang (en-GB)`. veraPDF UA-1 rule 7.2 (language) passes;
  the document is still untagged (no structure tree), so 6.2 / 7.1 / 7.18 rules still fail.
- `output-docx.pdf`: catalog `/Lang (fr-FR)` from the styles default, even though the
  package has no `dc:language`. Rule 7.2 passes, others as above.

Per-element language changes inside the page (`lang="fr"` span) are **not** carried yet:
that needs structure elements (full tagging engine, design note in the exp-a11y report).

## Regenerate
```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :cli:jar
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/catalog-lang/input.html -o synth/catalog-lang/output-html.pdf --overwrite
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/catalog-lang/input-no-core-lang.docx -o synth/catalog-lang/output-docx.pdf --overwrite
```
Regression test: `topdf/src/test/java/stirling/software/officeconvert/topdf/A11yCatalogLangTest.java`
(`./gradlew :topdf:test --tests "*A11yCatalogLangTest*"`).
