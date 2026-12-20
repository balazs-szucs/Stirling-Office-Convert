CSS aspect-ratio on block and positioned boxes

input.html has flow boxes using content-box, border-box and padding variants
of aspect-ratio, a min-height clamp, and two absolutely positioned boxes whose
height is derived from their width and ratio.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: every box is 2:1, 3:2 or clamped by min-height exactly as sized by
its width, with padding and box-sizing accounted for in the outer dimensions.
