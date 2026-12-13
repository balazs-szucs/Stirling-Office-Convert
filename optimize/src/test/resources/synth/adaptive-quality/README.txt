Synthetic adaptive-quality fixture for the optimize module.

input.pdf: four pages, each drawing one 480x480 embedded image.
  Page 1: smooth low-frequency photo drawn at 288x288 pt.
  Page 2: smooth colour gradient drawn at 288x288 pt.
  Page 3: screenshot-style black text on white drawn at 144x144 pt.
  Page 4: flat colour rectangles drawn at 144x144 pt.

output.pdf: the same input optimised with Images(150, 0.85).
  Smooth content measured against the decoded requested-quality JPEG
  may step down the quality ladder (by at most 0.20, never below
  0.50) when the lower encode stays within the distortion bounds.
  Edge-heavy text keeps the requested quality, and the flat page
  stays lossless, exactly as the fixed ladder left them.
