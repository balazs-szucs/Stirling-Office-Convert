cjk-encodings -- legacy CJK encodings in txt/html/epub inputs (synth trio for FD658)
======================================================================================

input.html   An HTML page with NO charset declaration, encoded in Shift_JIS.
             The Japanese heading and paragraphs are the tell: sniffed as
             Shift_JIS they read correctly; read as UTF-8 (the old default)
             they are mojibake.

output.pdf   This converter's HTML-to-PDF output for input.html after the
             FD658 fix (regenerate with the CLI, or rerun the
             HtmlToPdfTest.synthCjkEncodingsTrioConvertsAndItsCommittedOutputReadsTheSame
             case; re-runs may differ only in PDF metadata dates/IDs).

Expected     The PDF text contains the Japanese sentences from input.html
             verbatim, in the freshly converted output and in the committed
             output.pdf alike.

             The full matrix (GB2312/GBK, Big5, EUC-JP, Shift_JIS,
             ISO-2022-JP/KR, EUC-KR, windows-949) across plain text, HTML
             (declared and undeclared) and EPUB chapters (declared and
             undeclared) is covered programmatically in TextEncodingTest,
             TextToPdfTest, HtmlToPdfTest and EpubToPdfTest; this trio is
             the committed representative artifact for the undeclared
             HTML case.
