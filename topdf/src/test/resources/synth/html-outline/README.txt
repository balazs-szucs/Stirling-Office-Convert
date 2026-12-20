CSS outlines

input.html has a rounded card with an outer offset outline, a panel with a
negative outline-offset inset focus ring, a notice with a dashed outline, and
a box whose outline takes currentColor.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: outlines paint outside (or inside for negative offsets) without
changing layout, follow border-radius, keep dashed patterns and default to the
element's text colour.
