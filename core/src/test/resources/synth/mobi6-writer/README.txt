Synthetic MOBI6 writer fixture (generated content, no real book material).

input.pdf   A one-page PDF: the heading "FD472 MOBI6", the lines "Hello
            from the synthetic MOBI6 book.", "This MOBI file was
            written by the MOBI6 writer." and "Second synthetic
            paragraph for the round trip.", titled "FD472 MOBI6 Book".
output.mobi The core MOBI6 writer's own output from input.pdf
            (PdfToMobi / OfficeConvert format MOBI). It is a true
            MOBI6 book: a BOOKMOBI Palm database whose record 0 is
            PalmDOC (compression 2, no encryption, MOBI header
            version 6, UTF-8), PalmDOC-compressed text records with
            no trailing data, image records referenced by recindex
            indirection, guide and link targets by filepos byte
            offsets, and an EXTH block (100 author, 501 EBOK,
            503 title, 113 identifier, 201 cover). It is not a KF8
            book under a .mobi name: there are no KF8 flows, FDST,
            FLIS or FCIS records and no HuffCDIC.

PdfToMobi6Test.mobi6TrioMatchesWhatTheWriterWrites converts input.pdf
again and requires every PDB record to be byte-identical to
output.mobi (the PDB header timestamps outside the records may differ
between runs). PdfToMobi6Test.headersDescribeAMobi6BookNotAKf8One and
.textHoldsEveryChapterWithRecindexAndFileposIndirection check the
headers, EXTH, guide filepos offsets and recindex image references on
a three-chapter book built in the test.
PdfToMobi6Test.calibreReadsTheMobi6BackWhenItIsPresent re-reads the
book with Calibre's ebook-convert when it is on the machine, and the
topdf module's Mobi6RoundTripTest re-reads a MOBI6 book written here
with SOC's own MobiBook reader.
