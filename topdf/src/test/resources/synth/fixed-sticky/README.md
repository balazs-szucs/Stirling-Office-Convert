# fixed-sticky print fixture (chr08)

Input: `print-positioned.html`, A4, 72pt margins, multi-page body.

Expected print layout (Chromium semantics):

- `.fixed-head` (`position:fixed; top:-50pt`): repeats on every page, same
  place in the top margin.
- `.fixed-foot` (`position:fixed; bottom:-50pt`): repeats on every page, same
  place in the bottom margin.
- `.sticky-nav` (`position:sticky; top:20pt`): stays in flow, appears once on
  page 1, and takes its relative offset (+20pt down), printing has no
  scrollport to stick to.

Covered by `PositionedTest` (`aStickyBoxIsShiftedLikeARelativeBoxInPrint`,
`fixedAndStickyBoxesOnPrintPages`, and the existing
`aFixedBoxRepeatsOnEveryPageAtTheSamePlace`).
