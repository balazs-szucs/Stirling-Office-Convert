# mobi-readspeed: MOBI6 html transforms keep their exact output

- `input.mobi`: uncompressed (NONE) MOBI6 synth (688 bytes of HTML in one
  4096-byte text record, two PNG records, EXTH title/author/cover). The HTML
  exercises every `MobiBook.html` transform: a `<guide>` block, sized
  paragraphs (`width`/`height` with unitless, `pt`, `%`, `em` and uppercase
  `PT` values, plus a `style`-carrying paragraph that must stay untouched),
  `<font size>` with and without `style`, a `filepos` link to chapter two, a
  page break, lowercase and uppercase `recindex` pictures (with `hirecindex`),
  and a `</br>` closing break.
- `fixed-output.pdf`: the same book converted to PDF after the FD398
  read-path speedup (literal prescan guards, single-pass paragraph sizing,
  lazy KF8 anchors). The speedup is output-identical: `MobiBook.read` of the
  20 MB benchmark books hashes to the same SHA-256 before and after, and the
  tests in `EbookToPdfTest` (`sizedParagraphsKeepTheirExactStyles`,
  `uppercaseMarksConvertAndStyledFontStays`, `synthFixtureBookReadsWithItsGuardsIntact`)
  pin the exact transformed HTML.
