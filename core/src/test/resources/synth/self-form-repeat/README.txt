Self-invoking transparency-group form fanned out x100 (synthesized)
====================================================================

input.pdf  - 1-page PDF whose form XObject (with a transparency group
             and soft masks) invokes itself 100 times in its own
             content stream ("q /Self Do Q" x100 appended to the seed
             form). Synthesized with pikepdf (fuzzrender lane 1
             variant 11 on seed s060_i3). mutool draws it instantly.
output.docx - produced from input.pdf by the fixed build (2.1s;
             unmutated seed converts in 0.8s). The self-invocations
             past the caps are left out.

Bug: converting this file took 18s (txt) to >45s (docx) on
origin/main, and timed out at 30s in the fuzzrender sweep. Thread
dumps show GuardedRenderer/FigureRenderer recursing through
showTransparencyGroup ~50 levels deep, rasterising nested
transparency groups (MaskBlit fillPath). The total-forms budget
(50000/page) bounds the work only after tens of thousands of
expensive group renders; there was no depth limit and no per-form
repeat limit in the renderer. The existing fork branch
fix/fuzzrender-pattern-form-depth (depth cap 16 alone) does not fix
this specimen: txt still took 19s and docx >45s, because a x100
fan-out still renders up to the 50000 total-forms budget.

Fix (this branch): GuardedRenderer.Drawer caps form nesting depth
at MAX_FORM_DEPTH=16 and invocations of the same form COS at
MAX_FORM_REPEATS=100 per page render; excess invocations are left
out. At the repeat cap this specimen converts in 0.7s (txt) /
2.1s (docx) / 2.6s (epub) / 2.1s (pptx).

Regression test: core/src/test/java/.../extract/FormRepeatTest.java
(page invoking one form 1100 times, single self-invocation chain,
and x100 self fan-out; all fail on origin/main).
