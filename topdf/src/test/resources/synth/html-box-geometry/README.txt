Box geometry and borders

input.html has a border-box card with radius and fixed size, a content-box
panel, a rounded border-box gradient, and a left-bordered sidebar.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: outer sizes include border and padding according to box-sizing,
text starts after border plus padding, and border widths do not grow the box.
