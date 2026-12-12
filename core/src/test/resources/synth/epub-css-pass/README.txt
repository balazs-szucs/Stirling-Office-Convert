EPUB CSS single-pass fixture (fd115-epub-css-pass)

Files
  input.pdf   Synthetic 60-page PDF, generated in code by EpubCssPassTest.synthPdf
              (PDFBox, standard fonts, fixed document dates 2024-01-02T03:04:05Z).
              Each page is one chapter: a 24pt bold heading with page-unique words,
              twelve 12pt body lines (every third line switches to a second face
              mid-line), and three bullet lines. Heading words differ per page so
              the lines are not mistaken for a running header.
  output.epub PDF-to-EPUB conversion of input.pdf with the styles built once.
              60 chapter files (OEBPS/text/ch1.xhtml .. ch60.xhtml), one style
              sheet (OEBPS/styles/book.css) with a single .s-Heading1 rule and a
              single .s-ListParagraph rule despite the 60 chapters, three list
              marker spans per chapter, plus nav.xhtml, toc.ncx, content.opf,
              a cover picture and META-INF/container.xml.

Comparing a fresh conversion against output.epub
  Unzip both packages and compare entry bytes. Zip entry times are fixed at
  1980-02-01 by the writer, so timestamps need no allowance. The one clock
  dependent text is dcterms:modified inside OEBPS/content.opf; either normalise
  that value in both copies or regenerate with the epoch pinned:
    -Dstirling.officeconvert.sourceDateEpoch=1704067200
  (the committed output.epub was generated with that epoch, so chapter XHTML,
  CSS, nav, NCX and OPF all compare byte for byte; EpubCssPassTest compares
  every text entry this way, excluding only picture entries.)

Regenerating
  Call EpubCssPassTest.synthPdf(Path, 60) to rebuild input.pdf, then
  OfficeConvert.convert(inputPdf, outputEpub) with the epoch property above.
