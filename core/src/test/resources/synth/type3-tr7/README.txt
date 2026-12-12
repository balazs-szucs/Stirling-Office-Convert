Input PDF: a blue Type3 square glyph drawn once in text rendering mode 0 and once in mode 7, each with a text label, plus a closing line set back to mode 0.
Mode 7 is clip only, so it should set the clipping path without painting the glyph.
Output HTML: the mode 0 glyph appears as a blue square picture, while no picture or letter appears for the mode 7 glyph.
The mode 7 label and the closing line still convert normally.
