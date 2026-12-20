CSS text shadows

input.html has a hard offset heading shadow, white text with a soft shadow on a
gradient banner, two opposite coloured shadow layers, and a nested span that
resets text-shadow to none.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: shadows paint behind the glyphs with their own colour and opacity,
keep their horizontal/vertical offsets, soften over several low-opacity copies
when blurred, and inherit unless cleared with none.
