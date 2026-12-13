FD473 synth trio: OFD placement by CTM without Boundary (GB/T 33190)

input.ofd   Hand-built minimal OFD package (OFD.xml, Doc_0/Document.xml,
            PublicRes/DocumentRes, one 210x140 mm page, one red PNG).
output.pdf  The same package converted by OfficeToPdf after the FD473 fix.

What the page contains, and where each item must land (mm, page origin
top-left):

  (a) PathObject with no Boundary, red fill, path data in page
      coordinates (10..50, 10..40).
  (b) TextObject with no Boundary, CTM="1 0 0 1 20 60", TextCode "FD473"
      at X=0 Y=8, so the glyphs start near x=20 mm.
  (c) PageBlock CTM="1 0 0 1 120 90" holding a green 30x20 rect at
      Boundary 0 0, so the rect lands at (120..150, 90..110). The PageBlock
      transform must not leak into the objects after it.
  (d) ImageObject with no Boundary, CTM="30 0 0 20 150 90", so the picture
      fills (150..180, 90..110).
  (e) Foreground Layer CTM="1 0 0 1 120 20" holding a blue 30x20 rect at
      Boundary 0 0, so the rect lands at (120..150, 20..40).

Before the fix, (a), (b) and (d) were dropped entirely (a graphic unit
without a Boundary was skipped) and the CTM on (c) and (e) was ignored.

OfdRendererTest.synthTrioKeepsCTMPlacementsWithoutBoundary reconverts
input.ofd and checks the colours above and that the text FD473 survives,
in both the fresh conversion and this committed output.pdf.
