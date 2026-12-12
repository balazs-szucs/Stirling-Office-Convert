# EPUB table-caption fixture: `<caption>` text in EPUB -> PDF

Human-openable trio: `input.epub` -> `output.pdf`.
Rebuild the EPUB with `python3 build_fixture.py`; regenerate the PDF by
converting `input.epub` with the `:topdf` converter (headless).

## What to check in output.pdf

| Check | Expected in output.pdf |
|---|---|
| Top caption (`<caption>Table 1 - apples</caption>`) | Present, before `cellone` |
| Bottom caption (`caption-side:bottom`, "Table 2 - pears") | Present, after `cellthree`, before `afterwards` |
| Duplicate captions (`firstcap` / `secondcap`) | Only `firstcap` shows |
| Table cells | `cellone`, `celltwo`, `cellthree`, `xcell` present |

## Before the fix (origin/main)

The EPUB assembly kept `<caption>` in the combined HTML, but the shared HTML
table renderer emitted rows only, so every caption was dropped from the PDF.
The HTML path had the same loss (see the `fix/table-caption` branch).

## Automated coverage

`topdf/src/test/.../EpubTableCaptionTest.java`:
`assembledBookKeepsTheCaption` (assembly layer),
`captionReadsAboveAndBelowItsTable`, `onlyTheFirstCaptionShows`.
The reverse direction (PDF -> EPUB) keeps a caption line as the block before
its table: `core/src/test/.../PdfTableCaptionTest.java`.
