synth/azw3-links — KF8 (AZW3) internal links to aid-only and name-only targets (FD349)

input.azw3
  Synthetic KF8 book (built with the test MobiWriter, see
  EbookToPdfTest.kf8AidAndNameAfterId) with one skeleton/fragment holding:
    <h1 id="chap">Chapter</h1>
    <p aid="7">Aid target text</p>
    <p><a name="named">Named text</a></p>
  plus two kindle:pos links: "to aid" -> the <p aid="7"> element and
  "to named" -> the <a name="named"> element. Both targets sit after an
  element carrying an id in the same part, which is the shape Amazon-style
  KF8 markup takes (most elements carry only an aid).

output.epub
  input.azw3 converted with this converter (AZW3 -> PDF -> EPUB). The reader
  model (MobiBook.read) must resolve both links to their own tags:
  href="#epub-c0-aid-7" and href="#epub-c0-named" (never "#epub-c0-chap").
  In the EPUB the links land on the PDF page that holds each target, as
  with every internal link that passes through the PDF stage.

EbookToPdfTest.kf8LinkToAidOrNameAfterAnIdLandsOnThatTag builds the same
book in memory; synthTrioAidAndNameLinksResolve reads this input.azw3.
Calibre A/B check (not a fixture): a Calibre-made AZW3 whose links target
id elements resolves identically in Calibre's and this reader.
