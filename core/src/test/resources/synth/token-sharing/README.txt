Synthetic two-page PDF for token sharing across passes and consumers.

Page 1 shows (Alpha) with Tj and [(Be) 100 (ta)] with TJ, then places the
shared form XObject /Fm1 twice at different translations, then fills a rect.
Page 2 shows (Gamma), places /Fm1 once, then fills a rect.
The form stream draws (FORMTEXT) and a small filled rect with its own
Helvetica resources, so both the page streams and the one form stream are
parsed by the extract pass and again by later passes in the same conversion.

input.pdf   the hand-built PDF (flate streams, no timestamps; regenerate by
            writing the three content streams listed here with the object
            numbers in the file: form = FORMTEXT text + rect)
output.txt  PdfToText output for the whole document (glyph order above with
            a blank line between text runs)

The token-sharing tests extract this fixture twice on one PageReader and
through the text lane, and require the same text on every pass.
