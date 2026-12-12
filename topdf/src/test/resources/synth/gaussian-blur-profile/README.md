# gaussian-blur-profile

`input.svg` is drawn by Chromium in `chromium.png`; `output.pdf` is this
converter's output for the same input (render it with
`mutool draw -r 96 output.pdf` to compare at the same size).

`feGaussianBlur stdDeviation="4"` on a black rect: Chromium's edge
profile crosses mid-grey (116) at the rect boundary x=50 and is already
near-black 6 units inside. Before the fix, sigma >= 2 was approximated
with three box blurs whose combined profile is steeper near the edge
(93 at the boundary). The filter now convolves with the exact Gaussian
kernel for sigma up to 16 (bounded work), keeping the three-box
pass only for larger sigmas.

Covered by `SvgFidelityTest#gaussianBlurHasGaussianProfile`.
