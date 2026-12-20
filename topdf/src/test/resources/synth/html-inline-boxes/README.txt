Decorated inline elements

input.html has inline <kbd>, <code>, pill badges (one with nested bold)
and a notice with a bottom-only border. None of them are inline-block
elements, so their padding, background, border and radius must be painted
around the text fragments themselves.

output.pdf is the CLI conversion. Chromium 159 print-to-PDF is the visual
reference: kbd/code keep padded rounded boxes, the pill badges keep their
uppercase labels and coloured capsules, and the notice keeps its yellow
fill with an orange underline.
