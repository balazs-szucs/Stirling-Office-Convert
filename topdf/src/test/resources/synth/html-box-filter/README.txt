CSS filters on box backgrounds

input.html has four textless decorative panels whose backgrounds use
grayscale with a gradient, grayscale plus blur, invert on a solid colour, and
sepia plus contrast on a gradient.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: the colour filters match the painted gradient or solid colour and
the blur softens the interior; the rounded box outline itself stays crisp.
