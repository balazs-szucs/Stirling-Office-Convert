CSS mix-blend-mode on positioned overlays

input.html has three rounded cards whose absolute ::after overlay fills the
inset area using multiply, screen and difference blend modes.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: the centre of each overlay shows the blended colour rather than
the unblended #3b5bdb/#e8590c/#5b3bd6 paint, and both the card and the overlay
keep their rounded corners.
