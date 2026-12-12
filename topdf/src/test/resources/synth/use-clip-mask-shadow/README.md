# use-clip-mask-shadow

`input.svg` is drawn by Chromium in `chromium.png`; `output.pdf` is this
converter's output for the same input (render it with
`mutool draw -r 96 output.pdf` to compare at the same size).

For `<use>`, the referenced content is drawn in a shadow user space:
the use element's own transform first, then the `x`/`y` translation
(this ordering was already correct for painting). But `clip-path`
(`clipPathUnits=userSpaceOnUse`, the default) and `mask` content
(`maskContentUnits=userSpaceOnUse`, the default) referenced from the
`<use>` are also evaluated in that shadow space.

Before the fix, the clip was applied without the `x`/`y` shift (visible
strip ended 10 units early on the red shape) and the mask content was
looked up in the parent space, so the orange shape was masked out
entirely. Both now apply in shadow space.

This is family of the previously noted "transform-before-xy displacement"
open item for `<use>`: painting order verified correct against Chromium;
the displacement was in clip/mask evaluation.

Covered by `SvgFidelityTest#clipAndMaskOnUseApplyInShadowSpace`.
