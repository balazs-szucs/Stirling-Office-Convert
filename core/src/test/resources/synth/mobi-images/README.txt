Synthetic MOBI/KF8 image-sizing fixture (generated pattern, no real book content).

input.pdf    One-page PDF ("Oversized Photo Book") carrying a generated
             4000x3000 JPEG photograph (gradient plus checker blocks,
             encoded at quality 0.9) drawn at 360x270 pt, with a heading
             and one body line. The same construction lives in
             MobiImagesSynthTest.synthPdf/photo.
output.mobi  AZW3/MOBI produced from input.pdf by OfficeConvert.convert
             with the display-size downscale in Kf8Writer: the page
             photograph is shown at 360x270 pt, which at 300 ppi (the
             densest Kindle screens) is 1500x1125 px, so the embedded
             picture record is 1500x1125 (118531 bytes). Before the fix
             the record held the source at full resolution, 4000x3000
             (387218 bytes), and the book was 421130 bytes instead of
             152443 bytes. The rendered cover record (618x799) is
             unchanged.

MobiImagesSynthTest.trioFixtureRecordsMatchTheCheckedInMobi converts
input.pdf again and requires every PDB record to be byte-identical to
output.mobi. Only the PDB header timestamps (outside the records) may
differ between runs.
