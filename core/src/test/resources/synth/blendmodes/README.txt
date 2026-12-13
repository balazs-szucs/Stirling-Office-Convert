Synthetic blend-mode swatch matrix for GuardedRenderer (PDFBox) and PageSvg.

input.pdf    One 640x1280 pt page, generated as raw PDF objects (no producer
             metadata), so the file is byte-stable. Backdrop everywhere is
             DeviceRGB (0.45, 0.2, 0.65); the source swatch in every cell is
             (0.95, 0.25, 0.25). Cells are 160x160 pt with a 120x120 pt source
             rect inset by 20 pt. Rows run left-to-right, top-to-bottom in
             PDF content order (top row of the page first):

               Normal     Multiply   Screen     Overlay
               Darken     Lighten    ColorDodge ColorBurn
               HardLight  SoftLight  Difference Exclusion
               Hue        Saturation Color      Luminosity

             Top half (y 640..1280): each swatch is filled directly on the
             page under an ExtGState with that cell's /BM.
             Bottom half (y 0..640): the same swatch is filled by a regular
             form (with the mode's ExtGState in the form's resources) nested
             inside a non-isolated transparency group (/I false), invoked
             once per cell.

output.png   MuPDF render of input.pdf at 72 dpi (mutool draw -r 72), the
             pixel oracle. Centre-pixel colours (device RGB, 0..255):

               Normal     (242,63,63)    Multiply   (108,13,41)
               Screen     (248,101,187)  Overlay    (216,25,119)
               Darken     (114,51,63)    Lighten    (242,63,165)
               ColorDodge (255,68,219)   ColorBurn  (106,0,0)
               HardLight  (241,25,82)    SoftLight  (164,30,136)
               Difference (128,12,102)   Exclusion  (140,88,146)
               Hue        (163,49,49)    Saturation (132,33,212)
               Color      (208,29,29)    Luminosity (148,85,199)

             Backdrop away from the swatches is (114,51,165). The bottom
             half matches the top half per mode in MuPDF.

BlendModesTest renders input.pdf through GuardedRenderer and asserts every
centre pixel (both halves, tolerance 6 per channel for byte rounding), decodes
output.png and asserts the same samples, and checks PageSvg emits each
non-Normal mode's CSS mix-blend-mode twice (direct + nested form).
