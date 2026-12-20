Picture filters and rounded clipping

input.html embeds the same 40x40 colour PNG four times: untouched, with
filter:grayscale(1), with filter:sepia(.8) contrast(1.1), and with
border-radius:50%.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: the grayscale picture loses its colour, the sepia picture is
warm and contrasty, and the rounded picture is clipped to a circle with
transparent corners.
