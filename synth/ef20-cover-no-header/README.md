# ef20: no running header or footer on the EPUB cover page

`cover-header.epub` is a three-page book: a cover chapter (an SVG-wrapped image, marked
`calibre:cover`), then Chapter One and Chapter Two. The two chapters share one style sheet
(`styles/book.css`) that declares running furniture for every page and no first-page rule:

```css
@page { margin: 72pt;
  @top-center { content: "RUNNINGHEAD"; font-size: 8pt }
  @bottom-center { content: "RUNNINGFOOT"; font-size: 8pt } }
```

Converting it to PDF must print `RUNNINGHEAD`/`RUNNINGFOOT` on pages 2 and 3 only. The cover
(page 1) is a picture page, not a page of the book, so it carries no running header or footer.
Before the fix the header and footer were printed on the cover as well (`expected.pdf` page 1
showed both lines over the cover image).

A book that styles its first page itself still wins: with
`@page :first { @top-center { content: "FIRSTONLY" } }` added, page 1 shows `FIRSTONLY` in the
top margin instead (covered by the same test in code, not by this fixture).

The same behaviour is covered in code by
`EpubToPdfTest.runningHeaderAndFooterStayOffTheCoverPage`, which builds an equivalent book in
code and asserts the header/footer text per page. On the base code that test fails with
`RUNNINGHEAD` present on page 1.

`expected.pdf` is the output of converting `cover-header.epub` with the fix (CLI:
`java -jar cli/build/libs/stirling-office-convert-cli.jar cover-header.epub -o expected.pdf`).
