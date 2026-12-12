# Synth trio: trailer /ID of two empty strings

- `input.pdf` — minimal one-page PDF (Helvetica, marker text `FD69HELLO`) whose trailer is
  `/ID[<><>]`. This is the veraPDF corpus shape `6-1-3-t01-fail-b`; veraPDF clause 6.1.3-1
  ("Missing or empty ID in the document trailer") fails it.
- Expected after PDF/A conversion: conversion succeeds at A1B and A2B, the output is
  veraPDF-clean, and the trailer `/ID` is a minted pair of two equal 16-byte strings
  (no usable permanent identifier existed to preserve). See `out.txt`.
- Covered by `DocumentIdTest.emptyTrailerIdPairIsMinted` in
  `pdfa/src/test/java/stirling/software/officeconvert/pdfa/DocumentIdTest.java`, which also
  covers the neighbouring shapes (single empty element, short/long/divergent valid pairs,
  non-string elements, wrong-sized arrays, encrypted input) with in-code synth PDFs.
