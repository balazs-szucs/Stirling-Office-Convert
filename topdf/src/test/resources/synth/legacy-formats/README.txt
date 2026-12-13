Legacy eBook format refusal fixtures (FD363).

Minimal headers, synthesised byte-for-byte from the readers Calibre 9.16 uses
(calibre-src src/calibre/ebooks/... at v9.16.0, commit 61c4027d2bfe737e0177e09952ee4942042a5892):

  input.lit          "ITOLITLS" + little-endian version 1      lit/reader.py LitFile.magic/version
  input.snb          "SNBP000B" + big-endian rev80 0x00008000  snb/snbfile.py SNBFile.MAGIC/REV80, IsValid
  input.tcr          "!!8-Bit!!" + 256-entry code dict + coded text  compression/tcr.py decompress
  input.lrf          "LRF" in UTF-16LE                          lrf/meta.py LRFMetaFile.LRF_HEADER
  input.cbc          ZIP with comics.txt at the root naming    conversion/plugins/comic_input.py
                     inner.cbz, which holds one PNG page        get_comics_from_collection
  input-*.pdb        PalmDB header (78 bytes): type/creator    pdb/header.py PdbHeaderReader.identity
                     identity at offset 60, record count at 76, pdb/__init__.py FORMAT_READERS /
                     first record offset at 78                   IDENTITY_TO_NAME

SOC converts none of these formats, so there is no output PDF: expected.txt is
the output side of this trio. Each line names a fixture and a substring that
the refusal from OfficeToPdf.convert must contain when the fixture is renamed
to .docx (LegacyFormatsTest.fixtureHeadersAreRefusedByName); the same names are
asserted for the correct extensions and for .html/.txt/.zip/.epub misnames in
that test's other cases.

Calibre cross-checks run for FD363 (isolated CALIBRE_CONFIG_DIRECTORY,
ebook-convert 9.16.0): ebook-convert dispatches every fixture above to its
named input plugin (the TCR and CBC fixtures convert to EPUB outright), and
Calibre-written samples (txt -> lit/snb/tcr/lrf/pdb doc,ztxt,ereader) round-trip
through ebook-convert, confirming the headers. Plucker, Haodoo and PDF-in-PDB
have no Calibre writer, so those identities are header-only.
