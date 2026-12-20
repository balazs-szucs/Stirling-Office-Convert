Three-dimensional CSS border styles

input.html shows groove, ridge, inset and outset borders on fixed-size
border-box panels.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: groove and ridge split each edge into light and dark halves on
opposite sides, inset darkens the top and left edges and lightens the bottom
and right, and outset does the reverse, while keeping the CSS border-box size.
