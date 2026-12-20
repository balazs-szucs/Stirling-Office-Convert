CSS clip-path basic shapes

input.html clips flow boxes with circle() and ellipse(), an absolutely
positioned card with polygon(), a text card with rounded inset() and a
gradient panel with inset(); it also clips an embedded picture with circle().

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: corners outside each shape stay empty, clipped text and gradient
halves start at the declared edges, and the picture is cut to a circle.
