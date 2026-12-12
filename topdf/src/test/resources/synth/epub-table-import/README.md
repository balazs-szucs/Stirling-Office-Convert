# epub-table-import (ef10)

Synthetic EPUB discriminating the ea12 symptom: EPUB->PDF lost the `.box`
background/border and the classed-table cell borders.

- Chapter one links `styles/main.css`, whose only content is
  `@import "imp.css";`. Chapter two links a different sheet, so `main.css`
  takes the scoped/inlined assembly path in `EpubBook` (the same path an
  embedded `<style>` takes), not the all-chapters-linked passthrough.
- `imp.css` holds `.box{background:#FFE699;border:3px solid #333333}` and
  `.grid td{background:#00FF00;border:3px solid #888888}`.
- Pre-fix: `scoped()` discarded the `@import` statement and never loaded
  `imp.css`, so the PDF contained neither the shaded box nor any cell
  border/background (0 px of `#FFE699` / `#888888`; probe v7).
- Post-fix: `EpubBook.resolveImports` expands package `@import`s in place
  (relative to the importing sheet, cycle/depth/size guarded) before
  scoping; `fixed-output.pdf` shows the box and the bordered green cells.

The CDATA-wrapped `<style>` first-rule loss found alongside this is covered
by `EpubToPdfTest.cdataWrappedEmbeddedStyleAppliesItsFirstRule` (no fixture:
the rule order is the discriminator, and the asserted colours are the same).

Regenerate `fixed-output.pdf` by converting `input.epub` with the fixed
build (`OfficeToPdf.convert` defaults); the pixel assertions live in
`EpubToPdfTest.importedSheetStylesAClassedTableWhenTheSheetIsScoped`.
