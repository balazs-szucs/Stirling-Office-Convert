# scanregions-ocr-words

Synthetic scan page: a full-page mid-gray photocopy image with an invisible
(`3 Tr`) OCR text layer over it, in the shape of Internet Archive scanned
books (seeds 0100553 / 0143480 in the CC zip sweep, not included here).

Expected: text extraction returns the three OCR lines
(`scanregions-ocr-words.txt`).

Bug: `ScanRegions.find` returned a figure box spanning the whole page (the
masked-ink component left around the masked-out words), so `claimWords`
assigned every OCR word to the figure and text output was empty. The fix
applies the same `wordsIn <= FEW_WORDS` guard to that first component loop
that the cluster loop already had.

Reproduce with the in-code test `ScanOcrTextTest` (same content generated
with PDFBox); this PDF is the human-inspectable copy of that fixture.
