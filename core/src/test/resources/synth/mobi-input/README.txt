Synthetic MOBI6 named-picture fixture (hand-built, no real book content).

input.mobi   MOBI6 book "The Src Image Book" (EXTH 100 author, 503 title,
             201 cover offset 0) whose body picture is named by file,
             <img src="images/00002.png">, instead of by recindex. Image 1
             (red) is the cover; image 2 (blue) is the body picture. The
             same construction lives in EbookToPdfTest.srcImageMobi.
expected.txt The PDF title and body lines the converted book must contain.

Calibre 9.16 reads this file with the body picture included (its MOBI
reader resolves images/NNNN by number); before the fix Stirling Office
Convert dropped it, because the MOBI picture resolver accepted only a
bare number after images/. EbookToPdfTest.trioFixtureMatchesTheCheckedInMobi
rebuilds input.mobi byte for byte and converts the checked-in copy.
