FD568 synth trio: OFD TextCode DeltaX/DeltaY glyph displacements

input.ofd   Hand-built minimal OFD package (OFD.xml, Doc_0/Document.xml,
            PublicRes/DocumentRes, one 210x140 mm page, Courier New
            resource, no embedded font).
output.pdf  The same package converted by OfficeToPdf after the FD568 fix.

GB/T 33190 Table 46: DeltaX[i] / DeltaY[i] is the offset from glyph i to
glyph i+1 in that axis, so with a full list a glyph's origin is the
TextCode X/Y plus the cumulative deltas. A list shorter than the run is
not defined by the standard; OFD writers use it for equal-advance runs,
so the reader repeats the last value on that axis for the rest of the
run. With no deltas at all the natural advance is used, as before.

What the page contains, and where each glyph must land (mm, page origin
top-left; every TextCode starts at X=0 Y=5 inside its Boundary):

  (1) Boundary 10 10, "ABCD", DeltaX="20 5 30"
      -> x = 10, 30, 35, 65 at y = 15.
  (2) Boundary 10 30, "ABC", DeltaX="20 20" DeltaY="3 -2"
      -> (10,35), (30,38), (50,36).
  (3) Boundary 10 50, "ABCD", DeltaX="20" (short list)
      -> x = 10, 30, 50, 70 at y = 55, repeating the last delta.
  (4) Boundary 10 70, "ABC", DeltaY="6" (short list, no DeltaX)
      -> (10,75), (10,81), (10,87): a vertical stack, x unchanged.
  (5) Boundary 10 115, "ABCD", DeltaX="20,5,30" (comma separated)
      -> x = 10, 30, 35, 65 at y = 120.

Before the fix, (3) fell back to the natural glyph advance once its
single delta ran out (x = 10, 30, 33, 36), (4) flipped from vertical to
horizontal natural advance (third glyph at (13,81) instead of (10,87)),
and (5) was ignored entirely (natural advances throughout).

OfdKernTest.synthTrioKeepsKernedPlacements reconverts input.ofd and
checks the positions above in both the fresh conversion and this
committed output.pdf.
