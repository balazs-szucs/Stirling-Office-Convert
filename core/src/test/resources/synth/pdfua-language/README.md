# Declared document language (catalog /Lang) survives PDF -> JSON

`input.pdf` is synthesized in code (PDFBox): one untagged page, English pangram text,
and a catalog `/Lang (fr-FR)`. The text alone counts as English, so the fixture
discriminates the declared language from the counted one.

`output.json` is the fixed converter's PDF-to-JSON output for `input.pdf`
(headless, `:core:test` probe run). The load-bearing field is
`styles.languages.latin` = `"fr-FR"` (pre-fix: `"en-US"` from counting).

Reproduce from the build: `PdfDeclaredLanguageTest` builds the same shape in code
and asserts the JSON languages; run it headless:

```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :core:test \
  --tests "*PdfDeclaredLanguageTest*" --offline
```

PDF/UA-1 clause 7.2 requires the document language to be identified; a catalog
`/Lang` is that declaration. Counting text scripts remains the fallback when no
valid `/Lang` is declared, and for the script slots the tag does not name.
