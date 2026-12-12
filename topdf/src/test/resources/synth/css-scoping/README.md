# EPUB CSS scoping and cascade order

Bugs fixed in `EpubBook`:

- Stylesheet chunks were emitted chapter-by-chapter with all shared linked
  sheets retained as head `<link>` elements *before* every embedded style, so
  document order inside a chapter was lost: an embedded style that appeared
  before a linked sheet in the chapter (and should lose) won instead.
  Linked and embedded chunks are now recorded per chapter in document order
  and emitted in that order (scoped per chapter); only sheets that cannot be
  inlined (missing, or over the scoped-size budget) fall back to `<link>`.
- `scoped()` dropped `@page`, `@layer`, `@container` and `@keyframes` rules,
  mapped `:root` to a selector that matches nothing (`#epub-cN :root`), split
  selector lists at commas inside `:is(...)` and attribute strings, and
  rewrote `#id` inside attribute values such as `[href="#frag"]`.
  `@page`/`@keyframes`/`@property` are now preserved unscoped,
  `@layer`/`@container` recurse like `@media`, `:root`/`:scope` map to the
  chapter section, and selector splitting / id scoping respect parentheses,
  brackets and quotes.
- `@import` in a sheet that got inlined was silently dropped. Imports are
  now expanded (cycle- and depth-guarded, media-qualified imports wrapped in
  `@media`) relative to the importing sheet or chapter, and `url(...)` in
  embedded styles is rebased like linked sheets.

`input.epub` is a valid EPUBCheck-clean hand-built book exercising all three:
chapter one has an embedded `.cascade{display:block}` followed by a linked
sheet with `.cascade{display:none}` (the line must stay hidden), an
`@import`ed sheet hiding `.imported`, and an `@layer` rule hiding
`.layered`. `output.pdf` is the conversion with the fix: extract its text
and confirm none of the three `*SECRET` lines appear, while both chapters'
visible text does. Regression tests:
`EpubToPdfTest.aLinkedSheetAfterAnEmbeddedStyleWinsOverIt`,
`EpubToPdfTest.importedSheetsAreInlinedWithTheSheetThatImportsThem`, and the
extended `chapterSelectorsAreScoped`.
