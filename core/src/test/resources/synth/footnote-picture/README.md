# Footnote picture in EPUB writer

Bug: a footnote whose paragraph carries a picture that no chapter body uses
crashed `EpubWriter` with `java.util.zip.ZipException: no current ZIP entry`
and left a corrupt EPUB (no `META-INF/container.xml`). Rendering the note
opened picture zip entries while the `notes.xhtml` entry was already open.
A picture already used in the body worked, because content dedup meant the
note rendering wrote no new zip entry.

Fix (`EpubWriter.writeNotes`): render every note before opening the notes
zip entry. Footnote references also gain `epub:type="noteref"` and each note
gains an `epub:type="backlink"` paragraph linking back to its `fnref-N`
anchor when that anchor exists.

Reproduction is sink-level, in
`PdfToEpubTest.aFootnotePictureThatNoChapterUsesStillLandsInThePackage`:
it builds a document whose footnote paragraph contains a picture used
nowhere in the body, asserts the picture lands in `notes.xhtml` and the
manifest, and asserts every `href`/`src` in every XHTML part resolves to an
existing file and fragment id. Pre-fix that test fails with the ZipException
above; post-fix it passes and the package is EPUBCheck-clean.

`input.pdf` / `output.epub` here are a human-openable pair (three chapters,
the same picture drawn twice per page): open `output.epub` in any reader to
check navigation, cover and pictures. They were regenerated with the fix
and pass `epubcheck` with no errors or warnings. A PDF-layout footnote
carrying a picture did not trigger the converter's footnote detection in
probing, so the sink-level test above is the authoritative regression test.
