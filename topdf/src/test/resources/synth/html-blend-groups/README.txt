CSS blend groups with children, text and gradient backgrounds

input.html has three positioned overlays with mix-blend-mode:multiply over
#ffd8a8 cards: one with a nested white child box, one with white text on a
solid fill, and one with a two-colour linear-gradient background.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: each overlay is composited in isolation first, so the white child
and text multiply as part of the group and the gradient keeps both colour
plateaus after blending.
