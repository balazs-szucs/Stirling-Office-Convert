Synthesized from a Jazzer/libFuzzer timeout input (38923B crash artifact kept local, not committed).

input.pdf: one page whose content stream fills a path of 100 cubic curves with control
points at 359331388.0, then a normal red rectangle and the text "the page continued".
Opens instantly in MuPDF/viewers.

Bug: on origin/main, rendering this path through GuardedRenderer (MediaEncoder figure
path) makes Java2D curve subdivision run for minutes (Marlin curveBreakIntoLinesAndAdd);
the >20s budget expires. Fixed converter leaves out paints/clips whose path bounds are
non-finite or >1e6 and continues the page.

output.epub: produced by the fixed converter (pdf -> epub, rc0 in ~1s).
Discriminating check: GuardedRendererTest.aPathWithAbsurdCoordinatesIsLeftOut
(100 wild curves; asserts the red rectangle still paints and the paint was left out).
