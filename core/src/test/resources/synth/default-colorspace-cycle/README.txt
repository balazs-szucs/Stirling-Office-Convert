Default* colour-space cycle with ICCBased alternate self-reference (synthesized)
=================================================================================

input.pdf  - 1-page PDF with /Resources /ColorSpace set to a dict D where
             D.DefaultGray = [/ICCBased <stream>] and that stream's
             /Alternate is the same [/ICCBased <stream>] array,
             D.DefaultRGB = D itself, D.DefaultCMYK = D.DefaultGray.
             Content paints with /DefaultRGB and with /DeviceGray
             (which resolves through /DefaultGray). Synthesized with
             pikepdf following the fuzzrender lane-5 variant-5 recipe.
output.docx - produced from input.pdf by the fixed build; conversion
             succeeds (the broken colour operators are skipped).

Findings from isolating the variants (all on origin/main):
- A pure Default* cycle (DefaultGray/DefaultRGB/DefaultCMYK = the
  dict itself, no ICC) converts fine in txt/docx/epub/pptx: PDFBox's
  wasDefault guard plus its "expected name or array" IOException are
  handled gracefully. That part is not a defect.
- The failure is the conflated ICCBased alternate self-cycle reached
  via /DefaultGray: PDICCBased fallback-to-alternate recurses until
  StackOverflowError. On origin/main this surfaced as
  "Page 1 could not be read" (txt/docx/epub/pptx) for fills, and for
  images through ImageBudget.components() -> getColorSpace() during
  BlankPaint/GraphicsCollector post-processing (real mutant
  L5v05_s041), which the collector operator catches on
  fork/fix/icc-alternate-cycle do not cover.

Fix (this branch):
- ImageBudget.step catches StackOverflowError and charges step 0
  (cached), so images whose colour space cannot be resolved are left
  out instead of blowing the stack: BlankPaint, PatternTone,
  GraphicsCollector, GuardedRenderer and MediaEncoder all gate on it.
- GlyphCollector and GraphicsCollector skip operators that overflow
  the stack (BrokenOperators SOE overload), so a cyclic colour
  operator no longer fails the whole page read. This mirrors
  fork/fix/icc-alternate-cycle ff4e5a50 for the collectors; the
  ImageBudget part is new and is what unblocks L5v05_s041.

Regression test: core/src/test/java/.../extract/DefaultColourCycleTest.java
(cyclic DefaultGray fill + text, image through cyclic DefaultGray,
pure Default cycle control). The cyclic cases fail with
StackOverflowError on origin/main.

Residual: rendering paths (page kept as a picture) can still hit the
same ICC cycle inside GuardedRenderer; that is covered separately by
fork/fix/fuzzrender-icc-alternate-render.
