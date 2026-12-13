Synthetic EXTH 113 fixture (FD443)
==================================

input.pdf   Two-page synthetic book. Document title "EXTH 113 Probe",
            author "FD443", with a two-entry outline. Made with PyMuPDF;
            no third-party book content.
output.azw3 input.pdf converted by SOC itself (OfficeConvert AZW3 path:
            EpubWriter -> Kf8Writer), generated from this input.pdf.

What is pinned here
-------------------
The AZW3 PDB record 0 EXTH records must include:

  113 = 9bdb4724-b13b-3d6b-8c68-31b166cb09ad   (stable unique id)
  501 = EBOK                                  (cdetype)

113 is the EPUB dc:identifier UUID that EpubWriter derives
deterministically from title/author/table-of-contents
(UUID.nameUUIDFromBytes, "urn:uuid:<uuid>"), with the "urn:uuid:"
prefix stripped. Kf8Writer parses that identifier back out of the
OPF instead of minting a new one, so converting the same book again
yields the same 113. If the OPF has no identifier, Kf8Writer falls
back to a name-UUID of title + author.

Calibre keys its Kindle thumbnail sidecars on EXTH 113 + 501
(thumbnail_<113>_EBOK_portrait.jpg, FD416 kindlecache report);
without 113 it writes no thumbnail sidecars at all for SOC books.

Pinned by PdfToAzw3Test.synthExth113FixtureCarriesTheSameUniqueId,
which re-converts input.pdf and asserts the fresh EXTH 113/501/503
match the recorded output.azw3. PDB timestamps differ between
conversions, so byte-identity of output.azw3 is not asserted.

Regeneration: convert input.pdf to AZW3 with SOC after an intended
EXTH change and re-check the 113/501 records above.
