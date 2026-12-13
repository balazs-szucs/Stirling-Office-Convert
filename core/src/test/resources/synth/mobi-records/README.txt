Synthetic MOBI/KF8 record fixture (hand-built, no real book content).

input.html   One XHTML chapter as it appears inside the synth EPUB package
             (OEBPS/text/ch1.xhtml). It carries section/paragraph anchors,
             same-chapter links and one embedded picture reference.
output.mobi  AZW3/MOBI produced from input.html by wrapping it in the synth
             EPUB layout of MobiRecordsSynthTest.wrapChapter (content.opf,
             styles/book.css, nav.xhtml with the bodymatter landmark,
             toc.ncx, images/pic.png) and running Kf8Writer.write.

The test trioFixtureRecordsMatchTheCheckedInMobi rebuilds that EPUB from
input.html, converts it again, and requires every PDB record to be
byte-identical to output.mobi. Only the PDB header timestamps (bytes
36..43 of the file, outside the records) may differ between runs; the
records hash helper zeroes them before hashing.
