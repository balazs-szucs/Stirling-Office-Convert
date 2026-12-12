# Colour font must not be glyf-subsetted

input.pdf embeds a TrueType font with synthetic COLR/CPAL tables painting
'A' red and 'B' blue over their glyf outlines (text "ABhello").

Before the fix, --optimize hollowed the glyf table and dropped COLR/CPAL
(they are outside the rendering-table whitelist), silently losing the
colour paint for colour-capable renderers. The fix refuses to subset a
font carrying COLR/CPAL/sbix/CBDT/CBLC/SVG tables; tidy (table dropping
only) still applies and keeps them.

Expected: `fixed.optimized.pdf` retains COLR/CPAL in its FontFile2 with
byte-identical glyph outlines; MuPDF text is "ABhello".

Regenerate: convert input.pdf with `--optimize` from the fixed build.
