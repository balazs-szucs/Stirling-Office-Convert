FD502 zip/container hardening — synth trio
============================================

input.epub  A valid two-chapter EPUB (mimetype stored first, container.xml,
            OEBPS/content.opf) that also carries hostile-but-inert entries:
              ../evil.xhtml               zip-slip name; body carries EVILSLIPMARKER
              OEBPS/text/../decoy.xhtml   dot-dot segment; body carries DECOYMARKER
              OEBPS\images\win-decoy.txt  backslash name; body carries WINDECOYMARKER
              OEBPS/text/nested.zip       nested zip holding 4 MiB of zeros, unreferenced
            None of the decoys is in the manifest or spine.

output.pdf  The PDF produced by converting input.epub with the hardened
            readers (OfficeToPdf, default options): 2 pages, title
            "Zip Hardening Trio", text contains REALONEMARKER and
            REALTWOMARKER from the spine chapters only — no EVIL/DECOY
            marker and no file written outside the conversion.

Regenerate input.epub (deterministic timestamps; generator kept with the
FD502 report, gen_trio.py): build the entries listed above with Python
zipfile (mimetype STORED first, fixed 2026-01-01 zip timestamps).

Test: ZipHardeningTest.synthZipHardeningTrioConvertsOnlyTheSpineChapters
converts input.epub and compares page count and extracted text with
output.pdf.
