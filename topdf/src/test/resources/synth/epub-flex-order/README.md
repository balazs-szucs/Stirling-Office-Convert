# epub-flex-order

Synthetic EPUB for the FD427 grid/flex A/B (`order` gap).

- `input.epub` — chapter 1: a short flex row whose items carry
  `order: 2/3/1` in DOM order Alphaaa/Betaaaa/Gammaaa; chapter 2: two tall
  flex cards, the second in DOM order carrying `order: -1`.
- `fixed-output.pdf` — Stirling-Office-Convert EPUB-to-PDF output after the
  fix: Gammaaa lays out first on its line, and Domsecond takes the left
  column. Before the fix both chapters laid out in DOM order.

Discriminating tests: `HtmlLayoutTest.flexItemsFollowTheirOrderOnOneLine`,
`HtmlLayoutTest.flexCardsFollowTheirOrderInTheirColumns`, and
`EpubToPdfTest.aChapterFlexRowFollowsItsItemsOrder`.
