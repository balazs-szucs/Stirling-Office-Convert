# link-annots: link alternate descriptions and structure tab order

Branch: `fix/exp-a11y-link-annots` (from `origin/main`).

## Inputs
- `input.html`: HTML torture page with external and internal (`#anchor`) links.
- `input.docx`: DOCX torture package (no hyperlinks; checks the no-link case stays clean).

## Expected output (human check)
In `output-html.pdf` the external link annotation has a `/Contents` alternate
description (its destination URL) and the page dictionary has `/Tabs /S`;
inspect with a PDF inspector or pikepdf over `/Annots`. `veraPDF --flavour ua1`
then passes 7.18.3 (Tabs) and 7.18.1/2 + 7.18.5/2 for the external link;
the two internal `#anchor` links and 7.18.5/1 (links tagged in the structure
tree) still fail until the tagging engine exists, internal bookmark ids are
never written as Contents.
`output-docx.pdf` has no annotations and no `/Tabs` entry. Note the interaction:
a Contents without any document language trips UA 7.2/24 (language of the
alternate description); the annotation therefore also gets the document
`/Lang` when one is known, and the companion catalog-lang branch supplies it
for HTML inputs.

Contents is the destination today; carrying the visible link *text* needs the
paint-time plumbing described in the exp-a11y report (design note).

## Regenerate
```bash
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :cli:jar
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/link-annots/input.html -o synth/link-annots/output-html.pdf --overwrite
java -jar cli/build/unshrunk/stirling-office-convert-cli-unshrunk.jar synth/link-annots/input.docx -o synth/link-annots/output-docx.pdf --overwrite
```
Regression test: `topdf/src/test/java/stirling/software/officeconvert/topdf/A11yLinkAnnotTest.java`.
